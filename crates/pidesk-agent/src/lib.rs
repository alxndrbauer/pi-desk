use pidesk_core::backends::DemoPiBackend;
use pidesk_core::parsers::{
    compute_cpu_usage, compute_network_stats, parse_df_bytes, parse_docker_ps_json, parse_loadavg,
    parse_meminfo, parse_pinctrl_output, parse_proc_net_dev, parse_proc_stat, parse_ps_output,
    parse_systemctl_units, parse_thermal_millicelsius, parse_vcgencmd_throttled, CpuTimes,
    NetCounters,
};
use pidesk_core::HostBackend;
use pidesk_domain::{
    AlertEvent, DockerContainer, GpioPin, ProcessInfo, SystemMetrics, SystemdService,
};
use std::collections::{HashMap, VecDeque};
use std::fs::{self, OpenOptions};
use std::io::Write;
use std::net::{IpAddr, SocketAddr};
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::{Mutex, RwLock, Semaphore};

#[derive(Debug, Clone)]
pub struct AgentConfig {
    pub bind_addr: String,
    pub bearer_token: String,
    pub data_dir: PathBuf,
    pub poll_interval_secs: u64,
    pub cpu_alert_threshold: f32,
    pub temp_alert_threshold: f32,
    pub ram_alert_threshold: f32,
    pub demo_mode: bool,
}

impl Default for AgentConfig {
    fn default() -> Self {
        Self {
            bind_addr: "127.0.0.1:9443".into(),
            bearer_token: String::new(),
            data_dir: PathBuf::from("./pidesk-agent-data"),
            poll_interval_secs: 5,
            cpu_alert_threshold: 90.0,
            temp_alert_threshold: 80.0,
            ram_alert_threshold: 90.0,
            demo_mode: false,
        }
    }
}

struct AgentState {
    config: AgentConfig,
    latest_metrics: Option<SystemMetrics>,
    history: VecDeque<SystemMetrics>,
    alerts: VecDeque<AlertEvent>,
    prev_cpu: Option<Vec<CpuTimes>>,
    prev_net: Option<Vec<NetCounters>>,
    prev_sample_ts: Option<u64>,
    demo_backend: Option<DemoPiBackend>,
    appends_since_compact: usize,
    alert_seq: u64,
}

const MAX_HISTORY_SAMPLES: usize = 2016; // 7 days @ 5-minute buckets or 5s ring window
const MAX_ALERTS: usize = 200;
const AUTH_FAILURE_WINDOW: Duration = Duration::from_secs(60);
const AUTH_FAILURE_LIMIT: u32 = 5;

type AuthFailuresMap = Arc<Mutex<HashMap<IpAddr, (u32, Instant)>>>;

fn now_unix_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_millis() as u64
}

fn constant_time_eq(provided: &[u8], expected: &[u8]) -> bool {
    let mut diff = provided.len() ^ expected.len();
    for (i, &exp_byte) in expected.iter().enumerate() {
        let prov_byte = provided.get(i).copied().unwrap_or(0);
        diff |= usize::from(prov_byte ^ exp_byte);
    }
    diff == 0
}

fn ensure_private_dir(dir: &Path) {
    let _ = fs::create_dir_all(dir);
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = fs::set_permissions(dir, fs::Permissions::from_mode(0o700));
    }
}

fn open_private_append(path: &Path) -> std::io::Result<fs::File> {
    let mut opts = OpenOptions::new();
    opts.create(true).append(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::{OpenOptionsExt, PermissionsExt};
        opts.mode(0o600);
        let file = opts.open(path)?;
        let _ = fs::set_permissions(path, fs::Permissions::from_mode(0o600));
        Ok(file)
    }
    #[cfg(not(unix))]
    {
        opts.open(path)
    }
}

