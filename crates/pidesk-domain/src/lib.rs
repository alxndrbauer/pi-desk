//! Shared domain types for Pi-Desk.
//!
//! Kept intentionally free of SSH, Tokio, or FFI dependencies so both
//! `pidesk-core` and a future Raspberry Pi agent can share the exact same contract.

use serde::{Deserialize, Serialize};
use thiserror::Error;

/// Transport / backend mode for connecting to a host.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ConnectionMode {
    /// Agentless SSH connection (v1 default).
    Ssh,
    /// Optional lightweight Pi-Agent connection (v2+).
    Agent,
    /// Built-in local Raspberry Pi 5 simulator.
    Demo,
}

/// SSH authentication method configured for a host.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub enum AuthMethod {
    SshKey {
        key_path: Option<String>,
        has_passphrase: bool,
    },
    Password,
    SshAgent,
}

/// Saved host profile configuration. Secrets are never stored in this struct;
/// they live in macOS Keychain or Android Keystore.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct HostProfile {
    pub id: String,
    pub name: String,
    pub hostname: String,
    pub port: u16,
    pub username: String,
    pub mode: ConnectionMode,
    pub auth_method: AuthMethod,
    pub save_sudo_password: bool,
}

/// Host discovered on the local network via mDNS / Bonjour.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DiscoveredHost {
    pub name: String,
    pub hostname: String,
    pub ip: Option<String>,
    pub port: u16,
    pub service_type: String,
}

/// Result of Trust-On-First-Use (TOFU) SSH host-key verification.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub enum HostKeyStatus {
    Trusted,
    Unknown {
        fingerprint: String,
        algorithm: String,
    },
    Changed {
        expected_fingerprint: String,
        actual_fingerprint: String,
        algorithm: String,
    },
}

/// Filesystem mount usage in bytes.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct DiskUsage {
    pub mount_point: String,
    pub filesystem: String,
    pub total_bytes: u64,
    pub used_bytes: u64,
    pub available_bytes: u64,
    pub used_percent: f32,
}

/// Network interface counters and computed throughput.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct NetworkInterfaceStats {
    pub interface: String,
    pub rx_bytes_total: u64,
    pub tx_bytes_total: u64,
    pub rx_bytes_per_sec: f64,
    pub tx_bytes_per_sec: f64,
}

/// Decoded Raspberry Pi `vcgencmd get_throttled` flags.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct ThrottlingStatus {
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

impl ThrottlingStatus {
    /// Decodes the 32-bit hex bitmask returned by `vcgencmd get_throttled`.
    pub fn from_bitmask(raw_flags: u32) -> Self {
        Self {
            raw_flags,
            under_voltage_now: (raw_flags & (1 << 0)) != 0,
            arm_freq_capped_now: (raw_flags & (1 << 1)) != 0,
            throttled_now: (raw_flags & (1 << 2)) != 0,
            soft_temp_limit_now: (raw_flags & (1 << 3)) != 0,
            under_voltage_occurred: (raw_flags & (1 << 16)) != 0,
            arm_freq_capped_occurred: (raw_flags & (1 << 17)) != 0,
            throttled_occurred: (raw_flags & (1 << 18)) != 0,
            soft_temp_limit_occurred: (raw_flags & (1 << 19)) != 0,
        }
    }

    pub fn is_healthy(&self) -> bool {
        !self.under_voltage_now
            && !self.arm_freq_capped_now
            && !self.throttled_now
            && !self.soft_temp_limit_now
    }
}

/// Single point-in-time system telemetry snapshot.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SystemMetrics {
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
    pub disks: Vec<DiskUsage>,
    pub network: Vec<NetworkInterfaceStats>,
    pub soc_temp_celsius: Option<f32>,
    pub throttling: Option<ThrottlingStatus>,
    pub uptime_seconds: u64,
    pub hostname: String,
    pub kernel_version: String,
    pub os_pretty_name: String,
    pub architecture: String,
}

/// Running OS process entry.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ProcessInfo {
    pub pid: u32,
    pub name: String,
    pub command: String,
    pub user: String,
    pub cpu_percent: f32,
    pub memory_bytes: u64,
    pub memory_percent: f32,
    pub state: String,
}

/// Signal sent to a process.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ProcessSignal {
    SigTerm,
    SigKill,
}

/// Lifecycle state of a Docker container.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ContainerState {
    Running,
    Paused,
    Restarting,
    Exited,
    Dead,
    Created,
    Unknown,
}

/// Healthcheck state reported by Docker.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ContainerHealth {
    Healthy,
    Unhealthy,
    Starting,
    None,
}

/// Docker container summary with live stats, health, restart/OOM info, and Compose metadata.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct DockerContainer {
    pub id: String,
    pub name: String,
    pub image: String,
    pub state: ContainerState,
    pub status_text: String,
    pub compose_project: Option<String>,
    pub compose_service: Option<String>,
    pub health: ContainerHealth,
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

