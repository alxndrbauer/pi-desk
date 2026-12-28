use pidesk_domain::{
    AuthMethod, ConnectionMode, ContainerHealth, ContainerMount, ContainerNetwork, ContainerState,
    DirectoryListing, DiskUsage, DockerContainer, DockerContainerDetails, FileEntryKind, GpioPin,
    HostProfile, LogLine, NetworkInterfaceStats, PiDeskError, ProcessInfo, RemoteFileEntry,
    SystemdService, ThrottlingStatus,
};
use serde::Deserialize;
use std::collections::HashMap;

/// Raw CPU jiffy counters from `/proc/stat`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CpuTimes {
    pub label: String,
    pub total: u64,
    pub idle: u64,
}

/// Parses `cpu` and `cpuN` lines from `/proc/stat`.
pub fn parse_proc_stat(input: &str) -> Result<Vec<CpuTimes>, PiDeskError> {
    let mut out = Vec::new();
    for line in input.lines() {
        let trimmed = line.trim();
        if !trimmed.starts_with("cpu") {
            continue;
        }
        let mut parts = trimmed.split_whitespace();
        let Some(label) = parts.next() else {
            continue;
        };
        if label != "cpu" && !label.strip_prefix("cpu").is_some_and(|s| s.chars().all(|c| c.is_ascii_digit())) {
            continue;
        }
        let nums: Vec<u64> = parts
            .filter_map(|p| p.parse::<u64>().ok())
            .collect();
        if nums.len() < 4 {
            continue;
        }
        let idle = nums[3].saturating_add(nums.get(4).copied().unwrap_or(0));
        let total: u64 = nums.iter().copied().sum();
        out.push(CpuTimes {
            label: label.to_string(),
            total,
            idle,
        });
    }
    if out.is_empty() {
        return Err(PiDeskError::ParseError("No CPU lines found in /proc/stat".into()));
    }
    Ok(out)
}

/// Computes CPU usage percentages (total + per-core) between two `/proc/stat` snapshots.
pub fn compute_cpu_usage(prev: &[CpuTimes], curr: &[CpuTimes]) -> (f32, Vec<f32>) {
    let prev_map: HashMap<&str, &CpuTimes> = prev.iter().map(|c| (c.label.as_str(), c)).collect();
    let mut total_pct = 0.0_f32;
    let mut cores = Vec::new();

    for c in curr {
        let pct = if let Some(p) = prev_map.get(c.label.as_str()) {
            let d_total = c.total.saturating_sub(p.total);
            let d_idle = c.idle.saturating_sub(p.idle);
            if d_total == 0 {
                0.0
            } else {
                let active = d_total.saturating_sub(d_idle) as f64;
                ((active / d_total as f64) * 100.0).clamp(0.0, 100.0) as f32
            }
        } else {
            0.0
        };

        if c.label == "cpu" {
            total_pct = pct;
        } else {
            cores.push(pct);
        }
    }

    (total_pct, cores)
}

/// Parsed memory counters in bytes.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MemoryInfo {
    pub ram_total_bytes: u64,
    pub ram_used_bytes: u64,
    pub swap_total_bytes: u64,
    pub swap_used_bytes: u64,
}

/// Parses `/proc/meminfo` (using `MemAvailable` when present).
pub fn parse_meminfo(input: &str) -> Result<MemoryInfo, PiDeskError> {
    let mut mem_total_kb: Option<u64> = None;
    let mut mem_avail_kb: Option<u64> = None;
    let mut mem_free_kb: Option<u64> = None;
    let mut swap_total_kb: u64 = 0;
    let mut swap_free_kb: u64 = 0;

    for line in input.lines() {
        let mut parts = line.split_whitespace();
        let Some(key) = parts.next() else { continue };
        let Some(val_str) = parts.next() else { continue };
        let Ok(val) = val_str.parse::<u64>() else { continue };
        match key {
            "MemTotal:" => mem_total_kb = Some(val),
            "MemAvailable:" => mem_avail_kb = Some(val),
            "MemFree:" => mem_free_kb = Some(val),
            "SwapTotal:" => swap_total_kb = val,
            "SwapFree:" => swap_free_kb = val,
            _ => {}
        }
    }

    let total_kb = mem_total_kb.ok_or_else(|| PiDeskError::ParseError("Missing MemTotal".into()))?;
    let avail_kb = mem_avail_kb.or(mem_free_kb).unwrap_or(0);
    let used_kb = total_kb.saturating_sub(avail_kb);
    let swap_used_kb = swap_total_kb.saturating_sub(swap_free_kb);

    Ok(MemoryInfo {
        ram_total_bytes: total_kb * 1024,
        ram_used_bytes: used_kb * 1024,
        swap_total_bytes: swap_total_kb * 1024,
        swap_used_bytes: swap_used_kb * 1024,
    })
}

/// Parses `/proc/loadavg` returning `(1m, 5m, 15m)`.
pub fn parse_loadavg(input: &str) -> Result<(f32, f32, f32), PiDeskError> {
    let mut parts = input.split_whitespace();
    let l1 = parts
        .next()
        .and_then(|s| s.parse::<f32>().ok())
        .ok_or_else(|| PiDeskError::ParseError("Invalid loadavg 1m".into()))?;
    let l5 = parts
        .next()
        .and_then(|s| s.parse::<f32>().ok())
        .ok_or_else(|| PiDeskError::ParseError("Invalid loadavg 5m".into()))?;
    let l15 = parts
        .next()
        .and_then(|s| s.parse::<f32>().ok())
        .ok_or_else(|| PiDeskError::ParseError("Invalid loadavg 15m".into()))?;
    Ok((l1, l5, l15))
}

/// Parses `df -PB1` output into [`DiskUsage`] entries (filtering pseudo-filesystems).
pub fn parse_df_bytes(input: &str) -> Vec<DiskUsage> {
    let mut disks = Vec::new();
    for line in input.lines().skip(1) {
        let cols: Vec<&str> = line.split_whitespace().collect();
        if cols.len() < 6 {
            continue;
        }
        let fs = cols[0];
        if fs.starts_with("tmpfs") || fs.starts_with("devtmpfs") || fs == "udev" || fs == "overlay" {
            continue;
        }
        let Ok(total) = cols[1].parse::<u64>() else { continue };
        let Ok(used) = cols[2].parse::<u64>() else { continue };
        let Ok(avail) = cols[3].parse::<u64>() else { continue };
        if total == 0 {
            continue;
        }
        let mount = cols[5..].join(" ");
        let used_percent = ((used as f64 / total as f64) * 100.0).clamp(0.0, 100.0) as f32;
        disks.push(DiskUsage {
            mount_point: mount,
            filesystem: fs.to_string(),
            total_bytes: total,
            used_bytes: used,
            available_bytes: avail,
            used_percent,
        });
    }
    disks
}

/// Raw byte counters per network interface from `/proc/net/dev`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NetCounters {
    pub interface: String,
    pub rx_bytes: u64,
    pub tx_bytes: u64,
}

/// Parses `/proc/net/dev` skipping loopback (`lo`).
pub fn parse_proc_net_dev(input: &str) -> Vec<NetCounters> {
    let mut out = Vec::new();
    for line in input.lines() {
        let Some((iface_part, rest)) = line.split_once(':') else {
            continue;
        };
        let iface = iface_part.trim();
        if iface == "lo" || iface.is_empty() {
            continue;
        }
        let nums: Vec<u64> = rest
            .split_whitespace()
            .filter_map(|s| s.parse::<u64>().ok())
            .collect();
        if nums.len() < 9 {
            continue;
        }
        out.push(NetCounters {
            interface: iface.to_string(),
            rx_bytes: nums[0],
            tx_bytes: nums[8],
        });
    }
    out
}

