use crate::backend::{HostBackend, TerminalInput, TerminalSessionHandle};
use crate::parsers::build_pi_40pin_header;
use async_trait::async_trait;
use pidesk_domain::{
    AgentInstallOptions, AgentStatus, AlertEvent, BackendCapabilities, ContainerAction,
    ContainerHealth, ContainerMount, ContainerNetwork, ContainerState, DirectoryListing, DiskUsage,
    DockerContainer, DockerContainerDetails, FileEntryKind, GpioPin, GpioPinAction, LogLine,
    NetworkInterfaceStats, PiDeskError, ProcessInfo, ProcessSignal, RemoteFileEntry, ServiceAction,
    SystemAction, SystemMetrics, SystemdService, ThrottlingStatus,
};
use std::collections::BTreeMap;
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};
use tokio::sync::mpsc;

/// Built-in Raspberry Pi 5 simulator for testing and demoing without SSH hardware.
pub struct DemoPiBackend {
    hostname: String,
    state: Mutex<DemoState>,
}

struct DemoState {
    tick: u64,
    rx_total: u64,
    tx_total: u64,
    processes: Vec<ProcessInfo>,
    containers: Vec<DockerContainer>,
    services: Vec<SystemdService>,
    files: BTreeMap<String, Vec<u8>>,
    dirs: Vec<String>,
    gpio_pins: Vec<GpioPin>,
    agent_installed: bool,
    agent_docker_access: bool,
}

