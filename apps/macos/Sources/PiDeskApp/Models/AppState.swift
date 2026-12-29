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
    case services
    case files
    case gpio
    case terminal

    var id: String { rawValue }

    var localizedTitle: String {
        switch self {
        case .overview: return L("tab.overview")
        case .processes: return L("tab.processes")
        case .docker: return L("tab.docker")
        case .services: return L("tab.services")
        case .files: return L("tab.files")
        case .gpio: return L("tab.gpio")
        case .terminal: return L("tab.terminal")
        }
    }

    var systemImage: String {
        switch self {
        case .overview: return "gauge.with.dots.needle.67percent"
        case .processes: return "list.bullet.rectangle"
        case .docker: return "shippingbox"
        case .services: return "gearshape.2"
        case .files: return "folder"
        case .gpio: return "cpu"
        case .terminal: return "terminal"
        }
    }
}

struct PendingSudoRequest: Identifiable {
    enum Kind {
        case system(FfiSystemAction)
        case service(unit: String, action: FfiServiceAction)
        case gpio(bcmGpio: UInt8, action: FfiGpioPinAction)
        case installAgent(enableDockerGroup: Bool)
        case uninstallAgent
        case fetchAgentData
    }

    let hostId: String
    let kind: Kind

    var isAgentRequest: Bool {
        switch kind {
        case .installAgent, .uninstallAgent, .fetchAgentData:
            return true
        case .system, .service, .gpio:
            return false
        }
    }

