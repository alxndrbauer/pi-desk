import Foundation
import PiDeskFFI

enum SavedAuthMethod: Codable, Hashable {
    case sshKey(keyPath: String?, hasPassphrase: Bool)
    case password
    case sshAgent

    init(from ffi: FfiAuthMethod) {
        switch ffi {
        case let .sshKey(keyPath, hasPassphrase):
            self = .sshKey(keyPath: keyPath, hasPassphrase: hasPassphrase)
        case .password:
            self = .password
        case .sshAgent:
            self = .sshAgent
        }
    }

    var toFfi: FfiAuthMethod {
        switch self {
        case let .sshKey(keyPath, hasPassphrase):
            return .sshKey(keyPath: keyPath, hasPassphrase: hasPassphrase)
        case .password:
            return .password
        case .sshAgent:
            return .sshAgent
        }
    }
}

struct SavedHost: Identifiable, Hashable, Codable {
    let id: String
    var name: String
    var hostname: String
    var port: UInt16
    var username: String
    var isDemo: Bool
    var savedAuth: SavedAuthMethod
    var saveSudoPassword: Bool

    var authMethod: FfiAuthMethod {
        get { savedAuth.toFfi }
        set { savedAuth = SavedAuthMethod(from: newValue) }
    }

    init(
        id: String,
        name: String,
        hostname: String,
        port: UInt16,
        username: String,
        isDemo: Bool,
        authMethod: FfiAuthMethod,
        saveSudoPassword: Bool
    ) {
        self.id = id
        self.name = name
        self.hostname = hostname
        self.port = port
        self.username = username
        self.isDemo = isDemo
        self.savedAuth = SavedAuthMethod(from: authMethod)
        self.saveSudoPassword = saveSudoPassword
    }

    static func == (lhs: SavedHost, rhs: SavedHost) -> Bool {
        lhs.id == rhs.id
    }

    func hash(into hasher: inout Hasher) {
        hasher.combine(id)
    }

    func toFfiProfile() -> FfiHostProfile {
        FfiHostProfile(
            id: id,
            name: name,
            hostname: hostname,
            port: port,
            username: username,
            mode: isDemo ? .demo : .ssh,
            authMethod: authMethod,
            saveSudoPassword: saveSudoPassword
        )
    }
}

enum HostStore {
    static let defaultDemoHost = SavedHost(
        id: "demo-pi5",
        name: "Demo Pi 5 (Homelab)",
        hostname: "pi5-homelab.local",
        port: 22,
        username: "pi",
        isDemo: true,
        authMethod: .password,
        saveSudoPassword: false
    )

    private static var fileURL: URL {
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first!
        return appSupport.appendingPathComponent("\(AppEnvironment.appSupportFolderName)/hosts.json")
    }

    static func load() -> [SavedHost] {
        guard let data = try? Data(contentsOf: fileURL),
              var decoded = try? JSONDecoder().decode([SavedHost].self, from: data) else {
            return []
        }
        let migrationKey = "pidesk.migratedDemoRemoval"
        if !UserDefaults.standard.bool(forKey: migrationKey) {
            let beforeCount = decoded.count
            decoded.removeAll { $0.id == defaultDemoHost.id }
            if decoded.count != beforeCount {
                save(decoded)
            }
            UserDefaults.standard.set(true, forKey: migrationKey)
        }
        return decoded
    }

    static func save(_ hosts: [SavedHost]) {
        let dir = fileURL.deletingLastPathComponent()
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        if let data = try? JSONEncoder().encode(hosts) {
            try? data.write(to: fileURL, options: .atomic)
        }
    }
}
