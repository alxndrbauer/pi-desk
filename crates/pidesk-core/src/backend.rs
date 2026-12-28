use async_trait::async_trait;
use pidesk_domain::{
    BackendCapabilities, ContainerAction, DockerContainer, DockerContainerDetails, LogLine,
    PiDeskError, ProcessInfo, ProcessSignal, SystemAction, SystemMetrics,
};
use tokio::sync::mpsc;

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

    async fn system_action(
        &self,
        action: SystemAction,
        sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError>;
}