/// Computes RX/TX throughput in bytes/sec between two `/proc/net/dev` snapshots.
pub fn compute_network_stats(
    prev: &[NetCounters],
    curr: &[NetCounters],
    elapsed_secs: f64,
) -> Vec<NetworkInterfaceStats> {
    let prev_map: HashMap<&str, &NetCounters> =
        prev.iter().map(|n| (n.interface.as_str(), n)).collect();
    let dt = elapsed_secs.max(0.001);

    curr.iter()
        .map(|c| {
            let (rx_ps, tx_ps) = if let Some(p) = prev_map.get(c.interface.as_str()) {
                (
                    c.rx_bytes.saturating_sub(p.rx_bytes) as f64 / dt,
                    c.tx_bytes.saturating_sub(p.tx_bytes) as f64 / dt,
                )
            } else {
                (0.0, 0.0)
            };
            NetworkInterfaceStats {
                interface: c.interface.clone(),
                rx_bytes_total: c.rx_bytes,
                tx_bytes_total: c.tx_bytes,
                rx_bytes_per_sec: rx_ps,
                tx_bytes_per_sec: tx_ps,
            }
        })
        .collect()
}

/// Parses `/sys/class/thermal/thermal_zone0/temp` (millicelsius) into Celsius.
pub fn parse_thermal_millicelsius(input: &str) -> Option<f32> {
    let trimmed = input.trim();
    if trimmed.is_empty() {
        return None;
    }
    trimmed.parse::<f32>().ok().map(|mc| mc / 1000.0)
}

/// Parses `vcgencmd get_throttled` output such as `throttled=0x50005`.
pub fn parse_vcgencmd_throttled(input: &str) -> Option<ThrottlingStatus> {
    let trimmed = input.trim();
    let hex_str = trimmed
        .strip_prefix("throttled=")
        .unwrap_or(trimmed)
        .trim();
    let hex_digits = hex_str
        .strip_prefix("0x")
        .or_else(|| hex_str.strip_prefix("0X"))?;
    u32::from_str_radix(hex_digits, 16)
        .ok()
        .map(ThrottlingStatus::from_bitmask)
}

/// Parses `ps -eo pid,user:20,pcpu,rss,pmem,stat,args --no-headers`.
pub fn parse_ps_output(input: &str) -> Vec<ProcessInfo> {
    let mut processes = Vec::new();
    for line in input.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let parts: Vec<&str> = trimmed.split_whitespace().collect();
        if parts.len() < 7 {
            continue;
        }
        let Ok(pid) = parts[0].parse::<u32>() else { continue };
        let user = parts[1].to_string();
        let Ok(cpu_percent) = parts[2].parse::<f32>() else { continue };
        let Ok(rss_kb) = parts[3].parse::<u64>() else { continue };
        let Ok(memory_percent) = parts[4].parse::<f32>() else { continue };
        let state = parts[5].to_string();
        let command = parts[6..].join(" ");
        let name = command
            .split_whitespace()
            .next()
            .and_then(|bin| bin.rsplit('/').next())
            .unwrap_or(&command)
            .to_string();

        processes.push(ProcessInfo {
            pid,
            name,
            command,
            user,
            cpu_percent,
            memory_bytes: rss_kb * 1024,
            memory_percent,
            state,
        });
    }
    processes
}

#[derive(Debug, Deserialize)]
struct RawDockerPsLine {
    #[serde(rename = "ID")]
    id: String,
    #[serde(rename = "Names")]
    names: String,
    #[serde(rename = "Image")]
    image: String,
    #[serde(rename = "State")]
    state: String,
    #[serde(rename = "Status")]
    status: String,
    #[serde(rename = "Ports", default)]
    ports: String,
    #[serde(rename = "Labels", default)]
    labels: String,
}

/// Parses `docker ps -a --format '{{json .}}'` line-delimited JSON.
pub fn parse_docker_ps_json(input: &str) -> Vec<DockerContainer> {
    let mut containers = Vec::new();
    for line in input.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let Ok(raw) = serde_json::from_str::<RawDockerPsLine>(trimmed) else {
            continue;
        };
        let state = match raw.state.to_ascii_lowercase().as_str() {
            "running" => ContainerState::Running,
            "paused" => ContainerState::Paused,
            "restarting" => ContainerState::Restarting,
            "exited" => ContainerState::Exited,
            "dead" => ContainerState::Dead,
            "created" => ContainerState::Created,
            _ => ContainerState::Unknown,
        };
        let label_map: HashMap<&str, &str> = raw
            .labels
            .split(',')
            .filter_map(|kv| kv.split_once('='))
            .map(|(k, v)| (k.trim(), v.trim()))
            .collect();

        let compose_project = label_map
            .get("com.docker.compose.project")
            .filter(|v| !v.is_empty())
            .map(|v| (*v).to_string());
        let compose_service = label_map
            .get("com.docker.compose.service")
            .filter(|v| !v.is_empty())
            .map(|v| (*v).to_string());

        let status_lower = raw.status.to_ascii_lowercase();
        let health = if status_lower.contains("(healthy)") {
            ContainerHealth::Healthy
        } else if status_lower.contains("(unhealthy)") {
            ContainerHealth::Unhealthy
        } else if status_lower.contains("(health: starting)") {
            ContainerHealth::Starting
        } else {
            ContainerHealth::None
        };

        let ports = if raw.ports.trim().is_empty() {
            vec![]
        } else {
            raw.ports
                .split(',')
                .map(|p| p.trim().to_string())
                .filter(|p| !p.is_empty())
                .collect()
        };

        containers.push(DockerContainer {
            id: raw.id,
            name: raw.names,
            image: raw.image,
            state,
            status_text: raw.status,
            compose_project,
            compose_service,
            health,
            cpu_percent: None,
            memory_bytes: None,
            memory_limit_bytes: None,
            memory_percent: None,
            net_rx_bytes: None,
            net_tx_bytes: None,
            block_read_bytes: None,
            block_write_bytes: None,
            pids: None,
            restart_count: None,
            restart_policy: None,
            oom_killed: false,
            exit_code: None,
            ports,
        });
    }
    containers
}

/// Normalizes a Docker container ID to its 12-character short prefix for cross-command matching.
pub fn short_container_id(id: &str) -> String {
    let trimmed = id.trim();
    trimmed.chars().take(12).collect()
}

/// Parses human-readable Docker byte strings such as `620.5MiB`, `1.4GB`, `12.3kB`, or `0B`.
pub fn parse_human_bytes(input: &str) -> Option<u64> {
    let s = input.trim();
    if s.is_empty() || s == "--" {
        return None;
    }
    let idx = s
        .find(|c: char| !c.is_ascii_digit() && c != '.')
        .unwrap_or(s.len());
    let num: f64 = s[..idx].trim().parse().ok()?;
    let unit = s[idx..].trim();
    let mult: f64 = match unit {
        "" | "B" => 1.0,
        "kB" | "KB" => 1_000.0,
        "KiB" => 1024.0,
        "MB" => 1_000_000.0,
        "MiB" => 1024.0 * 1024.0,
        "GB" => 1_000_000_000.0,
        "GiB" => 1024.0 * 1024.0 * 1024.0,
        "TB" => 1_000_000_000_000.0,
        "TiB" => 1024.0 * 1024.0 * 1024.0 * 1024.0,
        _ => return None,
    };
    Some((num * mult).max(0.0) as u64)
}

