import PiDeskFFI
import SwiftUI

struct MainDashboardView: View {
    @Bindable var appState: AppState
    @ViewState private var confirmReboot = false

    var body: some View {
        NavigationSplitView {
            List(selection: Binding(
                get: { appState.selectedHostId },
                set: { if let id = $0 { appState.selectHost(id) } }
            )) {
                Section(L("sidebar.hosts")) {
                    ForEach(appState.hosts) { host in
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(host.name)
                                    .font(.headline)
                                Text(host.hostname)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            if host.isDemo {
                                Text("DEMO")
                                    .font(.caption2.weight(.semibold))
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(.blue.opacity(0.15), in: Capsule())
                                    .foregroundStyle(.blue)
                            }
                        }
                        .tag(host.id)
                        .contextMenu {
                            if !host.isDemo {
                                Button(L("action.delete_host"), role: .destructive) {
                                    appState.removeHost(host.id)
                                }
                            }
                        }
                    }
                }

                if !appState.bonjour.discoveredHosts.isEmpty {
                    Section(L("sidebar.discovered")) {
                        ForEach(appState.bonjour.discoveredHosts) { found in
                            DiscoveredHostRow(found: found) {
                                appState.prefillName = found.name
                                appState.prefillHostname = found.hostname
                                appState.showAddHostSheet = true
                            }
                        }
                    }
                }

                Section(L("sidebar.views")) {
                    ForEach(DashboardSection.allCases) { section in
                        Button {
                            appState.selectedSection = section
                        } label: {
                            Label(section.localizedTitle, systemImage: section.systemImage)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.vertical, 2)
                        }
                        .buttonStyle(.plain)
                        .foregroundStyle(appState.selectedSection == section ? .primary : .secondary)
                        .fontWeight(appState.selectedSection == section ? .semibold : .regular)
                    }
                }

                Section(L("sidebar.roadmap")) {
                    Text(L("sidebar.roadmap.items"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            .listStyle(.sidebar)
            .toolbar {
                ToolbarItemGroup {
                    Button {
                        appState.prefillName = ""
                        appState.prefillHostname = ""
                        appState.showAddHostSheet = true
                    } label: {
                        Label(L("action.add_host"), systemImage: "plus")
                    }
                    Button {
                        appState.importFromSshConfig()
                    } label: {
                        Label(L("action.import_ssh"), systemImage: "doc.text.magnifyingglass")
                    }
                }
            }
        } detail: {
            VStack(spacing: 0) {
                if let err = appState.lastError {
                    HStack {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .foregroundStyle(.orange)
                        Text(err)
                            .font(.callout)
                        Spacer()
                        Button("OK") { appState.lastError = nil }
                    }
                    .padding(.horizontal)
                    .padding(.vertical, 8)
                    .background(.orange.opacity(0.12))
                }

                Group {
                    switch appState.selectedSection {
                    case .overview:
                        OverviewView(appState: appState)
                    case .processes:
                        ProcessesView(appState: appState)
                    case .docker:
                        DockerView(appState: appState)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            .navigationTitle(appState.selectedHost?.name ?? "Pi-Desk")
            .toolbar {
                ToolbarItemGroup(placement: .primaryAction) {
                    Picker(L("sidebar.views"), selection: $appState.selectedSection) {
                        ForEach(DashboardSection.allCases) { section in
                            Text(section.localizedTitle).tag(section)
                        }
                    }
                    .pickerStyle(.segmented)

                    Button(role: .destructive) {
                        confirmReboot = true
                    } label: {
                        Label(L("action.reboot"), systemImage: "arrow.clockwise")
                    }
                }
            }
            .alert(L("action.reboot"), isPresented: $confirmReboot) {
                Button(L("action.reboot"), role: .destructive) {
                    appState.triggerSystemAction(.reboot)
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text(appState.selectedHost?.hostname ?? "")
            }
        }
        .sheet(isPresented: $appState.showAddHostSheet) {
            AddHostSheet(appState: appState)
        }
        .sheet(item: Binding(
            get: { appState.pendingSudoAction.map { SudoPromptWrapper(action: $0) } },
            set: { if $0 == nil { appState.pendingSudoAction = nil } }
        )) { _ in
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

private struct SudoPromptWrapper: Identifiable {
    let id = UUID()
    let action: FfiSystemAction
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
                    appState.pendingSudoAction = nil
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

private struct DiscoveredHostRow: View {
    let found: DiscoveredLanHost
    let onSelect: () -> Void

    var body: some View {
        Button(action: onSelect) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(found.name)
                    Text(found.hostname)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Image(systemName: "plus.circle")
                    .foregroundStyle(Color.accentColor)
            }
        }
        .buttonStyle(.plain)
    }
}
