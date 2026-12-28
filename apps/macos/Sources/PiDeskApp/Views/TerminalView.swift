import AppKit
import SwiftUI

struct TerminalView: View {
    @Bindable var appState: AppState
    @ViewState private var commandInput = ""

    private let quickCommands = [
        "uname -a",
        "uptime",
        "df -h",
        "free -h",
        "vcgencmd measure_temp",
        "docker ps",
        "systemctl --failed"
    ]

    private let terminalBg = Color(red: 0.059, green: 0.078, blue: 0.106)
    private let terminalHeaderBg = Color(red: 0.094, green: 0.114, blue: 0.153)
    private let terminalText = Color(red: 0.90, green: 0.93, blue: 0.96)
    private let mutedText = Color(red: 0.54, green: 0.59, blue: 0.67)

    var body: some View {
        VStack(spacing: 12) {
            // Top Terminal Toolbar
            HStack(spacing: 10) {
                StatusDot(color: appState.isTerminalConnected ? .green : .orange, size: 8, glow: appState.isTerminalConnected)
                Text(appState.isTerminalConnected ? L("terminal.connected") : L("terminal.disconnected"))
                    .font(.callout.weight(.semibold))
                if let host = appState.selectedHost {
                    PillBadge(text: "\(host.username)@\(host.hostname)", color: .blue)
                }

                Spacer()

                Button("Ctrl+C") {
                    appState.sendTerminalRaw([0x03])
                }
                .controlSize(.small)

                Button(L("terminal.clear")) {
                    appState.clearTerminalOutput()
                }
                .controlSize(.small)

                Button(L("action.copy_logs")) {
                    NSPasteboard.general.clearContents()
                    NSPasteboard.general.setString(appState.terminalOutput, forType: .string)
                }
                .controlSize(.small)

                Button(L("terminal.reconnect")) {
                    appState.openTerminal()
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.small)
            }

            // Quick Pi Command Chips
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(quickCommands, id: \.self) { cmd in
                        Button {
                            appState.sendTerminalCommand(cmd)
                        } label: {
                            Text(cmd)
                                .font(.caption.monospaced())
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(PiPalette.card, in: Capsule())
                                .overlay(Capsule().stroke(PiPalette.border, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            // Dark Terminal Output Card
            VStack(spacing: 0) {
                HStack {
                    Text("SSH PTY · xterm-256color")
                        .font(.caption.monospaced())
                        .foregroundStyle(mutedText)
                    Spacer()
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 7)
                .background(terminalHeaderBg)

                Rectangle().fill(Color.white.opacity(0.08)).frame(height: 1)

                ScrollViewReader { proxy in
                    ScrollView {
                        Text(appState.terminalOutput.isEmpty ? "Connecting…" : appState.terminalOutput)
                            .font(.system(size: 12.5, design: .monospaced))
                            .foregroundStyle(terminalText)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(14)
                            .textSelection(.enabled)
                            .id("terminal-bottom")
                    }
                    .onChange(of: appState.terminalOutput.count) { _, _ in
                        proxy.scrollTo("terminal-bottom", anchor: .bottom)
                    }
                }
            }
            .background(terminalBg)
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(Color.white.opacity(0.10), lineWidth: 1)
            )
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            // Interactive Command Input Bar
            HStack(spacing: 8) {
                Text("$")
                    .font(.body.monospaced().weight(.bold))
                    .foregroundStyle(Color.accentColor)
                TextField(L("terminal.placeholder"), text: $commandInput)
                    .textFieldStyle(.plain)
                    .font(.body.monospaced())
                    .onSubmit {
                        let cmd = commandInput
                        commandInput = ""
                        appState.sendTerminalCommand(cmd)
                    }
                Button("Send") {
                    let cmd = commandInput
                    commandInput = ""
                    appState.sendTerminalCommand(cmd)
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.small)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 9)
            .background(PiPalette.card, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(PiPalette.border, lineWidth: 1)
            )
        }
        .padding(18)
        .onAppear {
            if !appState.isTerminalConnected {
                appState.openTerminal()
            }
        }
    }
}
