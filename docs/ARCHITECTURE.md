# Pi-Desk Architecture

## 1. Hybrid `HostBackend` Model (SSH v1 → Optional Pi-Agent v2)

Pi-Desk separates UI, FFI, domain models, and transport/probing behind a single async trait in `pidesk-core`:

```rust
#[async_trait]
pub trait HostBackend: Send + Sync {
    fn capabilities(&self) -> BackendCapabilities;
    async fn connect(&self) -> Result<(), PiDeskError>;
    async fn disconnect(&self) -> Result<(), PiDeskError>;
    async fn fetch_metrics(&self) -> Result<SystemMetrics, PiDeskError>;
    async fn list_processes(&self) -> Result<Vec<ProcessInfo>, PiDeskError>;
    async fn kill_process(&self, pid: u32, signal: ProcessSignal) -> Result<(), PiDeskError>;
    async fn list_containers(&self) -> Result<Vec<DockerContainer>, PiDeskError>;
    async fn container_action(&self, id: &str, action: ContainerAction) -> Result<(), PiDeskError>;
    async fn fetch_container_logs(&self, id: &str, tail: u32) -> Result<Vec<LogLine>, PiDeskError>;
    async fn stream_container_logs(&self, id: &str, tail: u32) -> Result<mpsc::Receiver<LogLine>, PiDeskError>;
    async fn system_action(&self, action: SystemAction, sudo_password: Option<&str>) -> Result<(), PiDeskError>;
}
```

- **v1 (`SshBackend`)**: Agentless over SSH (`russh`). No daemon required on the Raspberry Pi.
- **v1 (`DemoPiBackend`)**: Built-in live Raspberry Pi 5 simulator for UI development and testing without hardware.
- **v2 (`AgentBackend`)**: Connects to an optional lightweight Rust agent on the Pi sharing `pidesk-domain`, unlocking persistent 24h/7d metric history and push alerts without rewriting the UI.

## 2. Batched SSH Probing

Instead of spawning 8 separate SSH channels every 2 seconds, `SshBackend::fetch_metrics` executes a single batched shell probe (`METRICS_PROBE_CMD`) delimited by section markers (`===CPU===`, `===MEM===`, `===LOAD===`, `===DISK===`, `===NET===`, `===TEMP===`, `===THROTTLE===`, `===SYS===`). `pidesk-core::parsers` computes CPU and network deltas against the previous sample.

## 3. Security & Credentials

- **Credential Storage**: Passwords, SSH key passphrases, and optional sudo passwords are stored exclusively in **macOS Keychain** or **Android Keystore** — never in plaintext config files.
- **TOFU Host-Key Verification**: First connection records the server's SSH public key fingerprint (`HostKeyStatus::Unknown`). Subsequent connections verify against the stored fingerprint and surface `HostKeyStatus::Changed` on mismatch.
- **On-Demand Sudo**: Sudo passwords are requested only when privileged actions (reboot, shutdown, root process kill, or docker without `docker` group) require elevation, with optional per-host Keychain/Keystore persistence.

## 4. v2+ Roadmap (Reserved)

1. **Integrated SSH Terminal**: Interactive PTY channel via `russh`.
2. **`systemd` Service Manager**: List, start, stop, restart, and view `journalctl` logs for units.
3. **SFTP File Browser**: Browse, preview, upload, and download files.
4. **GPIO Pin Inspector & Control**: 40-pin header status & toggle.
5. **Optional Rust Pi-Agent**: Persistent time-series DB + threshold push notifications.
6. **Encrypted Host Profile Export**: QR-code / file transfer between macOS and Android.
7. **Additional Native Apps**: Linux (`apps/linux`) and iOS (`apps/ios`).
