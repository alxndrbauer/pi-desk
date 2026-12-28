import Foundation
import PiDeskFFI
import SwiftUI

enum ThemePreference: String, CaseIterable {
    case system
    case dark
    case light

    var colorScheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .dark: return .dark
        case .light: return .light
        }
    }

    var systemImage: String {
        switch self {
        case .system: return "circle.lefthalf.filled"
        case .dark: return "moon.stars.fill"
        case .light: return "sun.max.fill"
        }
    }

    var next: ThemePreference {
        switch self {
        case .system: return .dark
        case .dark: return .light
        case .light: return .system
        }
    }
}

enum DashboardSection: String, CaseIterable, Identifiable {
    case overview
    case processes
    case docker

    var id: String { rawValue }

    var localizedTitle: String {
        switch self {
        case .overview: return L("tab.overview")
        case .processes: return L("tab.processes")
        case .docker: return L("tab.docker")
        }
    }

    var systemImage: String {
        switch self {
        case .overview: return "gauge.with.dots.needle.67percent"
        case .processes: return "list.bullet.rectangle"
        case .docker: return "shippingbox"
        }
    }
}

struct ContainerMetricPoint: Identifiable {
    let id = UUID()
    let timestamp: Date
    let cpuPercent: Double
    let memoryPercent: Double
    let memoryBytes: UInt64
    let netRxPerSec: Double
    let netTxPerSec: Double
    let blockReadPerSec: Double
    let blockWritePerSec: Double
    let pids: UInt32
}

private struct ContainerCounterSnapshot {
    let timestamp: Date
    let netRx: UInt64
    let netTx: UInt64
    let blockRead: UInt64
    let blockWrite: UInt64
}

struct HostKeyPrompt: Identifiable {
    let id = UUID()
    let hostId: String
    let hostname: String
    let fingerprint: String
    let algorithm: String
    let expectedFingerprint: String?

    var isChanged: Bool { expectedFingerprint != nil }
}

@MainActor
@Observable
final class AppState {
    var hosts: [SavedHost] = []

    var selectedHostId: String = HostStore.defaultDemoHost.id
    var selectedSection: DashboardSection = .overview

    var currentMetrics: FfiSystemMetrics?
    var history: [FfiSystemMetrics] = []
    var processes: [FfiProcessInfo] = []
    var containers: [FfiDockerContainer] = []
    var containerHistory: [String: [ContainerMetricPoint]] = [:]
    var selectedContainerId: String?
    var selectedContainerDetails: FfiDockerContainerDetails?
    var isLoadingContainerDetails: Bool = false
    var containerLogs: [FfiLogLine] = []
    var logsPaused: Bool = false

    var lastError: String?
    var isConnecting: Bool = false
    var showSshConfigPrompt: Bool = false
    var showAddHostSheet: Bool = false
    var prefillHostname: String = ""
    var prefillName: String = ""
    var prefillPort: UInt16 = 22
    var prefillUsername: String = "pi"
    var prefillKeyPath: String = "~/.ssh/id_ed25519"
    var prefillAuthMethod: FfiAuthMethod = .sshAgent
    var pendingHostKeyPrompt: HostKeyPrompt?
    var pendingSudoAction: FfiSystemAction?
    var themePreference: ThemePreference = ThemePreference(
        rawValue: UserDefaults.standard.string(forKey: "pidesk.theme") ?? "system"
    ) ?? .system

    let bonjour = BonjourDiscoveryService()

    private var session: PiDeskSession?
    private var pollTask: Task<Void, Never>?
    private var logStreamTask: Task<Void, Never>?
    private var activeLogStream: FfiLogStream?
    private var prevContainerCounters: [String: ContainerCounterSnapshot] = [:]

    var selectedHost: SavedHost? {
        hosts.first { $0.id == selectedHostId }
    }

    init() {
        hosts = HostStore.load()
        let perm = UserDefaults.standard.string(forKey: sshConfigPermissionKey) ?? "unset"
        if perm == "allowed" {
            syncFromSshConfig(silent: true)
        } else if perm == "unset" && FileManager.default.fileExists(atPath: sshConfigPath) {
            showSshConfigPrompt = true
        }
        selectedHostId = hosts.first?.id ?? HostStore.defaultDemoHost.id
        bonjour.start()
        connectSelectedHost()
    }

    func selectHost(_ id: String) {
        guard selectedHostId != id || session == nil else { return }
        selectedHostId = id
        connectSelectedHost()
    }

    func cycleTheme() {
        themePreference = themePreference.next
        UserDefaults.standard.set(themePreference.rawValue, forKey: "pidesk.theme")
    }

