use crate::backend::{HostBackend, TerminalSessionHandle};
use async_trait::async_trait;
use pidesk_domain::{
    BackendCapabilities, ContainerAction, DirectoryListing, DockerContainer, DockerContainerDetails,
    GpioPin, GpioPinAction, HostProfile, LogLine, PiDeskError, ProcessInfo, ProcessSignal,
    ServiceAction, SystemAction, SystemMetrics, SystemdService,
};
use tokio::sync::mpsc;

/// Placeholder backend for the planned v2+ lightweight Rust Pi-Agent.
///
/// Shares `pidesk-domain` types so persistent history and push alerts can be
/// enabled without changing the FFI or UI layers.
pub struct AgentBackend {
    pub profile: HostProfile,
}

impl AgentBackend {
    pub fn new(profile: HostProfile) -> Self {
        Self { profile }
    }
}

#[async_trait]
impl HostBackend for AgentBackend {
    fn capabilities(&self) -> BackendCapabilities {
        BackendCapabilities {
            supports_history: true,
            supports_push_alerts: true,
            supports_terminal: true,
            supports_systemd: true,
            supports_sftp: true,
            supports_gpio: true,
        }
    }

    async fn connect(&self) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability(
            "Pi-Agent protocol is planned for v2+".into(),
        ))
    }

    async fn disconnect(&self) -> Result<(), PiDeskError> {
        Ok(())
    }

    async fn fetch_metrics(&self) -> Result<SystemMetrics, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn list_processes(&self) -> Result<Vec<ProcessInfo>, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn kill_process(&self, _pid: u32, _signal: ProcessSignal) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn list_containers(&self) -> Result<Vec<DockerContainer>, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn inspect_container(&self, _id: &str) -> Result<DockerContainerDetails, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn container_action(&self, _id: &str, _action: ContainerAction) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn fetch_container_logs(&self, _id: &str, _tail: u32) -> Result<Vec<LogLine>, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn stream_container_logs(
        &self,
        _id: &str,
        _tail: u32,
    ) -> Result<mpsc::Receiver<LogLine>, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn list_services(&self) -> Result<Vec<SystemdService>, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn service_action(
        &self,
        _unit: &str,
        _action: ServiceAction,
        _sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn fetch_service_logs(
        &self,
        _unit: &str,
        _tail: u32,
    ) -> Result<Vec<LogLine>, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn open_terminal(
        &self,
        _cols: u32,
        _rows: u32,
    ) -> Result<TerminalSessionHandle, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn list_directory(&self, _path: &str) -> Result<DirectoryListing, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn read_file_bytes(&self, _path: &str, _max_bytes: u64) -> Result<Vec<u8>, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn write_file_bytes(&self, _path: &str, _data: &[u8]) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn create_directory(&self, _path: &str) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn delete_path(&self, _path: &str) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn list_gpio_pins(&self) -> Result<Vec<GpioPin>, PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn set_gpio_pin(
        &self,
        _bcm_gpio: u8,
        _action: GpioPinAction,
        _sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }

    async fn system_action(
        &self,
        _action: SystemAction,
        _sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError> {
        Err(PiDeskError::UnsupportedCapability("Pi-Agent v2+".into()))
    }
}