    var id: String {
        switch kind {
        case let .system(act): return "\(hostId)-sys-\(act)"
        case let .service(unit, act): return "\(hostId)-svc-\(unit)-\(act)"
        case let .gpio(bcm, act): return "\(hostId)-gpio-\(bcm)-\(act)"
        case let .installAgent(docker): return "\(hostId)-agent-install-\(docker)"
        case .uninstallAgent: return "\(hostId)-agent-uninstall"
        case .fetchAgentData: return "\(hostId)-agent-fetch"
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

    var selectedHostId: String? = nil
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

    var services: [FfiSystemdService] = []
    var selectedServiceUnit: String?
    var serviceLogs: [FfiLogLine] = []
    var isLoadingServiceLogs: Bool = false

    var terminalOutput: String = ""
    var isTerminalConnected: Bool = false

    var currentRemotePath: String = "~"
    var fileEntries: [FfiRemoteFileEntry] = []
    var isLoadingFiles: Bool = false
    var selectedFileEntry: FfiRemoteFileEntry?
    var selectedFilePreviewText: String?
    var isBinaryPreview: Bool = false

    var gpioPins: [FfiGpioPin] = []
    var isLoadingGpio: Bool = false

    var showAgentSheet: Bool = false
    var agentStatus: FfiAgentStatus?
    var agentStatusError: String?
    var isLoadingAgentStatus: Bool = false
    var isInstallingAgent: Bool = false
    var agentHistory: [FfiSystemMetrics] = []
    var agentAlerts: [FfiAlertEvent] = []
    var isLoadingAgentData: Bool = false

    var lastError: String?
    var isConnecting: Bool = false
    var showSshConfigPrompt: Bool = false
    var showAddHostSheet: Bool = false
    var showHostExportSheet: Bool = false
    var prefillHostname: String = ""
    var prefillName: String = ""
    var prefillPort: UInt16 = 22
    var prefillUsername: String = "pi"
    var prefillKeyPath: String = "~/.ssh/id_ed25519"
    var prefillAuthMethod: FfiAuthMethod = .sshAgent
    var pendingHostKeyPrompt: HostKeyPrompt?
    var pendingSudoRequest: PendingSudoRequest?
    var themePreference: ThemePreference = ThemePreference(
        rawValue: UserDefaults.standard.string(forKey: "pidesk.theme") ?? "system"
    ) ?? .system
    var availableUpdate: AvailableUpdate?
    var updateCheckEnabled: Bool = UserDefaults.standard.object(forKey: "pidesk.updateCheckEnabled") as? Bool ?? true

    let bonjour = BonjourDiscoveryService()

    private var session: PiDeskSession?
    private var connectTask: Task<Void, Never>?
    private var pollTask: Task<Void, Never>?
    private var logStreamTask: Task<Void, Never>?
    private var activeLogStream: FfiLogStream?
    private var terminalReadTask: Task<Void, Never>?
    private var activeTerminal: FfiTerminalSession?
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
        selectedHostId = hosts.first?.id
        bonjour.start()
        if selectedHostId != nil {
            connectSelectedHost()
        }
        if updateCheckEnabled {
            checkForUpdates(manual: false)
        }
    }

    func checkForUpdates(manual: Bool) {
        Task {
            let latest = await UpdateChecker.checkLatest()
            let dismissed = UserDefaults.standard.string(forKey: "pidesk.dismissedUpdateVersion")
            if let latest, manual || latest.version != dismissed {
                self.availableUpdate = latest
            } else if manual {
                self.availableUpdate = nil
            }
        }
    }

    func dismissAvailableUpdate() {
        if let version = availableUpdate?.version {
            UserDefaults.standard.set(version, forKey: "pidesk.dismissedUpdateVersion")
        }
        availableUpdate = nil
    }

    func setUpdateCheckEnabled(_ enabled: Bool) {
        updateCheckEnabled = enabled
        UserDefaults.standard.set(enabled, forKey: "pidesk.updateCheckEnabled")
        if !enabled {
            availableUpdate = nil
        } else {
            checkForUpdates(manual: true)
        }
    }

    func selectHost(_ id: String?) {
        guard selectedHostId != id || session == nil else { return }
        selectedHostId = id
        connectSelectedHost()
    }

    func addDemoHost() {
        if !hosts.contains(where: { $0.id == HostStore.defaultDemoHost.id }) {
            hosts.append(HostStore.defaultDemoHost)
            HostStore.save(hosts)
        }
        selectHost(HostStore.defaultDemoHost.id)
    }

    func cycleTheme() {
        themePreference = themePreference.next
        UserDefaults.standard.set(themePreference.rawValue, forKey: "pidesk.theme")
    }

    func connectSelectedHost() {
        connectTask?.cancel()
        connectTask = nil
        pollTask?.cancel()
        stopLogStream()
        closeTerminal()
        let oldSession = session
        session = nil
        if let oldSession {
            Task.detached { oldSession.disconnect() }
        }
        isConnecting = false
        lastError = nil
        pendingHostKeyPrompt = nil
        pendingSudoRequest = nil
        currentMetrics = nil
        history = []
        processes = []
        containers = []
        containerHistory = [:]
        prevContainerCounters = [:]
        selectedContainerId = nil
        selectedContainerDetails = nil
        containerLogs = []
        services = []
        selectedServiceUnit = nil
        serviceLogs = []
        terminalOutput = ""
        currentRemotePath = "~"
        fileEntries = []
        selectedFileEntry = nil
        selectedFilePreviewText = nil
        isBinaryPreview = false
        gpioPins = []
        agentStatus = nil
        agentStatusError = nil
        isLoadingAgentStatus = false
        isInstallingAgent = false
        agentHistory = []
        agentAlerts = []
        isLoadingAgentData = false

        guard let host = selectedHost else { return }

        if host.isDemo {
            session = PiDeskSession.newDemo(hostName: host.hostname)
            startPolling()
            refreshAgentStatus()
            return
        }

        isConnecting = true
        let secret = KeychainStore.loadSecret(for: "ssh:\(host.id)")
        let expectedFp = KeychainStore.loadSecret(for: "hostkey:\(host.id)")
        let profile = host.toFfiProfile()

        connectTask = Task {
            do {
                let newSession = try await Task.detached(priority: .userInitiated) {
                    try PiDeskSession.newSsh(
                        profile: profile,
                        secret: secret,
                        expectedFingerprint: expectedFp
                    )
                }.value
                guard !Task.isCancelled, self.selectedHostId == host.id else {
                    Task.detached { newSession.disconnect() }
                    return
                }
                self.session = newSession
                self.isConnecting = false
                self.startPolling()
                self.refreshAgentStatus()
            } catch let ffiErr as FfiError {
                guard !Task.isCancelled, self.selectedHostId == host.id else { return }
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
                guard !Task.isCancelled, self.selectedHostId == host.id else { return }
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

    func exportHostsEncrypted(passphrase: String) throws -> String {
        let exportable = hosts.filter { !$0.isDemo }.map { $0.toFfiProfile() }
        return try exportHostsUri(hosts: exportable, passphrase: passphrase)
    }

    func importHostsEncrypted(uri: String, passphrase: String) throws -> Int {
        let imported = try importHostsUri(uri: uri, passphrase: passphrase)
        var added = 0
        for p in imported {
            let exists = hosts.contains {
                $0.hostname.caseInsensitiveCompare(p.hostname) == .orderedSame
                    && $0.port == p.port
                    && $0.username == p.username
            }
            if !exists {
                let host = SavedHost(
                    id: UUID().uuidString,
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
            if selectedHostId == nil {
                selectHost(hosts.first?.id)
            }
        }
        return added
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
            selectHost(hosts.first?.id)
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
            if selectedHostId == nil {
                selectHost(hosts.first?.id)
            }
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
        activeLogStream?.stop()
        activeLogStream = nil
    }

    func triggerSystemAction(_ action: FfiSystemAction, sudoPassword: String? = nil) {
        guard let session, let host = selectedHost else { return }
        let activeHostId = host.id
        let storedSudo = host.saveSudoPassword ? KeychainStore.loadSecret(for: "sudo:\(host.id)") : nil
        let effectiveSudo = sudoPassword ?? storedSudo

        Task {
            do {
                try await Task.detached {
                    try session.systemAction(action: action, sudoPassword: effectiveSudo)
                }.value
            } catch let ffiErr as FfiError {
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                if case .SudoRequired = ffiErr {
                    self.pendingSudoRequest = PendingSudoRequest(hostId: activeHostId, kind: .system(action))
                } else {
                    self.lastError = ffiErr.localizedDescription
                }
            } catch {
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                self.lastError = error.localizedDescription
            }
        }
    }

    func refreshServices() {
        guard let session else { return }
        Task {
            do {
                let list = try await Task.detached(priority: .utility) {
                    try session.listServices()
                }.value
                self.services = list
            } catch {
                self.lastError = error.localizedDescription
            }
        }
    }

    func performServiceAction(unit: String, action: FfiServiceAction, sudoPassword: String? = nil) {
        guard let session, let host = selectedHost else { return }
        let activeHostId = host.id
        let storedSudo = host.saveSudoPassword ? KeychainStore.loadSecret(for: "sudo:\(host.id)") : nil
        let effectiveSudo = sudoPassword ?? storedSudo

        Task {
            do {
                try await Task.detached(priority: .userInitiated) {
                    try session.serviceAction(unit: unit, action: action, sudoPassword: effectiveSudo)
                }.value
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                refreshServices()
                if selectedServiceUnit == unit {
                    loadServiceLogs(unit: unit)
                }
            } catch let ffiErr as FfiError {
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                if case .SudoRequired = ffiErr {
                    self.pendingSudoRequest = PendingSudoRequest(hostId: activeHostId, kind: .service(unit: unit, action: action))
                } else {
                    self.lastError = ffiErr.localizedDescription
                }
            } catch {
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                self.lastError = error.localizedDescription
            }
        }
    }

    func loadServiceLogs(unit: String, tail: UInt32 = 200) {
        selectedServiceUnit = unit
        isLoadingServiceLogs = true
        guard let session else { return }
        Task {
            do {
                let lines = try await Task.detached(priority: .userInitiated) {
                    try session.fetchServiceLogs(unit: unit, tail: tail)
                }.value
                if self.selectedServiceUnit == unit {
                    self.serviceLogs = lines
                    self.isLoadingServiceLogs = false
                }
            } catch {
                self.isLoadingServiceLogs = false
                self.lastError = error.localizedDescription
            }
        }
    }

    func closeServiceDetail() {
        selectedServiceUnit = nil
        serviceLogs = []
        isLoadingServiceLogs = false
    }

    func openTerminal(cols: UInt32 = 100, rows: UInt32 = 30) {
        closeTerminal()
        guard let session else { return }
        Task {
            do {
                let term = try await Task.detached(priority: .userInitiated) {
                    try session.openTerminal(cols: cols, rows: rows)
                }.value
                self.activeTerminal = term
                self.isTerminalConnected = true
                self.terminalReadTask = Task {
                    while !Task.isCancelled {
                        let chunk = await Task.detached(priority: .userInitiated) {
                            term.readOutput(timeoutMs: 120)
                        }.value
                        if !chunk.isEmpty {
                            let text = Self.cleanAnsiOutput(String(decoding: chunk, as: UTF8.self))
                            self.appendTerminalText(text)
                        }
                        if term.isClosed() {
                            self.isTerminalConnected = false
                            break
                        }
                    }
                }
            } catch {
                self.isTerminalConnected = false
                self.lastError = error.localizedDescription
            }
        }
    }

    func sendTerminalCommand(_ line: String) {
        guard let term = activeTerminal else { return }
        let payload = line + "\n"
        Task.detached(priority: .userInitiated) {
            try? term.writeText(text: payload)
        }
    }

    func sendTerminalRaw(_ bytes: [UInt8]) {
        guard let term = activeTerminal else { return }
        let data = Data(bytes)
        Task.detached(priority: .userInitiated) {
            try? term.writeBytes(data: data)
        }
    }

    func clearTerminalOutput() {
        terminalOutput = ""
    }

    func closeTerminal() {
        terminalReadTask?.cancel()
        terminalReadTask = nil
        activeTerminal?.stop()
        activeTerminal = nil
        isTerminalConnected = false
    }

    private func appendTerminalText(_ text: String) {
        var next = terminalOutput + text
        if next.count > 120_000 {
            next = String(next.suffix(100_000))
        }
        terminalOutput = next
    }

    private static func cleanAnsiOutput(_ raw: String) -> String {
        var s = raw.replacingOccurrences(of: "\r\n", with: "\n")
        s = s.replacingOccurrences(of: "\r", with: "")
        // Strip ANSI CSI & OSC escape sequences cleanly for readable text output.
        s = s.replacingOccurrences(
            of: "\u{001B}\\[[0-9;?]*[ -/]*[@-~]",
            with: "",
            options: .regularExpression
        )
        s = s.replacingOccurrences(
            of: "\u{001B}\\][^\u{0007}\u{001B}]*(\u{0007}|\u{001B}\\\\)",
            with: "",
            options: .regularExpression
        )
        return s
    }

    func submitSudoPassword(_ password: String, saveInKeychain: Bool) {
        guard let request = pendingSudoRequest, let host = selectedHost, request.hostId == host.id else {
            pendingSudoRequest = nil
            return
        }
        pendingSudoRequest = nil
        if saveInKeychain && !password.isEmpty {
            KeychainStore.saveSecret(password, for: "sudo:\(host.id)")
            if let idx = hosts.firstIndex(where: { $0.id == host.id }) {
                hosts[idx].saveSudoPassword = true
                HostStore.save(hosts)
            }
        }
        switch request.kind {
        case let .system(action):
            triggerSystemAction(action, sudoPassword: password)
        case let .service(unit, action):
            performServiceAction(unit: unit, action: action, sudoPassword: password)
        case let .gpio(bcmGpio, action):
            performGpioAction(bcmGpio: bcmGpio, action: action, sudoPassword: password)
        case let .installAgent(enableDockerGroup):
            installAgent(enableDockerGroup: enableDockerGroup, sudoPassword: password)
        case .uninstallAgent:
            uninstallAgent(sudoPassword: password)
        case .fetchAgentData:
            fetchAgentData(sudoPassword: password)
        }
    }

    func refreshAgentStatus() {
        guard let session else { return }
        let activeHostId = selectedHostId
        agentStatusError = nil
        isLoadingAgentStatus = true
        Task {
            do {
                let status = try await Task.detached(priority: .utility) {
                    try session.getAgentStatus()
                }.value
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                self.agentStatus = status
                self.agentStatusError = nil
                self.isLoadingAgentStatus = false
            } catch {
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                self.isLoadingAgentStatus = false
                self.agentStatusError = error.localizedDescription
                self.lastError = error.localizedDescription
            }
        }
    }

    func installAgent(enableDockerGroup: Bool, sudoPassword: String? = nil) {
        guard let session, let host = selectedHost else { return }
        let activeHostId = host.id
        let storedSudo = host.saveSudoPassword ? KeychainStore.loadSecret(for: "sudo:\(host.id)") : nil
        let effectiveSudo = sudoPassword ?? storedSudo
        lastError = nil
        isInstallingAgent = true
        Task {
            do {
                let opts = FfiAgentInstallOptions(version: nil, enableDockerGroup: enableDockerGroup)
                let status = try await Task.detached(priority: .userInitiated) {
                    try session.installAgent(options: opts, sudoPassword: effectiveSudo)
                }.value
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                self.agentStatus = status
                self.agentStatusError = nil
                self.isInstallingAgent = false
                self.fetchAgentData(sudoPassword: effectiveSudo)
            } catch let ffiErr as FfiError {
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                self.isInstallingAgent = false
                if case .SudoRequired = ffiErr {
                    self.pendingSudoRequest = PendingSudoRequest(
                        hostId: activeHostId,
                        kind: .installAgent(enableDockerGroup: enableDockerGroup)
                    )
                } else {
                    self.lastError = ffiErr.localizedDescription
                }
            } catch {
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                self.isInstallingAgent = false
                self.lastError = error.localizedDescription
            }
        }
    }

    func uninstallAgent(sudoPassword: String? = nil) {
        guard let session, let host = selectedHost else { return }
        let activeHostId = host.id
        let storedSudo = host.saveSudoPassword ? KeychainStore.loadSecret(for: "sudo:\(host.id)") : nil
        let effectiveSudo = sudoPassword ?? storedSudo
        lastError = nil
        isInstallingAgent = true
        Task {
            do {
                try await Task.detached(priority: .userInitiated) {
                    try session.uninstallAgent(sudoPassword: effectiveSudo)
                }.value
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                self.isInstallingAgent = false
                self.agentHistory = []
                self.agentAlerts = []
                self.refreshAgentStatus()
            } catch let ffiErr as FfiError {
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                self.isInstallingAgent = false
                if case .SudoRequired = ffiErr {
                    self.pendingSudoRequest = PendingSudoRequest(hostId: activeHostId, kind: .uninstallAgent)
                } else {
                    self.lastError = ffiErr.localizedDescription
                }
            } catch {
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                self.isInstallingAgent = false
                self.lastError = error.localizedDescription
            }
        }
    }

    func fetchAgentData(sudoPassword: String? = nil) {
        guard let session, let host = selectedHost else { return }
        let activeHostId = host.id
        let storedSudo = host.saveSudoPassword ? KeychainStore.loadSecret(for: "sudo:\(host.id)") : nil
        let effectiveSudo = sudoPassword ?? storedSudo
        lastError = nil
        isLoadingAgentData = true
        Task {
            do {
                let (hist, alerts) = try await Task.detached(priority: .utility) {
                    let h = try session.fetchAgentHistory(sudoPassword: effectiveSudo)
                    let a = try session.fetchAgentAlerts(sudoPassword: effectiveSudo)
                    return (h, a)
                }.value
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                self.agentHistory = hist
                self.agentAlerts = alerts
                self.isLoadingAgentData = false
            } catch let ffiErr as FfiError {
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                self.isLoadingAgentData = false
                if case .SudoRequired = ffiErr {
                    self.pendingSudoRequest = PendingSudoRequest(hostId: activeHostId, kind: .fetchAgentData)
                } else {
                    self.lastError = ffiErr.localizedDescription
                }
            } catch {
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                self.isLoadingAgentData = false
                self.lastError = error.localizedDescription
            }
        }
    }

    func loadDirectory(_ path: String) {
        guard let session else { return }
        isLoadingFiles = true
        Task {
            do {
                let listing = try await Task.detached(priority: .userInitiated) {
                    try session.listDirectory(path: path)
                }.value
                self.currentRemotePath = listing.currentPath
                self.fileEntries = listing.entries
                self.isLoadingFiles = false
            } catch {
                self.isLoadingFiles = false
                self.lastError = error.localizedDescription
            }
        }
    }

    func navigateUpDirectory() {
        let cur = currentRemotePath.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        if cur.isEmpty {
            loadDirectory("/")
            return
        }
        let parent = (currentRemotePath as NSString).deletingLastPathComponent
        loadDirectory(parent.isEmpty ? "/" : parent)
    }

    func previewFile(_ entry: FfiRemoteFileEntry) {
        guard let session, entry.kind != .directory else { return }
        selectedFileEntry = entry
        selectedFilePreviewText = nil
        isBinaryPreview = false
        Task {
            do {
                let data = try await Task.detached(priority: .userInitiated) {
                    try session.readFileBytes(path: entry.path, maxBytes: 512 * 1024)
                }.value
                if let text = String(data: data, encoding: .utf8) {
                    self.selectedFilePreviewText = text
                    self.isBinaryPreview = false
                } else {
                    self.selectedFilePreviewText = nil
                    self.isBinaryPreview = true
                }
            } catch {
                self.lastError = error.localizedDescription
            }
        }
    }

    func savePreviewedFile(content: String) {
        guard let session, let entry = selectedFileEntry else { return }
        let data = Data(content.utf8)
        Task {
            do {
                try await Task.detached(priority: .userInitiated) {
                    try session.writeFileBytes(path: entry.path, data: data)
                }.value
                self.selectedFilePreviewText = content
                self.loadDirectory(self.currentRemotePath)
            } catch {
                self.lastError = error.localizedDescription
            }
        }
    }

    func uploadLocalFile(from url: URL) {
        guard let session else { return }
        guard let data = try? Data(contentsOf: url) else {
            lastError = "Could not read local file"
            return
        }
        let fileName = url.lastPathComponent
        let dest = currentRemotePath == "/" ? "/\(fileName)" : "\(currentRemotePath)/\(fileName)"
        Task {
            do {
                try await Task.detached(priority: .userInitiated) {
                    try session.writeFileBytes(path: dest, data: data)
                }.value
                self.loadDirectory(self.currentRemotePath)
            } catch {
                self.lastError = error.localizedDescription
            }
        }
    }

    func downloadFile(_ entry: FfiRemoteFileEntry, to url: URL) {
        guard let session else { return }
        Task {
            do {
                let data = try await Task.detached(priority: .userInitiated) {
                    try session.readFileBytes(path: entry.path, maxBytes: 25 * 1024 * 1024)
                }.value
                try data.write(to: url)
            } catch {
                self.lastError = error.localizedDescription
            }
        }
    }

    func createRemoteFolder(name: String) {
        guard let session else { return }
        let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return }
        let dest = currentRemotePath == "/" ? "/\(clean)" : "\(currentRemotePath)/\(clean)"
        Task {
            do {
                try await Task.detached(priority: .userInitiated) {
                    try session.createDirectory(path: dest)
                }.value
                self.loadDirectory(self.currentRemotePath)
            } catch {
                self.lastError = error.localizedDescription
            }
        }
    }

    func deleteRemoteEntry(_ entry: FfiRemoteFileEntry) {
        guard let session else { return }
        Task {
            do {
                try await Task.detached(priority: .userInitiated) {
                    try session.deletePath(path: entry.path)
                }.value
                if self.selectedFileEntry?.path == entry.path {
                    self.selectedFileEntry = nil
                    self.selectedFilePreviewText = nil
                }
                self.loadDirectory(self.currentRemotePath)
            } catch {
                self.lastError = error.localizedDescription
            }
        }
    }

    func refreshGpio() {
        guard let session else { return }
        isLoadingGpio = true
        Task {
            do {
                let pins = try await Task.detached(priority: .utility) {
                    try session.listGpioPins()
                }.value
                self.gpioPins = pins
                self.isLoadingGpio = false
            } catch {
                self.isLoadingGpio = false
                self.lastError = error.localizedDescription
            }
        }
    }

    func performGpioAction(bcmGpio: UInt8, action: FfiGpioPinAction, sudoPassword: String? = nil) {
        guard let session, let host = selectedHost else { return }
        let activeHostId = host.id
        let storedSudo = host.saveSudoPassword ? KeychainStore.loadSecret(for: "sudo:\(host.id)") : nil
        let effectiveSudo = sudoPassword ?? storedSudo

        Task {
            do {
                try await Task.detached(priority: .userInitiated) {
                    try session.setGpioPin(bcmGpio: bcmGpio, action: action, sudoPassword: effectiveSudo)
                }.value
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                self.refreshGpio()
            } catch let ffiErr as FfiError {
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                if case .SudoRequired = ffiErr {
                    self.pendingSudoRequest = PendingSudoRequest(
                        hostId: activeHostId,
                        kind: .gpio(bcmGpio: bcmGpio, action: action)
                    )
                } else {
                    self.lastError = ffiErr.localizedDescription
                }
            } catch {
                guard self.selectedHostId == activeHostId,
                      (self.session as AnyObject?) === (session as AnyObject) else { return }
                self.lastError = error.localizedDescription
            }
        }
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
        let activeHostId = selectedHostId
        do {
            let (metrics, hist) = try await Task.detached(priority: .utility) {
                let m = try session.pollMetrics()
                let h = session.metricsHistory()
                return (m, h)
            }.value
            guard !Task.isCancelled,
                  self.selectedHostId == activeHostId,
                  (self.session as AnyObject?) === (session as AnyObject) else { return }
            self.currentMetrics = metrics
            self.history = hist
            await refreshProcessesAndContainers()
        } catch {
            guard !Task.isCancelled,
                  self.selectedHostId == activeHostId,
                  (self.session as AnyObject?) === (session as AnyObject) else { return }
            self.lastError = error.localizedDescription
        }
    }

    private func refreshProcessesAndContainers() async {
        guard let session else { return }
        let activeHostId = selectedHostId
        let procs = try? await Task.detached(priority: .utility) {
            try session.listProcesses()
        }.value
        let conts = try? await Task.detached(priority: .utility) {
            try session.listContainers()
        }.value
        guard !Task.isCancelled,
              self.selectedHostId == activeHostId,
              (self.session as AnyObject?) === (session as AnyObject) else { return }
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
