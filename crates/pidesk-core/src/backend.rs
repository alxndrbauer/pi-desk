use async_trait::async_trait;
use pidesk_domain::{
    AgentInstallOptions, AgentStatus, AlertEvent, BackendCapabilities, ContainerAction,
    DirectoryListing, DockerContainer, DockerContainerDetails, GpioPin, GpioPinAction, LogLine,
    PiDeskError, ProcessInfo, ProcessSignal, ServiceAction, SystemAction, SystemMetrics,
    SystemdService,
};
use tokio::sync::mpsc;

/// Input event sent to an interactive remote PTY session.
#[derive(Debug, Clone)]
pub enum TerminalInput {
    Data(Vec<u8>),
    Resize { cols: u32, rows: u32 },
    Close,
}

/// Active interactive terminal channel handles.
pub struct TerminalSessionHandle {
    pub input_tx: mpsc::Sender<TerminalInput>,
    pub output_rx: mpsc::Receiver<Vec<u8>>,
}

/// Unified async backend trait for Pi-Desk.
///
/// v1 implements [`crate::backends::SshBackend`] (agentless over SSH) and
/// [`crate::backends::DemoPiBackend`] (live simulator).
/// v2+ will add [`crate::backends::AgentBackend`] without changing UI or FFI contracts.
#[async_trait]
pub trait HostBackend: Send + Sync {
    fn capabilities(&self) -> BackendCapabilities;

    async fn connect(&self) -> Result<(), PiDeskError>;

    async fn disconnect(&self) -> Result<(), PiDeskError>;

    async fn fetch_metrics(&self) -> Result<SystemMetrics, PiDeskError>;

    async fn list_processes(&self) -> Result<Vec<ProcessInfo>, PiDeskError>;

    async fn kill_process(&self, pid: u32, signal: ProcessSignal) -> Result<(), PiDeskError>;

    async fn list_containers(&self) -> Result<Vec<DockerContainer>, PiDeskError>;

    async fn inspect_container(&self, id: &str) -> Result<DockerContainerDetails, PiDeskError>;

    async fn container_action(&self, id: &str, action: ContainerAction) -> Result<(), PiDeskError>;

    async fn fetch_container_logs(&self, id: &str, tail: u32) -> Result<Vec<LogLine>, PiDeskError>;

    async fn stream_container_logs(
        &self,
        id: &str,
        tail: u32,
    ) -> Result<mpsc::Receiver<LogLine>, PiDeskError>;

    async fn list_services(&self) -> Result<Vec<SystemdService>, PiDeskError>;

    async fn service_action(
        &self,
        unit: &str,
        action: ServiceAction,
        sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError>;

    async fn fetch_service_logs(&self, unit: &str, tail: u32) -> Result<Vec<LogLine>, PiDeskError>;

    async fn open_terminal(&self, cols: u32, rows: u32) -> Result<TerminalSessionHandle, PiDeskError>;

    async fn list_directory(&self, path: &str) -> Result<DirectoryListing, PiDeskError>;

    async fn read_file_bytes(&self, path: &str, max_bytes: u64) -> Result<Vec<u8>, PiDeskError>;

    async fn write_file_bytes(&self, path: &str, data: &[u8]) -> Result<(), PiDeskError>;

    async fn create_directory(&self, path: &str) -> Result<(), PiDeskError>;

    async fn delete_path(&self, path: &str) -> Result<(), PiDeskError>;

    async fn list_gpio_pins(&self) -> Result<Vec<GpioPin>, PiDeskError>;

    async fn set_gpio_pin(
        &self,
        bcm_gpio: u8,
        action: GpioPinAction,
        sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError>;

    async fn system_action(
        &self,
        action: SystemAction,
        sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError>;

    async fn get_agent_status(&self) -> Result<AgentStatus, PiDeskError>;

    async fn install_agent(
        &self,
        options: AgentInstallOptions,
        sudo_password: Option<&str>,
    ) -> Result<AgentStatus, PiDeskError>;

    async fn uninstall_agent(&self, sudo_password: Option<&str>) -> Result<(), PiDeskError>;

    async fn fetch_agent_history(
        &self,
        sudo_password: Option<&str>,
    ) -> Result<Vec<SystemMetrics>, PiDeskError>;

    async fn fetch_agent_alerts(
        &self,
        sudo_password: Option<&str>,
    ) -> Result<Vec<AlertEvent>, PiDeskError>;
}