    func connectSelectedHost() {
        pollTask?.cancel()
        stopLogStream()
        lastError = nil
        currentMetrics = nil
        history = []
        processes = []
        containers = []
        containerHistory = [:]
        prevContainerCounters = [:]
        selectedContainerId = nil
        selectedContainerDetails = nil
        containerLogs = []

        guard let host = selectedHost else { return }

        if host.isDemo {
            session = PiDeskSession.newDemo(hostName: host.hostname)
            startPolling()
            return
        }

        isConnecting = true
        let secret = KeychainStore.loadSecret(for: "ssh:\(host.id)")
        let expectedFp = KeychainStore.loadSecret(for: "hostkey:\(host.id)")
        let profile = host.toFfiProfile()

        Task {
            do {
                let newSession = try await Task.detached(priority: .userInitiated) {
                    try PiDeskSession.newSsh(
                        profile: profile,
                        secret: secret,
                        expectedFingerprint: expectedFp
                    )
                }.value
                self.session = newSession
                self.isConnecting = false
                self.startPolling()
            } catch let ffiErr as FfiError {
                self.isConnecting = false
                switch ffiErr {
                case let .HostKeyUnknown(fingerprint, algorithm):
                    self.pendingHostKeyPrompt = HostKeyPrompt(
                        hostId: host.id,
                        hostname: host.hostname,
                        fingerprint: fingerprint,
                        algorithm: algorithm,
                        expectedFingerprint: nil
                    )
                case let .HostKeyChanged(expectedFingerprint, actualFingerprint, algorithm):
                    self.pendingHostKeyPrompt = HostKeyPrompt(
                        hostId: host.id,
                        hostname: host.hostname,
                        fingerprint: actualFingerprint,
                        algorithm: algorithm,
                        expectedFingerprint: expectedFingerprint
                    )
                default:
                    self.lastError = ffiErr.localizedDescription
                }
            } catch {
                self.isConnecting = false
                self.lastError = error.localizedDescription
            }
        }
    }

    func approvePendingHostKey() {
        guard let prompt = pendingHostKeyPrompt else { return }
        KeychainStore.saveSecret(prompt.fingerprint, for: "hostkey:\(prompt.hostId)")
        pendingHostKeyPrompt = nil
        session = nil
        connectSelectedHost()
    }

    func addSshHost(
        name: String,
        hostname: String,
        port: UInt16,
        username: String,
        authMethod: FfiAuthMethod,
        secret: String,
        saveSudo: Bool
    ) {
        let id = UUID().uuidString
        let host = SavedHost(
            id: id,
            name: name.isEmpty ? hostname : name,
            hostname: hostname,
            port: port,
            username: username,
            isDemo: false,
            authMethod: authMethod,
            saveSudoPassword: saveSudo
        )
        if !secret.isEmpty {
            KeychainStore.saveSecret(secret, for: "ssh:\(id)")
        }
        hosts.append(host)
        HostStore.save(hosts)
        selectHost(id)
    }

    private let dismissedSshConfigKey = "pidesk.dismissedSshConfigIds"
    private let sshConfigPermissionKey = "pidesk.sshConfigPermission"

    private var sshConfigPath: String {
        (NSHomeDirectory() as NSString).appendingPathComponent(".ssh/config")
    }

    private var isSshConfigAllowed: Bool {
        UserDefaults.standard.string(forKey: sshConfigPermissionKey) == "allowed"
    }

    private func readSshConfig() -> String? {
        try? String(contentsOfFile: sshConfigPath, encoding: .utf8)
    }

    func approveSshConfigAccess() {
        UserDefaults.standard.set("allowed", forKey: sshConfigPermissionKey)
        showSshConfigPrompt = false
        syncFromSshConfig(silent: false)
    }

    func declineSshConfigAccess() {
        UserDefaults.standard.set("declined", forKey: sshConfigPermissionKey)
        showSshConfigPrompt = false
    }

    func removeHost(_ id: String) {
        guard id != HostStore.defaultDemoHost.id else { return }
        hosts.removeAll { $0.id == id }
        HostStore.save(hosts)
        if id.hasPrefix("ssh-cfg-") {
            var dismissed = Set(UserDefaults.standard.stringArray(forKey: dismissedSshConfigKey) ?? [])
            dismissed.insert(id)
            UserDefaults.standard.set(Array(dismissed), forKey: dismissedSshConfigKey)
        }
        KeychainStore.deleteSecret(for: "ssh:\(id)")
        KeychainStore.deleteSecret(for: "sudo:\(id)")
        KeychainStore.deleteSecret(for: "hostkey:\(id)")
        if selectedHostId == id {
            selectHost(HostStore.defaultDemoHost.id)
        }
    }