fn parse_percent_str(input: &str) -> Option<f32> {
    let s = input.trim().trim_end_matches('%');
    if s.is_empty() || s == "--" {
        return None;
    }
    s.parse::<f32>().ok()
}

fn parse_io_pair(input: &str) -> (Option<u64>, Option<u64>) {
    let Some((left, right)) = input.split_once('/') else {
        return (None, None);
    };
    (parse_human_bytes(left), parse_human_bytes(right))
}

#[derive(Debug, Clone, PartialEq)]
pub struct DockerStatsEntry {
    pub cpu_percent: Option<f32>,
    pub memory_bytes: Option<u64>,
    pub memory_limit_bytes: Option<u64>,
    pub memory_percent: Option<f32>,
    pub net_rx_bytes: Option<u64>,
    pub net_tx_bytes: Option<u64>,
    pub block_read_bytes: Option<u64>,
    pub block_write_bytes: Option<u64>,
    pub pids: Option<u32>,
}

#[derive(Debug, Deserialize)]
struct RawDockerStatsLine {
    #[serde(rename = "ID")]
    id: String,
    #[serde(rename = "CPUPerc", default)]
    cpu_perc: String,
    #[serde(rename = "MemUsage", default)]
    mem_usage: String,
    #[serde(rename = "MemPerc", default)]
    mem_perc: String,
    #[serde(rename = "NetIO", default)]
    net_io: String,
    #[serde(rename = "BlockIO", default)]
    block_io: String,
    #[serde(rename = "PIDs", default)]
    pids: String,
}

/// Parses `docker stats --no-stream --format '{{json .}}'` keyed by 12-char container ID.
pub fn parse_docker_stats_json(input: &str) -> HashMap<String, DockerStatsEntry> {
    let mut map = HashMap::new();
    for line in input.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let Ok(raw) = serde_json::from_str::<RawDockerStatsLine>(trimmed) else {
            continue;
        };
        let (memory_bytes, memory_limit_bytes) = parse_io_pair(&raw.mem_usage);
        let (net_rx_bytes, net_tx_bytes) = parse_io_pair(&raw.net_io);
        let (block_read_bytes, block_write_bytes) = parse_io_pair(&raw.block_io);
        let pids = raw.pids.trim().parse::<u32>().ok();

        map.insert(
            short_container_id(&raw.id),
            DockerStatsEntry {
                cpu_percent: parse_percent_str(&raw.cpu_perc),
                memory_bytes,
                memory_limit_bytes,
                memory_percent: parse_percent_str(&raw.mem_perc),
                net_rx_bytes,
                net_tx_bytes,
                block_read_bytes,
                block_write_bytes,
                pids,
            },
        );
    }
    map
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DockerInspectSummary {
    pub restart_count: u32,
    pub restart_policy: String,
    pub oom_killed: bool,
    pub exit_code: i32,
    pub health: ContainerHealth,
}

pub fn parse_health_str(s: &str) -> ContainerHealth {
    match s.trim().to_ascii_lowercase().as_str() {
        "healthy" => ContainerHealth::Healthy,
        "unhealthy" => ContainerHealth::Unhealthy,
        "starting" => ContainerHealth::Starting,
        _ => ContainerHealth::None,
    }
}

/// Parses pipe-delimited `docker inspect` summary lines keyed by 12-char container ID.
pub fn parse_docker_inspect_summary(input: &str) -> HashMap<String, DockerInspectSummary> {
    let mut map = HashMap::new();
    for line in input.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let parts: Vec<&str> = trimmed.split('|').collect();
        if parts.len() < 6 {
            continue;
        }
        let id = short_container_id(parts[0]);
        let restart_count = parts[1].trim().parse::<u32>().unwrap_or(0);
        let restart_policy = parts[2].trim().to_string();
        let oom_killed = parts[3].trim().eq_ignore_ascii_case("true");
        let exit_code = parts[4].trim().parse::<i32>().unwrap_or(0);
        let health = parse_health_str(parts[5]);

        map.insert(
            id,
            DockerInspectSummary {
                restart_count,
                restart_policy,
                oom_killed,
                exit_code,
                health,
            },
        );
    }
    map
}

/// Masks sensitive environment variable values (keys containing SECRET, PASS, TOKEN, KEY, AUTH, etc.).
pub fn mask_env_var(entry: &str) -> String {
    let Some((key, val)) = entry.split_once('=') else {
        return entry.to_string();
    };
    let upper = key.to_ascii_uppercase();
    const SENSITIVE_PARTS: &[&str] = &[
        "SECRET",
        "PASS",
        "TOKEN",
        "KEY",
        "AUTH",
        "CREDENTIAL",
        "DSN",
        "PRIVATE",
    ];
    if SENSITIVE_PARTS.iter().any(|pat| upper.contains(pat)) && !val.is_empty() {
        format!("{key}=••••••")
    } else {
        entry.to_string()
    }
}

/// Parses full `docker inspect <id>` JSON array into [`DockerContainerDetails`].
pub fn parse_docker_inspect_detail_json(input: &str) -> Result<DockerContainerDetails, PiDeskError> {
    let arr: Vec<serde_json::Value> = serde_json::from_str(input)
        .map_err(|e| PiDeskError::ParseError(format!("Invalid docker inspect JSON: {e}")))?;
    let obj = arr
        .first()
        .ok_or_else(|| PiDeskError::ParseError("Empty docker inspect array".into()))?;

    let id = short_container_id(obj.get("Id").and_then(|v| v.as_str()).unwrap_or_default());
    let name = obj
        .get("Name")
        .and_then(|v| v.as_str())
        .unwrap_or_default()
        .trim_start_matches('/')
        .to_string();
    let image = obj
        .pointer("/Config/Image")
        .and_then(|v| v.as_str())
        .unwrap_or_default()
        .to_string();
    let created_at = obj
        .get("Created")
        .and_then(|v| v.as_str())
        .unwrap_or_default()
        .to_string();
    let started_at = obj
        .pointer("/State/StartedAt")
        .and_then(|v| v.as_str())
        .unwrap_or_default()
        .to_string();
    let restart_policy = obj
        .pointer("/HostConfig/RestartPolicy/Name")
        .and_then(|v| v.as_str())
        .unwrap_or("no")
        .to_string();
    let restart_count = obj
        .get("RestartCount")
        .and_then(|v| v.as_u64())
        .unwrap_or(0) as u32;
    let oom_killed = obj
        .pointer("/State/OOMKilled")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);
    let exit_code = obj
        .pointer("/State/ExitCode")
        .and_then(|v| v.as_i64())
        .unwrap_or(0) as i32;

    let health = obj
        .pointer("/State/Health/Status")
        .and_then(|v| v.as_str())
        .map(parse_health_str)
        .unwrap_or(ContainerHealth::None);

    let health_last_output = obj
        .pointer("/State/Health/Log")
        .and_then(|v| v.as_array())
        .and_then(|logs| logs.last())
        .and_then(|entry| entry.get("Output"))
        .and_then(|v| v.as_str())
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());

    let mut ports = Vec::new();
    if let Some(port_map) = obj.pointer("/NetworkSettings/Ports").and_then(|v| v.as_object()) {
        for (container_port, bindings) in port_map {
            if let Some(arr) = bindings.as_array() {
                for b in arr {
                    let host_ip = b.get("HostIp").and_then(|v| v.as_str()).unwrap_or("0.0.0.0");
                    let host_port = b.get("HostPort").and_then(|v| v.as_str()).unwrap_or("");
                    if !host_port.is_empty() {
                        ports.push(format!("{host_ip}:{host_port}->{container_port}"));
                    }
                }
            } else {
                ports.push(container_port.clone());
            }
        }
    }

    let mut networks = Vec::new();
    if let Some(net_map) = obj
        .pointer("/NetworkSettings/Networks")
        .and_then(|v| v.as_object())
    {
        for (net_name, net_val) in net_map {
            let ip = net_val
                .get("IPAddress")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            networks.push(ContainerNetwork {
                name: net_name.clone(),
                ip_address: ip,
            });
        }
    }

    let mut mounts = Vec::new();
    if let Some(mount_arr) = obj.get("Mounts").and_then(|v| v.as_array()) {
        for m in mount_arr {
            mounts.push(ContainerMount {
                source: m.get("Source").and_then(|v| v.as_str()).unwrap_or("").to_string(),
                destination: m
                    .get("Destination")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .to_string(),
                read_only: !m.get("RW").and_then(|v| v.as_bool()).unwrap_or(true),
                mount_type: m.get("Type").and_then(|v| v.as_str()).unwrap_or("bind").to_string(),
            });
        }
    }

    let env_masked = obj
        .pointer("/Config/Env")
        .and_then(|v| v.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(|v| v.as_str())
                .map(mask_env_var)
                .collect()
        })
        .unwrap_or_default();

    Ok(DockerContainerDetails {
        id,
        name,
        image,
        created_at,
        started_at,
        restart_policy,
        restart_count,
        oom_killed,
        exit_code,
        health,
        health_last_output,
        ports,
        networks,
        mounts,
        env_masked,
    })
}

