import Charts
import PiDeskFFI
import SwiftUI

struct OverviewView: View {
    var appState: AppState

    var body: some View {
        ScrollView {
            if let m = appState.currentMetrics {
                VStack(alignment: .leading, spacing: 16) {
                    // System Info Strip
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 10) {
                            PillBadge(text: m.osPrettyName, color: .secondary, systemImage: "server.rack")
                            PillBadge(text: "Kernel \(m.kernelVersion)", color: .secondary)
                            PillBadge(text: formatUptime(m.uptimeSeconds), color: .green, systemImage: "clock")
                            Spacer(minLength: 8)
                            Text(String(format: "Load %.2f · %.2f · %.2f", m.loadAvg1m, m.loadAvg5m, m.loadAvg15m))
                                .font(.caption.monospaced())
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                                .fixedSize(horizontal: true, vertical: false)
                        }

                        VStack(alignment: .leading, spacing: 8) {
                            HStack(spacing: 8) {
                                PillBadge(text: m.osPrettyName, color: .secondary, systemImage: "server.rack")
                                PillBadge(text: "Kernel \(m.kernelVersion)", color: .secondary)
                                PillBadge(text: formatUptime(m.uptimeSeconds), color: .green, systemImage: "clock")
                            }
                            Text(String(format: "Load %.2f · %.2f · %.2f", m.loadAvg1m, m.loadAvg5m, m.loadAvg15m))
                                .font(.caption.monospaced())
                                .foregroundStyle(.secondary)
                        }
                    }

                    // Primary Telemetry Cards (2 columns on wide/normal, 1 column on narrow)
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 340, maximum: 700), spacing: 14)], spacing: 14) {
                        OverviewCpuCard(metrics: m, history: appState.history)
                        OverviewTempCard(metrics: m, history: appState.history)
                        OverviewMemoryCard(metrics: m, history: appState.history)
                        OverviewNetworkCard(metrics: m, history: appState.history)
                    }

                    // Bottom Quick-Glance Row: Docker + Top Processes
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 340, maximum: 700), spacing: 14)], spacing: 14) {
                        QuickDockerCard(appState: appState)
                        QuickProcessesCard(appState: appState)
                    }
                }
                .padding(18)
            } else {
                VStack(spacing: 12) {
                    ProgressView()
                    Text(appState.isConnecting ? "Connecting…" : "Waiting for telemetry…")
                        .font(.callout)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, minHeight: 420)
            }
        }
    }

    private func formatUptime(_ seconds: UInt64) -> String {
        let days = seconds / 86400
        let hours = (seconds % 86400) / 3600
        let mins = (seconds % 3600) / 60
        if days > 0 { return "Up \(days)d \(hours)h" }
        return "Up \(hours)h \(mins)m"
    }
}

private struct OverviewCpuCard: View {
    let metrics: FfiSystemMetrics
    let history: [FfiSystemMetrics]

