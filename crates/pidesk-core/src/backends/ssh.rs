use crate::backend::{HostBackend, TerminalInput, TerminalSessionHandle};
use crate::parsers::{
    compute_cpu_usage, compute_network_stats, parse_df_bytes, parse_docker_inspect_detail_json,
    parse_docker_inspect_summary, parse_docker_log_lines, parse_docker_ps_json,
    parse_docker_stats_json, parse_find_directory_listing, parse_journalctl_output, parse_loadavg,
    parse_meminfo, parse_pinctrl_output, parse_proc_net_dev, parse_proc_stat, parse_ps_output,
    parse_systemctl_units, parse_thermal_millicelsius, parse_vcgencmd_throttled,
    short_container_id, CpuTimes, NetCounters,
};
use async_trait::async_trait;
use pidesk_domain::{
    AgentInstallOptions, AgentStatus, AlertEvent, AuthMethod, BackendCapabilities, ContainerAction,
    ContainerHealth, DirectoryListing, DockerContainer, DockerContainerDetails, GpioPin,
    GpioPinAction, HostKeyStatus, HostProfile, LogLine, PiDeskError, ProcessInfo, ProcessSignal,
    ServiceAction, SystemAction, SystemMetrics, SystemdService,
};
use russh::client;
use russh::keys::{HashAlg, PrivateKeyWithHashAlg, PublicKeyBase64, PublicKeyOrCertificate};
use russh::ChannelMsg;
use std::sync::Arc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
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
    hostnames: Vec<String>,
    port: u16,
    expected_fingerprint: Option<String>,
    observed_fingerprint: Arc<Mutex<Option<(String, String)>>>,
    known_hosts_changed_line: Arc<Mutex<Option<usize>>>,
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
        {
            let mut guard = self.observed_fingerprint.lock().await;
            *guard = Some((fp.clone(), algo));
        }

        if let Some(expected) = &self.expected_fingerprint {
            let expected_trimmed = expected.trim();
            if expected_trimmed.is_empty() {
                return Ok(false);
            }
            return Ok(expected_trimmed == fp || (!b64.is_empty() && expected_trimmed == b64));
        }

        if let PublicKeyOrCertificate::PublicKey { key, .. } = server_public_key {
            for candidate in &self.hostnames {
                match russh::keys::known_hosts::check_known_hosts(candidate, self.port, key) {
                    Ok(true) => return Ok(true),
                    Err(russh::keys::Error::KeyChanged { line }) => {
                        let mut changed = self.known_hosts_changed_line.lock().await;
                        *changed = Some(line);
                        return Ok(false);
                    }
                    Ok(false) | Err(_) => {}
                }
            }
        }

        // Strict TOFU: stop handshake so the UI can present the fingerprint to the user.
        Ok(false)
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
    secret: Mutex<Option<String>>,
    private_key_pem: Mutex<Option<String>>,
    expected_fingerprint: Option<String>,
    session: Mutex<Option<client::Handle<ClientHandler>>>,
    prev_snapshot: Mutex<Option<PrevSnapshot>>,
    agent_token: Mutex<Option<String>>,
    agent_bind_addr: Mutex<Option<String>>,
}

impl SshBackend {
    pub fn new(
        profile: HostProfile,
        secret: Option<String>,
        expected_fingerprint: Option<String>,
    ) -> Self {
        Self {
            profile,
            secret: Mutex::new(secret),
            private_key_pem: Mutex::new(None),
            expected_fingerprint,
            session: Mutex::new(None),
            prev_snapshot: Mutex::new(None),
            agent_token: Mutex::new(None),
            agent_bind_addr: Mutex::new(None),
        }
    }