#[derive(Debug, Clone)]
struct SshConfigBlock {
    aliases: Vec<String>,
    hostname: Option<String>,
    user: Option<String>,
    port: Option<u16>,
    identity_file: Option<String>,
}

fn parse_ssh_config_blocks(input: &str) -> Vec<SshConfigBlock> {
    let mut blocks: Vec<SshConfigBlock> = Vec::new();
    let mut current: Option<SshConfigBlock> = None;

    for raw_line in input.lines() {
        let line = raw_line.split('#').next().unwrap_or("").trim();
        if line.is_empty() {
            continue;
        }
        let mut parts = line.splitn(2, char::is_whitespace);
        let key = parts.next().unwrap_or("").trim().to_ascii_lowercase();
        let val = parts.next().unwrap_or("").trim();
        if val.is_empty() {
            continue;
        }

        if key == "host" {
            if let Some(b) = current.take() {
                blocks.push(b);
            }
            let aliases: Vec<String> = val.split_whitespace().map(str::to_string).collect();
            current = Some(SshConfigBlock {
                aliases,
                hostname: None,
                user: None,
                port: None,
                identity_file: None,
            });
        } else if let Some(b) = current.as_mut() {
            match key.as_str() {
                "hostname" => b.hostname = Some(val.to_string()),
                "user" => b.user = Some(val.to_string()),
                "port" => b.port = val.parse::<u16>().ok(),
                "identityfile" => {
                    if b.identity_file.is_none() {
                        b.identity_file = Some(val.to_string());
                    }
                }
                _ => {}
            }
        }
    }
    if let Some(b) = current {
        blocks.push(b);
    }
    blocks
}

fn ssh_pattern_matches(pattern: &str, text: &str) -> bool {
    let p: Vec<char> = pattern.to_ascii_lowercase().chars().collect();
    let t: Vec<char> = text.to_ascii_lowercase().chars().collect();
    let (mut pi, mut ti) = (0usize, 0usize);
    let (mut star_pi, mut star_ti) = (None, 0usize);

    while ti < t.len() {
        if pi < p.len() && (p[pi] == '?' || p[pi] == t[ti]) {
            pi += 1;
            ti += 1;
        } else if pi < p.len() && p[pi] == '*' {
            star_pi = Some(pi);
            pi += 1;
            star_ti = ti;
        } else if let Some(sp) = star_pi {
            pi = sp + 1;
            star_ti += 1;
            ti = star_ti;
        } else {
            return false;
        }
    }

    while pi < p.len() && p[pi] == '*' {
        pi += 1;
    }
    pi == p.len()
}

fn ssh_host_line_matches(aliases: &[String], target: &str) -> bool {
    let mut positive_match = false;
    for pat in aliases {
        if let Some(neg) = pat.strip_prefix('!') {
            if ssh_pattern_matches(neg, target) {
                return false;
            }
        } else if ssh_pattern_matches(pat, target) {
            positive_match = true;
        }
    }
    positive_match
}

fn is_concrete_ssh_alias(alias: &str) -> bool {
    !alias.contains('*') && !alias.contains('?') && !alias.starts_with('!')
}

fn resolve_fields_for_target(
    blocks: &[SshConfigBlock],
    target: &str,
) -> (Option<String>, Option<String>, Option<u16>, Option<String>, bool) {
    let mut hostname = None;
    let mut user = None;
    let mut port = None;
    let mut identity_file = None;
    let mut any_match = false;

    for b in blocks {
        if !ssh_host_line_matches(&b.aliases, target) {
            continue;
        }
        any_match = true;
        if hostname.is_none() {
            hostname = b.hostname.clone();
        }
        if user.is_none() {
            user = b.user.clone();
        }
        if port.is_none() {
            port = b.port;
        }
        if identity_file.is_none() {
            identity_file = b.identity_file.clone();
        }
    }

    (hostname, user, port, identity_file, any_match)
}

/// Parses an OpenSSH client config (`~/.ssh/config`) into [`HostProfile`] entries,
/// applying OpenSSH first-match-wins inheritance from wildcard blocks (such as `Host *`).
pub fn parse_ssh_config(input: &str) -> Vec<HostProfile> {
    let blocks = parse_ssh_config_blocks(input);
    let default_user = std::env::var("USER").unwrap_or_else(|_| "pi".into());
    let mut seen_aliases = std::collections::HashSet::new();
    let mut out = Vec::new();

    for b in &blocks {
        for alias in &b.aliases {
            if !is_concrete_ssh_alias(alias) {
                continue;
            }
            let key = alias.to_ascii_lowercase();
            if !seen_aliases.insert(key) {
                continue;
            }

            let (resolved_host, resolved_user, resolved_port, resolved_identity, _) =
                resolve_fields_for_target(&blocks, alias);
            let hostname = resolved_host.unwrap_or_else(|| alias.clone());
            let username = resolved_user.unwrap_or_else(|| default_user.clone());
            let port = resolved_port.unwrap_or(22);
            let auth_method = match resolved_identity {
                Some(path) => AuthMethod::SshKey {
                    key_path: Some(path),
                    has_passphrase: false,
                },
                None => AuthMethod::SshAgent,
            };

            out.push(HostProfile {
                id: format!("ssh-cfg-{alias}"),
                name: alias.clone(),
                hostname,
                port,
                username,
                mode: ConnectionMode::Ssh,
                auth_method,
                save_sudo_password: false,
            });
        }
    }
    out
}

