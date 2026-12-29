use pidesk_core::backends::{AgentBackend, DemoPiBackend, SshBackend};
use pidesk_core::discovery::scan_lan_ssh_hosts;
use pidesk_core::export::{export_hosts_encrypted, import_hosts_encrypted};
use pidesk_core::parsers::{parse_ssh_config, resolve_ssh_config_for_target};
use pidesk_core::{HostBackend, RollingMetricsBuffer, TerminalInput};
use pidesk_domain::{
    AgentInstallOptions, AgentStatus, AlertEvent, AuthMethod, BackendCapabilities, ConnectionMode,
    ContainerAction, ContainerHealth, ContainerMount, ContainerNetwork, ContainerState,
    DirectoryListing, DiscoveredHost, DiskUsage, DockerContainer, DockerContainerDetails,
    FileEntryKind, GpioPin, GpioPinAction, HostProfile, LogLine, NetworkInterfaceStats,
    PiDeskError, ProcessInfo, ProcessSignal, RemoteFileEntry, ServiceAction, SystemAction,
    SystemMetrics, SystemdService, ThrottlingStatus,
};
use std::sync::{Arc, Mutex};
use thiserror::Error;
use tokio::runtime::Runtime;
use tokio::sync::mpsc;

uniffi::setup_scaffolding!();

#[derive(Debug, Error, uniffi::Error)]
pub enum FfiError {
    #[error("Connection failed: {msg}")]
    ConnectionFailed { msg: String },
    #[error("Authentication failed: {msg}")]
    AuthenticationFailed { msg: String },
    #[error("Host key unknown ({algorithm}): {fingerprint}")]
    HostKeyUnknown { fingerprint: String, algorithm: String },
    #[error("Host key changed ({algorithm}): expected {expected_fingerprint}, got {actual_fingerprint}")]
    HostKeyChanged {
        expected_fingerprint: String,
        actual_fingerprint: String,
        algorithm: String,
    },
    #[error("Sudo required: {msg}")]
    SudoRequired { msg: String },
    #[error("Command failed (exit {exit_code}): {stderr}")]
    CommandFailed { exit_code: i32, stderr: String },
    #[error("Parse error: {msg}")]
    ParseError { msg: String },
    #[error("Docker unavailable: {msg}")]
    DockerUnavailable { msg: String },
    #[error("Unsupported capability: {msg}")]
    UnsupportedCapability { msg: String },
    #[error("Invalid input: {msg}")]
    InvalidInput { msg: String },
}

impl From<PiDeskError> for FfiError {
    fn from(err: PiDeskError) -> Self {
        match err {
            PiDeskError::ConnectionFailed(msg) => Self::ConnectionFailed { msg },
            PiDeskError::AuthenticationFailed(msg) => Self::AuthenticationFailed { msg },
            PiDeskError::HostKeyUnknown {
                fingerprint,
                algorithm,
            } => Self::HostKeyUnknown {
                fingerprint,
                algorithm,
            },
            PiDeskError::HostKeyChanged {
                expected_fingerprint,
                actual_fingerprint,
                algorithm,
            } => Self::HostKeyChanged {
                expected_fingerprint,
                actual_fingerprint,
                algorithm,
            },
            PiDeskError::SudoRequired(msg) => Self::SudoRequired { msg },
            PiDeskError::CommandFailed { exit_code, stderr } => {
                Self::CommandFailed { exit_code, stderr }
            }
            PiDeskError::ParseError(msg) => Self::ParseError { msg },
            PiDeskError::DockerUnavailable(msg) => Self::DockerUnavailable { msg },
            PiDeskError::UnsupportedCapability(msg) => Self::UnsupportedCapability { msg },
            PiDeskError::InvalidInput(msg) => Self::InvalidInput { msg },
        }
    }
}

#[derive(Debug, Clone, uniffi::Enum)]
pub enum FfiConnectionMode {
    Ssh,
    Agent,
    Demo,
}