impl DemoPiBackend {
    pub fn new(hostname: impl Into<String>) -> Self {
        let hostname = hostname.into();
        let processes = vec![
            ProcessInfo {
                pid: 1842,
                name: "python3".into(),
                command: "/usr/bin/python3 -m homeassistant --config /config".into(),
                user: "root".into(),
                cpu_percent: 14.2,
                memory_bytes: 624 * 1024 * 1024,
                memory_percent: 7.6,
                state: "Sl".into(),
            },
            ProcessInfo {
                pid: 912,
                name: "dockerd".into(),
                command: "/usr/bin/dockerd -H fd://".into(),
                user: "root".into(),
                cpu_percent: 4.8,
                memory_bytes: 184 * 1024 * 1024,
                memory_percent: 2.3,
                state: "Ssl".into(),
            },
            ProcessInfo {
                pid: 2210,
                name: "postgres".into(),
                command: "postgres: 16/main: writer process".into(),
                user: "postgres".into(),
                cpu_percent: 2.6,
                memory_bytes: 240 * 1024 * 1024,
                memory_percent: 3.0,
                state: "Ss".into(),
            },
            ProcessInfo {
                pid: 3104,
                name: "caddy".into(),
                command: "caddy run --environ --config /etc/caddy/Caddyfile".into(),
                user: "caddy".into(),
                cpu_percent: 1.4,
                memory_bytes: 48 * 1024 * 1024,
                memory_percent: 0.6,
                state: "Ssl".into(),
            },
            ProcessInfo {
                pid: 412,
                name: "mosquitto".into(),
                command: "/usr/sbin/mosquitto -c /etc/mosquitto/mosquitto.conf".into(),
                user: "mosquitto".into(),
                cpu_percent: 0.7,
                memory_bytes: 18 * 1024 * 1024,
                memory_percent: 0.2,
                state: "Ss".into(),
            },
        ];

        let containers = vec![
            DockerContainer {
                id: "a1b2c3d4e5f6".into(),
                name: "homeassistant".into(),
                image: "ghcr.io/home-assistant/home-assistant:stable".into(),
                state: ContainerState::Running,
                status_text: "Up 6 days (healthy)".into(),
                compose_project: Some("smarthome".into()),
                compose_service: Some("homeassistant".into()),
                health: ContainerHealth::Healthy,
                cpu_percent: Some(12.4),
                memory_bytes: Some(620 * 1024 * 1024),
                memory_limit_bytes: Some(2 * 1024 * 1024 * 1024),
                memory_percent: Some(30.3),
                net_rx_bytes: Some(480_000_000),
                net_tx_bytes: Some(145_000_000),
                block_read_bytes: Some(1_240_000_000),
                block_write_bytes: Some(310_000_000),
                pids: Some(28),
                restart_count: Some(0),
                restart_policy: Some("unless-stopped".into()),
                oom_killed: false,
                exit_code: Some(0),
                ports: vec!["0.0.0.0:8123->8123/tcp".into()],
            },
            DockerContainer {
                id: "b2c3d4e5f6a1".into(),
                name: "mosquitto-mqtt".into(),
                image: "eclipse-mosquitto:2".into(),
                state: ContainerState::Running,
                status_text: "Up 6 days".into(),
                compose_project: Some("smarthome".into()),
                compose_service: Some("mqtt".into()),
                health: ContainerHealth::Healthy,
                cpu_percent: Some(0.8),
                memory_bytes: Some(22 * 1024 * 1024),
                memory_limit_bytes: Some(512 * 1024 * 1024),
                memory_percent: Some(4.3),
                net_rx_bytes: Some(38_000_000),
                net_tx_bytes: Some(41_000_000),
                block_read_bytes: Some(14_000_000),
                block_write_bytes: Some(2_400_000),
                pids: Some(4),
                restart_count: Some(0),
                restart_policy: Some("unless-stopped".into()),
                oom_killed: false,
                exit_code: Some(0),
                ports: vec!["0.0.0.0:1883->1883/tcp".into()],
            },
            DockerContainer {
                id: "c3d4e5f6a1b2".into(),
                name: "caddy-proxy".into(),
                image: "caddy:2-alpine".into(),
                state: ContainerState::Running,
                status_text: "Up 14 days".into(),
                compose_project: Some("infra".into()),
                compose_service: Some("proxy".into()),
                health: ContainerHealth::None,
                cpu_percent: Some(1.2),
                memory_bytes: Some(48 * 1024 * 1024),
                memory_limit_bytes: Some(1024 * 1024 * 1024),
                memory_percent: Some(4.7),
                net_rx_bytes: Some(2_100_000_000),
                net_tx_bytes: Some(1_850_000_000),
                block_read_bytes: Some(92_000_000),
                block_write_bytes: Some(18_000_000),
                pids: Some(11),
                restart_count: Some(2),
                restart_policy: Some("always".into()),
                oom_killed: false,
                exit_code: Some(0),
                ports: vec!["0.0.0.0:80->80/tcp".into(), "0.0.0.0:443->443/tcp".into()],
            },
            DockerContainer {
                id: "d4e5f6a1b2c3".into(),
                name: "backup-worker".into(),
                image: "restic/restic:latest".into(),
                state: ContainerState::Exited,
                status_text: "Exited (137) 3 hours ago".into(),
                compose_project: Some("infra".into()),
                compose_service: Some("backup".into()),
                health: ContainerHealth::None,
                cpu_percent: Some(0.0),
                memory_bytes: Some(0),
                memory_limit_bytes: Some(512 * 1024 * 1024),
                memory_percent: Some(0.0),
                net_rx_bytes: Some(12_000_000),
                net_tx_bytes: Some(890_000_000),
                block_read_bytes: Some(4_200_000_000),
                block_write_bytes: Some(45_000_000),
                pids: Some(0),
                restart_count: Some(1),
                restart_policy: Some("on-failure".into()),
                oom_killed: true,
                exit_code: Some(137),
                ports: vec![],
            },
        ];

        let services = vec![
            SystemdService {
                unit: "docker.service".into(),
                load_state: "loaded".into(),
                active_state: "active".into(),
                sub_state: "running".into(),
                description: "Docker Application Container Engine".into(),
                enabled_state: Some("enabled".into()),
            },
            SystemdService {
                unit: "ssh.service".into(),
                load_state: "loaded".into(),
                active_state: "active".into(),
                sub_state: "running".into(),
                description: "OpenBSD Secure Shell server".into(),
                enabled_state: Some("enabled".into()),
            },
            SystemdService {
                unit: "pihole-FTL.service".into(),
                load_state: "loaded".into(),
                active_state: "active".into(),
                sub_state: "running".into(),
                description: "Pi-hole FTL DNS & DHCP daemon".into(),
                enabled_state: Some("enabled".into()),
            },
            SystemdService {
                unit: "avahi-daemon.service".into(),
                load_state: "loaded".into(),
                active_state: "active".into(),
                sub_state: "running".into(),
                description: "Avahi mDNS/DNS-SD Stack".into(),
                enabled_state: Some("enabled".into()),
            },
            SystemdService {
                unit: "tailscaled.service".into(),
                load_state: "loaded".into(),
                active_state: "active".into(),
                sub_state: "running".into(),
                description: "Tailscale node agent".into(),
                enabled_state: Some("enabled".into()),
            },
            SystemdService {
                unit: "systemd-journald.service".into(),
                load_state: "loaded".into(),
                active_state: "active".into(),
                sub_state: "running".into(),
                description: "Journal Logging Service".into(),
                enabled_state: Some("static".into()),
            },
            SystemdService {
                unit: "nginx.service".into(),
                load_state: "loaded".into(),
                active_state: "inactive".into(),
                sub_state: "dead".into(),
                description: "A high performance web server and reverse proxy".into(),
                enabled_state: Some("disabled".into()),
            },
        ];

        let dirs = vec![
            "/home/pi".into(),
            "/home/pi/docker".into(),
            "/home/pi/scripts".into(),
        ];
        let mut files = BTreeMap::new();
        files.insert(
            "/home/pi/README.md".into(),
            b"# Raspberry Pi 5 Homelab\n\nManaged via Pi-Desk.\n".to_vec(),
        );
        files.insert(
            "/home/pi/docker/docker-compose.yml".into(),
            b"services:\n  homeassistant:\n    image: ghcr.io/home-assistant/home-assistant:stable\n    restart: unless-stopped\n".to_vec(),
        );
        files.insert(
            "/home/pi/scripts/backup.sh".into(),
            b"#!/usr/bin/env bash\nset -euo pipefail\necho \"Backup complete\"\n".to_vec(),
        );

        let mut gpio_pins = build_pi_40pin_header();
        for p in &mut gpio_pins {
            match p.bcm_gpio {
                Some(17) => {
                    p.mode = "OUT".into();
                    p.level = Some(true);
                    p.pull = Some("DOWN".into());
                }
                Some(27) => {
                    p.mode = "OUT".into();
                    p.level = Some(false);
                    p.pull = Some("DOWN".into());
                }
                Some(22) => {
                    p.mode = "OUT".into();
                    p.level = Some(true);
                    p.pull = Some("NONE".into());
                }
                Some(2) | Some(3) => {
                    p.mode = "ALT".into();
                    p.level = Some(true);
                    p.pull = Some("UP".into());
                }
                Some(_) => {
                    p.level = Some(false);
                    p.pull = Some("DOWN".into());
                }
                None => {}
            }
        }

        Self {
            hostname,
            state: Mutex::new(DemoState {
                tick: 0,
                rx_total: 14_200_000_000,
                tx_total: 3_800_000_000,
                processes,
                containers,
                services,
                files,
                dirs,
                gpio_pins,
                agent_installed: false,
                agent_docker_access: false,
            }),
        }
    }
}