fn open_private_truncate(path: &Path) -> std::io::Result<fs::File> {
    let mut opts = OpenOptions::new();
    opts.create(true).write(true).truncate(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::{OpenOptionsExt, PermissionsExt};
        opts.mode(0o600);
        let file = opts.open(path)?;
        fs::set_permissions(path, fs::Permissions::from_mode(0o600))?;
        Ok(file)
    }
    #[cfg(not(unix))]
    {
        opts.open(path)
    }
}

fn load_persisted_history(path: &Path) -> (VecDeque<SystemMetrics>, usize) {
    let mut out = VecDeque::new();
    let mut total_lines = 0_usize;
    if let Ok(raw) = fs::read_to_string(path) {
        for line in raw.lines() {
            total_lines += 1;
            if let Ok(sample) = serde_json::from_str::<SystemMetrics>(line) {
                if out.len() >= MAX_HISTORY_SAMPLES {
                    out.pop_front();
                }
                out.push_back(sample);
            }
        }
    }
    (out, total_lines)
}

fn append_history_jsonl(path: &Path, sample: &SystemMetrics) {
    if let Some(parent) = path.parent() {
        ensure_private_dir(parent);
    }
    if let Ok(mut f) = open_private_append(path) {
        if let Ok(line) = serde_json::to_string(sample) {
            let _ = writeln!(f, "{line}");
        }
    }
}

fn compact_history_jsonl(path: &Path, history: &VecDeque<SystemMetrics>) {
    if let Some(parent) = path.parent() {
        ensure_private_dir(parent);
    }
    let tmp_path = path.with_extension("jsonl.tmp");
    if let Ok(mut f) = open_private_truncate(&tmp_path) {
        for sample in history {
            if let Ok(line) = serde_json::to_string(sample) {
                if writeln!(f, "{line}").is_err() {
                    let _ = fs::remove_file(&tmp_path);
                    return;
                }
            }
        }
        if f.sync_all().is_ok() {
            let _ = fs::rename(&tmp_path, path);
        } else {
            let _ = fs::remove_file(&tmp_path);
        }
    }
}

async fn run_cmd(prog: &str, args: &[&str]) -> String {
    match tokio::process::Command::new(prog).args(args).output().await {
        Ok(out) if out.status.success() => String::from_utf8_lossy(&out.stdout).into_owned(),
        _ => String::new(),
    }
}

async fn collect_local_metrics(state: &RwLock<AgentState>) -> Option<SystemMetrics> {
    let is_demo = {
        let guard = state.read().await;
        guard.config.demo_mode
    };
    if is_demo {
        let demo = DemoPiBackend::new("pi-agent-demo");
        return demo.fetch_metrics().await.ok();
    }

    let stat_raw = fs::read_to_string("/proc/stat").ok()?;
    let mem_raw = fs::read_to_string("/proc/meminfo").ok()?;
    let load_raw = fs::read_to_string("/proc/loadavg").ok()?;
    let net_raw = fs::read_to_string("/proc/net/dev").unwrap_or_default();
    let df_raw = run_cmd("df", &["-PB1"]).await;
    let temp_raw = fs::read_to_string("/sys/class/thermal/thermal_zone0/temp").unwrap_or_default();
    let throttle_raw = run_cmd("vcgencmd", &["get_throttled"]).await;
    let hostname = fs::read_to_string("/etc/hostname")
        .unwrap_or_else(|_| "raspberrypi".into())
        .trim()
        .to_string();
    let kernel_version = run_cmd("uname", &["-r"]).await.trim().to_string();
    let architecture = run_cmd("uname", &["-m"]).await.trim().to_string();
    let uptime_seconds = fs::read_to_string("/proc/uptime")
        .ok()
        .and_then(|u| u.split_whitespace().next()?.parse::<f64>().ok())
        .unwrap_or(0.0) as u64;

    let curr_cpu = parse_proc_stat(&stat_raw).ok()?;
    let mem = parse_meminfo(&mem_raw).ok()?;
    let (l1, l5, l15) = parse_loadavg(&load_raw).ok()?;
    let disks = parse_df_bytes(&df_raw);
    let curr_net = parse_proc_net_dev(&net_raw);
    let soc_temp_celsius = parse_thermal_millicelsius(&temp_raw);
    let throttling = parse_vcgencmd_throttled(&throttle_raw);
    let now_ms = now_unix_ms();

    let mut guard = state.write().await;
    let (cpu_total_percent, cpu_per_core_percent) = match &guard.prev_cpu {
        Some(prev) => compute_cpu_usage(prev, &curr_cpu),
        None => (0.0, vec![0.0; curr_cpu.len().saturating_sub(1)]),
    };
    let elapsed_secs = guard
        .prev_sample_ts
        .map(|prev_ms| ((now_ms.saturating_sub(prev_ms)) as f64 / 1000.0).max(0.5))
        .unwrap_or(5.0);
    let network = match &guard.prev_net {
        Some(prev) => compute_network_stats(prev, &curr_net, elapsed_secs),
        None => compute_network_stats(&curr_net, &curr_net, 1.0),
    };
    guard.prev_cpu = Some(curr_cpu);
    guard.prev_net = Some(curr_net);
    guard.prev_sample_ts = Some(now_ms);

    Some(SystemMetrics {
        timestamp_unix_ms: now_ms,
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
        os_pretty_name: "Linux".into(),
        architecture,
    })
}

