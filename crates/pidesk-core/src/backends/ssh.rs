use crate::backend::HostBackend;
use crate::parsers::{
    compute_cpu_usage, compute_network_stats, parse_df_bytes, parse_docker_inspect_detail_json,
    parse_docker_inspect_summary, parse_docker_log_lines, parse_docker_ps_json,
    parse_docker_stats_json, parse_loadavg, parse_meminfo, parse_proc_net_dev, parse_proc_stat,
    parse_ps_output, parse_thermal_millicelsius, parse_vcgencmd_throttled, short_container_id,
    CpuTimes, NetCounters,
};
use async_trait::async_trait;
use pidesk_domain::{
    AuthMethod, BackendCapabilities, ContainerAction, ContainerHealth, DockerContainer,
    DockerContainerDetails, HostKeyStatus, HostProfile, LogLine, PiDeskError, ProcessInfo,
    ProcessSignal, SystemAction, SystemMetrics,
};
use russh::client;
use russh::keys::{HashAlg, PrivateKeyWithHashAlg, PublicKeyBase64, PublicKeyOrCertificate};
use russh::ChannelMsg;
use std::sync::Arc;
use std::time::{Instant, SystemTime, UNIX_EPOCH};
use tokio::sync::{mpsc, Mutex};

/// Batched single-roundtrip shell probe to collect all telemetry over SSH.
pub const METRICS_PROBE_CMD: &str = r#"
echo "===CPU==="
grep '^cpu' /proc/stat
echo "===MEM==="
cat /proc/meminfo
echo "===LOAD==="
cat /proc/loadavg
echo "===DISK==="
df -PB1
echo "===NET==="
cat /proc/net/dev
echo "===TEMP==="
cat /sys/class/thermal/thermal_zone0/temp 2>/dev/null || true
echo "===THROTTLE==="
vcgencmd get_throttled 2>/dev/null || true
echo "===SYS==="
hostname
uname -r
uname -m
cut -d' ' -f1 /proc/uptime
grep '^PRETTY_NAME=' /etc/os-release 2>/dev/null | cut -d= -f2- | tr -d '"' || echo "Linux"
"#;

#[derive(Clone)]
struct ClientHandler {
    expected_fingerprint: Option<String>,
    observed_fingerprint: Arc<Mutex<Option<(String, String)>>>,
}

impl client::Handler for ClientHandler {
    type Error = russh::Error;

    async fn check_server_key(
        &mut self,
        server_public_key: &PublicKeyOrCertificate,
    ) -> Result<bool, Self::Error> {
        let (algo, fp, b64) = match server_public_key {
            PublicKeyOrCertificate::PublicKey { key, .. } => (
                key.algorithm().as_str().to_string(),
                key.fingerprint(HashAlg::Sha256).to_string(),
                key.public_key_base64(),
            ),
            PublicKeyOrCertificate::Certificate(cert) => {
                let kd = cert.public_key();
                (
                    kd.algorithm().as_str().to_string(),
                    kd.fingerprint(HashAlg::Sha256).to_string(),
                    String::new(),
                )
            }
        };
        let mut guard = self.observed_fingerprint.lock().await;
        *guard = Some((fp.clone(), algo));

        if let Some(expected) = &self.expected_fingerprint {
            Ok(expected == &fp || expected == &b64)
        } else {
            // Strict TOFU: stop handshake so the UI can present the fingerprint to the user.
            Ok(false)
        }
    }
}

struct PrevSnapshot {
    captured_at: Instant,
    cpu: Vec<CpuTimes>,
    net: Vec<NetCounters>,
}

/// Agentless SSH backend powered by `russh`.
pub struct SshBackend {
    profile: HostProfile,
    secret: Option<String>,
    expected_fingerprint: Option<String>,
    session: Mutex<Option<client::Handle<ClientHandler>>>,
    prev_snapshot: Mutex<Option<PrevSnapshot>>,
}

impl SshBackend {
    pub fn new(
        profile: HostProfile,
        secret: Option<String>,
        expected_fingerprint: Option<String>,
    ) -> Self {
        Self {
            profile,
            secret,
            expected_fingerprint,
            session: Mutex::new(None),
            prev_snapshot: Mutex::new(None),
        }
    }