fn now_unix_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_millis() as u64
}

#[async_trait]
impl HostBackend for DemoPiBackend {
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
        Ok(())
    }

    async fn disconnect(&self) -> Result<(), PiDeskError> {
        Ok(())
    }

    async fn fetch_metrics(&self) -> Result<SystemMetrics, PiDeskError> {
        let mut st = self.state.lock().map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        st.tick = st.tick.wrapping_add(1);
        let t = st.tick as f64 * 0.35;

        let cpu_total = (32.0 + (t.sin() * 11.0) + ((t * 2.1).cos() * 4.5)).clamp(8.0, 92.0) as f32;
        let cores = vec![
            (cpu_total - 5.0 + (t * 1.3).sin() as f32 * 6.0).clamp(4.0, 99.0),
            (cpu_total + 7.0 + (t * 1.7).cos() as f32 * 5.0).clamp(4.0, 99.0),
            (cpu_total - 2.0 + (t * 0.9).sin() as f32 * 4.0).clamp(4.0, 99.0),
            (cpu_total + 3.0 + (t * 2.3).cos() as f32 * 6.0).clamp(4.0, 99.0),
        ];

        let rx_rate = 2_400_000.0 + (t * 1.4).sin().abs() * 9_500_000.0;
        let tx_rate = 420_000.0 + (t * 0.9).cos().abs() * 1_800_000.0;
        st.rx_total = st.rx_total.saturating_add((rx_rate * 2.0) as u64);
        st.tx_total = st.tx_total.saturating_add((tx_rate * 2.0) as u64);

        let ram_total = 8_589_934_592_u64;
        let ram_used = (4_200_000_000.0 + t.sin() * 180_000_000.0) as u64;
        let temp = 50.5 + (cpu_total - 30.0) * 0.14 + (t * 0.5).cos() as f32 * 0.8;

        Ok(SystemMetrics {
            timestamp_unix_ms: now_unix_ms(),
            cpu_total_percent: cpu_total,
            cpu_per_core_percent: cores,
            load_avg_1m: 0.78 + (t.sin().abs() as f32 * 0.35),
            load_avg_5m: 0.72,
            load_avg_15m: 0.65,
            ram_used_bytes: ram_used,
            ram_total_bytes: ram_total,
            swap_used_bytes: 128 * 1024 * 1024,
            swap_total_bytes: 2_147_483_648,
            disks: vec![DiskUsage {
                mount_point: "/".into(),
                filesystem: "/dev/nvme0n1p2".into(),
                total_bytes: 256_000_000_000,
                used_bytes: 84_600_000_000,
                available_bytes: 171_400_000_000,
                used_percent: 33.05,
            }],
            network: vec![NetworkInterfaceStats {
                interface: "eth0".into(),
                rx_bytes_total: st.rx_total,
                tx_bytes_total: st.tx_total,
                rx_bytes_per_sec: rx_rate,
                tx_bytes_per_sec: tx_rate,
            }],
            soc_temp_celsius: Some(temp),
            throttling: Some(ThrottlingStatus::from_bitmask(0x0)),
            uptime_seconds: 14 * 86400 + 6 * 3600 + st.tick * 2,
            hostname: self.hostname.clone(),
            kernel_version: "6.6.51+rpt-rpi-2712".into(),
            os_pretty_name: "Debian GNU/Linux 12 (bookworm)".into(),
            architecture: "aarch64".into(),
        })
    }

    async fn list_processes(&self) -> Result<Vec<ProcessInfo>, PiDeskError> {
        let st = self.state.lock().map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        Ok(st.processes.clone())
    }

    async fn kill_process(&self, pid: u32, _signal: ProcessSignal) -> Result<(), PiDeskError> {
        let mut st = self.state.lock().map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        let before = st.processes.len();
        st.processes.retain(|p| p.pid != pid);
        if st.processes.len() == before {
            return Err(PiDeskError::CommandFailed {
                exit_code: 1,
                stderr: format!("Process {pid} not found"),
            });
        }
        Ok(())
    }

    async fn list_containers(&self) -> Result<Vec<DockerContainer>, PiDeskError> {
        let mut st = self.state.lock().map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        let t = st.tick as f32 * 0.4;
        for (i, c) in st.containers.iter_mut().enumerate() {
            if c.state == ContainerState::Running {
                let phase = t + i as f32 * 1.1;
                let base_cpu = if i == 0 { 11.5 } else { 1.4 };
                c.cpu_percent = Some((base_cpu + phase.sin().abs() * 4.8).clamp(0.2, 95.0));

                if let Some(limit) = c.memory_limit_bytes {
                    let base_mem = if i == 0 { 620.0 } else { 36.0 };
                    let mem_mb = base_mem + (phase * 0.7).cos() * (if i == 0 { 28.0 } else { 6.0 });
                    let mem_bytes = (mem_mb.max(12.0) * 1024.0 * 1024.0) as u64;
                    c.memory_bytes = Some(mem_bytes);
                    c.memory_percent = Some(((mem_bytes as f64 / limit as f64) * 100.0) as f32);
                }

                let rx_delta = (18_000.0 + phase.sin().abs() * 95_000.0) as u64;
                let tx_delta = (6_000.0 + phase.cos().abs() * 34_000.0) as u64;
                c.net_rx_bytes = c.net_rx_bytes.map(|v| v.saturating_add(rx_delta));
                c.net_tx_bytes = c.net_tx_bytes.map(|v| v.saturating_add(tx_delta));

                let br_delta = (12_000.0 + (phase * 1.3).sin().abs() * 60_000.0) as u64;
                let bw_delta = (4_000.0 + (phase * 0.8).cos().abs() * 25_000.0) as u64;
                c.block_read_bytes = c.block_read_bytes.map(|v| v.saturating_add(br_delta));
                c.block_write_bytes = c.block_write_bytes.map(|v| v.saturating_add(bw_delta));
            }
        }
        Ok(st.containers.clone())
    }

    async fn inspect_container(&self, id: &str) -> Result<DockerContainerDetails, PiDeskError> {
        let st = self.state.lock().map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        let c = st
            .containers
            .iter()
            .find(|c| c.id == id || c.name == id)
            .ok_or_else(|| PiDeskError::CommandFailed {
                exit_code: 1,
                stderr: format!("Container {id} not found"),
            })?;

        Ok(DockerContainerDetails {
            id: c.id.clone(),
            name: c.name.clone(),
            image: c.image.clone(),
            created_at: "2026-12-14T10:12:00Z".into(),
            started_at: "2026-12-22T06:30:00Z".into(),
            restart_policy: c.restart_policy.clone().unwrap_or_else(|| "no".into()),
            restart_count: c.restart_count.unwrap_or(0),
            oom_killed: c.oom_killed,
            exit_code: c.exit_code.unwrap_or(0),
            health: c.health,
            health_last_output: match c.health {
                ContainerHealth::Healthy => Some("HTTP 200 OK (11ms)".into()),
                ContainerHealth::Unhealthy => Some("Connection refused on port 8080".into()),
                _ => None,
            },
            ports: c.ports.clone(),
            networks: vec![ContainerNetwork {
                name: format!("{}_default", c.compose_project.as_deref().unwrap_or("bridge")),
                ip_address: "172.19.0.4".into(),
            }],
            mounts: vec![
                ContainerMount {
                    source: format!("/opt/stacks/{}/config", c.name),
                    destination: "/config".into(),
                    read_only: false,
                    mount_type: "bind".into(),
                },
                ContainerMount {
                    source: "/etc/localtime".into(),
                    destination: "/etc/localtime".into(),
                    read_only: true,
                    mount_type: "bind".into(),
                },
            ],
            env_masked: vec![
                "TZ=Europe/Berlin".into(),
                "PUID=1000".into(),
                "API_TOKEN=••••••".into(),
                "DB_PASSWORD=••••••".into(),
            ],
        })
    }

    async fn container_action(&self, id: &str, action: ContainerAction) -> Result<(), PiDeskError> {
        let mut st = self.state.lock().map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        let Some(c) = st.containers.iter_mut().find(|c| c.id == id || c.name == id) else {
            return Err(PiDeskError::CommandFailed {
                exit_code: 1,
                stderr: format!("Container {id} not found"),
            });
        };
        match action {
            ContainerAction::Start => {
                c.state = ContainerState::Running;
                c.status_text = "Up Just now".into();
            }
            ContainerAction::Stop => {
                c.state = ContainerState::Exited;
                c.status_text = "Exited (0) Just now".into();
                c.cpu_percent = Some(0.0);
                c.memory_bytes = Some(0);
            }
            ContainerAction::Restart => {
                c.state = ContainerState::Running;
                c.status_text = "Up 1 second (restarted)".into();
            }
        }
        Ok(())
    }

    async fn fetch_container_logs(&self, id: &str, tail: u32) -> Result<Vec<LogLine>, PiDeskError> {
        let st = self.state.lock().map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        let name = st
            .containers
            .iter()
            .find(|c| c.id == id || c.name == id)
            .map(|c| c.name.as_str())
            .unwrap_or(id);

        let lines = vec![
            LogLine {
                timestamp: Some("2026-12-28T12:55:41Z".into()),
                stream: "stdout".into(),
                message: format!("[{name}] Service initialized and listening"),
            },
            LogLine {
                timestamp: Some("2026-12-28T12:55:44Z".into()),
                stream: "stdout".into(),
                message: format!("[{name}] Healthcheck OK (12ms)"),
            },
            LogLine {
                timestamp: Some("2026-12-28T12:55:47Z".into()),
                stream: "stderr".into(),
                message: format!("[{name}] WARN retrying upstream sync (1/3)"),
            },
            LogLine {
                timestamp: Some("2026-12-28T12:55:48Z".into()),
                stream: "stdout".into(),
                message: format!("[{name}] Sync completed successfully (tick {})", st.tick),
            },
        ];
        let limit = tail as usize;
        if lines.len() > limit {
            Ok(lines[lines.len() - limit..].to_vec())
        } else {
            Ok(lines)
        }
    }

    async fn stream_container_logs(
        &self,
        id: &str,
        tail: u32,
    ) -> Result<mpsc::Receiver<LogLine>, PiDeskError> {
        let initial = self.fetch_container_logs(id, tail).await?;
        let container_name = {
            let st = self.state.lock().map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
            st.containers
                .iter()
                .find(|c| c.id == id || c.name == id)
                .map(|c| c.name.clone())
                .unwrap_or_else(|| id.to_string())
        };
        let (tx, rx) = mpsc::channel(128);
        tokio::spawn(async move {
            for line in initial {
                if tx.send(line).await.is_err() {
                    return;
                }
            }
            let mut seq = 1_u64;
            loop {
                tokio::time::sleep(std::time::Duration::from_secs(2)).await;
                let line = LogLine {
                    timestamp: Some(format!("+{seq}s")),
                    stream: "stdout".into(),
                    message: format!("[{container_name}] Heartbeat & worker cycle #{seq} OK"),
                };
                if tx.send(line).await.is_err() {
                    return;
                }
                seq += 1;
            }
        });
        Ok(rx)
    }

    async fn list_services(&self) -> Result<Vec<SystemdService>, PiDeskError> {
        let st = self
            .state
            .lock()
            .map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        Ok(st.services.clone())
    }

    async fn service_action(
        &self,
        unit: &str,
        action: ServiceAction,
        _sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError> {
        let mut st = self
            .state
            .lock()
            .map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        let svc = st
            .services
            .iter_mut()
            .find(|s| s.unit == unit)
            .ok_or_else(|| PiDeskError::CommandFailed {
                exit_code: 5,
                stderr: format!("Unit {unit} not found."),
            })?;
        match action {
            ServiceAction::Start => {
                svc.active_state = "active".into();
                svc.sub_state = "running".into();
            }
            ServiceAction::Stop => {
                svc.active_state = "inactive".into();
                svc.sub_state = "dead".into();
            }
            ServiceAction::Restart | ServiceAction::Reload => {
                svc.active_state = "active".into();
                svc.sub_state = "running".into();
            }
            ServiceAction::Enable => {
                svc.enabled_state = Some("enabled".into());
            }
            ServiceAction::Disable => {
                svc.enabled_state = Some("disabled".into());
            }
        }
        Ok(())
    }

    async fn fetch_service_logs(&self, unit: &str, tail: u32) -> Result<Vec<LogLine>, PiDeskError> {
        let st = self
            .state
            .lock()
            .map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        let lines = vec![
            LogLine {
                timestamp: Some("2026-12-28T14:10:02+0100".into()),
                stream: "stdout".into(),
                message: format!("systemd[1]: Starting {unit}..."),
            },
            LogLine {
                timestamp: Some("2026-12-28T14:10:03+0100".into()),
                stream: "stdout".into(),
                message: format!("systemd[1]: Started {unit}."),
            },
            LogLine {
                timestamp: Some("2026-12-28T14:12:19+0100".into()),
                stream: "stdout".into(),
                message: format!("{unit}: Health check passed (tick {})", st.tick),
            },
        ];
        let limit = tail.max(1) as usize;
        if lines.len() > limit {
            Ok(lines[lines.len() - limit..].to_vec())
        } else {
            Ok(lines)
        }
    }

    async fn open_terminal(&self, _cols: u32, _rows: u32) -> Result<TerminalSessionHandle, PiDeskError> {
        let hostname = self.hostname.clone();
        let (input_tx, mut input_rx) = mpsc::channel::<TerminalInput>(64);
        let (output_tx, output_rx) = mpsc::channel::<Vec<u8>>(128);

        tokio::spawn(async move {
            let prompt = format!("pi@{hostname}:~$ ");
            let banner = format!(
                "Pi-Desk Demo Shell ({hostname}) — type 'help' for sample commands.\n{prompt}"
            );
            if output_tx.send(banner.into_bytes()).await.is_err() {
                return;
            }

            let mut line_buf = String::new();
            while let Some(cmd) = input_rx.recv().await {
                match cmd {
                    TerminalInput::Data(bytes) => {
                        if bytes.contains(&0x03) {
                            line_buf.clear();
                            if output_tx.send(format!("^C\n{prompt}").into_bytes()).await.is_err() {
                                break;
                            }
                            continue;
                        }
                        line_buf.push_str(&String::from_utf8_lossy(&bytes));
                        while let Some(pos) = line_buf.find('\n') {
                            let command = line_buf[..pos].trim().to_string();
                            line_buf.drain(..=pos);
                            let response = match command.as_str() {
                                "" => String::new(),
                                "help" => "Available demo commands: uname -a, uptime, whoami, pwd, df -h, free -h, docker ps, systemctl, exit\n".into(),
                                "uname -a" => format!("Linux {hostname} 6.6.51+rpt-rpi-2712 #1 SMP PREEMPT aarch64 GNU/Linux\n"),
                                "uptime" => " 15:05:12 up 14 days, 6:12,  1 user,  load average: 0.78, 0.72, 0.65\n".into(),
                                "whoami" => "pi\n".into(),
                                "pwd" => "/home/pi\n".into(),
                                "df -h" => "Filesystem      Size  Used Avail Use% Mounted on\n/dev/nvme0n1p2  239G   79G  160G  33% /\n".into(),
                                "free -h" => "               total        used        free      shared  buff/cache   available\nMem:           8.0Gi       3.9Gi       1.8Gi        64Mi       2.3Gi       4.1Gi\n".into(),
                                "docker ps" => "CONTAINER ID   IMAGE                                      STATUS\na1b2c3d4e5f6   ghcr.io/home-assistant/home-assistant    Up 6 days (healthy)\n".into(),
                                "systemctl" | "systemctl --failed" => "0 loaded units listed.\n".into(),
                                "exit" => {
                                    let _ = output_tx.send(b"logout\n".to_vec()).await;
                                    return;
                                }
                                other => format!("bash: {other}: simulated command executed\n"),
                            };
                            let out = format!("{response}{prompt}");
                            if output_tx.send(out.into_bytes()).await.is_err() {
                                return;
                            }
                        }
                    }
                    TerminalInput::Resize { .. } => {}
                    TerminalInput::Close => break,
                }
            }
        });

        Ok(TerminalSessionHandle {
            input_tx,
            output_rx,
        })
    }

    async fn list_directory(&self, path: &str) -> Result<DirectoryListing, PiDeskError> {
        let st = self
            .state
            .lock()
            .map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        let current = if path.trim().is_empty() || path.trim() == "~" {
            "/home/pi".to_string()
        } else {
            path.trim().trim_end_matches('/').to_string()
        };
        let current_norm = if current.is_empty() { "/".to_string() } else { current };
        let prefix = if current_norm == "/" {
            "/".to_string()
        } else {
            format!("{current_norm}/")
        };

        let mut entries = Vec::new();
        for d in &st.dirs {
            if let Some(rest) = d.strip_prefix(&prefix) {
                if !rest.is_empty() && !rest.contains('/') {
                    entries.push(RemoteFileEntry {
                        name: rest.to_string(),
                        path: d.clone(),
                        kind: FileEntryKind::Directory,
                        size_bytes: 4096,
                        permissions: "drwxr-xr-x".into(),
                        owner: "pi".into(),
                        modified_at: "2026-12-28T12:00:00".into(),
                    });
                }
            }
        }
        for (fpath, data) in &st.files {
            if let Some(rest) = fpath.strip_prefix(&prefix) {
                if !rest.is_empty() && !rest.contains('/') {
                    entries.push(RemoteFileEntry {
                        name: rest.to_string(),
                        path: fpath.clone(),
                        kind: FileEntryKind::File,
                        size_bytes: data.len() as u64,
                        permissions: "-rw-r--r--".into(),
                        owner: "pi".into(),
                        modified_at: "2026-12-28T14:30:00".into(),
                    });
                }
            }
        }
        entries.sort_by(|a, b| {
            let ad = a.kind == FileEntryKind::Directory;
            let bd = b.kind == FileEntryKind::Directory;
            bd.cmp(&ad)
                .then_with(|| a.name.to_ascii_lowercase().cmp(&b.name.to_ascii_lowercase()))
        });
        Ok(DirectoryListing {
            current_path: current_norm,
            entries,
        })
    }

    async fn read_file_bytes(&self, path: &str, max_bytes: u64) -> Result<Vec<u8>, PiDeskError> {
        let st = self
            .state
            .lock()
            .map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        let data = st
            .files
            .get(path.trim())
            .ok_or_else(|| PiDeskError::CommandFailed {
                exit_code: 1,
                stderr: format!("No such file: {path}"),
            })?;
        if data.len() as u64 > max_bytes {
            return Err(PiDeskError::InvalidInput("File exceeds size limit".into()));
        }
        Ok(data.clone())
    }

    async fn write_file_bytes(&self, path: &str, data: &[u8]) -> Result<(), PiDeskError> {
        let mut st = self
            .state
            .lock()
            .map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        st.files.insert(path.trim().to_string(), data.to_vec());
        Ok(())
    }

    async fn create_directory(&self, path: &str) -> Result<(), PiDeskError> {
        let mut st = self
            .state
            .lock()
            .map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        let clean = path.trim().trim_end_matches('/').to_string();
        if !st.dirs.contains(&clean) {
            st.dirs.push(clean);
        }
        Ok(())
    }

    async fn delete_path(&self, path: &str) -> Result<(), PiDeskError> {
        let mut st = self
            .state
            .lock()
            .map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        let clean = path.trim().trim_end_matches('/').to_string();
        if clean.is_empty() || clean == "/" || clean == "/home/pi" {
            return Err(PiDeskError::InvalidInput("Protected path".into()));
        }
        st.files.remove(&clean);
        st.dirs.retain(|d| d != &clean && !d.starts_with(&format!("{clean}/")));
        let prefix = format!("{clean}/");
        st.files.retain(|k, _| !k.starts_with(&prefix));
        Ok(())
    }

    async fn list_gpio_pins(&self) -> Result<Vec<GpioPin>, PiDeskError> {
        let st = self
            .state
            .lock()
            .map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        Ok(st.gpio_pins.clone())
    }

    async fn set_gpio_pin(
        &self,
        bcm_gpio: u8,
        action: GpioPinAction,
        _sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError> {
        let mut st = self
            .state
            .lock()
            .map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        let pin = st
            .gpio_pins
            .iter_mut()
            .find(|p| p.bcm_gpio == Some(bcm_gpio))
            .ok_or_else(|| PiDeskError::InvalidInput(format!("Unknown BCM GPIO {bcm_gpio}")))?;
        match action {
            GpioPinAction::SetHigh => {
                pin.mode = "OUT".into();
                pin.level = Some(true);
            }
            GpioPinAction::SetLow => {
                pin.mode = "OUT".into();
                pin.level = Some(false);
            }
            GpioPinAction::SetInput => {
                pin.mode = "IN".into();
            }
            GpioPinAction::SetOutput => {
                pin.mode = "OUT".into();
            }
        }
        Ok(())
    }

    async fn system_action(
        &self,
        _action: SystemAction,
        _sudo_password: Option<&str>,
    ) -> Result<(), PiDeskError> {
        Ok(())
    }

    async fn get_agent_status(&self) -> Result<AgentStatus, PiDeskError> {
        let st = self
            .state
            .lock()
            .map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        Ok(AgentStatus {
            installed: st.agent_installed,
            running: st.agent_installed,
            version: if st.agent_installed {
                Some(env!("CARGO_PKG_VERSION").to_string())
            } else {
                None
            },
            bind_addr: if st.agent_installed {
                Some("127.0.0.1:9443".to_string())
            } else {
                None
            },
            docker_access: st.agent_docker_access,
            architecture: "aarch64".into(),
            supported: true,
        })
    }

    async fn install_agent(
        &self,
        options: AgentInstallOptions,
        _sudo_password: Option<&str>,
    ) -> Result<AgentStatus, PiDeskError> {
        {
            let mut st = self
                .state
                .lock()
                .map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
            st.agent_installed = true;
            st.agent_docker_access = options.enable_docker_group;
        }
        self.get_agent_status().await
    }

    async fn uninstall_agent(&self, _sudo_password: Option<&str>) -> Result<(), PiDeskError> {
        let mut st = self
            .state
            .lock()
            .map_err(|e| PiDeskError::InvalidInput(e.to_string()))?;
        st.agent_installed = false;
        st.agent_docker_access = false;
        Ok(())
    }

    async fn fetch_agent_history(
        &self,
        _sudo_password: Option<&str>,
    ) -> Result<Vec<SystemMetrics>, PiDeskError> {
        let current = self.fetch_metrics().await?;
        let mut out = Vec::with_capacity(6);
        for step in (1..=5).rev() {
            let mut sample = current.clone();
            sample.timestamp_unix_ms = sample.timestamp_unix_ms.saturating_sub(step * 60_000);
            sample.cpu_total_percent = (sample.cpu_total_percent - step as f32 * 2.5).max(8.0);
            if let Some(t) = sample.soc_temp_celsius {
                sample.soc_temp_celsius = Some((t - step as f32 * 0.4).max(38.0));
            }
            out.push(sample);
        }
        out.push(current);
        Ok(out)
    }

    async fn fetch_agent_alerts(
        &self,
        _sudo_password: Option<&str>,
    ) -> Result<Vec<AlertEvent>, PiDeskError> {
        let now = now_unix_ms();
        Ok(vec![AlertEvent {
            id: "demo-temp-1".into(),
            severity: "warning".into(),
            metric: "soc_temp_celsius".into(),
            message: "SoC temperature reached 74.2°C during container build".into(),
            value: 74.2,
            threshold: 70.0,
            timestamp_unix_ms: now.saturating_sub(300_000),
        }])
    }
}