fn evaluate_alerts(state: &mut AgentState, m: &SystemMetrics) {
    let ts = m.timestamp_unix_ms;
    if m.cpu_total_percent >= state.config.cpu_alert_threshold {
        state.alert_seq = state.alert_seq.wrapping_add(1);
        let seq = state.alert_seq;
        push_alert(
            &mut state.alerts,
            AlertEvent {
                id: format!("cpu-{ts}-{seq}"),
                severity: "warning".into(),
                metric: "cpu".into(),
                message: format!("High CPU usage: {:.1}%", m.cpu_total_percent),
                value: m.cpu_total_percent as f64,
                threshold: state.config.cpu_alert_threshold as f64,
                timestamp_unix_ms: ts,
            },
        );
    }
    if let Some(temp) = m.soc_temp_celsius {
        if temp >= state.config.temp_alert_threshold {
            state.alert_seq = state.alert_seq.wrapping_add(1);
            let seq = state.alert_seq;
            push_alert(
                &mut state.alerts,
                AlertEvent {
                    id: format!("temp-{ts}-{seq}"),
                    severity: "critical".into(),
                    metric: "temperature".into(),
                    message: format!("High SoC temperature: {temp:.1} °C"),
                    value: temp as f64,
                    threshold: state.config.temp_alert_threshold as f64,
                    timestamp_unix_ms: ts,
                },
            );
        }
    }
    if m.ram_total_bytes > 0 {
        let ram_pct = (m.ram_used_bytes as f32 / m.ram_total_bytes as f32) * 100.0;
        if ram_pct >= state.config.ram_alert_threshold {
            state.alert_seq = state.alert_seq.wrapping_add(1);
            let seq = state.alert_seq;
            push_alert(
                &mut state.alerts,
                AlertEvent {
                    id: format!("ram-{ts}-{seq}"),
                    severity: "warning".into(),
                    metric: "ram".into(),
                    message: format!("High RAM usage: {ram_pct:.1}%"),
                    value: ram_pct as f64,
                    threshold: state.config.ram_alert_threshold as f64,
                    timestamp_unix_ms: ts,
                },
            );
        }
    }
}

fn push_alert(queue: &mut VecDeque<AlertEvent>, alert: AlertEvent) {
    if queue.len() >= MAX_ALERTS {
        queue.pop_front();
    }
    queue.push_back(alert);
}