    pub fn verify_host_key_status(
        expected: Option<&str>,
        actual_fingerprint: &str,
        algorithm: &str,
    ) -> HostKeyStatus {
        match expected {
            None => HostKeyStatus::Unknown {
                fingerprint: actual_fingerprint.to_string(),
                algorithm: algorithm.to_string(),
            },
            Some(exp) if exp == actual_fingerprint => HostKeyStatus::Trusted,
            Some(exp) => HostKeyStatus::Changed {
                expected_fingerprint: exp.to_string(),
                actual_fingerprint: actual_fingerprint.to_string(),
                algorithm: algorithm.to_string(),
            },
        }
    }

    async fn exec_command(&self, command: &str) -> Result<(i32, String, String), PiDeskError> {
        let guard = self.session.lock().await;
        let handle = guard
            .as_ref()
            .ok_or_else(|| PiDeskError::ConnectionFailed("SSH session not connected".into()))?;

        let mut channel = handle
            .channel_open_session()
            .await
            .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?;

        channel
            .exec(true, command)
            .await
            .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?;

        let mut stdout = Vec::new();
        let mut stderr = Vec::new();
        let mut exit_code = 0_i32;

        while let Some(msg) = channel.wait().await {
            match msg {
                ChannelMsg::Data { data } => stdout.extend_from_slice(&data),
                ChannelMsg::ExtendedData { data, ext } if ext == 1 => {
                    stderr.extend_from_slice(&data)
                }
                ChannelMsg::ExitStatus { exit_status } => exit_code = exit_status as i32,
                _ => {}
            }
        }

        Ok((
            exit_code,
            String::from_utf8_lossy(&stdout).into_owned(),
            String::from_utf8_lossy(&stderr).into_owned(),
        ))
    }

    async fn exec_checked(&self, command: &str) -> Result<String, PiDeskError> {
        let (code, stdout, stderr) = self.exec_command(command).await?;
        if code != 0 {
            return Err(PiDeskError::CommandFailed {
                exit_code: code,
                stderr: stderr.trim().to_string(),
            });
        }
        Ok(stdout)
    }
}

fn split_sections(raw: &str) -> std::collections::HashMap<&str, String> {
    let mut map = std::collections::HashMap::new();
    let mut current_key: Option<&str> = None;
    let mut buf = String::new();

    for line in raw.lines() {
        if line.starts_with("===") && line.ends_with("===") && line.len() > 6 {
            if let Some(k) = current_key.take() {
                map.insert(k, std::mem::take(&mut buf));
            }
            current_key = Some(line.trim_matches('='));
        } else if current_key.is_some() {
            buf.push_str(line);
            buf.push('\n');
        }
    }
    if let Some(k) = current_key {
        map.insert(k, buf);
    }
    map
}

fn expand_tilde(path: &str) -> String {
    if let Some(rest) = path.strip_prefix("~/") {
        if let Ok(home) = std::env::var("HOME") {
            return format!("{home}/{rest}");
        }
    }
    path.to_string()
}

fn shell_escape_single(s: &str) -> String {
    format!("'{}'", s.replace('\'', "'\"'\"'"))
}

#[async_trait]
impl HostBackend for SshBackend {
    fn capabilities(&self) -> BackendCapabilities {
        BackendCapabilities {
            supports_history: false,
            supports_push_alerts: false,
            supports_terminal: false,
            supports_systemd: false,
            supports_sftp: false,
            supports_gpio: false,
        }
    }