    var body: some View {
        let cpu = Double(metrics.cpuTotalPercent)
        let color = MetricThresholds.cpuColor(cpu)

        PiCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .center) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L("metric.cpu"))
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                        Text(String(format: "%.1f%%", cpu))
                            .font(.system(size: 28, weight: .bold, design: .monospaced))
                            .monospacedDigit()
                        Text("\(metrics.cpuPerCorePercent.count) Cores · Load \(String(format: "%.2f", metrics.loadAvg1m))")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    RingGauge(progress: cpu / 100.0, color: color, centerLabel: String(format: "%.0f%%", cpu))
                }

                Chart(Array(history.enumerated()), id: \.offset) { idx, item in
                    AreaMark(x: .value("Sample", idx), yStart: .value("Min", 0), yEnd: .value("CPU", item.cpuTotalPercent))
                        .foregroundStyle(
                            LinearGradient(colors: [color.opacity(0.28), color.opacity(0.02)], startPoint: .top, endPoint: .bottom)
                        )
                    LineMark(x: .value("Sample", idx), y: .value("CPU", item.cpuTotalPercent))
                        .foregroundStyle(color)
                        .lineStyle(StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
                }
                .chartYScale(domain: 0...100)
                .chartXAxis(.hidden)
                .chartYAxis {
                    AxisMarks(values: [0, 50, 100]) { _ in
                        AxisGridLine(stroke: StrokeStyle(lineWidth: 0.75, dash: [3, 3]))
                            .foregroundStyle(Color.primary.opacity(0.08))
                        AxisValueLabel()
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.tertiary)
                    }
                }
                .chartPlotStyle { $0.clipped() }
                .frame(height: 92)

                HStack(spacing: 6) {
                    ForEach(Array(metrics.cpuPerCorePercent.enumerated()), id: \.offset) { idx, val in
                        VStack(spacing: 3) {
                            Text(String(format: "C%d %.0f%%", idx, val))
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                            GeometryReader { geo in
                                ZStack(alignment: .leading) {
                                    Capsule().fill(Color.primary.opacity(0.08))
                                    Capsule()
                                        .fill(MetricThresholds.cpuColor(Double(val)))
                                        .frame(width: geo.size.width * CGFloat(min(1, max(0, val / 100))))
                                }
                            }
                            .frame(height: 4)
                        }
                        .padding(.horizontal, 6)
                        .padding(.vertical, 4)
                        .background(PiPalette.subSurface, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                    }
                }
            }
        }
    }
}

private struct OverviewTempCard: View {
    let metrics: FfiSystemMetrics
    let history: [FfiSystemMetrics]

    var body: some View {
        let temp = Double(metrics.socTempCelsius ?? 0)
        let color = MetricThresholds.tempColor(temp)
        let throttled = metrics.throttling.map { $0.throttledNow || $0.underVoltageNow } ?? false

        PiCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .center) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L("metric.temp"))
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                        Text(metrics.socTempCelsius.map { String(format: "%.1f °C", $0) } ?? "N/A")
                            .font(.system(size: 28, weight: .bold, design: .monospaced))
                            .monospacedDigit()
                        PillBadge(
                            text: throttled ? L("status.throttled") : L("status.healthy"),
                            color: throttled ? .red : .green
                        )
                    }
                    Spacer()
                    RingGauge(
                        progress: (temp - 25.0) / 60.0,
                        color: color,
                        centerLabel: metrics.socTempCelsius.map { String(format: "%.0f°", $0) } ?? "—"
                    )
                }

                Chart(Array(history.enumerated()), id: \.offset) { idx, item in
                    if let t = item.socTempCelsius {
                        let clamped = min(85.0, max(30.0, Double(t)))
                        AreaMark(x: .value("Sample", idx), yStart: .value("Min", 30.0), yEnd: .value("Temp", clamped))
                            .foregroundStyle(
                                LinearGradient(colors: [color.opacity(0.28), color.opacity(0.02)], startPoint: .top, endPoint: .bottom)
                            )
                        LineMark(x: .value("Sample", idx), y: .value("Temp", clamped))
                            .foregroundStyle(color)
                            .lineStyle(StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
                    }
                }
                .chartYScale(domain: 30...85)
                .chartXAxis(.hidden)
                .chartYAxis {
                    AxisMarks(values: [30, 55, 85]) { _ in
                        AxisGridLine(stroke: StrokeStyle(lineWidth: 0.75, dash: [3, 3]))
                            .foregroundStyle(Color.primary.opacity(0.08))
                        AxisValueLabel()
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.tertiary)
                    }
                }
                .chartPlotStyle { $0.clipped() }
                .frame(height: 114)
            }
        }
    }
}

private struct OverviewMemoryCard: View {
    let metrics: FfiSystemMetrics
    let history: [FfiSystemMetrics]

