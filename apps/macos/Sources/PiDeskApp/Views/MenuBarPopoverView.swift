import AppKit
import SwiftUI

struct MenuBarPopoverView: View {
    var appState: AppState
    @Environment(\.openWindow) private var openWindow

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(appState.selectedHost?.name ?? "Pi-Desk")
                        .font(.headline)
                    Text(appState.selectedHost?.hostname ?? "")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Text(appState.selectedHost?.isDemo == true ? L("status.demo") : L("status.online"))
                    .font(.caption2.weight(.medium))
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(.green.opacity(0.15), in: Capsule())
                    .foregroundStyle(.green)
            }

            if let m = appState.currentMetrics {
                HStack(spacing: 10) {
                    MiniStat(label: "CPU", value: String(format: "%.0f%%", m.cpuTotalPercent))
                    MiniStat(label: "Temp", value: m.socTempCelsius.map { String(format: "%.1f°C", $0) } ?? "—")
                    MiniStat(label: "RAM", value: ByteCountFormatter.string(fromByteCount: Int64(m.ramUsedBytes), countStyle: .memory))
                }
            }

            Divider()

            VStack(alignment: .leading, spacing: 4) {
                ForEach(appState.hosts) { host in
                    Button {
                        appState.selectHost(host.id)
                    } label: {
                        HStack {
                            Image(systemName: host.id == appState.selectedHostId ? "checkmark.circle.fill" : "circle")
                            Text(host.name)
                            Spacer()
                        }
                    }
                    .buttonStyle(.plain)
                }
            }

            Divider()

            HStack {
                Button(L("action.open_main")) {
                    NSApp.setActivationPolicy(.regular)
                    openWindow(id: "main")
                    DispatchQueue.main.async {
                        NSApp.activate(ignoringOtherApps: true)
                        NSApp.windows.first(where: { $0.canBecomeMain })?.makeKeyAndOrderFront(nil)
                    }
                }
                .buttonStyle(.borderedProminent)
                Spacer()
                Button(L("action.reboot"), role: .destructive) {
                    appState.triggerSystemAction(.reboot)
                }
            }
        }
        .padding(14)
        .frame(width: 280)
    }
}

private struct MiniStat: View {
    let label: String
    let value: String

    var body: some View {
        VStack(spacing: 2) {
            Text(label)
                .font(.caption2)
                .foregroundStyle(.secondary)
            Text(value)
                .font(.callout.monospacedDigit().weight(.semibold))
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 6)
        .background(.quaternary.opacity(0.4), in: RoundedRectangle(cornerRadius: 8))
    }
}