    async fn connect(&self) -> Result<(), PiDeskError> {
        let config = Arc::new(client::Config::default());
        let observed = Arc::new(Mutex::new(None));
        let handler = ClientHandler {
            expected_fingerprint: self.expected_fingerprint.clone(),
            observed_fingerprint: observed.clone(),
        };

        let addr = format!("{}:{}", self.profile.hostname, self.profile.port);
        let mut handle = match client::connect(config, addr, handler).await {
            Ok(h) => h,
            Err(e) => {
                if let Some((fp, algo)) = observed.lock().await.clone() {
                    match &self.expected_fingerprint {
                        None => {
                            return Err(PiDeskError::HostKeyUnknown {
                                fingerprint: fp,
                                algorithm: algo,
                            });
                        }
                        Some(exp) if exp != &fp => {
                            return Err(PiDeskError::HostKeyChanged {
                                expected_fingerprint: exp.clone(),
                                actual_fingerprint: fp,
                                algorithm: algo,
                            });
                        }
                        _ => {}
                    }
                }
                return Err(PiDeskError::ConnectionFailed(e.to_string()));
            }
        };

        let auth_ok = match &self.profile.auth_method {
            AuthMethod::Password => {
                let pw = self.secret.as_deref().ok_or_else(|| {
                    PiDeskError::AuthenticationFailed("Password not provided".into())
                })?;
                handle
                    .authenticate_password(&self.profile.username, pw)
                    .await
                    .map_err(|e| PiDeskError::AuthenticationFailed(e.to_string()))?
                    .success()
            }
            AuthMethod::SshKey { key_path, .. } => {
                let raw_path = key_path.as_deref().ok_or_else(|| {
                    PiDeskError::AuthenticationFailed("SSH key path missing".into())
                })?;
                let path = expand_tilde(raw_path);
                let key = russh::keys::load_secret_key(&path, self.secret.as_deref())
                    .map_err(|e| PiDeskError::AuthenticationFailed(e.to_string()))?;
                let key_with_alg = PrivateKeyWithHashAlg::new(Arc::new(key), None);
                handle
                    .authenticate_publickey(&self.profile.username, key_with_alg)
                    .await
                    .map_err(|e| PiDeskError::AuthenticationFailed(e.to_string()))?
                    .success()
            }
            AuthMethod::SshAgent => {
                let mut authed = false;
                for candidate in ["~/.ssh/id_ed25519", "~/.ssh/id_rsa"] {
                    let expanded = expand_tilde(candidate);
                    if let Ok(key) = russh::keys::load_secret_key(&expanded, self.secret.as_deref()) {
                        let key_with_alg = PrivateKeyWithHashAlg::new(Arc::new(key), None);
                        if let Ok(res) = handle
                            .authenticate_publickey(&self.profile.username, key_with_alg)
                            .await
                        {
                            if res.success() {
                                authed = true;
                                break;
                            }
                        }
                    }
                }
                if !authed {
                    return Err(PiDeskError::AuthenticationFailed(
                        "No default unencrypted SSH key (~/.ssh/id_ed25519, ~/.ssh/id_rsa) accepted"
                            .into(),
                    ));
                }
                true
            }
        };

        if !auth_ok {
            return Err(PiDeskError::AuthenticationFailed(
                "SSH server rejected credentials".into(),
            ));
        }

        let mut guard = self.session.lock().await;
        *guard = Some(handle);
        Ok(())
    }

    async fn disconnect(&self) -> Result<(), PiDeskError> {
        let mut guard = self.session.lock().await;
        if let Some(handle) = guard.take() {
            let _ = handle
                .disconnect(russh::Disconnect::ByApplication, "", "en")
                .await;
        }
        Ok(())
    }

    async fn fetch_metrics(&self) -> Result<SystemMetrics, PiDeskError> {
        let raw = self.exec_checked(METRICS_PROBE_CMD).await?;
        let sections = split_sections(&raw);

        let curr_cpu = parse_proc_stat(sections.get("CPU").map(String::as_str).unwrap_or(""))?;
        let mem = parse_meminfo(sections.get("MEM").map(String::as_str).unwrap_or(""))?;
        let (l1, l5, l15) =
            parse_loadavg(sections.get("LOAD").map(String::as_str).unwrap_or(""))?;
        let disks = parse_df_bytes(sections.get("DISK").map(String::as_str).unwrap_or(""));
        let curr_net = parse_proc_net_dev(sections.get("NET").map(String::as_str).unwrap_or(""));
        let soc_temp_celsius = sections
            .get("TEMP")
            .and_then(|s| parse_thermal_millicelsius(s));
        let throttling = sections
            .get("THROTTLE")
            .and_then(|s| parse_vcgencmd_throttled(s));

        let sys_lines: Vec<&str> = sections
            .get("SYS")
            .map(|s| s.lines().collect())
            .unwrap_or_default();
        let hostname = sys_lines
            .first()
            .copied()
            .unwrap_or(&self.profile.hostname)
            .to_string();
        let kernel_version = sys_lines.get(1).copied().unwrap_or("unknown").to_string();
        let architecture = sys_lines.get(2).copied().unwrap_or("unknown").to_string();
        let uptime_seconds = sys_lines
            .get(3)
            .and_then(|s| s.parse::<f64>().ok())
            .map(|u| u as u64)
            .unwrap_or(0);
        let os_pretty_name = sys_lines.get(4).copied().unwrap_or("Linux").to_string();

        let now = Instant::now();
        let mut prev_guard = self.prev_snapshot.lock().await;
        let (cpu_total_percent, cpu_per_core_percent, network) =
            if let Some(prev) = prev_guard.as_ref() {
                let elapsed = now.duration_since(prev.captured_at).as_secs_f64();
                let (tot, cores) = compute_cpu_usage(&prev.cpu, &curr_cpu);
                let net = compute_network_stats(&prev.net, &curr_net, elapsed);
                (tot, cores, net)
            } else {
                let cores = vec![0.0; curr_cpu.len().saturating_sub(1)];
                let net = compute_network_stats(&[], &curr_net, 1.0);
                (0.0, cores, net)
            };

        *prev_guard = Some(PrevSnapshot {
            captured_at: now,
            cpu: curr_cpu,
            net: curr_net,
        });

        let timestamp_unix_ms = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap_or_default()
            .as_millis() as u64;

        Ok(SystemMetrics {
            timestamp_unix_ms,
            cpu_total_percent,
            cpu_per_core_percent,
            load_avg_1m: l1,
            load_avg_5m: l5,
            load_avg_15m: l15,
            ram_used_bytes: mem.ram_used_bytes,
            ram_total_bytes: mem.ram_total_bytes,
            swap_used_bytes: mem.swap_used_bytes,
            swap_total_bytes: mem.swap_total_bytes,
            disks,
            network,
            soc_temp_celsius,
            throttling,
            uptime_seconds,
            hostname,
            kernel_version,
            os_pretty_name,
            architecture,
        })
    }

