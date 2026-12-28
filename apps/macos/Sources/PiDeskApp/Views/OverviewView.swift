import Charts
import PiDeskFFI
import SwiftUI

struct OverviewView: View {
    var appState: AppState

    var body: some View {
        ScrollView {
            if let m = appState.currentMetrics {
                VStack(alignment: .leading, spacing: 16) {
                    // Header status strip
                    HStack {
                        Label("\(m.hostname) · \(m.osPrettyName) (\(m.architecture))", systemImage: "server.rack")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        Spacer()
                        Text(String(format: "Load %.2f / %.2f / %.2f", m.loadAvg1m, m.loadAvg5m, m.loadAvg15m))
                            .font(.caption.monospaced())
                            .foregroundStyle(.secondary)
                    }

                    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 16) {
                        // CPU Card with 5-min rolling Chart
                        MetricCard(
                            title: L("metric.cpu"),
                            value: String(format: "%.1f%%", m.cpuTotalPercent),
                            badge: "\(m.cpuPerCorePercent.count) Cores"
                        ) {
                            Chart(Array(appState.history.enumerated()), id: \.offset) { idx, item in
                                AreaMark(
                                    x: .value("Sample", idx),
                                    y: .value("CPU", item.cpuTotalPercent)
                                )
                                .foregroundStyle(.blue.opacity(0.18))
                                LineMark(
                                    x: .value("Sample", idx),
                                    y: .value("CPU", item.cpuTotalPercent)
                                )
                                .foregroundStyle(.blue)
                            }
                            .chartYScale(domain: 0...100)
                            .chartXAxis(.hidden)
                            .frame(height: 110)

                            HStack(spacing: 6) {
                                ForEach(Array(m.cpuPerCorePercent.enumerated()), id: \.offset) { idx, val in
                                    Text(String(format: "C%d: %.0f%%", idx, val))
                                        .font(.caption2.monospaced())
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 3)
                                        .background(.quaternary.opacity(0.5), in: RoundedRectangle(cornerRadius: 6))
                                }
                            }
                        }

                        // Temperature Card with 5-min rolling Chart
                        MetricCard(
                            title: L("metric.temp"),
                            value: m.socTempCelsius.map { String(format: "%.1f °C", $0) } ?? "N/A",
                            badge: (m.throttling?.throttledNow == false) ? "OK" : "!"
                        ) {
                            Chart(Array(appState.history.enumerated()), id: \.offset) { idx, item in
                                if let temp = item.socTempCelsius {
                                    AreaMark(
                                        x: .value("Sample", idx),
                                        y: .value("Temp", temp)
                                    )
                                    .foregroundStyle(.orange.opacity(0.18))
                                    LineMark(
                                        x: .value("Sample", idx),
                                        y: .value("Temp", temp)
                                    )
                                    .foregroundStyle(.orange)
                                }
                            }
                            .chartYScale(domain: 30...85)
                            .chartXAxis(.hidden)
                            .frame(height: 110)

                            if let t = m.throttling {
                                Text((t.throttledNow || t.underVoltageNow) ? L("status.throttled") : L("status.healthy"))
                                    .font(.caption)
                                    .foregroundStyle((t.throttledNow || t.underVoltageNow) ? .red : .green)
                            }
                        }

                        // RAM & Storage Card
                        MetricCard(
                            title: L("metric.ram"),
                            value: formatBytesPair(used: m.ramUsedBytes, total: m.ramTotalBytes),
                            badge: String(format: "%.0f%%", pct(m.ramUsedBytes, m.ramTotalBytes))
                        ) {
                            Chart(Array(appState.history.enumerated()), id: \.offset) { idx, item in
                                let ramPct = pct(item.ramUsedBytes, item.ramTotalBytes)
                                AreaMark(
                                    x: .value("Sample", idx),
                                    y: .value("RAM", ramPct)
                                )
                                .foregroundStyle(.purple.opacity(0.18))
                                LineMark(
                                    x: .value("Sample", idx),
                                    y: .value("RAM", ramPct)
                                )
                                .foregroundStyle(.purple)
                            }
                            .chartYScale(domain: 0...100)
                            .chartXAxis(.hidden)
                            .frame(height: 95)

                            if let rootDisk = m.disks.first {
                                VStack(alignment: .leading, spacing: 4) {
                                    HStack {
                                        Text(rootDisk.mountPoint)
                                        Spacer()
                                        Text(formatBytesPair(used: rootDisk.usedBytes, total: rootDisk.totalBytes))
                                    }
                                    .font(.caption.monospaced())
                                    .foregroundStyle(.secondary)
                                    ProgressView(value: Double(rootDisk.usedPercent), total: 100.0)
                                }
                            }
                        }

                        // Network Card
                        let primaryNet = m.network.first
                        MetricCard(
                            title: L("metric.network"),
                            value: primaryNet.map {
                                String(format: "↓ %@/s · ↑ %@/s", formatRate($0.rxBytesPerSec), formatRate($0.txBytesPerSec))
                            } ?? "—",
                            badge: primaryNet?.interface ?? ""
                        ) {
                            Chart(Array(appState.history.enumerated()), id: \.offset) { idx, item in
                                if let net = item.network.first {
                                    LineMark(
                                        x: .value("Sample", idx),
                                        y: .value("RX MB/s", net.rxBytesPerSec / 1_048_576.0)
                                    )
                                    .foregroundStyle(.teal)
                                }
                            }
                            .chartXAxis(.hidden)
                            .frame(height: 110)

                            if let net = primaryNet {
                                Text("RX: \(formatBytes(net.rxBytesTotal)) · TX: \(formatBytes(net.txBytesTotal))")
                                    .font(.caption.monospaced())
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                .padding()
            } else {
                ContentUnavailableView(
                    appState.isConnecting ? "Connecting..." : "Waiting for telemetry...",
                    systemImage: "waveform.path.ecg"
                )
                .padding(.top, 80)
            }
        }
    }

    private func pct(_ used: UInt64, _ total: UInt64) -> Double {
        guard total > 0 else { return 0 }
        return (Double(used) / Double(total)) * 100.0
    }

    private func formatBytes(_ bytes: UInt64) -> String {
        ByteCountFormatter.string(fromByteCount: Int64(bytes), countStyle: .binary)
    }

    private func formatBytesPair(used: UInt64, total: UInt64) -> String {
        "\(formatBytes(used)) / \(formatBytes(total))"
    }

    private func formatRate(_ bytesPerSec: Double) -> String {
        ByteCountFormatter.string(fromByteCount: Int64(bytesPerSec), countStyle: .binary)
    }
}

private struct MetricCard<Content: View>: View {
    let title: String
    let value: String
    let badge: String
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Text(value)
                        .font(.title2.monospacedDigit().weight(.semibold))
                }
                Spacer()
                if !badge.isEmpty {
                    Text(badge)
                        .font(.caption2.monospaced())
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(.quaternary.opacity(0.6), in: Capsule())
                }
            }
            content
        }
        .padding()
        .background(.background.secondary, in: RoundedRectangle(cornerRadius: 12))
        .overlay(
            RoundedRectangle(cornerRadius: 12)
                .stroke(.separator.opacity(0.4), lineWidth: 1)
        )
    }
}
