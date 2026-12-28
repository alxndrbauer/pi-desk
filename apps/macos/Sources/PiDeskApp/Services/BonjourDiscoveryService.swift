import Darwin
import Foundation
import Network
import PiDeskFFI

struct DiscoveredLanHost: Identifiable, Hashable {
    let id: String
    let name: String
    let hostname: String
    let ip: String?
    let port: UInt16
    let serviceType: String
}

/// Discovers Raspberry Pis and Linux hosts via Bonjour/mDNS and active LAN SSH port-22 scanning,
/// deduplicating mDNS hostnames against resolved IPv4 addresses.
@MainActor
@Observable
final class BonjourDiscoveryService {
    var discoveredHosts: [DiscoveredLanHost] = []
    var isScanningLan: Bool = false

    private var browsers: [NWBrowser] = []
    private var mdnsMap: [String: DiscoveredLanHost] = [:]
    private var lanMap: [String: DiscoveredLanHost] = [:]
    private var resolvedIpByHost: [String: String] = [:]

    private let serviceTypes = [
        "_pidesk._tcp",
        "_ssh._tcp",
        "_sftp-ssh._tcp",
        "_workstation._tcp",
        "_smb._tcp"
    ]

    func start() {
        stop()
        for type in serviceTypes {
            browse(type: type)
        }
        scanLanSsh()
    }

    func stop() {
        for browser in browsers {
            browser.cancel()
        }
        browsers.removeAll()
    }

    func scanLanSsh() {
        guard !isScanningLan else { return }
        isScanningLan = true
        Task {
            let results = await Task.detached(priority: .utility) {
                PiDeskFFI.scanLanSsh(timeoutMs: 350)
            }.value

            var nextLan: [String: DiscoveredLanHost] = [:]
            for h in results {
                let key = (h.ip ?? h.hostname).lowercased()
                nextLan[key] = DiscoveredLanHost(
                    id: "lan-\(key)",
                    name: h.name,
                    hostname: h.hostname,
                    ip: h.ip,
                    port: h.port,
                    serviceType: h.serviceType
                )
            }
            self.lanMap = nextLan
            self.isScanningLan = false
            self.rebuildMergedList()
        }
    }

    private func browse(type: String) {
        let params = NWParameters.tcp
        params.includePeerToPeer = true
        let browser = NWBrowser(for: .bonjour(type: type, domain: "local."), using: params)

        browser.browseResultsChangedHandler = { [weak self] results, _ in
            Task { @MainActor [weak self] in
                guard let self else { return }
                for result in results {
                    if case let .service(name, serviceType, domain, _) = result.endpoint {
                        let cleanDomain = domain.trimmingCharacters(in: CharacterSet(charactersIn: "."))
                        let cleanHost = name.lowercased().replacingOccurrences(of: " ", with: "-") + "." + cleanDomain
                        let key = cleanHost.lowercased()
                        let candidate = DiscoveredLanHost(
                            id: "mdns-\(key)",
                            name: name,
                            hostname: cleanHost,
                            ip: self.resolvedIpByHost[key],
                            port: 22,
                            serviceType: serviceType
                        )
                        if let existing = self.mdnsMap[key] {
                            if self.priority(for: serviceType) < self.priority(for: existing.serviceType) {
                                self.mdnsMap[key] = candidate
                            }
                        } else {
                            self.mdnsMap[key] = candidate
                        }

                        if self.resolvedIpByHost[key] == nil {
                            self.resolveHostIPv4(hostname: cleanHost, key: key)
                        }
                    }
                }
                self.rebuildMergedList()
            }
        }
        browser.start(queue: .main)
        browsers.append(browser)
    }

    private func resolveHostIPv4(hostname: String, key: String) {
        Task {
            let ip = await Task.detached(priority: .utility) {
                Self.resolveIPv4(hostname: hostname)
            }.value
            guard let ip else { return }
            self.resolvedIpByHost[key] = ip
            self.rebuildMergedList()
        }
    }

    nonisolated private static func resolveIPv4(hostname: String) -> String? {
        var hints = addrinfo(
            ai_flags: 0,
            ai_family: AF_INET,
            ai_socktype: SOCK_STREAM,
            ai_protocol: 0,
            ai_addrlen: 0,
            ai_canonname: nil,
            ai_addr: nil,
            ai_next: nil
        )
        var res: UnsafeMutablePointer<addrinfo>?
        guard getaddrinfo(hostname, nil, &hints, &res) == 0, let first = res else {
            return nil
        }
        defer { freeaddrinfo(res) }
        guard let addrPtr = first.pointee.ai_addr else { return nil }
        var sin = addrPtr.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { $0.pointee }
        var buf = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
        guard inet_ntop(AF_INET, &sin.sin_addr, &buf, socklen_t(INET_ADDRSTRLEN)) != nil else {
            return nil
        }
        return String(cString: buf)
    }

    private func priority(for serviceType: String) -> Int {
        serviceTypes.firstIndex(where: { serviceType.hasPrefix($0) }) ?? serviceTypes.count
    }

    private func rebuildMergedList() {
        var result: [DiscoveredLanHost] = []
        var matchedLanIps = Set<String>()

        for (key, mdnsHost) in mdnsMap {
            let resolvedIp = resolvedIpByHost[key] ?? mdnsHost.ip
            if let ip = resolvedIp, let lanHost = lanMap[ip.lowercased()] {
                matchedLanIps.insert(ip.lowercased())
                result.append(
                    DiscoveredLanHost(
                        id: "merged-\(key)",
                        name: mdnsHost.name,
                        hostname: mdnsHost.hostname,
                        ip: ip,
                        port: lanHost.port,
                        serviceType: lanHost.serviceType
                    )
                )
            } else {
                result.append(
                    DiscoveredLanHost(
                        id: mdnsHost.id,
                        name: mdnsHost.name,
                        hostname: mdnsHost.hostname,
                        ip: resolvedIp,
                        port: mdnsHost.port,
                        serviceType: mdnsHost.serviceType
                    )
                )
            }
        }

        for (ipKey, lanHost) in lanMap where !matchedLanIps.contains(ipKey) {
            result.append(lanHost)
        }

        discoveredHosts = result.sorted {
            $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending
        }
    }
}