    var body: some View {
        let ramPct = metrics.ramTotalBytes > 0
            ? (Double(metrics.ramUsedBytes) / Double(metrics.ramTotalBytes)) * 100.0
            : 0.0
        let color = MetricThresholds.ramColor(ramPct)

        PiCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .center) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L("metric.ram"))
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                        Text(formatBytesPair(used: metrics.ramUsedBytes, total: metrics.ramTotalBytes))
                            .font(.system(size: 20, weight: .bold, design: .monospaced))
                            .monospacedDigit()
                        Text("Swap: \(formatBytes(metrics.swapUsedBytes)) / \(formatBytes(metrics.swapTotalBytes))")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    RingGauge(progress: ramPct / 100.0, color: color, centerLabel: String(format: "%.0f%%", ramPct))
                }

                Chart(Array(history.enumerated()), id: \.offset) { idx, item in
                    let pct = item.ramTotalBytes > 0
                        ? (Double(item.ramUsedBytes) / Double(item.ramTotalBytes)) * 100.0
                        : 0.0
                    AreaMark(x: .value("Sample", idx), yStart: .value("Min", 0), yEnd: .value("RAM", pct))
                        .foregroundStyle(
                            LinearGradient(colors: [color.opacity(0.28), color.opacity(0.02)], startPoint: .top, endPoint: .bottom)
                        )
                    LineMark(x: .value("Sample", idx), y: .value("RAM", pct))
                        .foregroundStyle(color)
                        .lineStyle(StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
                }
                .chartYScale(domain: 0...100)
                .chartXAxis(.hidden)
                .chartYAxis {
                    AxisMarks(values: [0, 50, 100]) { _ in
                        AxisGridLine(stroke: StrokeStyle(lineWidth: 0.75, dash: [3, 3]))
                            .foregroundStyle(Color.primary.opacity(0.08))
                        AxisValueLabel()
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.tertiary)
                    }
                }
                .chartPlotStyle { $0.clipped() }
                .frame(height: 80)

                if let rootDisk = metrics.disks.first {
                    VStack(alignment: .leading, spacing: 5) {
                        HStack {
                            Text("\(L("metric.disk")) (\(rootDisk.mountPoint))")
                                .foregroundStyle(.secondary)
                            Spacer()
                            Text("\(formatBytesPair(used: rootDisk.usedBytes, total: rootDisk.totalBytes)) · \(Int(rootDisk.usedPercent))%")
                                .monospacedDigit()
                        }
                        .font(.caption2)
                        GeometryReader { geo in
                            ZStack(alignment: .leading) {
                                Capsule().fill(Color.primary.opacity(0.08))
                                Capsule()
                                    .fill(Color.indigo.gradient)
                                    .frame(width: geo.size.width * CGFloat(min(1, max(0, rootDisk.usedPercent / 100))))
                            }
                        }
                        .frame(height: 6)
                    }
                    .padding(.top, 2)
                }
            }
        }
    }

    private func formatBytes(_ bytes: UInt64) -> String {
        ByteCountFormatter.string(fromByteCount: Int64(bytes), countStyle: .binary)
    }

    private func formatBytesPair(used: UInt64, total: UInt64) -> String {
        "\(formatBytes(used)) / \(formatBytes(total))"
    }
}

private struct OverviewNetworkCard: View {
    let metrics: FfiSystemMetrics
    let history: [FfiSystemMetrics]