    pub fn new_with_pem(
        profile: HostProfile,
        private_key_pem: String,
        passphrase: Option<String>,
        expected_fingerprint: Option<String>,
    ) -> Self {
        Self {
            profile,
            secret: Mutex::new(passphrase),
            private_key_pem: Mutex::new(Some(private_key_pem)),
            expected_fingerprint,
            session: Mutex::new(None),
            prev_snapshot: Mutex::new(None),
            agent_token: Mutex::new(None),
            agent_bind_addr: Mutex::new(None),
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
        self.exec_command_with_stdin(command, None).await
    }

    async fn exec_command_with_stdin(
        &self,
        command: &str,
        stdin_data: Option<&[u8]>,
    ) -> Result<(i32, String, String), PiDeskError> {
        self.exec_command_with_stdin_timeout(command, stdin_data, Duration::from_secs(25))
            .await
    }

    async fn exec_command_with_stdin_timeout(
        &self,
        command: &str,
        stdin_data: Option<&[u8]>,
        wait_timeout: Duration,
    ) -> Result<(i32, String, String), PiDeskError> {
        const MAX_CMD_OUTPUT_BYTES: usize = 4 * 1024 * 1024;
        let mut channel = {
            let guard = self.session.lock().await;
            let handle = guard
                .as_ref()
                .ok_or_else(|| PiDeskError::ConnectionFailed("SSH session not connected".into()))?;
            tokio::time::timeout(Duration::from_secs(10), handle.channel_open_session())
                .await
                .map_err(|_| {
                    PiDeskError::ConnectionFailed("SSH channel open timed out after 10s".into())
                })?
                .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?
        };

        tokio::time::timeout(Duration::from_secs(10), channel.exec(true, command))
            .await
            .map_err(|_| PiDeskError::ConnectionFailed("SSH exec timed out after 10s".into()))?
            .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?;

        if let Some(bytes) = stdin_data {
            tokio::time::timeout(Duration::from_secs(10), channel.data(bytes))
                .await
                .map_err(|_| {
                    PiDeskError::ConnectionFailed("SSH stdin write timed out after 10s".into())
                })?
                .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?;
            let _ = tokio::time::timeout(Duration::from_secs(10), channel.eof()).await;
        }

        let mut stdout = Vec::new();
        let mut stderr = Vec::new();
        let mut exit_code: Option<i32> = None;

        let wait_res = tokio::time::timeout(wait_timeout, async {
            while let Some(msg) = channel.wait().await {
                match msg {
                    ChannelMsg::Data { data } => {
                        if stdout.len().saturating_add(data.len()) > MAX_CMD_OUTPUT_BYTES {
                            let _ = channel.close().await;
                            return Err(PiDeskError::InvalidInput(
                                "Command output exceeded 4 MiB limit".into(),
                            ));
                        }
                        stdout.extend_from_slice(&data);
                    }
                    ChannelMsg::ExtendedData { data, ext: 1 } => {
                        if stderr.len().saturating_add(data.len()) <= MAX_CMD_OUTPUT_BYTES {
                            stderr.extend_from_slice(&data);
                        }
                    }
                    ChannelMsg::ExitStatus { exit_status } => exit_code = Some(exit_status as i32),
                    _ => {}
                }
            }
            Ok::<(), PiDeskError>(())
        })
        .await;

        match wait_res {
            Err(_) => {
                let _ = channel.close().await;
                return Err(PiDeskError::ConnectionFailed(format!(
                    "SSH command timed out after {}s",
                    wait_timeout.as_secs()
                )));
            }
            Ok(Err(e)) => return Err(e),
            Ok(Ok(())) => {}
        }

        let exit_code = exit_code.ok_or_else(|| {
            PiDeskError::ConnectionFailed("SSH command ended without exit status".into())
        })?;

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

    async fn exec_raw_bytes(&self, command: &str, max_bytes: u64) -> Result<Vec<u8>, PiDeskError> {
        let mut channel = {
            let guard = self.session.lock().await;
            let handle = guard
                .as_ref()
                .ok_or_else(|| PiDeskError::ConnectionFailed("SSH session not connected".into()))?;
            tokio::time::timeout(Duration::from_secs(10), handle.channel_open_session())
                .await
                .map_err(|_| {
                    PiDeskError::ConnectionFailed("SSH channel open timed out after 10s".into())
                })?
                .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?
        };

        tokio::time::timeout(Duration::from_secs(10), channel.exec(true, command))
            .await
            .map_err(|_| PiDeskError::ConnectionFailed("SSH exec timed out after 10s".into()))?
            .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?;

        let mut stdout = Vec::new();
        let mut stderr = Vec::new();
        let mut exit_code: Option<i32> = None;

        let wait_res = tokio::time::timeout(Duration::from_secs(30), async {
            while let Some(msg) = channel.wait().await {
                match msg {
                    ChannelMsg::Data { data } => {
                        if (stdout.len() + data.len()) as u64 > max_bytes {
                            let _ = channel.close().await;
                            return Err(PiDeskError::InvalidInput(format!(
                                "File exceeds {max_bytes} byte limit"
                            )));
                        }
                        stdout.extend_from_slice(&data);
                    }
                    ChannelMsg::ExtendedData { data, ext: 1 } => {
                        if stderr.len().saturating_add(data.len()) <= 65_536 {
                            stderr.extend_from_slice(&data);
                        }
                    }
                    ChannelMsg::ExitStatus { exit_status } => exit_code = Some(exit_status as i32),
                    _ => {}
                }
            }
            Ok::<(), PiDeskError>(())
        })
        .await;

        match wait_res {
            Err(_) => {
                let _ = channel.close().await;
                return Err(PiDeskError::ConnectionFailed(
                    "SSH file transfer timed out after 30s".into(),
                ));
            }
            Ok(Err(e)) => return Err(e),
            Ok(Ok(())) => {}
        }

        let exit_code = exit_code.ok_or_else(|| {
            PiDeskError::ConnectionFailed("SSH file transfer ended without exit status".into())
        })?;

        if exit_code != 0 {
            return Err(PiDeskError::CommandFailed {
                exit_code,
                stderr: String::from_utf8_lossy(&stderr).trim().to_string(),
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

async fn try_keyboard_interactive_auth(
    handle: &mut client::Handle<ClientHandler>,
    username: &str,
    password: &str,
) -> bool {
    let Ok(mut resp) = handle.authenticate_keyboard_interactive_start(username, None).await else {
        return false;
    };
    for _ in 0..5 {
        match resp {
            client::KeyboardInteractiveAuthResponse::Success => return true,
            client::KeyboardInteractiveAuthResponse::Failure { .. } => return false,
            client::KeyboardInteractiveAuthResponse::InfoRequest { prompts, .. } => {
                let answers: Vec<String> = prompts
                    .iter()
                    .map(|_| password.to_string())
                    .collect();
                match handle.authenticate_keyboard_interactive_respond(answers).await {
                    Ok(next) => resp = next,
                    Err(_) => return false,
                }
            }
        }
    }
    false
}

fn expand_tilde(path: &str) -> String {
    if let Some(rest) = path.strip_prefix("~/") {
        if let Ok(home) = std::env::var("HOME") {
            return format!("{home}/{rest}");
        }
    }
    path.to_string()
}

fn hash_alg_for_key(alg: russh::keys::Algorithm, rsa_hash: Option<HashAlg>) -> Option<HashAlg> {
    match alg {
        russh::keys::Algorithm::Rsa { .. } => rsa_hash,
        _ => None,
    }
}

#[cfg(unix)]
async fn try_ssh_agent_auth(
    handle: &mut client::Handle<ClientHandler>,
    username: &str,
    preferred_key_path: Option<&str>,
    rsa_hash: Option<HashAlg>,
) -> bool {
    use russh::keys::agent::client::AgentClient;
    use russh::keys::agent::AgentIdentity;

    let Ok(mut agent) = AgentClient::connect_env().await else {
        return false;
    };
    let Ok(identities) = agent.request_identities().await else {
        return false;
    };

    let mut pubkeys: Vec<russh::keys::PublicKey> = identities
        .into_iter()
        .filter_map(|id| match id {
            AgentIdentity::PublicKey { key, .. } => Some(key),
            AgentIdentity::Certificate { .. } => None,
        })
        .collect();

    if pubkeys.is_empty() {
        return false;
    }

    if let Some(raw_path) = preferred_key_path {
        let expanded = expand_tilde(raw_path);
        let pub_path = if expanded.ends_with(".pub") {
            expanded
        } else {
            format!("{expanded}.pub")
        };
        let Ok(preferred) = russh::keys::load_public_key(&pub_path) else {
            return false;
        };
        pubkeys.retain(|k| k.key_data() == preferred.key_data());
        if pubkeys.is_empty() {
            return false;
        }
    }

    for pubkey in pubkeys {
        let hash_alg = hash_alg_for_key(pubkey.algorithm(), rsa_hash);
        if let Ok(res) = handle
            .authenticate_publickey_with(username, pubkey, hash_alg, &mut agent)
            .await
        {
            if res.success() {
                return true;
            }
        }
    }
    false
}

#[cfg(not(unix))]
async fn try_ssh_agent_auth(
    _handle: &mut client::Handle<ClientHandler>,
    _username: &str,
    _preferred_key_path: Option<&str>,
    _rsa_hash: Option<HashAlg>,
) -> bool {
    false
}

fn validate_unit_name(unit: &str) -> Result<(), PiDeskError> {
    let trimmed = unit.trim();
    if trimmed.is_empty()
        || trimmed.starts_with('-')
        || !trimmed
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_' | '@' | ':'))
    {
        return Err(PiDeskError::InvalidInput(format!(
            "Invalid systemd unit name: {unit}"
        )));
    }
    Ok(())
}

fn validate_container_id(id: &str) -> Result<&str, PiDeskError> {
    let trimmed = id.trim();
    if trimmed.is_empty() || trimmed.starts_with('-') || trimmed.contains('\0') {
        return Err(PiDeskError::InvalidInput("Invalid container id".into()));
    }
    Ok(trimmed)
}

fn validate_remote_path(path: &str) -> Result<&str, PiDeskError> {
    let trimmed = path.trim();
    if trimmed.is_empty() || trimmed.contains('\0') {
        return Err(PiDeskError::InvalidInput("Invalid remote path".into()));
    }
    Ok(trimmed)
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
            supports_terminal: true,
            supports_systemd: true,
            supports_sftp: true,
            supports_gpio: true,
        }
    }

    async fn connect(&self) -> Result<(), PiDeskError> {
        let mut config = client::Config::default();
        config.keepalive_interval = Some(Duration::from_secs(15));
        config.keepalive_max = 3;
        config.inactivity_timeout = Some(Duration::from_secs(60));
        let config = Arc::new(config);
        let addr = format!("{}:{}", self.profile.hostname, self.profile.port);

        let mut hostnames = vec![self.profile.hostname.clone()];
        if let Ok(resolved) = tokio::net::lookup_host(&addr).await {
            for sock_addr in resolved {
                let ip = sock_addr.ip().to_string();
                if !hostnames.iter().any(|h| h.eq_ignore_ascii_case(&ip)) {
                    hostnames.push(ip);
                }
            }
        }

        let observed = Arc::new(Mutex::new(None));
        let known_hosts_changed_line = Arc::new(Mutex::new(None));
        let handler = ClientHandler {
            hostnames,
            port: self.profile.port,
            expected_fingerprint: self.expected_fingerprint.clone(),
            observed_fingerprint: observed.clone(),
            known_hosts_changed_line: known_hosts_changed_line.clone(),
        };

        let mut handle = match tokio::time::timeout(
            Duration::from_secs(12),
            client::connect(config, addr, handler),
        )
        .await
        {
            Err(_) => {
                return Err(PiDeskError::ConnectionFailed(
                    "SSH connection timed out after 12s".into(),
                ));
            }
            Ok(Ok(h)) => h,
            Ok(Err(e)) => {
                if let Some((fp, algo)) = observed.lock().await.clone() {
                    if let Some(line) = *known_hosts_changed_line.lock().await {
                        return Err(PiDeskError::HostKeyChanged {
                            expected_fingerprint: format!("~/.ssh/known_hosts line {line}"),
                            actual_fingerprint: fp,
                            algorithm: algo,
                        });
                    }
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

        let rsa_hash: Option<HashAlg> = match handle.best_supported_rsa_hash().await {
            Ok(Some(alg)) => alg,
            _ => Some(HashAlg::Sha256),
        };

        let secret = self.secret.lock().await.take();
        let private_key_pem = self.private_key_pem.lock().await.take();

        let auth_ok = match &self.profile.auth_method {
            AuthMethod::Password => {
                let pw = secret.as_deref().ok_or_else(|| {
                    PiDeskError::AuthenticationFailed("Password not provided".into())
                })?;
                let pw_ok = handle
                    .authenticate_password(&self.profile.username, pw)
                    .await
                    .map_err(|e| PiDeskError::AuthenticationFailed(e.to_string()))?
                    .success();
                if pw_ok {
                    true
                } else {
                    try_keyboard_interactive_auth(&mut handle, &self.profile.username, pw).await
                }
            }
            AuthMethod::SshKey { key_path, .. } => {
                if let Some(pem) = private_key_pem.as_deref() {
                    let key = russh::keys::decode_secret_key(pem, secret.as_deref())
                        .map_err(|e| PiDeskError::AuthenticationFailed(e.to_string()))?;
                    let hash_alg = hash_alg_for_key(key.algorithm(), rsa_hash);
                    let key_with_alg = PrivateKeyWithHashAlg::new(Arc::new(key), hash_alg);
                    match handle
                        .authenticate_publickey(&self.profile.username, key_with_alg)
                        .await
                    {
                        Ok(res) if res.success() => true,
                        Ok(_) => {
                            return Err(PiDeskError::AuthenticationFailed(
                                "SSH server rejected key".into(),
                            ));
                        }
                        Err(e) => return Err(PiDeskError::AuthenticationFailed(e.to_string())),
                    }
                } else {
                    let raw_path = key_path.as_deref().ok_or_else(|| {
                        PiDeskError::AuthenticationFailed("SSH key path missing".into())
                    })?;
                    let path = expand_tilde(raw_path);
                    let mut direct_err: Option<String> = None;
                    let mut authed = false;

                    match russh::keys::load_secret_key(&path, secret.as_deref()) {
                        Ok(key) => {
                            let hash_alg = hash_alg_for_key(key.algorithm(), rsa_hash);
                            let key_with_alg = PrivateKeyWithHashAlg::new(Arc::new(key), hash_alg);
                            match handle
                                .authenticate_publickey(&self.profile.username, key_with_alg)
                                .await
                            {
                                Ok(res) if res.success() => authed = true,
                                Ok(_) => direct_err = Some("SSH server rejected key".into()),
                                Err(e) => direct_err = Some(e.to_string()),
                            }
                        }
                        Err(e) => {
                            direct_err = Some(e.to_string());
                        }
                    }

                    if !authed {
                        authed = try_ssh_agent_auth(
                            &mut handle,
                            &self.profile.username,
                            Some(&path),
                            rsa_hash,
                        )
                        .await;
                    }

                    if !authed {
                        let msg = match direct_err {
                            Some(err) => format!("{err} (ssh-agent also tried)"),
                            None => "SSH key authentication failed".into(),
                        };
                        return Err(PiDeskError::AuthenticationFailed(msg));
                    }
                    true
                }
            }
            AuthMethod::SshAgent => {
                let mut authed =
                    try_ssh_agent_auth(&mut handle, &self.profile.username, None, rsa_hash).await;

                if !authed {
                    for candidate in ["~/.ssh/id_ed25519", "~/.ssh/id_rsa"] {
                        let expanded = expand_tilde(candidate);
                        if let Ok(key) =
                            russh::keys::load_secret_key(&expanded, secret.as_deref())
                        {
                            let hash_alg = hash_alg_for_key(key.algorithm(), rsa_hash);
                            let key_with_alg = PrivateKeyWithHashAlg::new(Arc::new(key), hash_alg);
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
                }

                if !authed {
                    return Err(PiDeskError::AuthenticationFailed(
                        "ssh-agent and default SSH keys (~/.ssh/id_ed25519, ~/.ssh/id_rsa) failed"
                            .into(),
                    ));
                }
                true
            }
        };

        if !auth_ok {
            return Err(PiDeskError::AuthenticationFailed(format!(
                "SSH server rejected credentials for user '{}'",
                self.profile.username
            )));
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
        *self.agent_token.lock().await = None;
        *self.agent_bind_addr.lock().await = None;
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
        if pid == 0 {
            return Err(PiDeskError::InvalidInput("Refusing to signal PID 0".into()));
        }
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
        let cid = validate_container_id(id)?;
        let cmd = format!("docker inspect -- {}", shell_escape_single(cid));
        let out = self.exec_checked(&cmd).await?;
        parse_docker_inspect_detail_json(&out)
    }

    async fn container_action(&self, id: &str, action: ContainerAction) -> Result<(), PiDeskError> {
        let cid = validate_container_id(id)?;
        let verb = match action {
            ContainerAction::Start => "start",
            ContainerAction::Stop => "stop",
            ContainerAction::Restart => "restart",
        };
        let cmd = format!("docker {verb} -- {}", shell_escape_single(cid));
        self.exec_checked(&cmd).await?;
        Ok(())
    }

    async fn fetch_container_logs(&self, id: &str, tail: u32) -> Result<Vec<LogLine>, PiDeskError> {
        let cid = validate_container_id(id)?;
        let cmd = format!(
            "docker logs --timestamps --tail {} -- {}",
            tail,
            shell_escape_single(cid)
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
        let cid = validate_container_id(id)?.to_string();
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
            "docker logs -f --timestamps --tail {} -- {}",
            tail,
            shell_escape_single(&cid)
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
                            ChannelMsg::ExtendedData { data, ext: 1 } => {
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

    async fn list_services(&self) -> Result<Vec<SystemdService>, PiDeskError> {
        let cmd = r#"
echo "===UNITS==="
systemctl list-units --type=service --all --no-pager --no-legend --plain 2>/dev/null || true
echo "===FILES==="
systemctl list-unit-files --type=service --no-pager --no-legend 2>/dev/null || true
"#;
        let stdout = self.exec_checked(cmd).await?;
        let sections = split_sections(&stdout);
        Ok(parse_systemctl_units(
            sections.get("UNITS").map(String::as_str).unwrap_or(""),
            sections.get("FILES").map(String::as_str).unwrap_or(""),
        ))
    }

    async fn service_action(
        &self,
        unit: &str,
        action: ServiceAction,
        sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError> {
        validate_unit_name(unit)?;
        let verb = match action {
            ServiceAction::Start => "start",
            ServiceAction::Stop => "stop",
            ServiceAction::Restart => "restart",
            ServiceAction::Reload => "reload",
            ServiceAction::Enable => "enable",
            ServiceAction::Disable => "disable",
        };
        let escaped_unit = shell_escape_single(unit.trim());
        let (code, _stdout, stderr) = if let Some(pw) = sudo_password {
            let stdin_payload = format!("{pw}\n");
            let cmd = format!("LC_ALL=C sudo -S -p '' systemctl {verb} -- {escaped_unit}");
            self.exec_command_with_stdin(&cmd, Some(stdin_payload.as_bytes()))
                .await?
        } else {
            let cmd = format!("LC_ALL=C sudo -n systemctl {verb} -- {escaped_unit}");
            self.exec_command(&cmd).await?
        };
        if code != 0 {
            let lower = stderr.to_ascii_lowercase();
            if lower.contains("password") || lower.contains("sudo:") {
                return Err(PiDeskError::SudoRequired(format!("{verb} {unit}")));
            }
            return Err(PiDeskError::CommandFailed {
                exit_code: code,
                stderr: stderr.trim().to_string(),
            });
        }
        Ok(())
    }

    async fn fetch_service_logs(&self, unit: &str, tail: u32) -> Result<Vec<LogLine>, PiDeskError> {
        validate_unit_name(unit)?;
        let cmd = format!(
            "journalctl -u {} -n {} --no-pager -o short-iso",
            shell_escape_single(unit.trim()),
            tail.max(1)
        );
        let (code, stdout, stderr) = self.exec_command(&cmd).await?;
        if code != 0 && stdout.trim().is_empty() {
            return Err(PiDeskError::CommandFailed {
                exit_code: code,
                stderr: stderr.trim().to_string(),
            });
        }
        Ok(parse_journalctl_output(&stdout))
    }

    async fn open_terminal(&self, cols: u32, rows: u32) -> Result<TerminalSessionHandle, PiDeskError> {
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

        channel
            .request_pty(
                false,
                "xterm-256color",
                cols.max(20),
                rows.max(5),
                0,
                0,
                &[],
            )
            .await
            .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?;

        channel
            .request_shell(false)
            .await
            .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?;

        let (input_tx, mut input_rx) = mpsc::channel::<TerminalInput>(64);
        let (output_tx, output_rx) = mpsc::channel::<Vec<u8>>(128);

        tokio::spawn(async move {
            loop {
                tokio::select! {
                    cmd = input_rx.recv() => {
                        match cmd {
                            Some(TerminalInput::Data(bytes)) => {
                                if channel.data(&bytes[..]).await.is_err() {
                                    break;
                                }
                            }
                            Some(TerminalInput::Resize { cols, rows }) => {
                                let _ = channel.window_change(cols.max(20), rows.max(5), 0, 0).await;
                            }
                            Some(TerminalInput::Close) | None => {
                                let _ = channel.close().await;
                                break;
                            }
                        }
                    }
                    msg = channel.wait() => {
                        let Some(msg) = msg else { break };
                        match msg {
                            ChannelMsg::Data { data } => {
                                if output_tx.send(data.to_vec()).await.is_err() {
                                    let _ = channel.close().await;
                                    break;
                                }
                            }
                            ChannelMsg::ExtendedData { data, .. } => {
                                if output_tx.send(data.to_vec()).await.is_err() {
                                    let _ = channel.close().await;
                                    break;
                                }
                            }
                            ChannelMsg::Eof | ChannelMsg::ExitStatus { .. } => break,
                            _ => {}
                        }
                    }
                }
            }
        });

        Ok(TerminalSessionHandle {
            input_tx,
            output_rx,
        })
    }

    async fn list_directory(&self, path: &str) -> Result<DirectoryListing, PiDeskError> {
        let trimmed = path.trim();
        let target_expr = if trimmed.is_empty() || trimmed == "~" || trimmed == "~/" {
            "\"$HOME\"".to_string()
        } else if let Some(rest) = trimmed.strip_prefix("~/") {
            validate_remote_path(rest)?;
            format!("\"$HOME/\"{}", shell_escape_single(rest))
        } else {
            validate_remote_path(trimmed)?;
            shell_escape_single(trimmed)
        };
        let cmd = format!(
            "REAL=$(cd -- {target_expr} 2>/dev/null && pwd -P) || {{ echo 'Cannot open directory' >&2; exit 1; }}\n\
             echo '===PWD==='\n\
             printf '%s\\n' \"$REAL\"\n\
             echo '===ENTRIES==='\n\
             find \"$REAL\" -maxdepth 1 -mindepth 1 -printf '%y\\t%s\\t%TY-%Tm-%TdT%TH:%TM:%TS\\t%M\\t%u\\t%f\\n' 2>/dev/null || true"
        );
        let stdout = self.exec_checked(&cmd).await?;
        let sections = split_sections(&stdout);
        let current_path = sections
            .get("PWD")
            .map(|s| s.trim())
            .filter(|s| !s.is_empty())
            .unwrap_or("/");
        let entries_raw = sections.get("ENTRIES").map(String::as_str).unwrap_or("");
        Ok(parse_find_directory_listing(current_path, entries_raw))
    }

    async fn read_file_bytes(&self, path: &str, max_bytes: u64) -> Result<Vec<u8>, PiDeskError> {
        let p = validate_remote_path(path)?;
        let escaped = shell_escape_single(p);
        let size_out = self
            .exec_checked(&format!("stat -c%s -- {escaped}"))
            .await?;
        if let Ok(sz) = size_out.trim().parse::<u64>() {
            if sz > max_bytes {
                return Err(PiDeskError::InvalidInput(format!(
                    "File is {sz} bytes (limit {max_bytes} bytes)"
                )));
            }
        }
        self.exec_raw_bytes(&format!("cat -- {escaped}"), max_bytes)
            .await
    }

    async fn write_file_bytes(&self, path: &str, data: &[u8]) -> Result<(), PiDeskError> {
        let p = validate_remote_path(path)?;
        let mut channel = {
            let guard = self.session.lock().await;
            let handle = guard
                .as_ref()
                .ok_or_else(|| PiDeskError::ConnectionFailed("SSH session not connected".into()))?;
            tokio::time::timeout(Duration::from_secs(10), handle.channel_open_session())
                .await
                .map_err(|_| {
                    PiDeskError::ConnectionFailed("SSH channel open timed out after 10s".into())
                })?
                .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?
        };

        let cmd = format!("cat > {}", shell_escape_single(p));
        tokio::time::timeout(Duration::from_secs(10), channel.exec(true, cmd))
            .await
            .map_err(|_| PiDeskError::ConnectionFailed("SSH exec timed out after 10s".into()))?
            .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?;

        for chunk in data.chunks(16_384) {
            tokio::time::timeout(Duration::from_secs(10), channel.data(chunk))
                .await
                .map_err(|_| {
                    PiDeskError::ConnectionFailed("SSH file write chunk timed out after 10s".into())
                })?
                .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?;
        }
        tokio::time::timeout(Duration::from_secs(10), channel.eof())
            .await
            .map_err(|_| PiDeskError::ConnectionFailed("SSH EOF timed out after 10s".into()))?
            .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?;

        let mut stderr = Vec::new();
        let mut exit_code: Option<i32> = None;
        let wait_res = tokio::time::timeout(Duration::from_secs(30), async {
            while let Some(msg) = channel.wait().await {
                match msg {
                    ChannelMsg::ExtendedData { data, ext: 1 } => {
                        if stderr.len().saturating_add(data.len()) <= 65_536 {
                            stderr.extend_from_slice(&data);
                        }
                    }
                    ChannelMsg::ExitStatus { exit_status } => exit_code = Some(exit_status as i32),
                    ChannelMsg::Eof => {}
                    _ => {}
                }
            }
        })
        .await;
        if wait_res.is_err() {
            let _ = channel.close().await;
            return Err(PiDeskError::ConnectionFailed(
                "SSH file write timed out after 30s".into(),
            ));
        }

        let exit_code = exit_code.ok_or_else(|| {
            PiDeskError::ConnectionFailed("SSH file write ended without exit status".into())
        })?;

        if exit_code != 0 {
            return Err(PiDeskError::CommandFailed {
                exit_code,
                stderr: String::from_utf8_lossy(&stderr).trim().to_string(),
            });
        }
        Ok(())
    }

    async fn create_directory(&self, path: &str) -> Result<(), PiDeskError> {
        let p = validate_remote_path(path)?;
        self.exec_checked(&format!("mkdir -p -- {}", shell_escape_single(p)))
            .await?;
        Ok(())
    }

    async fn delete_path(&self, path: &str) -> Result<(), PiDeskError> {
        let p = validate_remote_path(path)?;
        let norm = p.trim_end_matches('/');
        if norm.is_empty() || matches!(norm, "." | ".." | "~" | "/." | "/..") {
            return Err(PiDeskError::InvalidInput(
                "Refusing to delete protected root or relative path".into(),
            ));
        }
        self.exec_checked(&format!("rm -rf -- {}", shell_escape_single(p)))
            .await?;
        Ok(())
    }

    async fn list_gpio_pins(&self) -> Result<Vec<GpioPin>, PiDeskError> {
        let out = self
            .exec_checked("pinctrl get 0-27 2>/dev/null || raspi-gpio get 0-27 2>/dev/null || true")
            .await?;
        Ok(parse_pinctrl_output(&out))
    }

    async fn set_gpio_pin(
        &self,
        bcm_gpio: u8,
        action: GpioPinAction,
        sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError> {
        if !(2..=27).contains(&bcm_gpio) {
            return Err(PiDeskError::InvalidInput(format!(
                "BCM GPIO {bcm_gpio} is not controllable (allowed: 2..=27)"
            )));
        }
        let args = match action {
            GpioPinAction::SetHigh => "op dh",
            GpioPinAction::SetLow => "op dl",
            GpioPinAction::SetInput => "ip",
            GpioPinAction::SetOutput => "op",
        };
        let direct_cmd = format!(
            "pinctrl set {bcm_gpio} {args} 2>/dev/null || raspi-gpio set {bcm_gpio} {args}"
        );
        let (code, _out, stderr) = self.exec_command(&direct_cmd).await?;
        if code == 0 {
            return Ok(());
        }

        let (scode, _sout, sstderr) = if let Some(pw) = sudo_password {
            let stdin_payload = format!("{pw}\n");
            let sudo_cmd = format!(
                "LC_ALL=C sudo -S -p '' sh -c 'pinctrl set {bcm_gpio} {args} 2>/dev/null || raspi-gpio set {bcm_gpio} {args}'"
            );
            self.exec_command_with_stdin(&sudo_cmd, Some(stdin_payload.as_bytes()))
                .await?
        } else {
            let sudo_cmd = format!(
                "LC_ALL=C sudo -n sh -c 'pinctrl set {bcm_gpio} {args} 2>/dev/null || raspi-gpio set {bcm_gpio} {args}'"
            );
            self.exec_command(&sudo_cmd).await?
        };
        if scode != 0 {
            let lower = format!("{stderr} {sstderr}").to_ascii_lowercase();
            if lower.contains("password") || lower.contains("sudo:") || lower.contains("permission")
            {
                return Err(PiDeskError::SudoRequired(format!("GPIO {bcm_gpio}")));
            }
            return Err(PiDeskError::CommandFailed {
                exit_code: scode,
                stderr: sstderr.trim().to_string(),
            });
        }
        Ok(())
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
        let (code, _stdout, stderr) = if let Some(pw) = sudo_password {
            let stdin_payload = format!("{pw}\n");
            let cmd = format!("LC_ALL=C sudo -S -p '' systemctl {target}");
            self.exec_command_with_stdin(&cmd, Some(stdin_payload.as_bytes()))
                .await?
        } else {
            let cmd = format!("LC_ALL=C sudo -n systemctl {target}");
            self.exec_command(&cmd).await?
        };
        if code != 0 {
            let lower = stderr.to_ascii_lowercase();
            if lower.contains("password") || lower.contains("sudo:") {
                return Err(PiDeskError::SudoRequired(target.into()));
            }
            return Err(PiDeskError::CommandFailed {
                exit_code: code,
                stderr: stderr.trim().to_string(),
            });
        }
        Ok(())
    }

    async fn get_agent_status(&self) -> Result<AgentStatus, PiDeskError> {
        let probe_cmd = concat!(
            "printf 'ARCH=%s\\n' \"$(uname -m)\"\n",
            "if [ -x /usr/local/bin/pidesk-agent ]; then echo 'INSTALLED=1'; else echo 'INSTALLED=0'; fi\n",
            "if systemctl is-active --quiet pidesk-agent.service 2>/dev/null; then echo 'RUNNING=1'; else echo 'RUNNING=0'; fi\n",
            "VER=$(PIDESK_AGENT_TOKEN='' /usr/local/bin/pidesk-agent --version 2>/dev/null | head -n1 || true)\n",
            "printf 'VER=%s\\n' \"$VER\"\n",
            "if id -nG pidesk-agent 2>/dev/null | tr ' ' '\\n' | grep -qx docker; then echo 'DOCKER=1'; else echo 'DOCKER=0'; fi\n",
            "BIND=$(sed -n 's/^PIDESK_AGENT_BIND=//p' /etc/pidesk-agent.env 2>/dev/null | head -n1 || true)\n",
            "printf 'BIND=%s\\n' \"$BIND\"\n"
        );
        let raw = self.exec_checked(probe_cmd).await?;
        let mut status = parse_agent_status_output(&raw);
        if status.installed && status.running && status.version.is_none() {
            if let Some(bind) = status.bind_addr.as_deref() {
                if let Ok((host, port)) = parse_loopback_bind_addr(bind) {
                    if let Ok((200, body)) =
                        self.agent_tunnel_get_raw(&host, port, "/api/v1/health", None).await
                    {
                        if let Ok(val) = serde_json::from_str::<serde_json::Value>(&body) {
                            if let Some(v) = val.get("version").and_then(|v| v.as_str()) {
                                let clean = v.trim();
                                if !clean.is_empty() {
                                    status.version = Some(clean.to_string());
                                }
                            }
                        }
                    }
                }
            }
        }
        Ok(status)
    }

    async fn install_agent(
        &self,
        options: AgentInstallOptions,
        sudo_password: Option<&str>,
    ) -> Result<AgentStatus, PiDeskError> {
        const INSTALL_SCRIPT: &str = include_str!("../../../../deploy/install-pidesk-agent.sh");

        let validated_version = match options.version.as_deref() {
            Some(v) => Some(validate_agent_version(v)?),
            None => None,
        };

        let tmp_path = self
            .exec_checked("TMP=$(mktemp /tmp/pidesk-agent-install.XXXXXX) && chmod 600 \"$TMP\" && printf '%s' \"$TMP\"")
            .await?
            .trim()
            .to_string();
        let valid_tmp = tmp_path
            .strip_prefix("/tmp/pidesk-agent-install.")
            .is_some_and(|s| s.len() == 6 && s.bytes().all(|b| b.is_ascii_alphanumeric()));
        if !valid_tmp {
            return Err(PiDeskError::InvalidInput(
                "Unexpected temporary installer path".into(),
            ));
        }

        let write_cmd = format!("cat > {}", shell_escape_single(&tmp_path));
        let write_res = self
            .exec_command_with_stdin_timeout(
                &write_cmd,
                Some(INSTALL_SCRIPT.as_bytes()),
                Duration::from_secs(20),
            )
            .await;
        match write_res {
            Err(err) => {
                let _ = self
                    .exec_command(&format!("rm -f -- {}", shell_escape_single(&tmp_path)))
                    .await;
                return Err(err);
            }
            Ok((code, _, stderr)) if code != 0 => {
                let _ = self
                    .exec_command(&format!("rm -f -- {}", shell_escape_single(&tmp_path)))
                    .await;
                return Err(PiDeskError::CommandFailed {
                    exit_code: code,
                    stderr: stderr.trim().to_string(),
                });
            }
            Ok(_) => {}
        }

        let mut script_args = Vec::new();
        if let Some(ver) = validated_version {
            script_args.push("--version".to_string());
            script_args.push(shell_escape_single(&ver));
        }
        if options.enable_docker_group {
            script_args.push("--enable-docker".to_string());
        } else {
            script_args.push("--disable-docker".to_string());
        }
        let ssh_user = self.profile.username.trim();
        if is_valid_unix_grant_user(ssh_user) {
            script_args.push("--grant-user".to_string());
            script_args.push(shell_escape_single(ssh_user));
        }

        let args_joined = script_args.join(" ");
        let escaped_tmp = shell_escape_single(&tmp_path);
        let run_res = if let Some(pw) = sudo_password {
            let stdin_payload = format!("{pw}\n");
            let cmd = format!("LC_ALL=C sudo -S -p '' bash {escaped_tmp} {args_joined}");
            self.exec_command_with_stdin_timeout(
                &cmd,
                Some(stdin_payload.as_bytes()),
                Duration::from_secs(120),
            )
            .await
        } else {
            let cmd = format!("LC_ALL=C sudo -n bash {escaped_tmp} {args_joined}");
            self.exec_command_with_stdin_timeout(&cmd, None, Duration::from_secs(120))
                .await
        };

        let _ = self
            .exec_command(&format!("rm -f -- {escaped_tmp}"))
            .await;

        let (code, stdout, stderr) = run_res?;
        if code != 0 {
            if is_sudo_password_required(&stderr) {
                return Err(PiDeskError::SudoRequired("Install Pi-Agent".into()));
            }
            let detail = if !stderr.trim().is_empty() {
                stderr.trim().to_string()
            } else {
                stdout.trim().to_string()
            };
            return Err(PiDeskError::CommandFailed {
                exit_code: code,
                stderr: detail,
            });
        }

        *self.agent_token.lock().await = None;
        *self.agent_bind_addr.lock().await = None;
        let _ = self.load_agent_env(sudo_password).await;
        self.get_agent_status().await
    }

    async fn uninstall_agent(&self, sudo_password: Option<&str>) -> Result<(), PiDeskError> {
        let script = "systemctl disable --now pidesk-agent.service 2>/dev/null || true; \
                      rm -f /etc/systemd/system/pidesk-agent.service /usr/local/bin/pidesk-agent /etc/pidesk-agent.env; \
                      rm -rf /var/lib/pidesk-agent; \
                      userdel pidesk-agent 2>/dev/null || true; \
                      groupdel pidesk-agent 2>/dev/null || true; \
                      systemctl daemon-reload";
        let (code, _stdout, stderr) = if let Some(pw) = sudo_password {
            let stdin_payload = format!("{pw}\n");
            let cmd = format!("LC_ALL=C sudo -S -p '' sh -c {}", shell_escape_single(script));
            self.exec_command_with_stdin(&cmd, Some(stdin_payload.as_bytes()))
                .await?
        } else {
            let cmd = format!("LC_ALL=C sudo -n sh -c {}", shell_escape_single(script));
            self.exec_command(&cmd).await?
        };
        if code != 0 {
            if is_sudo_password_required(&stderr) {
                return Err(PiDeskError::SudoRequired("Uninstall Pi-Agent".into()));
            }
            return Err(PiDeskError::CommandFailed {
                exit_code: code,
                stderr: stderr.trim().to_string(),
            });
        }
        *self.agent_token.lock().await = None;
        *self.agent_bind_addr.lock().await = None;
        Ok(())
    }

    async fn fetch_agent_history(
        &self,
        sudo_password: Option<&str>,
    ) -> Result<Vec<SystemMetrics>, PiDeskError> {
        let (host, port, token) = self.load_agent_env(sudo_password).await?;
        let (status, body) = self
            .agent_tunnel_get_raw(&host, port, "/api/v1/history", Some(&token))
            .await?;
        if status == 401 || status == 403 {
            *self.agent_token.lock().await = None;
            return Err(PiDeskError::AuthenticationFailed(
                "Pi-Agent rejected Bearer token".into(),
            ));
        }
        if !(200..300).contains(&status) {
            return Err(PiDeskError::CommandFailed {
                exit_code: status as i32,
                stderr: body.trim().to_string(),
            });
        }
        serde_json::from_str(&body)
            .map_err(|e| PiDeskError::ParseError(format!("Invalid Pi-Agent history JSON: {e}")))
    }

    async fn fetch_agent_alerts(
        &self,
        sudo_password: Option<&str>,
    ) -> Result<Vec<AlertEvent>, PiDeskError> {
        let (host, port, token) = self.load_agent_env(sudo_password).await?;
        let (status, body) = self
            .agent_tunnel_get_raw(&host, port, "/api/v1/alerts", Some(&token))
            .await?;
        if status == 401 || status == 403 {
            *self.agent_token.lock().await = None;
            return Err(PiDeskError::AuthenticationFailed(
                "Pi-Agent rejected Bearer token".into(),
            ));
        }
        if !(200..300).contains(&status) {
            return Err(PiDeskError::CommandFailed {
                exit_code: status as i32,
                stderr: body.trim().to_string(),
            });
        }
        serde_json::from_str(&body)
            .map_err(|e| PiDeskError::ParseError(format!("Invalid Pi-Agent alerts JSON: {e}")))
    }
}

impl SshBackend {
    async fn load_agent_env(
        &self,
        sudo_password: Option<&str>,
    ) -> Result<(String, u16, String), PiDeskError> {
        if let (Some(tok), Some(bind)) = (
            self.agent_token.lock().await.clone(),
            self.agent_bind_addr.lock().await.clone(),
        ) {
            let (host, port) = parse_loopback_bind_addr(&bind)?;
            return Ok((host, port, tok));
        }

        let (direct_code, direct_out, _) = self
            .exec_command("cat /etc/pidesk-agent.env 2>/dev/null")
            .await?;
        let raw_env = if direct_code == 0 && direct_out.contains("PIDESK_AGENT_TOKEN=") {
            direct_out
        } else {
            let (scode, sout, sstderr) = if let Some(pw) = sudo_password {
                let stdin_payload = format!("{pw}\n");
                self.exec_command_with_stdin(
                    "LC_ALL=C sudo -S -p '' cat /etc/pidesk-agent.env",
                    Some(stdin_payload.as_bytes()),
                )
                .await?
            } else {
                self.exec_command("LC_ALL=C sudo -n cat /etc/pidesk-agent.env")
                    .await?
            };
            if scode != 0 {
                if is_sudo_password_required(&sstderr) || sstderr.to_ascii_lowercase().contains("permission") {
                    return Err(PiDeskError::SudoRequired("Read Pi-Agent token".into()));
                }
                return Err(PiDeskError::CommandFailed {
                    exit_code: scode,
                    stderr: sstderr.trim().to_string(),
                });
            }
            sout
        };

        let mut token: Option<String> = None;
        let mut bind = "127.0.0.1:9443".to_string();
        for line in raw_env.lines() {
            let trimmed = line.trim();
            if let Some(v) = trimmed.strip_prefix("PIDESK_AGENT_TOKEN=") {
                let clean = v.trim();
                if !clean.is_empty() {
                    token = Some(clean.to_string());
                }
            } else if let Some(v) = trimmed.strip_prefix("PIDESK_AGENT_BIND=") {
                let clean = v.trim();
                if !clean.is_empty() {
                    bind = clean.to_string();
                }
            }
        }
        let token = token.ok_or_else(|| {
            PiDeskError::ParseError("PIDESK_AGENT_TOKEN missing in /etc/pidesk-agent.env".into())
        })?;
        let (host, port) = parse_loopback_bind_addr(&bind)?;
        *self.agent_token.lock().await = Some(token.clone());
        *self.agent_bind_addr.lock().await = Some(bind);
        Ok((host, port, token))
    }

    async fn agent_tunnel_get_raw(
        &self,
        bind_host: &str,
        bind_port: u16,
        path: &str,
        token: Option<&str>,
    ) -> Result<(u16, String), PiDeskError> {
        if !path.starts_with('/')
            || path.bytes().any(|b| b.is_ascii_whitespace() || b.is_ascii_control())
            || token.is_some_and(|t| t.bytes().any(|b| b.is_ascii_control()))
        {
            return Err(PiDeskError::InvalidInput(
                "Invalid path or control characters in Pi-Agent tunnel request".into(),
            ));
        }

        let channel = {
            let guard = self.session.lock().await;
            let handle = guard
                .as_ref()
                .ok_or_else(|| PiDeskError::ConnectionFailed("SSH session not connected".into()))?;
            tokio::time::timeout(
                Duration::from_secs(10),
                handle.channel_open_direct_tcpip(bind_host, bind_port as u32, "127.0.0.1", 0),
            )
            .await
            .map_err(|_| {
                PiDeskError::ConnectionFailed("SSH tunnel to Pi-Agent timed out after 10s".into())
            })?
            .map_err(|e| {
                PiDeskError::ConnectionFailed(format!("Failed to open SSH tunnel to Pi-Agent: {e}"))
            })?
        };

        let mut stream = channel.into_stream();
        let auth_header = token
            .map(|t| format!("Authorization: Bearer {t}\r\n"))
            .unwrap_or_default();
        let host_header = if bind_host.contains(':') {
            format!("[{bind_host}]:{bind_port}")
        } else {
            format!("{bind_host}:{bind_port}")
        };
        let req = format!(
            "GET {path} HTTP/1.1\r\nHost: {host_header}\r\n{auth_header}Connection: close\r\n\r\n"
        );

        let buf = tokio::time::timeout(Duration::from_secs(15), async {
            stream
                .write_all(req.as_bytes())
                .await
                .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?;
            let _ = stream.flush().await;

            let mut buf = Vec::new();
            let mut chunk = [0_u8; 8192];
            loop {
                let n = stream
                    .read(&mut chunk)
                    .await
                    .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?;
                if n == 0 {
                    break;
                }
                if buf.len() + n > 8 * 1024 * 1024 {
                    return Err(PiDeskError::ParseError(
                        "Pi-Agent response exceeded 8 MiB limit".into(),
                    ));
                }
                buf.extend_from_slice(&chunk[..n]);
            }
            Ok::<Vec<u8>, PiDeskError>(buf)
        })
        .await
        .map_err(|_| PiDeskError::ConnectionFailed("Timed out reading Pi-Agent response".into()))??;

        let raw = String::from_utf8_lossy(&buf);
        let (head, body) = raw
            .split_once("\r\n\r\n")
            .ok_or_else(|| PiDeskError::ParseError("Malformed HTTP response from Pi-Agent".into()))?;
        let status_code = head
            .lines()
            .next()
            .unwrap_or("")
            .split_whitespace()
            .nth(1)
            .and_then(|s| s.parse::<u16>().ok())
            .unwrap_or(0);
        Ok((status_code, body.to_string()))
    }
}

fn is_valid_unix_grant_user(user: &str) -> bool {
    if user.is_empty() || user == "root" || user.len() > 32 {
        return false;
    }
    let bytes = user.as_bytes();
    (bytes[0].is_ascii_lowercase() || bytes[0] == b'_')
        && bytes[1..]
            .iter()
            .all(|&b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'_' || b == b'-')
}

fn is_sudo_password_required(stderr: &str) -> bool {
    let lower = stderr.to_ascii_lowercase();
    lower.contains("a password is required")
        || lower.contains("password is required")
        || lower.contains("sorry, try again")
        || lower.contains("incorrect password")
        || lower.contains("authentication failure")
        || lower.contains("no tty present")
        || lower.contains("a terminal is required")
}

fn validate_agent_version(raw: &str) -> Result<String, PiDeskError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.len() > 64 {
        return Err(PiDeskError::InvalidInput("Invalid Pi-Agent version tag".into()));
    }
    let Some(rest) = trimmed.strip_prefix('v') else {
        return Err(PiDeskError::InvalidInput(
            "Version tag must start with 'v' (e.g. v0.1.0-beta.3)".into(),
        ));
    };
    let (core, pre) = match rest.split_once('-') {
        Some((c, p)) => (c, Some(p)),
        None => (rest, None),
    };
    if core.is_empty()
        || !core.split('.').all(|seg| !seg.is_empty() && seg.bytes().all(|b| b.is_ascii_digit()))
    {
        return Err(PiDeskError::InvalidInput("Invalid SemVer core in version tag".into()));
    }
    if let Some(p) = pre {
        if p.is_empty()
            || !p.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'.' || b == b'-')
        {
            return Err(PiDeskError::InvalidInput("Invalid prerelease in version tag".into()));
        }
    }
    Ok(trimmed.to_string())
}

fn parse_loopback_bind_addr(raw: &str) -> Result<(String, u16), PiDeskError> {
    let trimmed = raw.trim();
    let (host, port_str) = if let Some(rest) = trimmed.strip_prefix('[') {
        let (h, p) = rest
            .split_once("]:")
            .ok_or_else(|| PiDeskError::InvalidInput("Invalid IPv6 Pi-Agent bind address".into()))?;
        (h, p)
    } else {
        trimmed
            .rsplit_once(':')
            .ok_or_else(|| PiDeskError::InvalidInput("Invalid Pi-Agent bind address".into()))?
    };
    let port: u16 = port_str
        .parse()
        .map_err(|_| PiDeskError::InvalidInput("Invalid Pi-Agent port".into()))?;
    if port == 0 {
        return Err(PiDeskError::InvalidInput("Pi-Agent port must be non-zero".into()));
    }
    let normalized_host = match host.trim().to_ascii_lowercase().as_str() {
        "127.0.0.1" | "0.0.0.0" => "127.0.0.1".to_string(),
        "localhost" => "localhost".to_string(),
        "::1" | "::" => "::1".to_string(),
        _ => {
            return Err(PiDeskError::InvalidInput(format!(
                "Refusing SSH tunnel to non-loopback Pi-Agent address: {host}"
            )))
        }
    };
    Ok((normalized_host, port))
}

fn parse_agent_status_output(raw: &str) -> AgentStatus {
    let mut arch = String::new();
    let mut installed = false;
    let mut running = false;
    let mut version: Option<String> = None;
    let mut docker_access = false;
    let mut bind_addr: Option<String> = None;

    for line in raw.lines() {
        if let Some(v) = line.strip_prefix("ARCH=") {
            arch = v.trim().to_string();
        } else if let Some(v) = line.strip_prefix("INSTALLED=") {
            installed = v.trim() == "1";
        } else if let Some(v) = line.strip_prefix("RUNNING=") {
            running = v.trim() == "1";
        } else if let Some(v) = line.strip_prefix("VER=") {
            let clean = v.trim().strip_prefix("pidesk-agent ").unwrap_or(v.trim()).trim();
            if !clean.is_empty() {
                version = Some(clean.to_string());
            }
        } else if let Some(v) = line.strip_prefix("DOCKER=") {
            docker_access = v.trim() == "1";
        } else if let Some(v) = line.strip_prefix("BIND=") {
            let clean = v.trim();
            if !clean.is_empty() {
                bind_addr = Some(clean.to_string());
            }
        }
    }

    if installed && bind_addr.is_none() {
        bind_addr = Some("127.0.0.1:9443".to_string());
    }
    let supported = matches!(arch.as_str(), "aarch64" | "arm64" | "x86_64" | "amd64");
    AgentStatus {
        installed,
        running,
        version,
        bind_addr,
        docker_access,
        architecture: if arch.is_empty() { "unknown".into() } else { arch },
        supported,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validates_agent_version_tags() {
        assert_eq!(validate_agent_version("v0.1.0-beta.3").unwrap(), "v0.1.0-beta.3");
        assert_eq!(validate_agent_version(" v1.2.3 ").unwrap(), "v1.2.3");
        assert!(validate_agent_version("0.1.0").is_err());
        assert!(validate_agent_version("v0.1.0;rm -rf /").is_err());
        assert!(validate_agent_version("").is_err());
    }

    #[test]
    fn validates_loopback_bind_addresses() {
        assert_eq!(
            parse_loopback_bind_addr("127.0.0.1:9443").unwrap(),
            ("127.0.0.1".into(), 9443)
        );
        assert_eq!(
            parse_loopback_bind_addr("0.0.0.0:9443").unwrap(),
            ("127.0.0.1".into(), 9443)
        );
        assert_eq!(
            parse_loopback_bind_addr("[::1]:9443").unwrap(),
            ("::1".into(), 9443)
        );
        assert!(parse_loopback_bind_addr("192.168.1.50:9443").is_err());
        assert!(parse_loopback_bind_addr("127.0.0.1:0").is_err());
    }

    #[test]
    fn parses_agent_status_probe() {
        let raw = "ARCH=aarch64\nINSTALLED=1\nRUNNING=1\nVER=pidesk-agent 0.1.0-beta.3\nDOCKER=1\nBIND=127.0.0.1:9443\n";
        let st = parse_agent_status_output(raw);
        assert!(st.installed);
        assert!(st.running);
        assert_eq!(st.version.as_deref(), Some("0.1.0-beta.3"));
        assert_eq!(st.bind_addr.as_deref(), Some("127.0.0.1:9443"));
        assert!(st.docker_access);
        assert_eq!(st.architecture, "aarch64");
        assert!(st.supported);
    }

    #[test]
    fn validates_grant_user_and_sudo_prompt_detection() {
        assert!(is_valid_unix_grant_user("pi"));
        assert!(is_valid_unix_grant_user("_admin-1"));
        assert!(!is_valid_unix_grant_user("root"));
        assert!(!is_valid_unix_grant_user("1user"));
        assert!(!is_valid_unix_grant_user("-user"));
        assert!(!is_valid_unix_grant_user(""));

        assert!(is_sudo_password_required("sudo: a password is required"));
        assert!(is_sudo_password_required("sudo: no tty present and no askpass program specified"));
        assert!(!is_sudo_password_required("pi is not in the sudoers file. This incident will be reported."));
    }
}
