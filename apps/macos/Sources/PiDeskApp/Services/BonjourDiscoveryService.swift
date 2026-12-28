import Foundation
import Network

struct DiscoveredLanHost: Identifiable, Hashable {
    let id: String
    let name: String
    let hostname: String
    let port: UInt16
    let serviceType: String
}

/// Discovers Raspberry Pis and Linux hosts advertising SSH or Pi-Desk over Bonjour / mDNS.
@MainActor
@Observable
final class BonjourDiscoveryService {
    var discoveredHosts: [DiscoveredLanHost] = []

    private var browsers: [NWBrowser] = []
    private var foundMap: [String: DiscoveredLanHost] = [:]

    func start() {
        stop()
        browse(type: "_ssh._tcp")
        browse(type: "_pidesk._tcp")
    }

    func stop() {
        for browser in browsers {
            browser.cancel()
        }
        browsers.removeAll()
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
                        let cleanHost = name.lowercased().replacingOccurrences(of: " ", with: "-") + "." + domain.trimmingCharacters(in: CharacterSet(charactersIn: "."))
                        let id = "\(name)-\(serviceType)"
                        self.foundMap[id] = DiscoveredLanHost(
                            id: id,
                            name: name,
                            hostname: cleanHost,
                            port: 22,
                            serviceType: serviceType
                        )
                    }
                }
                self.discoveredHosts = Array(self.foundMap.values).sorted { $0.name < $1.name }
            }
        }
        browser.start(queue: .main)
        browsers.append(browser)
    }
}