/// Resolves SSH config settings for a given target hostname or IP, checking concrete host entries
/// first and falling back to matching wildcard blocks (such as `Host *`).
pub fn resolve_ssh_config_for_target(
    input: &str,
    hostname: &str,
    ip: Option<&str>,
) -> Option<HostProfile> {
    let entries = parse_ssh_config(input);
    let trimmed_host = hostname.trim();
    let stripped_local = trimmed_host
        .strip_suffix(".local")
        .or_else(|| trimmed_host.strip_suffix(".LOCAL"))
        .unwrap_or(trimmed_host);

    if let Some(matched) = entries.into_iter().find(|entry| {
        (!trimmed_host.is_empty() && entry.hostname.eq_ignore_ascii_case(trimmed_host))
            || ip.is_some_and(|ip_str| entry.hostname.eq_ignore_ascii_case(ip_str))
            || (!trimmed_host.is_empty() && entry.name.eq_ignore_ascii_case(trimmed_host))
            || (!stripped_local.is_empty() && entry.name.eq_ignore_ascii_case(stripped_local))
    }) {
        return Some(matched);
    }

    let blocks = parse_ssh_config_blocks(input);
    let mut targets: Vec<&str> = Vec::new();
    if !trimmed_host.is_empty() {
        targets.push(trimmed_host);
    }
    if let Some(ip_str) = ip {
        if !ip_str.trim().is_empty() {
            targets.push(ip_str.trim());
        }
    }
    if targets.is_empty() {
        targets.push("");
    }

    let mut resolved_user = None;
    let mut resolved_port = None;
    let mut resolved_identity = None;
    let mut any_match = false;

    for target in targets {
        let (_, user, port, identity, matched) = resolve_fields_for_target(&blocks, target);
        if matched {
            any_match = true;
            if resolved_user.is_none() {
                resolved_user = user;
            }
            if resolved_port.is_none() {
                resolved_port = port;
            }
            if resolved_identity.is_none() {
                resolved_identity = identity;
            }
        }
    }

    if !any_match {
        return None;
    }

    let default_user = std::env::var("USER").unwrap_or_else(|_| "pi".into());
    let display_host = if !trimmed_host.is_empty() {
        trimmed_host.to_string()
    } else {
        ip.unwrap_or("").trim().to_string()
    };
    let auth_method = match resolved_identity {
        Some(path) => AuthMethod::SshKey {
            key_path: Some(path),
            has_passphrase: false,
        },
        None => AuthMethod::SshAgent,
    };

    Some(HostProfile {
        id: format!("ssh-cfg-resolved-{display_host}"),
        name: display_host.clone(),
        hostname: display_host,
        port: resolved_port.unwrap_or(22),
        username: resolved_user.unwrap_or(default_user),
        mode: ConnectionMode::Ssh,
        auth_method,
        save_sudo_password: false,
    })
}

/// Parses `systemctl list-units --type=service --all --no-pager --no-legend --plain`
/// combined with `systemctl list-unit-files --type=service --no-pager --no-legend`.
pub fn parse_systemctl_units(units_output: &str, unit_files_output: &str) -> Vec<SystemdService> {
    let mut enabled_map: HashMap<String, String> = HashMap::new();
    for line in unit_files_output.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let mut parts = trimmed.split_whitespace();
        let Some(unit) = parts.next() else { continue };
        let Some(state) = parts.next() else { continue };
        enabled_map.insert(unit.to_string(), state.to_string());
    }

    let mut services = Vec::new();
    for line in units_output.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let mut iter = trimmed.split_whitespace();
        let Some(unit) = iter.next() else { continue };
        let Some(load_state) = iter.next() else { continue };
        let Some(active_state) = iter.next() else { continue };
        let Some(sub_state) = iter.next() else { continue };

        // Extract description after the 4th whitespace-delimited token from `trimmed`.
        let mut token_count = 0;
        let mut in_space = true;
        let mut desc_start = trimmed.len();
        for (idx, ch) in trimmed.char_indices() {
            if ch.is_whitespace() {
                if !in_space && token_count == 4 {
                    desc_start = idx;
                    break;
                }
                in_space = true;
            } else {
                if in_space {
                    token_count += 1;
                }
                in_space = false;
            }
        }
        let description = if desc_start < trimmed.len() {
            trimmed[desc_start..].trim().to_string()
        } else {
            String::new()
        };

        let enabled_state = enabled_map.get(unit).cloned();
        services.push(SystemdService {
            unit: unit.to_string(),
            load_state: load_state.to_string(),
            active_state: active_state.to_string(),
            sub_state: sub_state.to_string(),
            description,
            enabled_state,
        });
    }
    services
}

/// Parses `journalctl -u <unit> -n <tail> --no-pager -o short-iso` output into [`LogLine`] entries.
pub fn parse_journalctl_output(input: &str) -> Vec<LogLine> {
    input
        .lines()
        .filter(|l| !l.trim().is_empty())
        .map(|line| {
            let trimmed = line.trim_end();
            let (timestamp, message) = if let Some((ts, msg)) = trimmed.split_once(' ') {
                if ts.len() >= 19 && ts.contains('T') {
                    (Some(ts.to_string()), msg.trim_start().to_string())
                } else {
                    (None, trimmed.to_string())
                }
            } else {
                (None, trimmed.to_string())
            };

            let upper = message.to_ascii_uppercase();
            let stream = if upper.contains("ERROR")
                || upper.contains("FATAL")
                || upper.contains("FAILED")
                || upper.contains("CRIT")
            {
                "stderr".to_string()
            } else {
                "stdout".to_string()
            };

            LogLine {
                timestamp,
                stream,
                message,
            }
        })
        .collect()
}

/// Parses tab-delimited GNU `find -printf '%y\t%s\t%TY-%Tm-%TdT%TH:%TM:%TS\t%M\t%u\t%f\n'`
/// output into a sorted [`DirectoryListing`] (directories first, then case-insensitive name).
pub fn parse_find_directory_listing(current_path: &str, entries_output: &str) -> DirectoryListing {
    let base = if current_path.is_empty() {
        "/"
    } else if current_path == "/" {
        "/"
    } else {
        current_path.trim_end_matches('/')
    };

    let mut entries = Vec::new();
    for line in entries_output.lines() {
        let trimmed = line.trim_end();
        if trimmed.is_empty() {
            continue;
        }
        let cols: Vec<&str> = trimmed.splitn(6, '\t').collect();
        if cols.len() < 6 {
            continue;
        }
        let kind = match cols[0].trim() {
            "d" => FileEntryKind::Directory,
            "f" => FileEntryKind::File,
            "l" => FileEntryKind::Symlink,
            _ => FileEntryKind::Other,
        };
        let size_bytes = cols[1].trim().parse::<u64>().unwrap_or(0);
        let modified_at = cols[2]
            .split('.')
            .next()
            .unwrap_or(cols[2])
            .trim()
            .to_string();
        let permissions = cols[3].trim().to_string();
        let owner = cols[4].trim().to_string();
        let name = cols[5].trim().to_string();
        if name.is_empty() || name == "." || name == ".." {
            continue;
        }
        let path = if base == "/" {
            format!("/{name}")
        } else {
            format!("{base}/{name}")
        };
        entries.push(RemoteFileEntry {
            name,
            path,
            kind,
            size_bytes,
            permissions,
            owner,
            modified_at,
        });
    }

    entries.sort_by(|a, b| {
        let a_dir = a.kind == FileEntryKind::Directory;
        let b_dir = b.kind == FileEntryKind::Directory;
        b_dir
            .cmp(&a_dir)
            .then_with(|| a.name.to_ascii_lowercase().cmp(&b.name.to_ascii_lowercase()))
    });

    DirectoryListing {
        current_path: base.to_string(),
        entries,
    }
}