    var body: some View {
        let primary = metrics.network.first
        let maxRx = history.compactMap { $0.network.first?.rxBytesPerSec }.max() ?? 0
        let useMB = maxRx >= 1_048_576
        let divisor = useMB ? 1_048_576.0 : 1024.0
        let unitLabel = useMB ? "MB/s" : "KB/s"

        PiCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .top) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L("metric.network"))
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                        Text(primary.map {
                            "↓ \(formatRate($0.rxBytesPerSec))/s · ↑ \(formatRate($0.txBytesPerSec))/s"
                        } ?? "—")
                            .font(.system(size: 19, weight: .bold, design: .monospaced))
                            .monospacedDigit()
                    }
                    Spacer()
                    HStack(spacing: 6) {
                        PillBadge(text: unitLabel, color: .secondary)
                        if let iface = primary?.interface {
                            PillBadge(text: iface, color: .teal)
                        }
                    }
                }

                Chart(Array(history.enumerated()), id: \.offset) { idx, item in
                    if let net = item.network.first {
                        let val = net.rxBytesPerSec / divisor
                        AreaMark(x: .value("Sample", idx), yStart: .value("Min", 0), yEnd: .value("RX", val))
                            .foregroundStyle(
                                LinearGradient(colors: [Color.teal.opacity(0.28), Color.teal.opacity(0.02)], startPoint: .top, endPoint: .bottom)
                            )
                        LineMark(x: .value("Sample", idx), y: .value("RX", val))
                            .foregroundStyle(Color.teal)
                            .lineStyle(StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
                    }
                }
                .chartXAxis(.hidden)
                .chartYAxis {
                    AxisMarks(position: .trailing) { _ in
                        AxisGridLine(stroke: StrokeStyle(lineWidth: 0.75, dash: [3, 3]))
                            .foregroundStyle(Color.primary.opacity(0.08))
                        AxisValueLabel()
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.tertiary)
                    }
                }
                .chartPlotStyle { $0.clipped() }
                .frame(height: 98)

                if let net = primary {
                    HStack {
                        Text("RX: \(ByteCountFormatter.string(fromByteCount: Int64(net.rxBytesTotal), countStyle: .binary))")
                        Spacer()
                        Text("TX: \(ByteCountFormatter.string(fromByteCount: Int64(net.txBytesTotal), countStyle: .binary))")
                    }
                    .font(.caption2.monospaced())
                    .foregroundStyle(.secondary)
                }
            }
        }
    }

    private func formatRate(_ bps: Double) -> String {
        ByteCountFormatter.string(fromByteCount: Int64(bps), countStyle: .binary)
    }
}

private struct QuickDockerCard: View {
    var appState: AppState

    var body: some View {
        PiCard {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text(L("tab.docker"))
                        .font(.callout.weight(.semibold))
                    Spacer()
                    Button("\(appState.containers.count) →") {
                        withAnimation(.snappy(duration: 0.2)) {
                            appState.selectedSection = .docker
                        }
                    }
                    .buttonStyle(.plain)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(Color.accentColor)
                }

                ForEach(appState.containers.prefix(4), id: \.id) { c in
                    HStack(spacing: 8) {
                        StatusDot(color: c.state == .running ? .green : .secondary, size: 6, glow: false)
                        Text(c.name)
                            .font(.caption.weight(.medium))
                            .lineLimit(1)
                        if let project = c.composeProject {
                            PillBadge(text: project, color: .blue)
                        }
                        Spacer()
                        Text(c.cpuPercent.map { String(format: "%.1f%%", $0) } ?? c.statusText)
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, 2)
                }
            }
        }
    }
}

private struct QuickProcessesCard: View {
    var appState: AppState

    var body: some View {
        PiCard {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text(L("tab.processes"))
                        .font(.callout.weight(.semibold))
                    Spacer()
                    Button("\(appState.processes.count) →") {
                        withAnimation(.snappy(duration: 0.2)) {
                            appState.selectedSection = .processes
                        }
                    }
                    .buttonStyle(.plain)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(Color.accentColor)
                }

                ForEach(appState.processes.prefix(4), id: \.pid) { p in
                    HStack(spacing: 8) {
                        Text(String(p.pid))
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                            .frame(minWidth: 64, alignment: .leading)
                        Text(p.name)
                            .font(.caption.weight(.medium))
                            .lineLimit(1)
                        Spacer()
                        Text(String(format: "%.1f%%", p.cpuPercent))
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(MetricThresholds.cpuColor(Double(p.cpuPercent)))
                        Text(ByteCountFormatter.string(fromByteCount: Int64(p.memoryBytes), countStyle: .memory))
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                            .frame(width: 60, alignment: .trailing)
                    }
                    .padding(.vertical, 2)
                }
            }
        }
    }
}