/// Starts the Pi-Agent TCP listener and background metric collector, returning the bound address.
pub async fn start_agent(config: AgentConfig) -> Result<SocketAddr, std::io::Error> {
    let history_path = config.data_dir.join("history.jsonl");
    let (initial_history, persisted_lines) = load_persisted_history(&history_path);
    if persisted_lines > MAX_HISTORY_SAMPLES {
        compact_history_jsonl(&history_path, &initial_history);
    }
    let demo_backend = if config.demo_mode {
        Some(DemoPiBackend::new("pi-agent-demo"))
    } else {
        None
    };

    let state = Arc::new(RwLock::new(AgentState {
        config: config.clone(),
        latest_metrics: initial_history.back().cloned(),
        history: initial_history,
        alerts: VecDeque::new(),
        prev_cpu: None,
        prev_net: None,
        prev_sample_ts: None,
        demo_backend,
        appends_since_compact: 0,
        alert_seq: 0,
    }));

    let listener = TcpListener::bind(&config.bind_addr).await?;
    let local_addr = listener.local_addr()?;
    if !local_addr.ip().is_loopback() {
        eprintln!(
            "WARNING: pidesk-agent is listening on non-loopback address {local_addr} over plaintext HTTP. Use a TLS reverse proxy or WireGuard/Tailscale to protect Bearer tokens and telemetry."
        );
    }

    // Initial synchronous sample so first request immediately has metrics
    if let Some(sample) = collect_local_metrics(&state).await {
        let mut guard = state.write().await;
        evaluate_alerts(&mut guard, &sample);
        guard.latest_metrics = Some(sample.clone());
        if guard.history.len() >= MAX_HISTORY_SAMPLES {
            guard.history.pop_front();
        }
        guard.history.push_back(sample);
    }

    let collector_state = state.clone();
    let collector_history_path = history_path.clone();
    let interval_secs = config.poll_interval_secs.max(1);
    tokio::spawn(async move {
        let mut interval = tokio::time::interval(std::time::Duration::from_secs(interval_secs));
        loop {
            interval.tick().await;
            if let Some(sample) = collect_local_metrics(&collector_state).await {
                let mut compact_snapshot: Option<VecDeque<SystemMetrics>> = None;
                {
                    let mut guard = collector_state.write().await;
                    evaluate_alerts(&mut guard, &sample);
                    guard.latest_metrics = Some(sample.clone());
                    if guard.history.len() >= MAX_HISTORY_SAMPLES {
                        guard.history.pop_front();
                    }
                    guard.history.push_back(sample.clone());
                    guard.appends_since_compact += 1;
                    if guard.appends_since_compact >= 100
                        && guard.history.len() >= MAX_HISTORY_SAMPLES
                    {
                        guard.appends_since_compact = 0;
                        compact_snapshot = Some(guard.history.clone());
                    }
                }
                let path_clone = collector_history_path.clone();
                if let Some(snapshot) = compact_snapshot {
                    let _ = tokio::task::spawn_blocking(move || {
                        compact_history_jsonl(&path_clone, &snapshot);
                    })
                    .await;
                } else {
                    let _ = tokio::task::spawn_blocking(move || {
                        append_history_jsonl(&path_clone, &sample);
                    })
                    .await;
                }
            }
        }
    });

    let conn_limit = Arc::new(Semaphore::new(64));
    let auth_failures: AuthFailuresMap = Arc::new(Mutex::new(HashMap::new()));
    tokio::spawn(async move {
        loop {
            let Ok((stream, peer_addr)) = listener.accept().await else {
                break;
            };
            let Ok(permit) = conn_limit.clone().try_acquire_owned() else {
                drop(stream);
                continue;
            };
            let st = state.clone();
            let failures = auth_failures.clone();
            tokio::spawn(async move {
                let _permit = permit;
                let _ = handle_connection(stream, peer_addr.ip(), st, failures).await;
            });
        }
    });

    Ok(local_addr)
}