    func importFromSshConfig() {
        UserDefaults.standard.set("allowed", forKey: sshConfigPermissionKey)
        showSshConfigPrompt = false
        syncFromSshConfig(silent: false)
    }

    func syncFromSshConfig(silent: Bool) {
        guard let content = readSshConfig() else {
            if !silent {
                lastError = "No ~/.ssh/config found"
            }
            return
        }
        if !silent {
            UserDefaults.standard.removeObject(forKey: dismissedSshConfigKey)
        }
        let dismissed = Set(UserDefaults.standard.stringArray(forKey: dismissedSshConfigKey) ?? [])
        let parsed = parseSshConfigEntries(content: content)
        var added = 0
        for p in parsed {
            if silent && dismissed.contains(p.id) {
                continue
            }
            let exists = hosts.contains {
                $0.id == p.id
                    || ($0.hostname.caseInsensitiveCompare(p.hostname) == .orderedSame && $0.port == p.port)
            }
            if !exists {
                let host = SavedHost(
                    id: p.id,
                    name: p.name,
                    hostname: p.hostname,
                    port: p.port,
                    username: p.username,
                    isDemo: false,
                    authMethod: p.authMethod,
                    saveSudoPassword: false
                )
                hosts.append(host)
                added += 1
            }
        }
        if added > 0 {
            HostStore.save(hosts)
        } else if !silent {
            lastError = "No new hosts found in ~/.ssh/config"
        }
    }

    func prepareAddHost(name: String = "", hostname: String = "", ip: String? = nil, port: UInt16 = 22) {
        prefillName = name
        prefillHostname = hostname
        prefillPort = port
        prefillUsername = NSUserName()
        prefillKeyPath = "~/.ssh/id_ed25519"
        prefillAuthMethod = .sshAgent

        if isSshConfigAllowed, let cfg = readSshConfig() {
            let queryHost = hostname.isEmpty ? (ip ?? "") : hostname
            if let matched = resolveSshConfigHost(content: cfg, hostname: queryHost, ip: ip) {
                prefillUsername = matched.username
                prefillPort = matched.port
                prefillAuthMethod = matched.authMethod
                if case let .sshKey(keyPath, _) = matched.authMethod {
                    prefillKeyPath = keyPath ?? "~/.ssh/id_ed25519"
                }
            }
        }
        showAddHostSheet = true
    }

    func killProcess(pid: UInt32, force: Bool) {
        guard let session else { return }
        let signal: FfiProcessSignal = force ? .sigKill : .sigTerm
        Task {
            do {
                try await Task.detached {
                    try session.killProcess(pid: pid, signal: signal)
                }.value
                await refreshProcessesAndContainers()
            } catch {
                self.lastError = error.localizedDescription
            }
        }
    }

    func performContainerAction(id: String, action: FfiContainerAction) {
        guard let session else { return }
        Task {
            do {
                try await Task.detached {
                    try session.containerAction(id: id, action: action)
                }.value
                await refreshProcessesAndContainers()
            } catch {
                self.lastError = error.localizedDescription
            }
        }
    }

    func loadLogs(for containerId: String) {
        stopLogStream()
        selectedContainerId = containerId
        selectedContainerDetails = nil
        containerLogs = []
        isLoadingContainerDetails = true
        guard let session else { return }

        Task {
            do {
                let details = try await Task.detached {
                    try session.inspectContainer(id: containerId)
                }.value
                self.selectedContainerDetails = details
                self.isLoadingContainerDetails = false
            } catch {
                self.isLoadingContainerDetails = false
            }
        }

        startLogStream(session: session, containerId: containerId)
    }

    func closeContainerDrawer() {
        stopLogStream()
        selectedContainerId = nil
        selectedContainerDetails = nil
        containerLogs = []
    }

    private func startLogStream(session: PiDeskSession, containerId: String) {
        logStreamTask = Task {
            do {
                let stream = try await Task.detached {
                    try session.openLogStream(id: containerId, tail: 200)
                }.value
                self.activeLogStream = stream

                while !Task.isCancelled {
                    let batch = await Task.detached(priority: .utility) {
                        stream.nextBatch(maxLines: 50, timeoutMs: 400)
                    }.value
                    if !batch.isEmpty && !self.logsPaused {
                        self.containerLogs.append(contentsOf: batch)
                        if self.containerLogs.count > 1000 {
                            self.containerLogs.removeFirst(self.containerLogs.count - 1000)
                        }
                    }
                    if stream.isClosed() {
                        break
                    }
                }
            } catch {
                if !Task.isCancelled {
                    self.lastError = error.localizedDescription
                }
            }
        }
    }