/// Network attachment and IP address of a Docker container.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ContainerNetwork {
    pub name: String,
    pub ip_address: String,
}

/// Volume or bind mount attached to a Docker container.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ContainerMount {
    pub source: String,
    pub destination: String,
    pub read_only: bool,
    pub mount_type: String,
}

/// Detailed on-demand inspection data for a single Docker container.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DockerContainerDetails {
    pub id: String,
    pub name: String,
    pub image: String,
    pub created_at: String,
    pub started_at: String,
    pub restart_policy: String,
    pub restart_count: u32,
    pub oom_killed: bool,
    pub exit_code: i32,
    pub health: ContainerHealth,
    pub health_last_output: Option<String>,
    pub ports: Vec<String>,
    pub networks: Vec<ContainerNetwork>,
    pub mounts: Vec<ContainerMount>,
    pub env_masked: Vec<String>,
}

/// Lifecycle action on a Docker container.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ContainerAction {
    Start,
    Stop,
    Restart,
}

/// Summary of a `systemd` service unit.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SystemdService {
    pub unit: String,
    pub load_state: String,
    pub active_state: String,
    pub sub_state: String,
    pub description: String,
    pub enabled_state: Option<String>,
}

/// Lifecycle action on a `systemd` service unit.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ServiceAction {
    Start,
    Stop,
    Restart,
    Reload,
    Enable,
    Disable,
}

/// Kind of a remote filesystem entry.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum FileEntryKind {
    Directory,
    File,
    Symlink,
    Other,
}

/// Metadata for a remote file or directory.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RemoteFileEntry {
    pub name: String,
    pub path: String,
    pub kind: FileEntryKind,
    pub size_bytes: u64,
    pub permissions: String,
    pub owner: String,
    pub modified_at: String,
}

/// Directory listing for a remote path.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DirectoryListing {
    pub current_path: String,
    pub entries: Vec<RemoteFileEntry>,
}

/// Single pin on the 40-pin Raspberry Pi GPIO header.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct GpioPin {
    pub physical_pin: u8,
    pub bcm_gpio: Option<u8>,
    pub name: String,
    pub mode: String,
    pub level: Option<bool>,
    pub pull: Option<String>,
    pub controllable: bool,
}

/// Control action for a BCM GPIO pin.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum GpioPinAction {
    SetHigh,
    SetLow,
    SetInput,
    SetOutput,
}

/// Threshold alert event emitted by Pi-Agent.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct AlertEvent {
    pub id: String,
    pub severity: String,
    pub metric: String,
    pub message: String,
    pub value: f64,
    pub threshold: f64,
    pub timestamp_unix_ms: u64,
}

/// Runtime status of the optional Pi-Agent daemon on a remote host.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct AgentStatus {
    pub installed: bool,
    pub running: bool,
    pub version: Option<String>,
    pub bind_addr: Option<String>,
    pub docker_access: bool,
    pub architecture: String,
    pub supported: bool,
}

/// Options for one-click Pi-Agent installation or update over SSH.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct AgentInstallOptions {
    pub version: Option<String>,
    pub enable_docker_group: bool,
}

/// Single log line from a container or service.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LogLine {
    pub timestamp: Option<String>,
    pub stream: String,
    pub message: String,
}

/// System-level power action.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum SystemAction {
    Reboot,
    Shutdown,
}

/// Feature flags exposed by the active `HostBackend`.
/// Allows the UI to adapt seamlessly between SSH (v1) and Pi-Agent (v2+).
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct BackendCapabilities {
    pub supports_history: bool,
    pub supports_push_alerts: bool,
    pub supports_terminal: bool,
    pub supports_systemd: bool,
    pub supports_sftp: bool,
    pub supports_gpio: bool,
}

/// Unified domain errors across backends and FFI.
#[derive(Debug, Error)]
pub enum PiDeskError {
    #[error("Connection failed: {0}")]
    ConnectionFailed(String),

    #[error("Authentication failed: {0}")]
    AuthenticationFailed(String),

    #[error("Host key verification required ({algorithm}): {fingerprint}")]
    HostKeyUnknown {
        fingerprint: String,
        algorithm: String,
    },

    #[error("Host key mismatch! Expected {expected_fingerprint}, got {actual_fingerprint} ({algorithm})")]
    HostKeyChanged {
        expected_fingerprint: String,
        actual_fingerprint: String,
        algorithm: String,
    },

    #[error("Sudo password required for {0}")]
    SudoRequired(String),

    #[error("Remote command failed (exit {exit_code}): {stderr}")]
    CommandFailed { exit_code: i32, stderr: String },

    #[error("Failed to parse output: {0}")]
    ParseError(String),

    #[error("Docker is unavailable on this host: {0}")]
    DockerUnavailable(String),

    #[error("Capability not supported by this backend: {0}")]
    UnsupportedCapability(String),

    #[error("Invalid input: {0}")]
    InvalidInput(String),
}