/// Canonical 40-pin Raspberry Pi physical header layout (pins 1..=40).
pub fn build_pi_40pin_header() -> Vec<GpioPin> {
    const LAYOUT: [(u8, Option<u8>, &str, &str); 40] = [
        (1, None, "3.3V", "PWR"),
        (2, None, "5V", "PWR"),
        (3, Some(2), "GPIO2 (SDA1)", "ALT"),
        (4, None, "5V", "PWR"),
        (5, Some(3), "GPIO3 (SCL1)", "ALT"),
        (6, None, "GND", "GND"),
        (7, Some(4), "GPIO4 (GPCLK0)", "IN"),
        (8, Some(14), "GPIO14 (TXD)", "ALT"),
        (9, None, "GND", "GND"),
        (10, Some(15), "GPIO15 (RXD)", "ALT"),
        (11, Some(17), "GPIO17", "IN"),
        (12, Some(18), "GPIO18 (PCM_CLK)", "IN"),
        (13, Some(27), "GPIO27", "IN"),
        (14, None, "GND", "GND"),
        (15, Some(22), "GPIO22", "IN"),
        (16, Some(23), "GPIO23", "IN"),
        (17, None, "3.3V", "PWR"),
        (18, Some(24), "GPIO24", "IN"),
        (19, Some(10), "GPIO10 (MOSI)", "IN"),
        (20, None, "GND", "GND"),
        (21, Some(9), "GPIO9 (MISO)", "IN"),
        (22, Some(25), "GPIO25", "IN"),
        (23, Some(11), "GPIO11 (SCLK)", "IN"),
        (24, Some(8), "GPIO8 (CE0)", "IN"),
        (25, None, "GND", "GND"),
        (26, Some(7), "GPIO7 (CE1)", "IN"),
        (27, Some(0), "ID_SD (GPIO0)", "ALT"),
        (28, Some(1), "ID_SC (GPIO1)", "ALT"),
        (29, Some(5), "GPIO5", "IN"),
        (30, None, "GND", "GND"),
        (31, Some(6), "GPIO6", "IN"),
        (32, Some(12), "GPIO12 (PWM0)", "IN"),
        (33, Some(13), "GPIO13 (PWM1)", "IN"),
        (34, None, "GND", "GND"),
        (35, Some(19), "GPIO19 (PCM_FS)", "IN"),
        (36, Some(16), "GPIO16", "IN"),
        (37, Some(26), "GPIO26", "IN"),
        (38, Some(20), "GPIO20 (PCM_DIN)", "IN"),
        (39, None, "GND", "GND"),
        (40, Some(21), "GPIO21 (PCM_DOUT)", "IN"),
    ];

    LAYOUT
        .iter()
        .map(|(phys, bcm, name, default_mode)| GpioPin {
            physical_pin: *phys,
            bcm_gpio: *bcm,
            name: (*name).to_string(),
            mode: (*default_mode).to_string(),
            level: None,
            pull: None,
            controllable: bcm.is_some_and(|b| b >= 2),
        })
        .collect()
}

/// Parses `pinctrl get 0-27` (Pi 5 / Bookworm+) or `raspi-gpio get 0-27` output
/// and overlays live mode/level/pull onto the 40-pin Raspberry Pi header.
pub fn parse_pinctrl_output(raw: &str) -> Vec<GpioPin> {
    let mut pins = build_pi_40pin_header();
    let mut states: HashMap<u8, (String, Option<bool>, Option<String>)> = HashMap::new();

    for line in raw.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }

        // Format A (pinctrl): "17: op -- pd | hi // GPIO17 = output"
        if let Some((num_part, rest)) = trimmed.split_once(':') {
            if let Ok(bcm) = num_part.trim().parse::<u8>() {
                let left_comment = rest.split("//").next().unwrap_or(rest).trim();
                let mut tokens = left_comment.split_whitespace();
                let mode_tok = tokens.next().unwrap_or("");
                let mode = match mode_tok {
                    "op" => "OUT",
                    "ip" => "IN",
                    "no" => "NONE",
                    t if t.starts_with('a') => "ALT",
                    _ => "IN",
                }
                .to_string();

                let level = if left_comment.contains("| hi") {
                    Some(true)
                } else if left_comment.contains("| lo") {
                    Some(false)
                } else {
                    None
                };

                let pull = if left_comment.contains(" pu ") || left_comment.contains(" pu|") {
                    Some("UP".to_string())
                } else if left_comment.contains(" pd ") || left_comment.contains(" pd|") {
                    Some("DOWN".to_string())
                } else if left_comment.contains(" pn ") {
                    Some("NONE".to_string())
                } else {
                    None
                };

                states.insert(bcm, (mode, level, pull));
                continue;
            }
        }

        // Format B (raspi-gpio): "GPIO 17: level=1 fsel=1 func=OUTPUT pull=DOWN"
        if let Some(after_gpio) = trimmed.strip_prefix("GPIO ") {
            if let Some((num_part, rest)) = after_gpio.split_once(':') {
                if let Ok(bcm) = num_part.trim().parse::<u8>() {
                    let mut mode = "IN".to_string();
                    let mut level = None;
                    let mut pull = None;
                    for tok in rest.split_whitespace() {
                        if let Some(v) = tok.strip_prefix("level=") {
                            level = match v {
                                "1" => Some(true),
                                "0" => Some(false),
                                _ => None,
                            };
                        } else if let Some(v) = tok.strip_prefix("func=") {
                            mode = match v {
                                "OUTPUT" => "OUT".into(),
                                "INPUT" => "IN".into(),
                                _ => "ALT".into(),
                            };
                        } else if let Some(v) = tok.strip_prefix("pull=") {
                            pull = Some(v.to_string());
                        }
                    }
                    states.insert(bcm, (mode, level, pull));
                }
            }
        }
    }

    for pin in &mut pins {
        if let Some(bcm) = pin.bcm_gpio {
            if let Some((mode, level, pull)) = states.get(&bcm) {
                pin.mode = mode.clone();
                pin.level = *level;
                pin.pull = pull.clone();
            }
        }
    }

    pins
}

