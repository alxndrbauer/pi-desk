import PiDeskFFI
import SwiftUI

struct AgentSheet: View {
    @Bindable var appState: AppState
    @Environment(\.dismiss) private var dismiss
    @ViewState private var enableDockerGroup = false
    @ViewState private var confirmUninstall = false
    @ViewState private var sudoPassword = ""
    @ViewState private var saveSudoInKeychain = false

    private var status: FfiAgentStatus? { appState.agentStatus }

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    Text(L("agent.title"))
                        .font(.title3.weight(.bold))
                    Text(L("agent.subtitle"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button {
                    appState.refreshAgentStatus()
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
                .disabled(appState.isLoadingAgentStatus || appState.isInstallingAgent)

                Button(L("agent.close")) {
                    dismiss()
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
            }

            if let err = appState.lastError {
                HStack(spacing: 8) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .foregroundStyle(.orange)
                    Text(err)
                        .font(.caption)
                        .lineLimit(3)
                    Spacer()
                    Button("OK") { appState.lastError = nil }
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                }
                .padding(10)
                .background(Color.orange.opacity(0.12), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
            }

            if appState.pendingSudoRequest?.isAgentRequest == true {
                PiCard(padding: 12) {
                    VStack(alignment: .leading, spacing: 8) {
                        Text(L("sudo.title"))
                            .font(.headline)
                        SecureField("Sudo Password", text: $sudoPassword)
                            .textFieldStyle(.roundedBorder)
                        Toggle(L("sudo.save"), isOn: $saveSudoInKeychain)
                            .font(.caption)
                        HStack {
                            Spacer()
                            Button("Cancel") {
                                sudoPassword = ""
                                appState.pendingSudoRequest = nil
                            }
                            .buttonStyle(.bordered)
                            .controlSize(.small)
                            Button(L("sudo.run")) {
                                let pw = sudoPassword
                                sudoPassword = ""
                                appState.submitSudoPassword(pw, saveInKeychain: saveSudoInKeychain)
                            }
                            .buttonStyle(.borderedProminent)
                            .controlSize(.small)
                            .disabled(sudoPassword.isEmpty)
                        }
                    }
                }
            }

            // Status Card
            PiCard(padding: 14) {
                VStack(alignment: .leading, spacing: 10) {
                    HStack(spacing: 10) {
                        StatusDot(
                            color: status?.running == true ? .green : (status?.installed == true ? .orange : .secondary),
                            size: 8,
                            glow: status?.running == true
                        )
                        Text(statusText)
                            .font(.headline)
                        if let ver = status?.version, !ver.isEmpty {
                            PillBadge(text: "v\(ver)", color: .accentColor)
                        }
                        if let arch = status?.architecture, !arch.isEmpty {
                            PillBadge(text: arch, color: .secondary)
                        }
                        Spacer()
                    }

                    if let bind = status?.bindAddr, !bind.isEmpty {
                        Text("\(bind) (\(L("agent.tunnel_label")))")
                            .font(.caption.monospaced())
                            .foregroundStyle(.secondary)
                    }

                    if let st = status, !st.supported {
                        Text(String(format: L("agent.unsupported_arch"), st.architecture))
                            .font(.caption)
                            .foregroundStyle(.orange)
                    }

                    Toggle(L("agent.docker_toggle"), isOn: $enableDockerGroup)
                        .font(.callout)
                        .disabled(appState.isInstallingAgent)

                    HStack(spacing: 10) {
                        Button {
                            appState.installAgent(enableDockerGroup: enableDockerGroup)
                        } label: {
                            if appState.isInstallingAgent {
                                HStack(spacing: 6) {
                                    ProgressView().controlSize(.small)
                                    Text(L("agent.installing"))
                                }
                            } else {
                                Label(
                                    status?.installed == true ? L("agent.update") : L("agent.install"),
                                    systemImage: "arrow.down.circle.fill"
                                )
                            }
                        }
                        .buttonStyle(.borderedProminent)
                        .disabled(appState.isInstallingAgent || status == nil || (status?.supported == false))

                        if status?.installed == true {
                            Button(L("agent.uninstall"), role: .destructive) {
                                confirmUninstall = true
                            }
                            .buttonStyle(.bordered)
                            .disabled(appState.isInstallingAgent)
                        }

                        Spacer()
                    }
                }
            }

            // History & Alerts via SSH Tunnel
            if status?.running == true {
                PiCard(padding: 14) {
                    VStack(alignment: .leading, spacing: 10) {
                        HStack {
                            Text(L("agent.history_alerts"))
                                .font(.headline)
                            Spacer()
                            Button {
                                appState.fetchAgentData()
                            } label: {
                                if appState.isLoadingAgentData {
                                    ProgressView().controlSize(.small)
                                } else {
                                    Label(L("agent.load_tunnel"), systemImage: "lock.shield")
                                }
                            }
                            .buttonStyle(.bordered)
                            .controlSize(.small)
                            .disabled(appState.isLoadingAgentData)
                        }

                        if appState.agentHistory.isEmpty && appState.agentAlerts.isEmpty {
                            Text(L("agent.tunnel_hint"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        } else {
                            if !appState.agentHistory.isEmpty {
                                let avgCpu = appState.agentHistory.map { Double($0.cpuTotalPercent) }.reduce(0, +) / Double(appState.agentHistory.count)
                                let maxCpu = appState.agentHistory.map { Double($0.cpuTotalPercent) }.max() ?? 0
                                let temps = appState.agentHistory.compactMap { $0.socTempCelsius.map(Double.init) }
                                let maxTempText = temps.max().map { String(format: "%.1f°C", $0) } ?? "n/a"
                                HStack(spacing: 14) {
                                    StatTile(label: L("agent.samples"), value: "\(appState.agentHistory.count)")
                                    StatTile(label: L("agent.avg_cpu"), value: String(format: "%.1f%%", avgCpu))
                                    StatTile(label: L("agent.max_cpu"), value: String(format: "%.1f%%", maxCpu))
                                    StatTile(label: L("agent.max_temp"), value: maxTempText)
                                }
                            }

                            if !appState.agentAlerts.isEmpty {
                                Divider()
                                Text(L("agent.alerts"))
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                ScrollView {
                                    VStack(alignment: .leading, spacing: 6) {
                                        ForEach(appState.agentAlerts, id: \.id) { alert in
                                            HStack(spacing: 8) {
                                                PillBadge(
                                                    text: alert.severity.uppercased(),
                                                    color: alert.severity == "critical" ? .red : .orange
                                                )
                                                VStack(alignment: .leading, spacing: 2) {
                                                    Text(alert.message)
                                                        .font(.caption)
                                                    Text(String(format: "%@: %.1f (Threshold %.1f)", alert.metric, alert.value, alert.threshold))
                                                        .font(.caption2.monospaced())
                                                        .foregroundStyle(.secondary)
                                                }
                                                Spacer()
                                            }
                                        }
                                    }
                                }
                                .frame(maxHeight: 150)
                            }
                        }
                    }
                }
            }
        }
        .padding(18)
        .frame(width: 540)
        .onAppear {
            enableDockerGroup = appState.agentStatus?.dockerAccess ?? false
            appState.refreshAgentStatus()
        }
        .onChange(of: appState.agentStatus?.dockerAccess) { _, newValue in
            if let newValue {
                enableDockerGroup = newValue
            }
        }
        .alert(L("agent.uninstall_confirm_title"), isPresented: $confirmUninstall) {
            Button(L("agent.uninstall"), role: .destructive) {
                appState.uninstallAgent()
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(appState.selectedHost?.hostname ?? "")
        }
    }

    private var statusText: String {
        if appState.isLoadingAgentStatus && status == nil {
            return L("agent.checking")
        }
        if status == nil && appState.agentStatusError != nil {
            return L("agent.status_error")
        }
        guard let status else { return L("agent.not_installed") }
        if status.running { return L("agent.running") }
        if status.installed { return L("agent.stopped") }
        return L("agent.not_installed")
    }
}

private struct StatTile: View {
    let label: String
    let value: String

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label)
                .font(.caption2)
                .foregroundStyle(.secondary)
            Text(value)
                .font(.callout.weight(.semibold).monospacedDigit())
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .background(PiPalette.subSurface, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
    }
}