async fn handle_connection(
    mut stream: TcpStream,
    peer_ip: IpAddr,
    state: Arc<RwLock<AgentState>>,
    auth_failures: AuthFailuresMap,
) -> std::io::Result<()> {
    let mut buf = Vec::with_capacity(4096);
    let mut tmp = [0_u8; 2048];
    let read_res = tokio::time::timeout(std::time::Duration::from_secs(10), async {
        loop {
            let n = stream.read(&mut tmp).await?;
            if n == 0 {
                break;
            }
            buf.extend_from_slice(&tmp[..n]);
            if buf.windows(4).any(|w| w == b"\r\n\r\n") {
                break;
            }
            if buf.len() >= 16_384 {
                break;
            }
        }
        Ok::<(), std::io::Error>(())
    })
    .await;

    if read_res.is_err() {
        return write_http_response(&mut stream, 408, "Request Timeout", r#"{"error":"Request timeout"}"#).await;
    }
    read_res.unwrap()?;

    if !buf.windows(4).any(|w| w == b"\r\n\r\n") && buf.len() >= 16_384 {
        return write_http_response(&mut stream, 413, "Payload Too Large", r#"{"error":"Request too large"}"#).await;
    }

    let raw = String::from_utf8_lossy(&buf);
    let mut lines = raw.lines();
    let request_line = lines.next().unwrap_or("");
    let mut parts = request_line.split_whitespace();
    let method = parts.next().unwrap_or("");
    let raw_path = parts.next().unwrap_or("/");
    let path = raw_path.split('?').next().unwrap_or(raw_path);

    if method != "GET" {
        return write_http_response(&mut stream, 405, "Method Not Allowed", r#"{"error":"GET only"}"#).await;
    }

    if path == "/api/v1/health" {
        let body = format!(
            r#"{{"status":"ok","agent":"pidesk-agent","version":"{}"}}"#,
            env!("CARGO_PKG_VERSION")
        );
        return write_http_response(&mut stream, 200, "OK", &body).await;
    }

    {
        let mut failures = auth_failures.lock().await;
        let now = Instant::now();
        if failures.len() > 1024 {
            failures.retain(|_, (_, ts)| now.duration_since(*ts) < AUTH_FAILURE_WINDOW);
            if failures.len() >= 2048 {
                let mut by_ts: Vec<_> = failures
                    .iter()
                    .map(|(ip, (_, ts))| (*ip, *ts))
                    .collect();
                by_ts.sort_by_key(|(_, ts)| *ts);
                let remove_count = failures.len().saturating_sub(1024);
                for (ip, _) in by_ts.into_iter().take(remove_count) {
                    failures.remove(&ip);
                }
            }
        }
        if let Some(&(count, first_ts)) = failures.get(&peer_ip) {
            if now.duration_since(first_ts) < AUTH_FAILURE_WINDOW && count >= AUTH_FAILURE_LIMIT {
                return write_http_response(
                    &mut stream,
                    429,
                    "Too Many Requests",
                    r#"{"error":"Too many failed auth attempts"}"#,
                )
                .await;
            }
            if now.duration_since(first_ts) >= AUTH_FAILURE_WINDOW {
                failures.remove(&peer_ip);
            }
        }
    }

    let expected_token = {
        let guard = state.read().await;
        guard.config.bearer_token.clone()
    };

    let provided_token = lines
        .find_map(|line| {
            let (k, v) = line.split_once(':')?;
            if k.trim().eq_ignore_ascii_case("authorization") {
                v.trim().strip_prefix("Bearer ").map(str::trim)
            } else {
                None
            }
        })
        .unwrap_or("");

    if expected_token.is_empty() || !constant_time_eq(provided_token.as_bytes(), expected_token.as_bytes()) {
        let count = {
            let mut failures = auth_failures.lock().await;
            let now = Instant::now();
            let entry = failures.entry(peer_ip).or_insert((0, now));
            if now.duration_since(entry.1) >= AUTH_FAILURE_WINDOW {
                *entry = (1, now);
            } else {
                entry.0 = entry.0.saturating_add(1);
            }
            entry.0
        };
        let backoff_ms = 50_u64.saturating_mul(1_u64 << count.min(4));
        tokio::time::sleep(Duration::from_millis(backoff_ms)).await;
        return write_http_response(&mut stream, 401, "Unauthorized", r#"{"error":"Unauthorized"}"#).await;
    }

    auth_failures.lock().await.remove(&peer_ip);

    let body = match path {
        "/api/v1/metrics" => {
            let guard = state.read().await;
            serde_json::to_string(&guard.latest_metrics).unwrap_or_else(|_| "null".into())
        }
        "/api/v1/history" => {
            let guard = state.read().await;
            let vec: Vec<&SystemMetrics> = guard.history.iter().collect();
            serde_json::to_string(&vec).unwrap_or_else(|_| "[]".into())
        }
        "/api/v1/alerts" => {
            let guard = state.read().await;
            let vec: Vec<&AlertEvent> = guard.alerts.iter().collect();
            serde_json::to_string(&vec).unwrap_or_else(|_| "[]".into())
        }
        "/api/v1/processes" => {
            let list = fetch_processes(&state).await;
            serde_json::to_string(&list).unwrap_or_else(|_| "[]".into())
        }
        "/api/v1/containers" => {
            let list = fetch_containers(&state).await;
            serde_json::to_string(&list).unwrap_or_else(|_| "[]".into())
        }
        "/api/v1/services" => {
            let list = fetch_services(&state).await;
            serde_json::to_string(&list).unwrap_or_else(|_| "[]".into())
        }
        "/api/v1/gpio" => {
            let list = fetch_gpio(&state).await;
            serde_json::to_string(&list).unwrap_or_else(|_| "[]".into())
        }
        _ => {
            return write_http_response(&mut stream, 404, "Not Found", r#"{"error":"Not found"}"#).await;
        }
    };

    write_http_response(&mut stream, 200, "OK", &body).await
}

async fn fetch_processes(state: &RwLock<AgentState>) -> Vec<ProcessInfo> {
    if state.read().await.config.demo_mode {
        if let Some(demo) = &state.read().await.demo_backend {
            return demo.list_processes().await.unwrap_or_default();
        }
    }
    let out = run_cmd("ps", &["-eo", "pid,user:20,pcpu,rss,pmem,stat,args", "--no-headers", "--sort=-pcpu"]).await;
    parse_ps_output(&out)
}

async fn fetch_containers(state: &RwLock<AgentState>) -> Vec<DockerContainer> {
    if state.read().await.config.demo_mode {
        if let Some(demo) = &state.read().await.demo_backend {
            return demo.list_containers().await.unwrap_or_default();
        }
    }
    let out = run_cmd("docker", &["ps", "-a", "--format", "{{json .}}"]).await;
    parse_docker_ps_json(&out)
}

async fn fetch_services(state: &RwLock<AgentState>) -> Vec<SystemdService> {
    if state.read().await.config.demo_mode {
        if let Some(demo) = &state.read().await.demo_backend {
            return demo.list_services().await.unwrap_or_default();
        }
    }
    let units = run_cmd("systemctl", &["list-units", "--type=service", "--all", "--no-pager", "--no-legend", "--plain"]).await;
    let files = run_cmd("systemctl", &["list-unit-files", "--type=service", "--no-pager", "--no-legend"]).await;
    parse_systemctl_units(&units, &files)
}

async fn fetch_gpio(state: &RwLock<AgentState>) -> Vec<GpioPin> {
    if state.read().await.config.demo_mode {
        if let Some(demo) = &state.read().await.demo_backend {
            return demo.list_gpio_pins().await.unwrap_or_default();
        }
    }
    let raw = run_cmd("pinctrl", &["get", "0-27"]).await;
    if raw.trim().is_empty() {
        let fallback = run_cmd("raspi-gpio", &["get", "0-27"]).await;
        return parse_pinctrl_output(&fallback);
    }
    parse_pinctrl_output(&raw)
}

async fn write_http_response(stream: &mut TcpStream, code: u16, reason: &str, json_body: &str) -> std::io::Result<()> {
    let resp = format!(
        "HTTP/1.1 {code} {reason}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{json_body}",
        json_body.len()
    );
    match tokio::time::timeout(std::time::Duration::from_secs(10), stream.write_all(resp.as_bytes())).await {
        Ok(res) => res,
        Err(_) => Err(std::io::Error::new(std::io::ErrorKind::TimedOut, "write timeout")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use pidesk_core::backends::AgentBackend;
    use pidesk_domain::{AuthMethod, ConnectionMode, HostProfile, PiDeskError};

    #[tokio::test]
    async fn agent_serves_metrics_history_alerts_and_enforces_bearer_auth() {
        let tmp_dir = std::env::temp_dir().join(format!("pidesk-agent-test-{}", now_unix_ms()));
        let cfg = AgentConfig {
            bind_addr: "127.0.0.1:0".into(),
            bearer_token: "test-secret-token-123".into(),
            data_dir: tmp_dir.clone(),
            poll_interval_secs: 60,
            cpu_alert_threshold: 1.0, // trigger alert on demo CPU > 1%
            temp_alert_threshold: 120.0,
            ram_alert_threshold: 100.0,
            demo_mode: true,
        };
        let addr = start_agent(cfg).await.unwrap();

        let profile = HostProfile {
            id: "agent-test".into(),
            name: "Agent Test".into(),
            hostname: addr.ip().to_string(),
            port: addr.port(),
            username: "pi".into(),
            mode: ConnectionMode::Agent,
            auth_method: AuthMethod::SshAgent,
            save_sudo_password: false,
        };

        let bad_client = AgentBackend::new(profile.clone(), "wrong-token");
        assert!(matches!(
            bad_client.fetch_metrics().await,
            Err(PiDeskError::AuthenticationFailed(_))
        ));

        let client = AgentBackend::new(profile, "test-secret-token-123");
        let metrics = client.fetch_metrics().await.unwrap();
        assert_eq!(metrics.hostname, "pi-agent-demo");

        let history = client.fetch_history().await.unwrap();
        assert!(!history.is_empty());

        let alerts = client.fetch_alerts().await.unwrap();
        assert!(!alerts.is_empty());
        assert_eq!(alerts[0].metric, "cpu");

        let _ = fs::remove_dir_all(&tmp_dir);
    }

    #[test]
    fn constant_time_eq_handles_equal_and_mismatched_lengths() {
        assert!(constant_time_eq(b"secret", b"secret"));
        assert!(!constant_time_eq(b"secret", b"secrex"));
        assert!(!constant_time_eq(b"short", b"longer-secret"));
        assert!(!constant_time_eq(b"longer-secret", b"short"));
    }

    #[tokio::test]
    async fn agent_rate_limits_repeated_failed_auth() {
        let tmp_dir = std::env::temp_dir().join(format!("pidesk-agent-rl-{}", now_unix_ms()));
        let cfg = AgentConfig {
            bind_addr: "127.0.0.1:0".into(),
            bearer_token: "valid-token".into(),
            data_dir: tmp_dir.clone(),
            poll_interval_secs: 60,
            cpu_alert_threshold: 95.0,
            temp_alert_threshold: 95.0,
            ram_alert_threshold: 95.0,
            demo_mode: true,
        };
        let addr = start_agent(cfg).await.unwrap();

        for i in 0..6 {
            let mut stream = TcpStream::connect(addr).await.unwrap();
            stream
                .write_all(b"GET /api/v1/metrics HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer wrong\r\n\r\n")
                .await
                .unwrap();
            let mut resp = String::new();
            stream.read_to_string(&mut resp).await.unwrap();
            if i < 5 {
                assert!(resp.starts_with("HTTP/1.1 401"), "attempt {i}: {resp}");
            } else {
                assert!(resp.starts_with("HTTP/1.1 429"), "attempt {i}: {resp}");
            }
        }

        let _ = fs::remove_dir_all(&tmp_dir);
    }
}