#[derive(Debug, Clone, uniffi::Enum)]
pub enum FfiAuthMethod {
    SshKey {
        key_path: Option<String>,
        has_passphrase: bool,
    },
    Password,
    SshAgent,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiHostProfile {
    pub id: String,
    pub name: String,
    pub hostname: String,
    pub port: u16,
    pub username: String,
    pub mode: FfiConnectionMode,
    pub auth_method: FfiAuthMethod,
    pub save_sudo_password: bool,
}

impl From<HostProfile> for FfiHostProfile {
    fn from(p: HostProfile) -> Self {
        Self {
            id: p.id,
            name: p.name,
            hostname: p.hostname,
            port: p.port,
            username: p.username,
            mode: match p.mode {
                ConnectionMode::Ssh => FfiConnectionMode::Ssh,
                ConnectionMode::Agent => FfiConnectionMode::Agent,
                ConnectionMode::Demo => FfiConnectionMode::Demo,
            },
            auth_method: match p.auth_method {
                AuthMethod::SshKey {
                    key_path,
                    has_passphrase,
                } => FfiAuthMethod::SshKey {
                    key_path,
                    has_passphrase,
                },
                AuthMethod::Password => FfiAuthMethod::Password,
                AuthMethod::SshAgent => FfiAuthMethod::SshAgent,
            },
            save_sudo_password: p.save_sudo_password,
        }
    }
}

impl From<FfiHostProfile> for HostProfile {
    fn from(p: FfiHostProfile) -> Self {
        Self {
            id: p.id,
            name: p.name,
            hostname: p.hostname,
            port: p.port,
            username: p.username,
            mode: match p.mode {
                FfiConnectionMode::Ssh => ConnectionMode::Ssh,
                FfiConnectionMode::Agent => ConnectionMode::Agent,
                FfiConnectionMode::Demo => ConnectionMode::Demo,
            },
            auth_method: match p.auth_method {
                FfiAuthMethod::SshKey {
                    key_path,
                    has_passphrase,
                } => AuthMethod::SshKey {
                    key_path,
                    has_passphrase,
                },
                FfiAuthMethod::Password => AuthMethod::Password,
                FfiAuthMethod::SshAgent => AuthMethod::SshAgent,
            },
            save_sudo_password: p.save_sudo_password,
        }
    }
}

/// Parses an OpenSSH `~/.ssh/config` string into host profiles.
#[uniffi::export]
pub fn parse_ssh_config_entries(content: String) -> Vec<FfiHostProfile> {
    parse_ssh_config(&content).into_iter().map(Into::into).collect()
}

/// Resolves SSH config settings for a given hostname or IP (including `Host *` defaults).
#[uniffi::export]
pub fn resolve_ssh_config_host(
    content: String,
    hostname: String,
    ip: Option<String>,
) -> Option<FfiHostProfile> {
    resolve_ssh_config_for_target(&content, &hostname, ip.as_deref()).map(Into::into)
}

/// Encrypts host profiles (without secrets) into a `pidesk://import?v=1&data=...` URI.
#[uniffi::export]
pub fn export_hosts_uri(
    hosts: Vec<FfiHostProfile>,
    passphrase: String,
) -> Result<String, FfiError> {
    let domain_hosts: Vec<HostProfile> = hosts.into_iter().map(Into::into).collect();
    export_hosts_encrypted(&domain_hosts, &passphrase).map_err(FfiError::from)
}

/// Decrypts a `pidesk://import?v=1&data=...` URI with `passphrase` into host profiles.
#[uniffi::export]
pub fn import_hosts_uri(uri: String, passphrase: String) -> Result<Vec<FfiHostProfile>, FfiError> {
    let hosts = import_hosts_encrypted(&uri, &passphrase).map_err(FfiError::from)?;
    Ok(hosts.into_iter().map(Into::into).collect())
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiDiscoveredHost {
    pub name: String,
    pub hostname: String,
    pub ip: Option<String>,
    pub port: u16,
    pub service_type: String,
}

impl From<DiscoveredHost> for FfiDiscoveredHost {
    fn from(d: DiscoveredHost) -> Self {
        Self {
            name: d.name,
            hostname: d.hostname,
            ip: d.ip,
            port: d.port,
            service_type: d.service_type,
        }
    }
}

/// Scans the active local `/24` subnet for hosts responding with an SSH banner on port 22.
#[uniffi::export]
pub fn scan_lan_ssh(timeout_ms: u64) -> Vec<FfiDiscoveredHost> {
    let Ok(rt) = Runtime::new() else {
        return vec![];
    };
    rt.block_on(scan_lan_ssh_hosts(22, timeout_ms))
        .into_iter()
        .map(Into::into)
        .collect()
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiDiskUsage {
    pub mount_point: String,
    pub filesystem: String,
    pub total_bytes: u64,
    pub used_bytes: u64,
    pub available_bytes: u64,
    pub used_percent: f32,
}

impl From<DiskUsage> for FfiDiskUsage {
    fn from(d: DiskUsage) -> Self {
        Self {
            mount_point: d.mount_point,
            filesystem: d.filesystem,
            total_bytes: d.total_bytes,
            used_bytes: d.used_bytes,
            available_bytes: d.available_bytes,
            used_percent: d.used_percent,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiNetworkInterfaceStats {
    pub interface: String,
    pub rx_bytes_total: u64,
    pub tx_bytes_total: u64,
    pub rx_bytes_per_sec: f64,
    pub tx_bytes_per_sec: f64,
}

impl From<NetworkInterfaceStats> for FfiNetworkInterfaceStats {
    fn from(n: NetworkInterfaceStats) -> Self {
        Self {
            interface: n.interface,
            rx_bytes_total: n.rx_bytes_total,
            tx_bytes_total: n.tx_bytes_total,
            rx_bytes_per_sec: n.rx_bytes_per_sec,
            tx_bytes_per_sec: n.tx_bytes_per_sec,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiThrottlingStatus {
    pub raw_flags: u32,
    pub under_voltage_now: bool,
    pub arm_freq_capped_now: bool,
    pub throttled_now: bool,
    pub soft_temp_limit_now: bool,
    pub under_voltage_occurred: bool,
    pub arm_freq_capped_occurred: bool,
    pub throttled_occurred: bool,
    pub soft_temp_limit_occurred: bool,
}

impl From<ThrottlingStatus> for FfiThrottlingStatus {
    fn from(t: ThrottlingStatus) -> Self {
        Self {
            raw_flags: t.raw_flags,
            under_voltage_now: t.under_voltage_now,
            arm_freq_capped_now: t.arm_freq_capped_now,
            throttled_now: t.throttled_now,
            soft_temp_limit_now: t.soft_temp_limit_now,
            under_voltage_occurred: t.under_voltage_occurred,
            arm_freq_capped_occurred: t.arm_freq_capped_occurred,
            throttled_occurred: t.throttled_occurred,
            soft_temp_limit_occurred: t.soft_temp_limit_occurred,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiSystemMetrics {
    pub timestamp_unix_ms: u64,
    pub cpu_total_percent: f32,
    pub cpu_per_core_percent: Vec<f32>,
    pub load_avg_1m: f32,
    pub load_avg_5m: f32,
    pub load_avg_15m: f32,
    pub ram_used_bytes: u64,
    pub ram_total_bytes: u64,
    pub swap_used_bytes: u64,
    pub swap_total_bytes: u64,
    pub disks: Vec<FfiDiskUsage>,
    pub network: Vec<FfiNetworkInterfaceStats>,
    pub soc_temp_celsius: Option<f32>,
    pub throttling: Option<FfiThrottlingStatus>,
    pub uptime_seconds: u64,
    pub hostname: String,
    pub kernel_version: String,
    pub os_pretty_name: String,
    pub architecture: String,
}

impl From<SystemMetrics> for FfiSystemMetrics {
    fn from(m: SystemMetrics) -> Self {
        Self {
            timestamp_unix_ms: m.timestamp_unix_ms,
            cpu_total_percent: m.cpu_total_percent,
            cpu_per_core_percent: m.cpu_per_core_percent,
            load_avg_1m: m.load_avg_1m,
            load_avg_5m: m.load_avg_5m,
            load_avg_15m: m.load_avg_15m,
            ram_used_bytes: m.ram_used_bytes,
            ram_total_bytes: m.ram_total_bytes,
            swap_used_bytes: m.swap_used_bytes,
            swap_total_bytes: m.swap_total_bytes,
            disks: m.disks.into_iter().map(Into::into).collect(),
            network: m.network.into_iter().map(Into::into).collect(),
            soc_temp_celsius: m.soc_temp_celsius,
            throttling: m.throttling.map(Into::into),
            uptime_seconds: m.uptime_seconds,
            hostname: m.hostname,
            kernel_version: m.kernel_version,
            os_pretty_name: m.os_pretty_name,
            architecture: m.architecture,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiProcessInfo {
    pub pid: u32,
    pub name: String,
    pub command: String,
    pub user: String,
    pub cpu_percent: f32,
    pub memory_bytes: u64,
    pub memory_percent: f32,
    pub state: String,
}

impl From<ProcessInfo> for FfiProcessInfo {
    fn from(p: ProcessInfo) -> Self {
        Self {
            pid: p.pid,
            name: p.name,
            command: p.command,
            user: p.user,
            cpu_percent: p.cpu_percent,
            memory_bytes: p.memory_bytes,
            memory_percent: p.memory_percent,
            state: p.state,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiProcessSignal {
    SigTerm,
    SigKill,
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiContainerState {
    Running,
    Paused,
    Restarting,
    Exited,
    Dead,
    Created,
    Unknown,
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiContainerHealth {
    Healthy,
    Unhealthy,
    Starting,
    None,
}

impl From<ContainerHealth> for FfiContainerHealth {
    fn from(h: ContainerHealth) -> Self {
        match h {
            ContainerHealth::Healthy => Self::Healthy,
            ContainerHealth::Unhealthy => Self::Unhealthy,
            ContainerHealth::Starting => Self::Starting,
            ContainerHealth::None => Self::None,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiDockerContainer {
    pub id: String,
    pub name: String,
    pub image: String,
    pub state: FfiContainerState,
    pub status_text: String,
    pub compose_project: Option<String>,
    pub compose_service: Option<String>,
    pub health: FfiContainerHealth,
    pub cpu_percent: Option<f32>,
    pub memory_bytes: Option<u64>,
    pub memory_limit_bytes: Option<u64>,
    pub memory_percent: Option<f32>,
    pub net_rx_bytes: Option<u64>,
    pub net_tx_bytes: Option<u64>,
    pub block_read_bytes: Option<u64>,
    pub block_write_bytes: Option<u64>,
    pub pids: Option<u32>,
    pub restart_count: Option<u32>,
    pub restart_policy: Option<String>,
    pub oom_killed: bool,
    pub exit_code: Option<i32>,
    pub ports: Vec<String>,
}

impl From<DockerContainer> for FfiDockerContainer {
    fn from(c: DockerContainer) -> Self {
        Self {
            id: c.id,
            name: c.name,
            image: c.image,
            state: match c.state {
                ContainerState::Running => FfiContainerState::Running,
                ContainerState::Paused => FfiContainerState::Paused,
                ContainerState::Restarting => FfiContainerState::Restarting,
                ContainerState::Exited => FfiContainerState::Exited,
                ContainerState::Dead => FfiContainerState::Dead,
                ContainerState::Created => FfiContainerState::Created,
                ContainerState::Unknown => FfiContainerState::Unknown,
            },
            status_text: c.status_text,
            compose_project: c.compose_project,
            compose_service: c.compose_service,
            health: c.health.into(),
            cpu_percent: c.cpu_percent,
            memory_bytes: c.memory_bytes,
            memory_limit_bytes: c.memory_limit_bytes,
            memory_percent: c.memory_percent,
            net_rx_bytes: c.net_rx_bytes,
            net_tx_bytes: c.net_tx_bytes,
            block_read_bytes: c.block_read_bytes,
            block_write_bytes: c.block_write_bytes,
            pids: c.pids,
            restart_count: c.restart_count,
            restart_policy: c.restart_policy,
            oom_killed: c.oom_killed,
            exit_code: c.exit_code,
            ports: c.ports,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiContainerNetwork {
    pub name: String,
    pub ip_address: String,
}

impl From<ContainerNetwork> for FfiContainerNetwork {
    fn from(n: ContainerNetwork) -> Self {
        Self {
            name: n.name,
            ip_address: n.ip_address,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiContainerMount {
    pub source: String,
    pub destination: String,
    pub read_only: bool,
    pub mount_type: String,
}

impl From<ContainerMount> for FfiContainerMount {
    fn from(m: ContainerMount) -> Self {
        Self {
            source: m.source,
            destination: m.destination,
            read_only: m.read_only,
            mount_type: m.mount_type,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiDockerContainerDetails {
    pub id: String,
    pub name: String,
    pub image: String,
    pub created_at: String,
    pub started_at: String,
    pub restart_policy: String,
    pub restart_count: u32,
    pub oom_killed: bool,
    pub exit_code: i32,
    pub health: FfiContainerHealth,
    pub health_last_output: Option<String>,
    pub ports: Vec<String>,
    pub networks: Vec<FfiContainerNetwork>,
    pub mounts: Vec<FfiContainerMount>,
    pub env_masked: Vec<String>,
}

impl From<DockerContainerDetails> for FfiDockerContainerDetails {
    fn from(d: DockerContainerDetails) -> Self {
        Self {
            id: d.id,
            name: d.name,
            image: d.image,
            created_at: d.created_at,
            started_at: d.started_at,
            restart_policy: d.restart_policy,
            restart_count: d.restart_count,
            oom_killed: d.oom_killed,
            exit_code: d.exit_code,
            health: d.health.into(),
            health_last_output: d.health_last_output,
            ports: d.ports,
            networks: d.networks.into_iter().map(Into::into).collect(),
            mounts: d.mounts.into_iter().map(Into::into).collect(),
            env_masked: d.env_masked,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiContainerAction {
    Start,
    Stop,
    Restart,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiLogLine {
    pub timestamp: Option<String>,
    pub stream: String,
    pub message: String,
}

impl From<LogLine> for FfiLogLine {
    fn from(l: LogLine) -> Self {
        Self {
            timestamp: l.timestamp,
            stream: l.stream,
            message: l.message,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiSystemAction {
    Reboot,
    Shutdown,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiBackendCapabilities {
    pub supports_history: bool,
    pub supports_push_alerts: bool,
    pub supports_terminal: bool,
    pub supports_systemd: bool,
    pub supports_sftp: bool,
    pub supports_gpio: bool,
}

impl From<BackendCapabilities> for FfiBackendCapabilities {
    fn from(c: BackendCapabilities) -> Self {
        Self {
            supports_history: c.supports_history,
            supports_push_alerts: c.supports_push_alerts,
            supports_terminal: c.supports_terminal,
            supports_systemd: c.supports_systemd,
            supports_sftp: c.supports_sftp,
            supports_gpio: c.supports_gpio,
        }
    }
}

/// Live streaming handle for `docker logs -f`.
#[derive(uniffi::Object)]
pub struct FfiLogStream {
    rt: Arc<Runtime>,
    rx: Mutex<Option<mpsc::Receiver<LogLine>>>,
}

#[uniffi::export]
impl FfiLogStream {
    pub fn next_batch(&self, max_lines: u32, timeout_ms: u64) -> Vec<FfiLogLine> {
        let Ok(mut guard) = self.rx.lock() else {
            return vec![];
        };
        let Some(rx) = guard.as_mut() else {
            return vec![];
        };

        let mut out = Vec::new();
        let limit = max_lines.max(1) as usize;
        let first = self.rt.block_on(async {
            tokio::time::timeout(std::time::Duration::from_millis(timeout_ms), rx.recv()).await
        });

        match first {
            Ok(Some(line)) => out.push(line.into()),
            Ok(None) => {
                *guard = None;
                return out;
            }
            Err(_) => return out,
        }

        while out.len() < limit {
            match rx.try_recv() {
                Ok(line) => out.push(line.into()),
                Err(mpsc::error::TryRecvError::Empty) => break,
                Err(mpsc::error::TryRecvError::Disconnected) => {
                    *guard = None;
                    break;
                }
            }
        }
        out
    }

    pub fn is_closed(&self) -> bool {
        self.rx.lock().map(|g| g.is_none()).unwrap_or(true)
    }

    pub fn stop(&self) {
        if let Ok(mut guard) = self.rx.lock() {
            *guard = None;
        }
    }
}

/// Active host session exposed over UniFFI to Swift and Kotlin.
#[derive(uniffi::Object)]
pub struct PiDeskSession {
    rt: Arc<Runtime>,
    backend: Arc<dyn HostBackend>,
    history: Mutex<RollingMetricsBuffer>,
}

#[uniffi::export]
impl PiDeskSession {
    /// Creates an in-memory simulated Raspberry Pi 5 session.
    #[uniffi::constructor]
    pub fn new_demo(host_name: String) -> Arc<Self> {
        let rt = Arc::new(Runtime::new().expect("tokio runtime"));
        let backend: Arc<dyn HostBackend> = Arc::new(DemoPiBackend::new(host_name));
        Arc::new(Self {
            rt,
            backend,
            history: Mutex::new(RollingMetricsBuffer::default()),
        })
    }

    /// Creates and connects an agentless SSH session with optional TOFU fingerprint.
    #[uniffi::constructor]
    pub fn new_ssh(
        profile: FfiHostProfile,
        secret: Option<String>,
        expected_fingerprint: Option<String>,
    ) -> Result<Arc<Self>, FfiError> {
        let rt = Arc::new(
            Runtime::new().map_err(|e| FfiError::ConnectionFailed { msg: e.to_string() })?,
        );
        let domain_profile: HostProfile = profile.into();
        let backend: Arc<dyn HostBackend> =
            Arc::new(SshBackend::new(domain_profile, secret, expected_fingerprint));
        rt.block_on(backend.connect()).map_err(FfiError::from)?;
        Ok(Arc::new(Self {
            rt,
            backend,
            history: Mutex::new(RollingMetricsBuffer::default()),
        }))
    }

    /// Creates and connects an agentless SSH session using an in-memory private key PEM.
    #[uniffi::constructor]
    pub fn new_ssh_with_pem(
        profile: FfiHostProfile,
        private_key_pem: String,
        passphrase: Option<String>,
        expected_fingerprint: Option<String>,
    ) -> Result<Arc<Self>, FfiError> {
        let rt = Arc::new(
            Runtime::new().map_err(|e| FfiError::ConnectionFailed { msg: e.to_string() })?,
        );
        let domain_profile: HostProfile = profile.into();
        let backend: Arc<dyn HostBackend> = Arc::new(SshBackend::new_with_pem(
            domain_profile,
            private_key_pem,
            passphrase,
            expected_fingerprint,
        ));
        rt.block_on(backend.connect()).map_err(FfiError::from)?;
        Ok(Arc::new(Self {
            rt,
            backend,
            history: Mutex::new(RollingMetricsBuffer::default()),
        }))
    }

    /// Creates and connects a Pi-Agent HTTP session with Bearer token authentication.
    #[uniffi::constructor]
    pub fn new_agent(profile: FfiHostProfile, token: String) -> Result<Arc<Self>, FfiError> {
        let rt = Arc::new(
            Runtime::new().map_err(|e| FfiError::ConnectionFailed { msg: e.to_string() })?,
        );
        let domain_profile: HostProfile = profile.into();
        let backend: Arc<dyn HostBackend> = Arc::new(AgentBackend::new(domain_profile, token));
        rt.block_on(backend.connect()).map_err(FfiError::from)?;
        Ok(Arc::new(Self {
            rt,
            backend,
            history: Mutex::new(RollingMetricsBuffer::default()),
        }))
    }

    pub fn capabilities(&self) -> FfiBackendCapabilities {
        self.backend.capabilities().into()
    }

    pub fn disconnect(&self) {
        let _ = self.rt.block_on(self.backend.disconnect());
    }

    pub fn poll_metrics(&self) -> Result<FfiSystemMetrics, FfiError> {
        let sample = self
            .rt
            .block_on(self.backend.fetch_metrics())
            .map_err(FfiError::from)?;
        if let Ok(mut guard) = self.history.lock() {
            guard.push(sample.clone());
        }
        Ok(sample.into())
    }

    pub fn metrics_history(&self) -> Vec<FfiSystemMetrics> {
        self.history
            .lock()
            .map(|g| g.snapshot().into_iter().map(Into::into).collect())
            .unwrap_or_default()
    }

    pub fn list_processes(&self) -> Result<Vec<FfiProcessInfo>, FfiError> {
        let procs = self
            .rt
            .block_on(self.backend.list_processes())
            .map_err(FfiError::from)?;
        Ok(procs.into_iter().map(Into::into).collect())
    }

    pub fn kill_process(&self, pid: u32, signal: FfiProcessSignal) -> Result<(), FfiError> {
        let sig = match signal {
            FfiProcessSignal::SigTerm => ProcessSignal::SigTerm,
            FfiProcessSignal::SigKill => ProcessSignal::SigKill,
        };
        self.rt
            .block_on(self.backend.kill_process(pid, sig))
            .map_err(FfiError::from)
    }

    pub fn list_containers(&self) -> Result<Vec<FfiDockerContainer>, FfiError> {
        let list = self
            .rt
            .block_on(self.backend.list_containers())
            .map_err(FfiError::from)?;
        Ok(list.into_iter().map(Into::into).collect())
    }

    pub fn inspect_container(&self, id: String) -> Result<FfiDockerContainerDetails, FfiError> {
        let details = self
            .rt
            .block_on(self.backend.inspect_container(&id))
            .map_err(FfiError::from)?;
        Ok(details.into())
    }

    pub fn container_action(&self, id: String, action: FfiContainerAction) -> Result<(), FfiError> {
        let act = match action {
            FfiContainerAction::Start => ContainerAction::Start,
            FfiContainerAction::Stop => ContainerAction::Stop,
            FfiContainerAction::Restart => ContainerAction::Restart,
        };
        self.rt
            .block_on(self.backend.container_action(&id, act))
            .map_err(FfiError::from)
    }

    pub fn fetch_container_logs(&self, id: String, tail: u32) -> Result<Vec<FfiLogLine>, FfiError> {
        let lines = self
            .rt
            .block_on(self.backend.fetch_container_logs(&id, tail))
            .map_err(FfiError::from)?;
        Ok(lines.into_iter().map(Into::into).collect())
    }

    pub fn open_log_stream(&self, id: String, tail: u32) -> Result<Arc<FfiLogStream>, FfiError> {
        let rx = self
            .rt
            .block_on(self.backend.stream_container_logs(&id, tail))
            .map_err(FfiError::from)?;
        Ok(Arc::new(FfiLogStream {
            rt: self.rt.clone(),
            rx: Mutex::new(Some(rx)),
        }))
    }

    pub fn system_action(
        &self,
        action: FfiSystemAction,
        sudo_password: Option<String>,
    ) -> Result<(), FfiError> {
        let act = match action {
            FfiSystemAction::Reboot => SystemAction::Reboot,
            FfiSystemAction::Shutdown => SystemAction::Shutdown,
        };
        self.rt
            .block_on(self.backend.system_action(act, sudo_password.as_deref()))
            .map_err(FfiError::from)
    }

    pub fn list_services(&self) -> Result<Vec<FfiSystemdService>, FfiError> {
        let list = self
            .rt
            .block_on(self.backend.list_services())
            .map_err(FfiError::from)?;
        Ok(list.into_iter().map(Into::into).collect())
    }

    pub fn service_action(
        &self,
        unit: String,
        action: FfiServiceAction,
        sudo_password: Option<String>,
    ) -> Result<(), FfiError> {
        let act = match action {
            FfiServiceAction::Start => ServiceAction::Start,
            FfiServiceAction::Stop => ServiceAction::Stop,
            FfiServiceAction::Restart => ServiceAction::Restart,
            FfiServiceAction::Reload => ServiceAction::Reload,
            FfiServiceAction::Enable => ServiceAction::Enable,
            FfiServiceAction::Disable => ServiceAction::Disable,
        };
        self.rt
            .block_on(
                self.backend
                    .service_action(&unit, act, sudo_password.as_deref()),
            )
            .map_err(FfiError::from)
    }

    pub fn fetch_service_logs(&self, unit: String, tail: u32) -> Result<Vec<FfiLogLine>, FfiError> {
        let lines = self
            .rt
            .block_on(self.backend.fetch_service_logs(&unit, tail))
            .map_err(FfiError::from)?;
        Ok(lines.into_iter().map(Into::into).collect())
    }

    pub fn open_terminal(
        &self,
        cols: u32,
        rows: u32,
    ) -> Result<Arc<FfiTerminalSession>, FfiError> {
        let handle = self
            .rt
            .block_on(self.backend.open_terminal(cols, rows))
            .map_err(FfiError::from)?;
        Ok(Arc::new(FfiTerminalSession {
            rt: self.rt.clone(),
            input_tx: Mutex::new(Some(handle.input_tx)),
            output_rx: Mutex::new(Some(handle.output_rx)),
        }))
    }

    pub fn list_directory(&self, path: String) -> Result<FfiDirectoryListing, FfiError> {
        let listing = self
            .rt
            .block_on(self.backend.list_directory(&path))
            .map_err(FfiError::from)?;
        Ok(listing.into())
    }

    pub fn read_file_bytes(&self, path: String, max_bytes: u64) -> Result<Vec<u8>, FfiError> {
        self.rt
            .block_on(self.backend.read_file_bytes(&path, max_bytes))
            .map_err(FfiError::from)
    }

    pub fn write_file_bytes(&self, path: String, data: Vec<u8>) -> Result<(), FfiError> {
        self.rt
            .block_on(self.backend.write_file_bytes(&path, &data))
            .map_err(FfiError::from)
    }

    pub fn create_directory(&self, path: String) -> Result<(), FfiError> {
        self.rt
            .block_on(self.backend.create_directory(&path))
            .map_err(FfiError::from)
    }

    pub fn delete_path(&self, path: String) -> Result<(), FfiError> {
        self.rt
            .block_on(self.backend.delete_path(&path))
            .map_err(FfiError::from)
    }

    pub fn list_gpio_pins(&self) -> Result<Vec<FfiGpioPin>, FfiError> {
        let pins = self
            .rt
            .block_on(self.backend.list_gpio_pins())
            .map_err(FfiError::from)?;
        Ok(pins.into_iter().map(Into::into).collect())
    }

    pub fn set_gpio_pin(
        &self,
        bcm_gpio: u8,
        action: FfiGpioPinAction,
        sudo_password: Option<String>,
    ) -> Result<(), FfiError> {
        let act = match action {
            FfiGpioPinAction::SetHigh => GpioPinAction::SetHigh,
            FfiGpioPinAction::SetLow => GpioPinAction::SetLow,
            FfiGpioPinAction::SetInput => GpioPinAction::SetInput,
            FfiGpioPinAction::SetOutput => GpioPinAction::SetOutput,
        };
        self.rt
            .block_on(
                self.backend
                    .set_gpio_pin(bcm_gpio, act, sudo_password.as_deref()),
            )
            .map_err(FfiError::from)
    }

    pub fn get_agent_status(&self) -> Result<FfiAgentStatus, FfiError> {
        let status = self
            .rt
            .block_on(self.backend.get_agent_status())
            .map_err(FfiError::from)?;
        Ok(status.into())
    }

    pub fn install_agent(
        &self,
        options: FfiAgentInstallOptions,
        sudo_password: Option<String>,
    ) -> Result<FfiAgentStatus, FfiError> {
        let opts = AgentInstallOptions {
            version: options.version,
            enable_docker_group: options.enable_docker_group,
        };
        let status = self
            .rt
            .block_on(self.backend.install_agent(opts, sudo_password.as_deref()))
            .map_err(FfiError::from)?;
        Ok(status.into())
    }

    pub fn uninstall_agent(&self, sudo_password: Option<String>) -> Result<(), FfiError> {
        self.rt
            .block_on(self.backend.uninstall_agent(sudo_password.as_deref()))
            .map_err(FfiError::from)
    }

    pub fn fetch_agent_history(
        &self,
        sudo_password: Option<String>,
    ) -> Result<Vec<FfiSystemMetrics>, FfiError> {
        let history = self
            .rt
            .block_on(self.backend.fetch_agent_history(sudo_password.as_deref()))
            .map_err(FfiError::from)?;
        Ok(history.into_iter().map(Into::into).collect())
    }

    pub fn fetch_agent_alerts(
        &self,
        sudo_password: Option<String>,
    ) -> Result<Vec<FfiAlertEvent>, FfiError> {
        let alerts = self
            .rt
            .block_on(self.backend.fetch_agent_alerts(sudo_password.as_deref()))
            .map_err(FfiError::from)?;
        Ok(alerts.into_iter().map(Into::into).collect())
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiAgentStatus {
    pub installed: bool,
    pub running: bool,
    pub version: Option<String>,
    pub bind_addr: Option<String>,
    pub docker_access: bool,
    pub architecture: String,
    pub supported: bool,
}

impl From<AgentStatus> for FfiAgentStatus {
    fn from(s: AgentStatus) -> Self {
        Self {
            installed: s.installed,
            running: s.running,
            version: s.version,
            bind_addr: s.bind_addr,
            docker_access: s.docker_access,
            architecture: s.architecture,
            supported: s.supported,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiAgentInstallOptions {
    pub version: Option<String>,
    pub enable_docker_group: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiAlertEvent {
    pub id: String,
    pub severity: String,
    pub metric: String,
    pub message: String,
    pub value: f64,
    pub threshold: f64,
    pub timestamp_unix_ms: u64,
}

impl From<AlertEvent> for FfiAlertEvent {
    fn from(a: AlertEvent) -> Self {
        Self {
            id: a.id,
            severity: a.severity,
            metric: a.metric,
            message: a.message,
            value: a.value,
            threshold: a.threshold,
            timestamp_unix_ms: a.timestamp_unix_ms,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiFileEntryKind {
    Directory,
    File,
    Symlink,
    Other,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiRemoteFileEntry {
    pub name: String,
    pub path: String,
    pub kind: FfiFileEntryKind,
    pub size_bytes: u64,
    pub permissions: String,
    pub owner: String,
    pub modified_at: String,
}

impl From<RemoteFileEntry> for FfiRemoteFileEntry {
    fn from(e: RemoteFileEntry) -> Self {
        Self {
            name: e.name,
            path: e.path,
            kind: match e.kind {
                FileEntryKind::Directory => FfiFileEntryKind::Directory,
                FileEntryKind::File => FfiFileEntryKind::File,
                FileEntryKind::Symlink => FfiFileEntryKind::Symlink,
                FileEntryKind::Other => FfiFileEntryKind::Other,
            },
            size_bytes: e.size_bytes,
            permissions: e.permissions,
            owner: e.owner,
            modified_at: e.modified_at,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiDirectoryListing {
    pub current_path: String,
    pub entries: Vec<FfiRemoteFileEntry>,
}

impl From<DirectoryListing> for FfiDirectoryListing {
    fn from(d: DirectoryListing) -> Self {
        Self {
            current_path: d.current_path,
            entries: d.entries.into_iter().map(Into::into).collect(),
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiGpioPin {
    pub physical_pin: u8,
    pub bcm_gpio: Option<u8>,
    pub name: String,
    pub mode: String,
    pub level: Option<bool>,
    pub pull: Option<String>,
    pub controllable: bool,
}

impl From<GpioPin> for FfiGpioPin {
    fn from(p: GpioPin) -> Self {
        Self {
            physical_pin: p.physical_pin,
            bcm_gpio: p.bcm_gpio,
            name: p.name,
            mode: p.mode,
            level: p.level,
            pull: p.pull,
            controllable: p.controllable,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiGpioPinAction {
    SetHigh,
    SetLow,
    SetInput,
    SetOutput,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FfiSystemdService {
    pub unit: String,
    pub load_state: String,
    pub active_state: String,
    pub sub_state: String,
    pub description: String,
    pub enabled_state: Option<String>,
}

impl From<SystemdService> for FfiSystemdService {
    fn from(s: SystemdService) -> Self {
        Self {
            unit: s.unit,
            load_state: s.load_state,
            active_state: s.active_state,
            sub_state: s.sub_state,
            description: s.description,
            enabled_state: s.enabled_state,
        }
    }
}

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum FfiServiceAction {
    Start,
    Stop,
    Restart,
    Reload,
    Enable,
    Disable,
}

/// Interactive SSH PTY terminal handle exposed over UniFFI.
#[derive(uniffi::Object)]
pub struct FfiTerminalSession {
    rt: Arc<Runtime>,
    input_tx: Mutex<Option<mpsc::Sender<TerminalInput>>>,
    output_rx: Mutex<Option<mpsc::Receiver<Vec<u8>>>>,
}

#[uniffi::export]
impl FfiTerminalSession {
    pub fn write_text(&self, text: String) -> Result<(), FfiError> {
        self.write_bytes(text.into_bytes())
    }

    pub fn write_bytes(&self, data: Vec<u8>) -> Result<(), FfiError> {
        let tx = self
            .input_tx
            .lock()
            .ok()
            .and_then(|g| g.clone())
            .ok_or_else(|| FfiError::ConnectionFailed {
                msg: "Terminal closed".into(),
            })?;
        self.rt
            .block_on(tx.send(TerminalInput::Data(data)))
            .map_err(|e| FfiError::ConnectionFailed { msg: e.to_string() })
    }

    pub fn resize(&self, cols: u32, rows: u32) -> Result<(), FfiError> {
        let tx = self
            .input_tx
            .lock()
            .ok()
            .and_then(|g| g.clone())
            .ok_or_else(|| FfiError::ConnectionFailed {
                msg: "Terminal closed".into(),
            })?;
        self.rt
            .block_on(tx.send(TerminalInput::Resize { cols, rows }))
            .map_err(|e| FfiError::ConnectionFailed { msg: e.to_string() })
    }

    pub fn read_output(&self, timeout_ms: u64) -> Vec<u8> {
        let Ok(mut guard) = self.output_rx.lock() else {
            return vec![];
        };
        let Some(rx) = guard.as_mut() else {
            return vec![];
        };

        let mut out = Vec::new();
        let first = self.rt.block_on(async {
            tokio::time::timeout(std::time::Duration::from_millis(timeout_ms), rx.recv()).await
        });

        match first {
            Ok(Some(chunk)) => out.extend_from_slice(&chunk),
            Ok(None) => {
                *guard = None;
                return out;
            }
            Err(_) => return out,
        }

        while out.len() < 32_768 {
            match rx.try_recv() {
                Ok(chunk) => out.extend_from_slice(&chunk),
                Err(mpsc::error::TryRecvError::Empty) => break,
                Err(mpsc::error::TryRecvError::Disconnected) => {
                    *guard = None;
                    break;
                }
            }
        }
        out
    }

    pub fn is_closed(&self) -> bool {
        self.output_rx.lock().map(|g| g.is_none()).unwrap_or(true)
    }

    pub fn stop(&self) {
        if let Ok(mut tx_guard) = self.input_tx.lock() {
            if let Some(tx) = tx_guard.take() {
                let _ = self.rt.block_on(tx.send(TerminalInput::Close));
            }
        }
        if let Ok(mut rx_guard) = self.output_rx.lock() {
            *rx_guard = None;
        }
    }
}