    async fn list_processes(&self) -> Result<Vec<ProcessInfo>, PiDeskError> {
        let out = self
            .exec_checked("ps -eo pid,user:20,pcpu,rss,pmem,stat,args --no-headers --sort=-pcpu")
            .await?;
        Ok(parse_ps_output(&out))
    }

    async fn kill_process(&self, pid: u32, signal: ProcessSignal) -> Result<(), PiDeskError> {
        let sig = match signal {
            ProcessSignal::SigTerm => "-TERM",
            ProcessSignal::SigKill => "-KILL",
        };
        let cmd = format!("kill {sig} {pid}");
        self.exec_checked(&cmd).await?;
        Ok(())
    }

    async fn list_containers(&self) -> Result<Vec<DockerContainer>, PiDeskError> {
        let cmd = r#"
echo "===PS==="
docker ps -a --format '{{json .}}'
echo "===STATS==="
docker stats --no-stream --format '{{json .}}' 2>/dev/null || true
echo "===INSPECT==="
IDS=$(docker ps -aq)
if [ -n "$IDS" ]; then
  docker inspect --format '{{.Id}}|{{.RestartCount}}|{{.HostConfig.RestartPolicy.Name}}|{{.State.OOMKilled}}|{{.State.ExitCode}}|{{if .State.Health}}{{.State.Health.Status}}{{end}}' $IDS 2>/dev/null || true
fi
"#;
        let (code, stdout, stderr) = self.exec_command(cmd).await?;
        if code != 0 && stdout.trim().is_empty() {
            return Err(PiDeskError::DockerUnavailable(stderr.trim().to_string()));
        }
        let sections = split_sections(&stdout);
        let mut containers = parse_docker_ps_json(sections.get("PS").map(String::as_str).unwrap_or(""));
        let stats_map = parse_docker_stats_json(sections.get("STATS").map(String::as_str).unwrap_or(""));
        let inspect_map =
            parse_docker_inspect_summary(sections.get("INSPECT").map(String::as_str).unwrap_or(""));

        for c in &mut containers {
            let key = short_container_id(&c.id);
            if let Some(st) = stats_map.get(&key) {
                c.cpu_percent = st.cpu_percent;
                c.memory_bytes = st.memory_bytes;
                c.memory_limit_bytes = st.memory_limit_bytes;
                c.memory_percent = st.memory_percent;
                c.net_rx_bytes = st.net_rx_bytes;
                c.net_tx_bytes = st.net_tx_bytes;
                c.block_read_bytes = st.block_read_bytes;
                c.block_write_bytes = st.block_write_bytes;
                c.pids = st.pids;
            }
            if let Some(ins) = inspect_map.get(&key) {
                c.restart_count = Some(ins.restart_count);
                c.restart_policy = Some(ins.restart_policy.clone());
                c.oom_killed = ins.oom_killed;
                c.exit_code = Some(ins.exit_code);
                if ins.health != ContainerHealth::None {
                    c.health = ins.health;
                }
            }
        }
        Ok(containers)
    }

