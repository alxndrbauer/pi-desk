import PiDeskFFI
import SwiftUI

extension FfiProcessInfo: Identifiable {
    public var id: UInt32 { pid }
}

struct ProcessesView: View {
    var appState: AppState
    @ViewState private var searchText = ""
    @ViewState private var processToKill: FfiProcessInfo?

    private var filtered: [FfiProcessInfo] {
        if searchText.isEmpty { return appState.processes }
        let q = searchText.lowercased()
        return appState.processes.filter {
            $0.name.lowercased().contains(q)
                || $0.command.lowercased().contains(q)
                || $0.user.lowercased().contains(q)
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                TextField(L("search.processes"), text: $searchText)
                    .textFieldStyle(.roundedBorder)
                Text("\(filtered.count)")
                    .font(.caption.monospaced())
                    .foregroundStyle(.secondary)
            }
            .padding()

            Table(filtered) {
                TableColumn("PID") { p in
                    Text("\(p.pid)").monospacedDigit()
                }
                .width(64)
                TableColumn("Name") { p in
                    VStack(alignment: .leading) {
                        Text(p.name).fontWeight(.medium)
                        Text(p.command).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                    }
                }
                TableColumn("User", value: \.user).width(90)
                TableColumn("CPU") { p in
                    Text(String(format: "%.1f%%", p.cpuPercent)).monospacedDigit()
                }
                .width(70)
                TableColumn("RAM") { p in
                    Text(ByteCountFormatter.string(fromByteCount: Int64(p.memoryBytes), countStyle: .memory))
                        .monospacedDigit()
                }
                .width(90)
                TableColumn("") { p in
                    Button(L("action.kill"), role: .destructive) {
                        processToKill = p
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                }
                .width(90)
            }
        }
        .alert(L("action.kill"), isPresented: Binding(
            get: { processToKill != nil },
            set: { if !$0 { processToKill = nil } }
        )) {
            if let proc = processToKill {
                Button("SIGTERM", role: .destructive) {
                    appState.killProcess(pid: proc.pid, force: false)
                }
                Button("SIGKILL", role: .destructive) {
                    appState.killProcess(pid: proc.pid, force: true)
                }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            if let proc = processToKill {
                Text("\(proc.name) (PID \(proc.pid))")
            }
        }
    }
}
