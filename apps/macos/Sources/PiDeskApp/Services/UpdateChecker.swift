import Foundation

struct AvailableUpdate: Equatable {
    let version: String
    let url: URL
}

enum UpdateChecker {
    private static let latestReleaseApi = URL(string: "https://api.github.com/repos/alxndrbauer/pi-desk/releases/latest")!
    private static let allowedReleasePrefix = "https://github.com/alxndrbauer/pi-desk/releases/"

    static var currentVersion: String {
        (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String) ?? "0.1.0-beta.4"
    }

    static func isNewer(_ remote: String, than current: String) -> Bool {
        let splitSemver: (String) -> ([Int], String?) = { raw in
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
                .replacingOccurrences(of: #"^[vV]"#, with: "", options: .regularExpression)
            let withoutBuild = trimmed.split(separator: "+", maxSplits: 1).first.map(String.init) ?? ""
            let parts = withoutBuild.split(separator: "-", maxSplits: 1)
            let core = parts.first.map(String.init) ?? ""
            let pre = parts.count > 1 ? String(parts[1]) : nil
            let nums = core.split(separator: ".").map { Int($0) ?? 0 }
            return (nums, pre?.isEmpty == true ? nil : pre)
        }
        let (rNums, rPre) = splitSemver(remote)
        let (cNums, cPre) = splitSemver(current)
        let count = max(rNums.count, cNums.count)
        for i in 0..<count {
            let rv = i < rNums.count ? rNums[i] : 0
            let cv = i < cNums.count ? cNums[i] : 0
            if rv != cv { return rv > cv }
        }
        if rPre == nil && cPre != nil { return true }
        if rPre != nil && cPre == nil { return false }
        if let rPre, let cPre {
            let rParts = rPre.split(separator: ".").map(String.init)
            let cParts = cPre.split(separator: ".").map(String.init)
            let preCount = max(rParts.count, cParts.count)
            for i in 0..<preCount {
                guard i < rParts.count else { return false }
                guard i < cParts.count else { return true }
                let rp = rParts[i]
                let cp = cParts[i]
                if let rInt = Int(rp), let cInt = Int(cp) {
                    if rInt != cInt { return rInt > cInt }
                } else if Int(rp) != nil {
                    return false
                } else if Int(cp) != nil {
                    return true
                } else if rp != cp {
                    return rp > cp
                }
            }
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