/// Parses `docker logs --timestamps` lines into [`LogLine`] entries.
pub fn parse_docker_log_lines(input: &str, stream: &str) -> Vec<LogLine> {
    input
        .lines()
        .filter(|l| !l.trim().is_empty())
        .map(|line| {
            if let Some((ts, msg)) = line.split_once(' ') {
                if ts.contains('T') && ts.len() >= 20 {
                    return LogLine {
                        timestamp: Some(ts.to_string()),
                        stream: stream.to_string(),
                        message: msg.to_string(),
                    };
                }
            }
            LogLine {
                timestamp: None,
                stream: stream.to_string(),
                message: line.to_string(),
            }
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_cpu_delta() {
        let s1 = "cpu  100 0 50 850 0 0 0 0\ncpu0 50 0 25 425 0 0 0 0\n";
        let s2 = "cpu  130 0 70 900 0 0 0 0\ncpu0 70 0 35 445 0 0 0 0\n";
        let t1 = parse_proc_stat(s1).unwrap();
        let t2 = parse_proc_stat(s2).unwrap();
        let (total, cores) = compute_cpu_usage(&t1, &t2);
        assert!((total - 50.0).abs() < 0.5);
        assert_eq!(cores.len(), 1);
        assert!((cores[0] - 60.0).abs() < 0.5);
    }

    #[test]
    fn parses_meminfo_and_loadavg() {
        let mem = "MemTotal:       8000000 kB\nMemFree:        1000000 kB\nMemAvailable:   4000000 kB\nSwapTotal:      2000000 kB\nSwapFree:       1500000 kB\n";
        let parsed = parse_meminfo(mem).unwrap();
        assert_eq!(parsed.ram_total_bytes, 8_000_000 * 1024);
        assert_eq!(parsed.ram_used_bytes, 4_000_000 * 1024);
        assert_eq!(parsed.swap_used_bytes, 500_000 * 1024);

        let load = parse_loadavg("0.84 0.72 0.65 2/310 1842").unwrap();
        assert!((load.0 - 0.84).abs() < 0.001);
    }

    #[test]
    fn parses_df_and_net_and_thermal() {
        let df = "Filesystem     1B-blocks        Used   Available Use% Mounted on\n/dev/nvme0n1p2 256000000000 84600000000 171400000000 34% /\ntmpfs 4000000000 0 4000000000 0% /dev/shm\n";
        let disks = parse_df_bytes(df);
        assert_eq!(disks.len(), 1);
        assert_eq!(disks[0].mount_point, "/");

        let n1 = "Inter-|   Receive\n  lo: 100 0 0 0 0 0 0 0 100 0 0 0 0 0 0 0\neth0: 1000 1 0 0 0 0 0 0 500 1 0 0 0 0 0 0\n";
        let n2 = "Inter-|   Receive\n  lo: 200 0 0 0 0 0 0 0 200 0 0 0 0 0 0 0\neth0: 3000 2 0 0 0 0 0 0 1500 2 0 0 0 0 0 0\n";
        let net = compute_network_stats(&parse_proc_net_dev(n1), &parse_proc_net_dev(n2), 2.0);
        assert_eq!(net.len(), 1);
        assert!((net[0].rx_bytes_per_sec - 1000.0).abs() < 0.1);
        assert!((net[0].tx_bytes_per_sec - 500.0).abs() < 0.1);

        assert!((parse_thermal_millicelsius("52400\n").unwrap() - 52.4).abs() < 0.01);
        let thr = parse_vcgencmd_throttled("throttled=0x50005\n").unwrap();
        assert!(thr.under_voltage_now);
        assert!(thr.throttled_now);
        assert!(thr.under_voltage_occurred);
        assert!(thr.throttled_occurred);
        assert!(!thr.is_healthy());
    }

    #[test]
    fn parses_ps_and_docker() {
        let ps = " 1842 root             14.2 624640  7.6 Sl   /usr/bin/python3 -m homeassistant\n";
        let procs = parse_ps_output(ps);
        assert_eq!(procs.len(), 1);
        assert_eq!(procs[0].pid, 1842);
        assert_eq!(procs[0].name, "python3");

        let docker = r#"{"ID":"abc123","Names":"homeassistant","Image":"ghcr.io/home-assistant:stable","State":"running","Status":"Up 6 days","Ports":"0.0.0.0:8123->8123/tcp","Labels":"com.docker.compose.project=smarthome,other=1"}"#;
        let containers = parse_docker_ps_json(docker);
        assert_eq!(containers.len(), 1);
        assert_eq!(containers[0].state, ContainerState::Running);
        assert_eq!(containers[0].compose_project.as_deref(), Some("smarthome"));
    }

    #[test]
    fn parses_docker_logs() {
        let logs = "2026-12-28T12:55:41.123456Z INFO Starting sync\nplain line without timestamp\n";
        let parsed = parse_docker_log_lines(logs, "stdout");
        assert_eq!(parsed.len(), 2);
        assert_eq!(parsed[0].timestamp.as_deref(), Some("2026-12-28T12:55:41.123456Z"));
        assert_eq!(parsed[0].message, "INFO Starting sync");
        assert!(parsed[1].timestamp.is_none());
    }

    #[test]
    fn parses_docker_stats_and_human_bytes() {
        assert_eq!(parse_human_bytes("0B"), Some(0));
        assert_eq!(parse_human_bytes("2GiB"), Some(2 * 1024 * 1024 * 1024));
        assert_eq!(parse_human_bytes("1.5kB"), Some(1500));

        let stats_raw = r#"{"ID":"a1b2c3d4e5f67890","CPUPerc":"12.45%","MemUsage":"512MiB / 2GiB","MemPerc":"25.00%","NetIO":"14.2MB / 3.8MB","BlockIO":"128MiB / 64MiB","PIDs":"19"}"#;
        let map = parse_docker_stats_json(stats_raw);
        let entry = map.get("a1b2c3d4e5f6").unwrap();
        assert!((entry.cpu_percent.unwrap() - 12.45).abs() < 0.01);
        assert_eq!(entry.memory_bytes, Some(512 * 1024 * 1024));
        assert_eq!(entry.memory_limit_bytes, Some(2 * 1024 * 1024 * 1024));
        assert_eq!(entry.pids, Some(19));
    }

    #[test]
    fn parses_docker_inspect_summary_and_details() {
        let summary_raw = "a1b2c3d4e5f69999|3|unless-stopped|true|137|unhealthy\n";
        let summary = parse_docker_inspect_summary(summary_raw);
        let item = summary.get("a1b2c3d4e5f6").unwrap();
        assert_eq!(item.restart_count, 3);
        assert_eq!(item.restart_policy, "unless-stopped");
        assert!(item.oom_killed);
        assert_eq!(item.exit_code, 137);
        assert_eq!(item.health, ContainerHealth::Unhealthy);

        assert_eq!(mask_env_var("TZ=Europe/Berlin"), "TZ=Europe/Berlin");
        assert_eq!(mask_env_var("API_TOKEN=supersecret"), "API_TOKEN=••••••");

        let inspect_json = r#"[{
            "Id": "a1b2c3d4e5f6000011112222",
            "Name": "/homeassistant",
            "Created": "2026-12-20T10:00:00Z",
            "RestartCount": 1,
            "State": {
                "StartedAt": "2026-12-22T08:00:00Z",
                "OOMKilled": false,
                "ExitCode": 0,
                "Health": { "Status": "healthy", "Log": [{"Output": "HTTP 200 OK\n"}] }
            },
            "HostConfig": { "RestartPolicy": { "Name": "unless-stopped" } },
            "Config": {
                "Image": "ghcr.io/home-assistant:stable",
                "Env": ["TZ=Europe/Berlin", "HA_SECRET_KEY=abc123"]
            },
            "NetworkSettings": {
                "Ports": { "8123/tcp": [{"HostIp": "0.0.0.0", "HostPort": "8123"}] },
                "Networks": { "smarthome_net": { "IPAddress": "172.19.0.2" } }
            },
            "Mounts": [
                { "Type": "bind", "Source": "/opt/hass", "Destination": "/config", "RW": true }
            ]
        }]"#;
        let details = parse_docker_inspect_detail_json(inspect_json).unwrap();
        assert_eq!(details.name, "homeassistant");
        assert_eq!(details.health, ContainerHealth::Healthy);
        assert_eq!(details.health_last_output.as_deref(), Some("HTTP 200 OK"));
        assert_eq!(details.networks[0].ip_address, "172.19.0.2");
        assert_eq!(details.mounts[0].destination, "/config");
        assert!(!details.mounts[0].read_only);
        assert_eq!(details.env_masked, vec!["TZ=Europe/Berlin", "HA_SECRET_KEY=••••••"]);
    }

    #[test]
    fn parses_ssh_config_entries() {
        let cfg = r#"
# Comment
Host pi5
    HostName 192.168.178.42
    User pi
    Port 2222
    IdentityFile ~/.ssh/id_ed25519

Host pihole
    HostName pi4-pihole.local

Host *
    ServerAliveInterval 60
"#;
        let hosts = parse_ssh_config(cfg);
        assert_eq!(hosts.len(), 2);
        assert_eq!(hosts[0].name, "pi5");
        assert_eq!(hosts[0].hostname, "192.168.178.42");
        assert_eq!(hosts[0].port, 2222);
        assert_eq!(
            hosts[0].auth_method,
            AuthMethod::SshKey {
                key_path: Some("~/.ssh/id_ed25519".into()),
                has_passphrase: false
            }
        );
        assert_eq!(hosts[1].name, "pihole");
        assert_eq!(hosts[1].hostname, "pi4-pihole.local");
        assert_eq!(hosts[1].port, 22);
    }

    #[test]
    fn inherits_wildcard_defaults_and_resolves_targets() {
        let cfg = r#"
Host pi
    User abauer
    Hostname 192.168.178.47
    PreferredAuthentications publickey
    IdentityFile ~/.ssh/id_rsa

Host lab
    Hostname 192.168.178.80

Host *
    User fallbackuser
    IdentityFile ~/.ssh/id_rsa_global
    Port 2200
"#;
        let hosts = parse_ssh_config(cfg);
        assert_eq!(hosts.len(), 2);
        assert_eq!(hosts[0].name, "pi");
        assert_eq!(hosts[0].username, "abauer");
        assert_eq!(hosts[0].port, 2200);
        assert_eq!(
            hosts[0].auth_method,
            AuthMethod::SshKey {
                key_path: Some("~/.ssh/id_rsa".into()),
                has_passphrase: false
            }
        );
        assert_eq!(hosts[1].name, "lab");
        assert_eq!(hosts[1].username, "fallbackuser");
        assert_eq!(hosts[1].port, 2200);
        assert_eq!(
            hosts[1].auth_method,
            AuthMethod::SshKey {
                key_path: Some("~/.ssh/id_rsa_global".into()),
                has_passphrase: false
            }
        );

        // Match concrete entry by IP (even when discovered via mDNS hostname)
        let by_ip = resolve_ssh_config_for_target(cfg, "raspberrypi.local", Some("192.168.178.47"))
            .unwrap();
        assert_eq!(by_ip.name, "pi");
        assert_eq!(by_ip.username, "abauer");
        assert_eq!(by_ip.hostname, "192.168.178.47");

        // Match concrete entry by alias
        let by_alias = resolve_ssh_config_for_target(cfg, "pi", None).unwrap();
        assert_eq!(by_alias.hostname, "192.168.178.47");

        // Unknown LAN host falls back to Host * defaults
        let fallback =
            resolve_ssh_config_for_target(cfg, "otherpi.local", Some("192.168.178.99")).unwrap();
        assert_eq!(fallback.username, "fallbackuser");
        assert_eq!(fallback.port, 2200);
        assert_eq!(
            fallback.auth_method,
            AuthMethod::SshKey {
                key_path: Some("~/.ssh/id_rsa_global".into()),
                has_passphrase: false
            }
        );
    }

    #[test]
    fn parses_systemd_units_and_journalctl() {
        let units = "\
docker.service   loaded active running Docker Application Container Engine
ssh.service      loaded active running OpenBSD Secure Shell server
nginx.service    loaded failed failed  A high performance web server
";
        let files = "\
docker.service enabled
ssh.service enabled
nginx.service disabled
";
        let parsed = parse_systemctl_units(units, files);
        assert_eq!(parsed.len(), 3);
        assert_eq!(parsed[0].unit, "docker.service");
        assert_eq!(parsed[0].active_state, "active");
        assert_eq!(parsed[0].sub_state, "running");
        assert_eq!(
            parsed[0].description,
            "Docker Application Container Engine"
        );
        assert_eq!(parsed[0].enabled_state.as_deref(), Some("enabled"));
        assert_eq!(parsed[2].active_state, "failed");
        assert_eq!(parsed[2].enabled_state.as_deref(), Some("disabled"));

        let journal = "\
2026-12-28T14:55:01+0100 raspberrypi dockerd[912]: time=\"2026-12-28T14:55:01Z\" level=info msg=\"Container started\"
2026-12-28T14:55:02+0100 raspberrypi nginx[1204]: ERROR bind() to 0.0.0.0:80 failed
";
        let logs = parse_journalctl_output(journal);
        assert_eq!(logs.len(), 2);
        assert_eq!(logs[0].timestamp.as_deref(), Some("2026-12-28T14:55:01+0100"));
        assert_eq!(logs[0].stream, "stdout");
        assert_eq!(logs[1].stream, "stderr");
    }

    #[test]
    fn parses_find_directory_and_gpio_pinctrl() {
        let find_out = "\
f\t2048\t2026-12-28T10:15:30.123456\t-rw-r--r--\tpi\tdocker-compose.yml
d\t4096\t2026-12-28T09:00:00.000000\tdrwxr-xr-x\tpi\tconfigs
";
        let listing = parse_find_directory_listing("/home/pi/", find_out);
        assert_eq!(listing.current_path, "/home/pi");
        assert_eq!(listing.entries.len(), 2);
        assert_eq!(listing.entries[0].kind, FileEntryKind::Directory);
        assert_eq!(listing.entries[0].name, "configs");
        assert_eq!(listing.entries[0].path, "/home/pi/configs");
        assert_eq!(listing.entries[1].kind, FileEntryKind::File);
        assert_eq!(listing.entries[1].modified_at, "2026-12-28T10:15:30");

        let pinctrl_raw = "\
 2: a0    pu | hi // GPIO2 = SDA1
17: op -- pd | hi // GPIO17 = output
27: ip -- pd | lo // GPIO27 = input
";
        let pins = parse_pinctrl_output(pinctrl_raw);
        assert_eq!(pins.len(), 40);
        let pin11 = pins.iter().find(|p| p.physical_pin == 11).unwrap();
        assert_eq!(pin11.bcm_gpio, Some(17));
        assert_eq!(pin11.mode, "OUT");
        assert_eq!(pin11.level, Some(true));
        assert_eq!(pin11.pull.as_deref(), Some("DOWN"));
        assert!(pin11.controllable);

        let raspi_raw = "GPIO 17: level=0 fsel=0 func=INPUT pull=UP\n";
        let pins2 = parse_pinctrl_output(raspi_raw);
        let pin11_b = pins2.iter().find(|p| p.physical_pin == 11).unwrap();
        assert_eq!(pin11_b.mode, "IN");
        assert_eq!(pin11_b.level, Some(false));
        assert_eq!(pin11_b.pull.as_deref(), Some("UP"));
    }
}