    private func stopLogStream() {
        logStreamTask?.cancel()
        logStreamTask = nil
        activeLogStream?.close()
        activeLogStream = nil
    }

    func triggerSystemAction(_ action: FfiSystemAction, sudoPassword: String? = nil) {
        guard let session, let host = selectedHost else { return }
        let storedSudo = host.saveSudoPassword ? KeychainStore.loadSecret(for: "sudo:\(host.id)") : nil
        let effectiveSudo = sudoPassword ?? storedSudo

        Task {
            do {
                try await Task.detached {
                    try session.systemAction(action: action, sudoPassword: effectiveSudo)
                }.value
            } catch let ffiErr as FfiError {
                if case .SudoRequired = ffiErr {
                    self.pendingSudoAction = action
                } else {
                    self.lastError = ffiErr.localizedDescription
                }
            } catch {
                self.lastError = error.localizedDescription
            }
        }
    }

    func submitSudoPassword(_ password: String, saveInKeychain: Bool) {
        guard let action = pendingSudoAction, let host = selectedHost else { return }
        pendingSudoAction = nil
        if saveInKeychain && !password.isEmpty {
            KeychainStore.saveSecret(password, for: "sudo:\(host.id)")
            if let idx = hosts.firstIndex(where: { $0.id == host.id }) {
                hosts[idx].saveSudoPassword = true
                HostStore.save(hosts)
            }
        }
        triggerSystemAction(action, sudoPassword: password)
    }

    private func startPolling() {
        pollTask?.cancel()
        pollTask = Task {
            while !Task.isCancelled {
                await pollOnce()
                try? await Task.sleep(for: .seconds(2))
            }
        }
    }

    private func pollOnce() async {
        guard let session else { return }
        do {
            let (metrics, hist) = try await Task.detached(priority: .utility) {
                let m = try session.pollMetrics()
                let h = session.metricsHistory()
                return (m, h)
            }.value
            self.currentMetrics = metrics
            self.history = hist
            await refreshProcessesAndContainers()
        } catch {
            self.lastError = error.localizedDescription
        }
    }

    private func refreshProcessesAndContainers() async {
        guard let session else { return }
        let procs = try? await Task.detached(priority: .utility) {
            try session.listProcesses()
        }.value
        let conts = try? await Task.detached(priority: .utility) {
            try session.listContainers()
        }.value
        if let procs { self.processes = procs }
        if let conts {
            self.containers = conts
            recordContainerHistory(conts)
        }
    }

    private func recordContainerHistory(_ conts: [FfiDockerContainer]) {
        let now = Date()
        for c in conts {
            let rx = c.netRxBytes ?? 0
            let tx = c.netTxBytes ?? 0
            let br = c.blockReadBytes ?? 0
            let bw = c.blockWriteBytes ?? 0

            var rxRate = 0.0
            var txRate = 0.0
            var brRate = 0.0
            var bwRate = 0.0

            if let prev = prevContainerCounters[c.id] {
                let dt = max(0.5, now.timeIntervalSince(prev.timestamp))
                rxRate = rx >= prev.netRx ? Double(rx - prev.netRx) / dt : 0.0
                txRate = tx >= prev.netTx ? Double(tx - prev.netTx) / dt : 0.0
                brRate = br >= prev.blockRead ? Double(br - prev.blockRead) / dt : 0.0
                bwRate = bw >= prev.blockWrite ? Double(bw - prev.blockWrite) / dt : 0.0
            }

            prevContainerCounters[c.id] = ContainerCounterSnapshot(
                timestamp: now,
                netRx: rx,
                netTx: tx,
                blockRead: br,
                blockWrite: bw
            )

            let point = ContainerMetricPoint(
                timestamp: now,
                cpuPercent: Double(c.cpuPercent ?? 0),
                memoryPercent: Double(c.memoryPercent ?? 0),
                memoryBytes: c.memoryBytes ?? 0,
                netRxPerSec: rxRate,
                netTxPerSec: txRate,
                blockReadPerSec: brRate,
                blockWritePerSec: bwRate,
                pids: c.pids ?? 0
            )
            var hist = containerHistory[c.id] ?? []
            hist.append(point)
            if hist.count > 150 {
                hist.removeFirst(hist.count - 150)
            }
            containerHistory[c.id] = hist
        }
    }
}
