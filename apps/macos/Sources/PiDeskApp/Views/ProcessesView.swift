import PiDeskFFI
import SwiftUI

extension FfiProcessInfo: Identifiable {
    public var id: UInt32 { pid }
}

private enum ProcessSortKey: String, CaseIterable, Identifiable {
    case cpu = "CPU"
    case ram = "RAM"
    case pid = "PID"

    var id: String { rawValue }
}

struct ProcessesView: View {
    var appState: AppState
    @ViewState private var searchText = ""
    @ViewState private var sortKey: ProcessSortKey = .cpu
    @ViewState private var processToKill: FfiProcessInfo?

    private var filtered: [FfiProcessInfo] {
        let base = searchText.isEmpty
            ? appState.processes
            : appState.processes.filter {
                $0.name.lowercased().contains(searchText.lowercased())
                    || $0.command.lowercased().contains(searchText.lowercased())
                    || $0.user.lowercased().contains(searchText.lowercased())
            }

        switch sortKey {
        case .cpu: return base.sorted { $0.cpuPercent > $1.cpuPercent }
        case .ram: return base.sorted { $0.memoryBytes > $1.memoryBytes }
        case .pid: return base.sorted { $0.pid < $1.pid }
        }
    }

    var body: some View {
        VStack(spacing: 12) {
            // Modern Search & Sort Bar
            HStack(spacing: 10) {
                HStack(spacing: 6) {
                    Image(systemName: "magnifyingglass")
                        .foregroundStyle(.secondary)
                    TextField(L("search.processes"), text: $searchText)
                        .textFieldStyle(.plain)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 7)
                .background(PiPalette.card, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .stroke(PiPalette.border, lineWidth: 1)
                )

                HStack(spacing: 4) {
                    ForEach(ProcessSortKey.allCases) { key in
                        Button(key.rawValue) { sortKey = key }
                            .buttonStyle(.plain)
                            .font(.caption.weight(.medium))
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(
                                sortKey == key ? Color.accentColor : Color.primary.opacity(0.05),
                                in: Capsule()
                            )
                            .foregroundStyle(sortKey == key ? Color.white : Color.secondary)
                    }
                }

                PillBadge(text: "\(filtered.count)", color: .secondary)
            }
            .padding(.horizontal, 18)
            .padding(.top, 16)

            // Process Rows Card
            ScrollView {
                PiCard(padding: 0) {
                    LazyVStack(spacing: 0) {
                        ForEach(Array(filtered.enumerated()), id: \.element.pid) { idx, proc in
                            ProcessRow(proc: proc) {
                                processToKill = proc
                            }
                            if idx < filtered.count - 1 {
                                Divider().opacity(0.4)
                            }
                        }
                    }
                }
                .padding(.horizontal, 18)
                .padding(.bottom, 18)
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

private struct ProcessRow: View {
    let proc: FfiProcessInfo
    let onKill: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            Text(String(proc.pid))
                .font(.caption.monospacedDigit())
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .frame(minWidth: 68, alignment: .leading)

            VStack(alignment: .leading, spacing: 2) {
                Text(proc.name)
                    .font(.callout.weight(.semibold))
                Text(proc.command)
                    .font(.caption2.monospaced())
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }

            Spacer()

            PillBadge(text: proc.user, color: .secondary)

            HStack(spacing: 6) {
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        Capsule().fill(Color.primary.opacity(0.08))
                        Capsule()
                            .fill(MetricThresholds.cpuColor(Double(proc.cpuPercent)))
                            .frame(width: geo.size.width * CGFloat(min(1, max(0, proc.cpuPercent / 100))))
                    }
                }
                .frame(width: 44, height: 5)
                Text(String(format: "%.1f%%", proc.cpuPercent))
                    .font(.caption.monospacedDigit().weight(.medium))
                    .frame(width: 46, alignment: .trailing)
            }

            Text(ByteCountFormatter.string(fromByteCount: Int64(proc.memoryBytes), countStyle: .memory))
                .font(.caption.monospacedDigit())
                .foregroundStyle(.secondary)
                .frame(width: 68, alignment: .trailing)

            Button(L("action.kill"), role: .destructive, action: onKill)
                .buttonStyle(.bordered)
                .controlSize(.small)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
    }
}
