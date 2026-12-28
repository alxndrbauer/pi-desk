import AppKit
import Charts
import SwiftUI

struct MenuBarPopoverView: View {
    var appState: AppState
    @Environment(\.openWindow) private var openWindow

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                StatusDot(color: .green, size: 7, glow: true)
                VStack(alignment: .leading, spacing: 1) {
                    Text(appState.selectedHost?.name ?? "Pi-Desk")
                        .font(.headline)
                    Text(appState.selectedHost?.hostname ?? "")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                PillBadge(
                    text: appState.selectedHost?.isDemo == true ? L("status.demo") : L("status.online"),
                    color: .green
                )
            }

            if appState.history.count >= 2 {
                Chart(Array(appState.history.suffix(30).enumerated()), id: \.offset) { idx, item in
                    AreaMark(x: .value("t", idx), y: .value("CPU", item.cpuTotalPercent))
                        .foregroundStyle(
                            LinearGradient(colors: [Color.blue.opacity(0.28), Color.blue.opacity(0.02)], startPoint: .top, endPoint: .bottom)
                        )
                    LineMark(x: .value("t", idx), y: .value("CPU", item.cpuTotalPercent))
                        .foregroundStyle(.blue)
                        .lineStyle(StrokeStyle(lineWidth: 1.8, lineCap: .round))
                }
                .chartYScale(domain: 0...100)
                .chartXAxis(.hidden)
                .chartYAxis(.hidden)
                .frame(height: 38)
                .padding(8)
                .background(Color.primary.opacity(0.04), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            }

            if let m = appState.currentMetrics {
                HStack(spacing: 8) {
                    MiniStat(
                        label: "CPU",
                        value: String(format: "%.0f%%", m.cpuTotalPercent),
                        color: MetricThresholds.cpuColor(Double(m.cpuTotalPercent))
                    )
                    MiniStat(
                        label: "Temp",
                        value: m.socTempCelsius.map { String(format: "%.1f°C", $0) } ?? "—",
                        color: MetricThresholds.tempColor(Double(m.socTempCelsius ?? 50))
                    )
                    MiniStat(
                        label: "RAM",
                        value: ByteCountFormatter.string(fromByteCount: Int64(m.ramUsedBytes), countStyle: .memory),
                        color: .purple
                    )
                }
            }

            Divider().opacity(0.4)

            VStack(alignment: .leading, spacing: 4) {
                ForEach(appState.hosts) { host in
                    Button {
                        appState.selectHost(host.id)
                    } label: {
                        HStack(spacing: 8) {
                            StatusDot(color: host.id == appState.selectedHostId ? .green : .secondary.opacity(0.4), size: 6, glow: false)
                            Text(host.name)
                                .font(.callout.weight(host.id == appState.selectedHostId ? .semibold : .regular))
                            Spacer()
                            if host.id == appState.selectedHostId {
                                Image(systemName: "checkmark")
                                    .font(.caption2.weight(.bold))
                                    .foregroundStyle(Color.accentColor)
                            }
                        }
                        .padding(.horizontal, 8)
                        .padding(.vertical, 5)
                        .background(
                            host.id == appState.selectedHostId ? Color.accentColor.opacity(0.12) : Color.clear,
                            in: RoundedRectangle(cornerRadius: 8, style: .continuous)
                        )
                    }
                    .buttonStyle(.plain)
                }
            }

            Divider().opacity(0.4)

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

            HStack {
                Text("v\(UpdateChecker.currentVersion)")
                    .font(.caption2.monospaced())
                    .foregroundStyle(.tertiary)
                Spacer()
                Button(L("update.check_now")) {
                    appState.checkForUpdates(manual: true)
                }
                .buttonStyle(.borderless)
                .font(.caption2)
                .foregroundStyle(.secondary)
            }
        }
        .padding(14)
        .frame(width: 300)
    }
}

private struct MiniStat: View {
    let label: String
    let value: String
    let color: Color

    var body: some View {
        VStack(spacing: 2) {
            Text(label)
                .font(.caption2)
                .foregroundStyle(.secondary)
            Text(value)
                .font(.callout.monospacedDigit().weight(.semibold))
                .foregroundStyle(color)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 7)
        .background(color.opacity(0.10), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    }
}
