import Foundation

struct AvailableUpdate: Equatable {
    let version: String
    let url: URL
}

enum UpdateChecker {
    private static let latestReleaseApi = URL(string: "https://api.github.com/repos/alxndrbauer/pi-desk/releases/latest")!
    private static let allowedReleasePrefix = "https://github.com/alxndrbauer/pi-desk/releases/"

    static var currentVersion: String {
        (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String) ?? "0.1.0-beta.1"
    }

    static func isNewer(_ remote: String, than current: String) -> Bool {
        let parse: (String) -> [Int] = { raw in
            let clean = raw.trimmingCharacters(in: .whitespacesAndNewlines)
                .replacingOccurrences(of: #"^[vV]"#, with: "", options: .regularExpression)
                .split(separator: "-", maxSplits: 1).first.map(String.init) ?? ""
            return clean.split(separator: ".").map { Int($0) ?? 0 }
        }
        let r = parse(remote)
        let c = parse(current)
        let count = max(r.count, c.count)
        for i in 0..<count {
            let rv = i < r.count ? r[i] : 0
            let cv = i < c.count ? c[i] : 0
            if rv != cv { return rv > cv }
        }
        return false
    }

    static func checkLatest() async -> AvailableUpdate? {
        var req = URLRequest(url: latestReleaseApi)
        req.timeoutInterval = 8
        req.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        req.setValue("Pi-Desk/\(currentVersion)", forHTTPHeaderField: "User-Agent")

        guard let (data, resp) = try? await URLSession.shared.data(for: req),
              let http = resp as? HTTPURLResponse,
              http.statusCode == 200,
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let tagName = json["tag_name"] as? String,
              let htmlUrl = json["html_url"] as? String,
              (json["draft"] as? Bool) != true,
              (json["prerelease"] as? Bool) != true,
              htmlUrl.hasPrefix(allowedReleasePrefix),
              let url = URL(string: htmlUrl) else {
            return nil
        }

        let normalized = tagName.replacingOccurrences(of: #"^[vV]"#, with: "", options: .regularExpression)
        guard isNewer(normalized, than: currentVersion) else {
            return nil
        }
        return AvailableUpdate(version: normalized, url: url)
    }
}
