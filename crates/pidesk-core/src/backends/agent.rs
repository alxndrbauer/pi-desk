use crate::backend::{HostBackend, TerminalSessionHandle};
use async_trait::async_trait;
use pidesk_domain::{
    AgentInstallOptions, AgentStatus, AlertEvent, BackendCapabilities, ContainerAction,
    DirectoryListing, DockerContainer, DockerContainerDetails, GpioPin, GpioPinAction, HostProfile,
    LogLine, PiDeskError, ProcessInfo, ProcessSignal, ServiceAction, SystemAction, SystemMetrics,
    SystemdService,
};
use serde::de::DeserializeOwned;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpStream;
use tokio::sync::mpsc;

/// HTTP/1.1 client backend for the optional lightweight Rust Pi-Agent (`pidesk-agent`).
///
/// Connects to `<hostname>:<port>` with `Authorization: Bearer <token>`, unlocking
/// persistent 24h/7d metric history and threshold push alerts while sharing `pidesk-domain`.
pub struct AgentBackend {
    pub profile: HostProfile,
    token: String,
}

impl AgentBackend {
    pub fn new(profile: HostProfile, token: impl Into<String>) -> Self {
        Self {
            profile,
            token: token.into(),
        }
    }

    async fn get_json<T: DeserializeOwned>(&self, path: &str) -> Result<T, PiDeskError> {
        if self.profile.hostname.contains(['\r', '\n'])
            || self.token.contains(['\r', '\n'])
            || path.contains(['\r', '\n'])
        {
            return Err(PiDeskError::InvalidInput(
                "invalid control characters in agent request".to_string(),
            ));
        }
        let addr = format!("{}:{}", self.profile.hostname, self.profile.port);
        let mut stream = tokio::time::timeout(
            std::time::Duration::from_secs(5),
            TcpStream::connect(&addr),
        )
        .await
        .map_err(|_| PiDeskError::ConnectionFailed(format!("Timeout connecting to {addr}")))?
        .map_err(|e| PiDeskError::ConnectionFailed(format!("Failed to connect to {addr}: {e}")))?;

        let req = format!(
            "GET {path} HTTP/1.1\r\nHost: {}\r\nAuthorization: Bearer {}\r\nConnection: close\r\n\r\n",
            self.profile.hostname, self.token
        );
        let io_timeout = std::time::Duration::from_secs(10);
        let buf = tokio::time::timeout(io_timeout, async {
            stream
                .write_all(req.as_bytes())
                .await
                .map_err(|e| PiDeskError::ConnectionFailed(e.to_string()))?;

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
                    return Err(PiDeskError::ParseError("Agent response too large".into()));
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

        let status_line = head.lines().next().unwrap_or("");
        let status_code = status_line
            .split_whitespace()
            .nth(1)
            .and_then(|s| s.parse::<u16>().ok())
            .unwrap_or(0);

        if status_code == 401 || status_code == 403 {
            return Err(PiDeskError::AuthenticationFailed(
                "Pi-Agent rejected Bearer token".into(),
            ));
        }
        if !(200..300).contains(&status_code) {
            return Err(PiDeskError::CommandFailed {
                exit_code: status_code as i32,
                stderr: body.trim().to_string(),
            });
        }

        serde_json::from_str(body)
            .map_err(|e| PiDeskError::ParseError(format!("Invalid JSON from Pi-Agent: {e}")))
    }

    pub async fn fetch_history(&self) -> Result<Vec<SystemMetrics>, PiDeskError> {
        self.get_json("/api/v1/history").await
    }

    pub async fn fetch_alerts(&self) -> Result<Vec<AlertEvent>, PiDeskError> {
        self.get_json("/api/v1/alerts").await
    }
}

#[async_trait]
impl HostBackend for AgentBackend {
    fn capabilities(&self) -> BackendCapabilities {
        BackendCapabilities {
            supports_history: true,
            supports_push_alerts: true,
            supports_terminal: false,
            supports_systemd: true,
            supports_sftp: false,
            supports_gpio: true,
        }
    }

    async fn connect(&self) -> Result<(), PiDeskError> {
        let _: serde_json::Value = self.get_json("/api/v1/metrics").await?;
        Ok(())
    }

    async fn disconnect(&self) -> Result<(), PiDeskError> {
        Ok(())
    }

    async fn fetch_metrics(&self) -> Result<SystemMetrics, PiDeskError> {
        self.get_json("/api/v1/metrics").await
    }

    async fn list_processes(&self) -> Result<Vec<ProcessInfo>, PiDeskError> {
        self.get_json("/api/v1/processes").await
    }

    async fn kill_process(&self, _pid: u32, _signal: ProcessSignal) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Use SSH mode for process signals".into(),
        ))
    }

    async fn list_containers(&self) -> Result<Vec<DockerContainer>, PiDeskError> {
        self.get_json("/api/v1/containers").await
    }

    async fn inspect_container(&self, _id: &str) -> Result<DockerContainerDetails, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Use SSH mode for container inspect".into(),
        ))
    }

    async fn container_action(&self, _id: &str, _action: ContainerAction) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Use SSH mode for container mutations".into(),
        ))
    }

    async fn fetch_container_logs(&self, _id: &str, _tail: u32) -> Result<Vec<LogLine>, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Use SSH mode for container logs".into(),
        ))
    }

    async fn stream_container_logs(
        &self,
        _id: &str,
        _tail: u32,
    ) -> Result<mpsc::Receiver<LogLine>, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Use SSH mode for container log streaming".into(),
        ))
    }

    async fn list_services(&self) -> Result<Vec<SystemdService>, PiDeskError> {
        self.get_json("/api/v1/services").await
    }

    async fn service_action(
        &self,
        _unit: &str,
        _action: ServiceAction,
        _sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Use SSH mode for systemd mutations".into(),
        ))
    }

    async fn fetch_service_logs(
        &self,
        _unit: &str,
        _tail: u32,
    ) -> Result<Vec<LogLine>, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Use SSH mode for journalctl logs".into(),
        ))
    }

    async fn open_terminal(
        &self,
        _cols: u32,
        _rows: u32,
    ) -> Result<TerminalSessionHandle, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Use SSH mode for interactive PTY terminal".into(),
        ))
    }

    async fn list_directory(&self, _path: &str) -> Result<DirectoryListing, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Use SSH mode for remote file browsing".into(),
        ))
    }

    async fn read_file_bytes(&self, _path: &str, _max_bytes: u64) -> Result<Vec<u8>, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Use SSH mode for remote file reading".into(),
        ))
    }

    async fn write_file_bytes(&self, _path: &str, _data: &[u8]) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Use SSH mode for remote file writing".into(),
        ))
    }

    async fn create_directory(&self, _path: &str) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Use SSH mode for directory creation".into(),
        ))
    }

    async fn delete_path(&self, _path: &str) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Use SSH mode for file deletion".into(),
        ))
    }

    async fn list_gpio_pins(&self) -> Result<Vec<GpioPin>, PiDeskError> {
        self.get_json("/api/v1/gpio").await
    }

    async fn set_gpio_pin(
        &self,
        _bcm_gpio: u8,
        _action: GpioPinAction,
        _sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Use SSH mode for GPIO pin mutations".into(),
        ))
    }

    async fn system_action(
        &self,
        _action: SystemAction,
        _sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Use SSH mode for power actions".into(),
        ))
    }

    async fn get_agent_status(&self) -> Result<AgentStatus, PiDeskError> {
        Ok(AgentStatus {
            installed: true,
            running: true,
            version: None,
            bind_addr: Some(format!("{}:{}", self.profile.hostname, self.profile.port)),
            docker_access: true,
            architecture: "unknown".into(),
            supported: true,
        })
    }

    async fn install_agent(
        &self,
        _options: AgentInstallOptions,
        _sudo_password: Option<&str>,
    ) -> Result<AgentStatus, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Connect over SSH to install or update Pi-Agent".into(),
        ))
    }

    async fn uninstall_agent(&self, _sudo_password: Option<&str>) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Connect over SSH to uninstall Pi-Agent".into(),
        ))
    }

    async fn fetch_agent_history(
        &self,
        _sudo_password: Option<&str>,
    ) -> Result<Vec<SystemMetrics>, PiDeskError> {
        self.fetch_history().await
    }

    async fn fetch_agent_alerts(
        &self,
        _sudo_password: Option<&str>,
    ) -> Result<Vec<AlertEvent>, PiDeskError> {
        self.fetch_alerts().await
    }
}
