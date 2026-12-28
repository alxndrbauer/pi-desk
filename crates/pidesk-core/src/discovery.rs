use pidesk_domain::DiscoveredHost;
use std::net::{IpAddr, Ipv4Addr, SocketAddr, UdpSocket};
use std::sync::Arc;
use std::time::Duration;
use tokio::io::AsyncReadExt;
use tokio::net::TcpStream;
use tokio::sync::Semaphore;

/// Parses an SSH server banner (e.g. `SSH-2.0-OpenSSH_9.2p1 Debian-2+deb12u3`) into a concise label.
pub fn parse_ssh_banner_summary(raw: &str) -> Option<String> {
    let first_line = raw.lines().next()?.trim();
    if !first_line.starts_with("SSH-") {
        return None;
    }
    let trimmed = first_line
        .strip_prefix("SSH-2.0-")
        .or_else(|| first_line.strip_prefix("SSH-1.99-"))
        .unwrap_or(first_line)
        .trim();
    if trimmed.is_empty() {
        Some("SSH".into())
    } else {
        Some(format!("SSH · {trimmed}"))
    }
}

/// Returns all 253 peer IPv4 addresses in the `/24` subnet of `local_ip` (excluding `local_ip`).
pub fn ipv4_subnet_targets(local_ip: Ipv4Addr) -> Vec<Ipv4Addr> {
    let [a, b, c, self_last] = local_ip.octets();
    (1_u8..=254_u8)
        .filter(|&d| d != self_last)
        .map(|d| Ipv4Addr::new(a, b, c, d))
        .collect()
}

fn detect_local_ipv4() -> Option<Ipv4Addr> {
    let socket = UdpSocket::bind("0.0.0.0:0").ok()?;
    socket.connect("1.1.1.1:80").ok()?;
    match socket.local_addr().ok()?.ip() {
        IpAddr::V4(v4) if !v4.is_loopback() => Some(v4),
        _ => None,
    }
}

/// Concurrently probes the local `/24` subnet on `port` (typically 22) and verifies SSH banners.
pub async fn scan_lan_ssh_hosts(port: u16, timeout_ms: u64) -> Vec<DiscoveredHost> {
    let Some(local_ip) = detect_local_ipv4() else {
        return vec![];
    };
    let targets = ipv4_subnet_targets(local_ip);
    let sem = Arc::new(Semaphore::new(64));
    let timeout = Duration::from_millis(timeout_ms.clamp(100, 3000));

    let mut handles = Vec::with_capacity(targets.len());
    for ip in targets {
        let permit_sem = sem.clone();
        handles.push(tokio::spawn(async move {
            let Ok(_permit) = permit_sem.acquire_owned().await else {
                return None;
            };
            let addr = SocketAddr::new(IpAddr::V4(ip), port);
            let mut stream = tokio::time::timeout(timeout, TcpStream::connect(addr))
                .await
                .ok()?
                .ok()?;

            let mut buf = [0_u8; 128];
            let n = tokio::time::timeout(Duration::from_millis(250), stream.read(&mut buf))
                .await
                .ok()?
                .ok()?;
            let banner_raw = String::from_utf8_lossy(&buf[..n]);
            let banner = parse_ssh_banner_summary(&banner_raw)?;
            let ip_str = ip.to_string();

            Some((
                ip,
                DiscoveredHost {
                    name: ip_str.clone(),
                    hostname: ip_str.clone(),
                    ip: Some(ip_str),
                    port,
                    service_type: banner,
                },
            ))
        }));
    }

    let mut found = Vec::new();
    for h in handles {
        if let Ok(Some(item)) = h.await {
            found.push(item);
        }
    }
    found.sort_by_key(|(ip, _)| *ip);
    found.into_iter().map(|(_, host)| host).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_ssh_banners() {
        assert_eq!(
            parse_ssh_banner_summary("SSH-2.0-OpenSSH_9.2p1 Debian-2\r\n").as_deref(),
            Some("SSH · OpenSSH_9.2p1 Debian-2")
        );
        assert!(parse_ssh_banner_summary("HTTP/1.1 200 OK\r\n").is_none());
        assert!(parse_ssh_banner_summary("").is_none());
    }

    #[test]
    fn builds_subnet_targets_excluding_self() {
        let targets = ipv4_subnet_targets(Ipv4Addr::new(192, 168, 178, 42));
        assert_eq!(targets.len(), 253);
        assert!(!targets.contains(&Ipv4Addr::new(192, 168, 178, 42)));
        assert!(targets.contains(&Ipv4Addr::new(192, 168, 178, 1)));
        assert!(targets.contains(&Ipv4Addr::new(192, 168, 178, 254)));
    }
}
