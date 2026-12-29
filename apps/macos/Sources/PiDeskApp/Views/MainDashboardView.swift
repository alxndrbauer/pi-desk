import AppKit
import PiDeskFFI
import SwiftUI

struct MainDashboardView: View {
    @Bindable var appState: AppState
    @ViewState private var confirmReboot = false
    @ViewState private var showSidebar = true

    private var runningContainersCount: Int {
        appState.containers.filter { $0.state == .running }.count
    }

    private var unsavedDiscoveredHosts: [DiscoveredLanHost] {
        appState.bonjour.discoveredHosts.filter { found in
            !appState.hosts.contains { saved in
                saved.hostname.caseInsensitiveCompare(found.hostname) == .orderedSame
                    || (found.ip != nil && saved.hostname.caseInsensitiveCompare(found.ip!) == .orderedSame)
                    || saved.name.caseInsensitiveCompare(found.name) == .orderedSame
            }
        }
    }

    var body: some View {
        HStack(spacing: 0) {
            if showSidebar {
                // Left Frosted Sidebar
                VStack(alignment: .leading, spacing: 0) {
                SidebarBrandHeader(appState: appState)

                ScrollView {
                    VStack(alignment: .leading, spacing: 18) {
                        // Saved Hosts
                        VStack(alignment: .leading, spacing: 6) {
                            Text(L("sidebar.hosts"))
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                                .padding(.horizontal, 6)

                            if appState.hosts.isEmpty {
                                Text(L("empty.no_hosts_sidebar"))
                                    .font(.caption)
                                    .foregroundStyle(.tertiary)
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 6)
                            } else {
                                ForEach(appState.hosts) { host in
                                    SavedHostCard(
                                        host: host,
                                        isSelected: appState.selectedHostId == host.id,
                                        metrics: appState.selectedHostId == host.id ? appState.currentMetrics : nil,
                                        onSelect: { appState.selectHost(host.id) },
                                        onDelete: { appState.removeHost(host.id) }
                                    )
                                }
                            }
                        }

                        // LAN Discovered (always visible)
                        VStack(alignment: .leading, spacing: 6) {
                            HStack {
                                Text(L("sidebar.discovered"))
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                Spacer()
                                if appState.bonjour.isScanningLan {
                                    ProgressView().controlSize(.mini)
                                } else {
                                    Button {
                                        appState.bonjour.scanLanSsh()
                                    } label: {
                                        Image(systemName: "arrow.clockwise")
                                            .font(.caption)
                                    }
                                    .buttonStyle(.plain)
                                    .foregroundStyle(Color.accentColor)
                                    .help(L("discovery.scan"))
                                }
                            }
                            .padding(.horizontal, 6)

                            if unsavedDiscoveredHosts.isEmpty && !appState.bonjour.isScanningLan {
                                Text(L("discovery.empty"))
                                    .font(.caption)
                                    .foregroundStyle(.tertiary)
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 6)
                            } else {
                                ForEach(unsavedDiscoveredHosts) { found in
                                    DiscoveredHostRow(found: found) {
                                        appState.prepareAddHost(
                                            name: found.name,
                                            hostname: found.hostname,
                                            ip: found.ip,
                                            port: found.port
                                        )
                                    }
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                }

                // Compact v2+ Roadmap Strip
                VStack(alignment: .leading, spacing: 4) {
                    Text(L("sidebar.roadmap"))
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.tertiary)
                    Text(L("sidebar.roadmap.items"))
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.primary.opacity(0.03))
            }
            .frame(width: 252)
            .background(PiPalette.sidebar)

            Rectangle()
                .fill(PiPalette.border)
                .frame(width: 1)
            }

            // Right Main Workspace
            VStack(spacing: 0) {
                WorkspaceTopBar(
                    appState: appState,
                    runningContainersCount: runningContainersCount,
                    showSidebar: $showSidebar,
                    onConfirmReboot: { confirmReboot = true }
                )

                Rectangle()
                    .fill(PiPalette.border)
                    .frame(height: 1)

                if let update = appState.availableUpdate {
                    HStack(spacing: 10) {
                        Image(systemName: "arrow.down.circle.fill")
                            .foregroundStyle(Color.accentColor)
                        Text(String(format: L("update.available"), update.version))
                            .font(.callout)
                        Spacer()
                        Button(L("update.open_release")) {
                            NSWorkspace.shared.open(update.url)
                        }
                        .buttonStyle(.borderedProminent)
                        .controlSize(.small)
                        Button(L("update.dismiss")) {
                            appState.dismissAvailableUpdate()
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                        Button(L("update.disable")) {
                            appState.setUpdateCheckEnabled(false)
                        }
                        .buttonStyle(.borderless)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .background(Color.accentColor.opacity(0.08))

                    Rectangle()
                        .fill(PiPalette.border)
                        .frame(height: 1)
                }

                if appState.showSshConfigPrompt {
                    HStack(spacing: 10) {
                        Image(systemName: "key.fill")
                            .foregroundStyle(Color.accentColor)
                        Text(L("ssh_config.prompt.message"))
                            .font(.callout)
                        Spacer()
                        Button(L("ssh_config.prompt.decline")) {
                            appState.declineSshConfigAccess()
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                        Button(L("ssh_config.prompt.allow")) {
                            appState.approveSshConfigAccess()
                        }
                        .buttonStyle(.borderedProminent)
                        .controlSize(.small)
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 9)
                    .background(Color.accentColor.opacity(0.08))

                    Rectangle()
                        .fill(PiPalette.border)
                        .frame(height: 1)
                }

                if let err = appState.lastError {
                    HStack(spacing: 8) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .foregroundStyle(.orange)
                        Text(err)
                            .font(.callout)
                            .lineLimit(2)
                        Spacer()
                        Button("OK") { appState.lastError = nil }
                            .buttonStyle(.bordered)
                            .controlSize(.small)
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .background(Color.orange.opacity(0.12))
                }

                Group {
                    if appState.selectedHost == nil {
                        EmptyWorkspaceView(appState: appState)
                    } else {
                        switch appState.selectedSection {
                        case .overview:
                            OverviewView(appState: appState)
                        case .processes:
                            ProcessesView(appState: appState)
                        case .docker:
                            DockerView(appState: appState)
                        case .services:
                            ServicesView(appState: appState)
                        case .files:
                            FilesView(appState: appState)
                        case .gpio:
                            GpioView(appState: appState)
                        case .terminal:
                            TerminalView(appState: appState)
                        }
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(PiPalette.canvas)
            }
        }
        .preferredColorScheme(appState.themePreference.colorScheme)
        .alert(L("action.reboot"), isPresented: $confirmReboot) {
            Button(L("action.reboot"), role: .destructive) {
                appState.triggerSystemAction(.reboot)
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(appState.selectedHost?.hostname ?? "")
        }
        .sheet(isPresented: $appState.showAddHostSheet) {
            AddHostSheet(appState: appState)
        }
        .sheet(isPresented: $appState.showHostExportSheet) {
            HostExportSheet(appState: appState)
        }
        .sheet(isPresented: $appState.showAgentSheet) {
            AgentSheet(appState: appState)
        }
        .sheet(
            item: Binding(
                get: {
                    if appState.showAgentSheet && appState.pendingSudoRequest?.isAgentRequest == true {
                        return nil
                    }
                    return appState.pendingSudoRequest
                },
                set: { appState.pendingSudoRequest = $0 }
            )
        ) { _ in
            SudoPromptSheet(appState: appState)
        }
        .alert(
            appState.pendingHostKeyPrompt?.isChanged == true ? L("tofu.changed.title") : L("tofu.unknown.title"),
            isPresented: Binding(
                get: { appState.pendingHostKeyPrompt != nil },
                set: { if !$0 { appState.pendingHostKeyPrompt = nil } }
            )
        ) {
            Button(L("tofu.trust"), role: appState.pendingHostKeyPrompt?.isChanged == true ? .destructive : nil) {
                appState.approvePendingHostKey()
            }
            Button("Cancel", role: .cancel) {
                appState.pendingHostKeyPrompt = nil
            }
        } message: {
            if let p = appState.pendingHostKeyPrompt {
                if let expected = p.expectedFingerprint {
                    Text("\(p.hostname) (\(p.algorithm))\nExpected: \(expected)\nActual: \(p.fingerprint)")
                } else {
                    Text("\(p.hostname) (\(p.algorithm))\nFingerprint: \(p.fingerprint)")
                }
            }
        }
    }
}

private struct SidebarBrandHeader: View {
    var appState: AppState

    var body: some View {
        HStack(spacing: 8) {
            if let logoUrl = Bundle.module.url(forResource: "PiDeskLogo", withExtension: "png"),
               let nsImage = NSImage(contentsOf: logoUrl) {
                Image(nsImage: nsImage)
                    .resizable()
                    .interpolation(.high)
                    .frame(width: 24, height: 24)
                    .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
            } else {
                Image(systemName: "cpu.fill")
                    .font(.title3)
                    .foregroundStyle(Color.accentColor)
            }
            Text("Pi-Desk")
                .font(.headline.weight(.bold))
            if AppEnvironment.isDev {
                Text("DEV")
                    .font(.caption2.weight(.bold))
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(Color.orange.opacity(0.18), in: Capsule())
                    .foregroundStyle(Color.orange)
            }
            Spacer()
            Button {
                appState.showHostExportSheet = true
            } label: {
                Image(systemName: "qrcode")
                    .font(.callout)
            }
            .buttonStyle(.plain)
            .foregroundStyle(.secondary)
            .help(L("export.title"))

            Button {
                appState.importFromSshConfig()
            } label: {
                Image(systemName: "doc.text.magnifyingglass")
                    .font(.callout)
            }
            .buttonStyle(.plain)
            .foregroundStyle(.secondary)
            .help(L("action.import_ssh"))

            Button {
                appState.prepareAddHost()
            } label: {
                Image(systemName: "plus.circle.fill")
                    .font(.title3)
            }
            .buttonStyle(.plain)
            .foregroundStyle(Color.accentColor)
            .help(L("action.add_host"))
        }
        .padding(.top, 34) // Clear macOS traffic lights cleanly
        .padding(.horizontal, 14)
        .padding(.bottom, 12)
    }
}

private struct SavedHostCard: View {
    let host: SavedHost
    let isSelected: Bool
    let metrics: FfiSystemMetrics?
    let onSelect: () -> Void
    let onDelete: () -> Void

    var body: some View {
        Button(action: onSelect) {
            HStack(spacing: 10) {
                StatusDot(color: isSelected ? .green : .secondary.opacity(0.45), size: 7, glow: isSelected)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Text(host.name)
                            .font(.callout.weight(.semibold))
                            .lineLimit(1)
                        if host.isDemo {
                            PillBadge(text: "DEMO", color: .blue)
                        }
                    }
                    Text(host.hostname)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Spacer()
                if let m = metrics {
                    Text(String(format: "%.0f%%", m.cpuTotalPercent))
                        .font(.caption2.monospacedDigit().weight(.semibold))
                        .foregroundStyle(.secondary)
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .background(
                isSelected ? PiPalette.card : Color.clear,
                in: RoundedRectangle(cornerRadius: 11, style: .continuous)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 11, style: .continuous)
                    .stroke(isSelected ? Color.accentColor.opacity(0.65) : PiPalette.border, lineWidth: isSelected ? 1.5 : 0.75)
            )
        }
        .buttonStyle(.plain)
        .contextMenu {
            Button(L("action.delete_host"), role: .destructive, action: onDelete)
        }
    }
}

private struct DiscoveredHostRow: View {
    let found: DiscoveredLanHost
    let onSelect: () -> Void

    var body: some View {
        Button(action: onSelect) {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(found.name)
                        .font(.callout.weight(.medium))
                        .lineLimit(1)
                    let hostLabel = found.ip.map { "\(found.hostname) (\($0))" } ?? found.hostname
                    Text(hostLabel)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Text(found.serviceType)
                        .font(.caption2)
                        .foregroundStyle(Color.accentColor)
                        .lineLimit(1)
                }
                Spacer()
                Image(systemName: "plus.circle")
                    .foregroundStyle(Color.accentColor)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 7)
            .background(Color.primary.opacity(0.02), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .strokeBorder(style: StrokeStyle(lineWidth: 1, dash: [4, 3]))
                    .foregroundStyle(Color.primary.opacity(0.15))
            )
        }
        .buttonStyle(.plain)
    }
}

private struct WorkspaceTopBar: View {
    @Bindable var appState: AppState
    let runningContainersCount: Int
    @Binding var showSidebar: Bool
    let onConfirmReboot: () -> Void

    private var hostHeader: some View {
        HStack(spacing: 10) {
            Button {
                withAnimation(.easeInOut(duration: 0.18)) {
                    showSidebar.toggle()
                }
            } label: {
                Image(systemName: "sidebar.left")
                    .font(.callout)
                    .padding(6)
                    .background(PiPalette.subSurface, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
            }
            .buttonStyle(.plain)
            .foregroundStyle(.secondary)
            .help("Toggle Sidebar")

            VStack(alignment: .leading, spacing: 1) {
                HStack(spacing: 8) {
                    Text(appState.selectedHost?.name ?? "Pi-Desk")
                        .font(.headline.weight(.semibold))
                        .lineLimit(1)
                        .truncationMode(.tail)
                    if let m = appState.currentMetrics {
                        PillBadge(text: m.architecture, color: .secondary)
                    }
                }
                Text(appState.selectedHost?.hostname ?? "")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .truncationMode(.middle)
            }
        }
    }

    private var tabBar: some View {
        FloatingTabBar(
            selection: $appState.selectedSection,
            processCount: appState.processes.count,
            runningContainerCount: runningContainersCount,
            serviceCount: appState.services.count
        )
    }

    private var trailingControls: some View {
        HStack(spacing: 10) {
            if let m = appState.currentMetrics {
                HStack(spacing: 8) {
                    StatusDot(color: .green, size: 6, glow: false)
                    Text(String(format: "%.0f%%", m.cpuTotalPercent))
                        .monospacedDigit()
                    if let temp = m.socTempCelsius {
                        Text("·")
                            .foregroundStyle(.secondary)
                        Text(String(format: "%.0f°C", temp))
                            .monospacedDigit()
                            .foregroundStyle(MetricThresholds.tempColor(Double(temp)))
                    }
                }
                .font(.caption.weight(.medium))
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(Color.primary.opacity(0.05), in: Capsule())
            }

            Button {
                appState.showAgentSheet = true
            } label: {
                HStack(spacing: 5) {
                    StatusDot(
                        color: appState.agentStatus?.running == true ? .green : .secondary.opacity(0.6),
                        size: 6,
                        glow: false
                    )
                    Text("Agent")
                        .font(.caption.weight(.medium))
                }
                .padding(.horizontal, 9)
                .padding(.vertical, 5)
                .background(PiPalette.subSurface, in: Capsule())
            }
            .buttonStyle(.plain)
            .disabled(appState.selectedHost == nil)
            .help(L("agent.title"))

            Button {
                appState.cycleTheme()
            } label: {
                Image(systemName: appState.themePreference.systemImage)
                    .font(.callout)
                    .padding(6)
                    .background(PiPalette.subSurface, in: Circle())
            }
            .buttonStyle(.plain)
            .help("Theme: \(appState.themePreference.rawValue)")

            Button(action: onConfirmReboot) {
                Image(systemName: "arrow.clockwise")
                    .font(.callout)
                    .padding(6)
                    .background(PiPalette.subSurface, in: Circle())
            }
            .buttonStyle(.plain)
            .disabled(appState.selectedHost == nil)
            .help(L("action.reboot"))
        }
        .fixedSize(horizontal: true, vertical: false)
    }

    var body: some View {
        ViewThatFits(in: .horizontal) {
            // Wide window: single-row header
            HStack(spacing: 14) {
                hostHeader
                Spacer(minLength: 8)
                tabBar
                Spacer(minLength: 8)
                trailingControls
            }

            // Standard / narrow window: clean 2-row header with scrollable single-line tabs
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 12) {
                    hostHeader
                    Spacer(minLength: 8)
                    trailingControls
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    tabBar
                }
            }
        }
        .padding(.horizontal, 18)
        .padding(.vertical, 10)
        .background(PiPalette.topBar)
    }
}

private struct EmptyWorkspaceView: View {
    var appState: AppState

    private var hasSshConfig: Bool {
        let path = FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent(".ssh/config").path
        return FileManager.default.fileExists(atPath: path)
    }

    var body: some View {
        VStack {
            PiCard(padding: 28) {
                VStack(spacing: 16) {
                    if let logoUrl = Bundle.module.url(forResource: "PiDeskLogo", withExtension: "png"),
                       let nsImage = NSImage(contentsOf: logoUrl) {
                        Image(nsImage: nsImage)
                            .resizable()
                            .interpolation(.high)
                            .frame(width: 56, height: 56)
                            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    } else {
                        Image(systemName: "server.rack")
                            .font(.system(size: 40))
                            .foregroundStyle(Color.accentColor)
                    }

                    VStack(spacing: 6) {
                        Text(L("empty.title"))
                            .font(.title3.weight(.semibold))
                        Text(L("empty.subtitle"))
                            .font(.callout)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                            .frame(maxWidth: 400)
                    }

                    HStack(spacing: 10) {
                        Button {
                            appState.prepareAddHost()
                        } label: {
                            Label(L("action.add_host"), systemImage: "plus.circle.fill")
                        }
                        .buttonStyle(.borderedProminent)
                        .controlSize(.large)

                        if hasSshConfig {
                            Button {
                                appState.importFromSshConfig()
                            } label: {
                                Label(L("action.import_ssh"), systemImage: "doc.text.magnifyingglass")
                            }
                            .buttonStyle(.bordered)
                            .controlSize(.large)
                        }
                    }

                    Button {
                        appState.addDemoHost()
                    } label: {
                        Text(L("action.try_demo"))
                            .font(.caption.weight(.medium))
                    }
                    .buttonStyle(.borderless)
                    .foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: 500)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding(24)
    }
}

private struct SudoPromptSheet: View {
    var appState: AppState
    @Environment(\.dismiss) private var dismiss
    @ViewState private var password = ""
    @ViewState private var saveInKeychain = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(L("sudo.title"))
                .font(.headline)
            SecureField("Sudo Password", text: $password)
                .textFieldStyle(.roundedBorder)
            Toggle(L("sudo.save"), isOn: $saveInKeychain)
            HStack {
                Spacer()
                Button("Cancel") {
                    appState.pendingSudoRequest = nil
                    dismiss()
                }
                Button(L("sudo.run")) {
                    appState.submitSudoPassword(password, saveInKeychain: saveInKeychain)
                    dismiss()
                }
                .buttonStyle(.borderedProminent)
            }
        }
        .padding()
        .frame(width: 340)
    }
}