    async fn inspect_container(&self, id: &str) -> Result<DockerContainerDetails, PiDeskError> {
        if id.trim().is_empty() {
            return Err(PiDeskError::InvalidInput("Empty container id".into()));
        }
        let cmd = format!("docker inspect {}", shell_escape_single(id));
        let out = self.exec_checked(&cmd).await?;
        parse_docker_inspect_detail_json(&out)
    }

    async fn container_action(&self, id: &str, action: ContainerAction) -> Result<(), PiDeskError> {
        if id.trim().is_empty() {
            return Err(PiDeskError::InvalidInput("Empty container id".into()));
        }
        let verb = match action {
            ContainerAction::Start => "start",
            ContainerAction::Stop => "stop",
            ContainerAction::Restart => "restart",
        };
        let cmd = format!("docker {verb} {}", shell_escape_single(id));
        self.exec_checked(&cmd).await?;
        Ok(())
    }

    async fn fetch_container_logs(&self, id: &str, tail: u32) -> Result<Vec<LogLine>, PiDeskError> {
        let cmd = format!(
            "docker logs --timestamps --tail {} {}",
            tail,
            shell_escape_single(id)
        );
        let (code, stdout, stderr) = self.exec_command(&cmd).await?;
        if code != 0 && stdout.is_empty() {
            return Err(PiDeskError::CommandFailed {
                exit_code: code,
                stderr: stderr.trim().to_string(),
            });
        }
        let mut lines = parse_docker_log_lines(&stdout, "stdout");
        lines.extend(parse_docker_log_lines(&stderr, "stderr"));
        Ok(lines)
    }

    async fn stream_container_logs(
        &self,
        id: &str,
        tail: u32,
    ) -> Result<mpsc::Receiver<LogLine>, PiDeskError> {
        let mut channel = {
            let guard = self.session.lock().await;
            let handle = guard
                .as_ref()
                .ok_or_else(|| PiDeskError::ConnectionFailed("SSH session not connected".into()))?;
            handle
                .channel_open_session()
                .await
                .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?
        };

        let cmd = format!(
            "docker logs -f --timestamps --tail {} {}",
            tail,
            shell_escape_single(id)
        );
        channel
            .exec(true, cmd)
            .await
            .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?;

        let (tx, rx) = mpsc::channel(256);
        tokio::spawn(async move {
            let mut stdout_buf = String::new();
            let mut stderr_buf = String::new();

            loop {
                tokio::select! {
                    _ = tx.closed() => {
                        let _ = channel.close().await;
                        break;
                    }
                    msg = channel.wait() => {
                        let Some(msg) = msg else { break };
                        match msg {
                            ChannelMsg::Data { data } => {
                                stdout_buf.push_str(&String::from_utf8_lossy(&data));
                                while let Some(pos) = stdout_buf.find('\n') {
                                    let line_str: String = stdout_buf.drain(..=pos).collect();
                                    for parsed in parse_docker_log_lines(&line_str, "stdout") {
                                        if tx.send(parsed).await.is_err() {
                                            let _ = channel.close().await;
                                            return;
                                        }
                                    }
                                }
                            }
                            ChannelMsg::ExtendedData { data, ext } if ext == 1 => {
                                stderr_buf.push_str(&String::from_utf8_lossy(&data));
                                while let Some(pos) = stderr_buf.find('\n') {
                                    let line_str: String = stderr_buf.drain(..=pos).collect();
                                    for parsed in parse_docker_log_lines(&line_str, "stderr") {
                                        if tx.send(parsed).await.is_err() {
                                            let _ = channel.close().await;
                                            return;
                                        }
                                    }
                                }
                            }
                            ChannelMsg::Eof | ChannelMsg::ExitStatus { .. } => break,
                            _ => {}
                        }
                    }
                }
            }
        });
        Ok(rx)
    }

    async fn system_action(
        &self,
        action: SystemAction,
        sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError> {
        let target = match action {
            SystemAction::Reboot => "reboot",
            SystemAction::Shutdown => "poweroff",
        };
        let cmd = if let Some(pw) = sudo_password {
            format!("printf '%s\\n' {} | sudo -S systemctl {target}", shell_escape_single(pw))
        } else {
            format!("sudo -n systemctl {target}")
        };
        let (code, _stdout, stderr) = self.exec_command(&cmd).await?;
        if code != 0 {
            if stderr.to_ascii_lowercase().contains("password") {
                return Err(PiDeskError::SudoRequired(target.into()));
            }
            return Err(PiDeskError::CommandFailed {
                exit_code: code,
                stderr: stderr.trim().to_string(),
            });
        }
        Ok(())
    }
}
