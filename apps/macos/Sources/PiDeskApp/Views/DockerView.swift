import AppKit
import Charts
import PiDeskFFI
import SwiftUI

private enum DockerDetailTab: String, CaseIterable, Identifiable {
    case metrics
    case logs
    case details

    var id: String { rawValue }
}

struct DockerView: View {
    @Bindable var appState: AppState
    @ViewState private var containerSearch = ""
    @ViewState private var logFilter = ""
    @ViewState private var detailTab: DockerDetailTab = .metrics

    private var filteredContainers: [FfiDockerContainer] {
        let q = containerSearch.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if q.isEmpty { return appState.containers }
        return appState.containers.filter {
            $0.name.lowercased().contains(q)
                || $0.image.lowercased().contains(q)
                || ($0.composeProject?.lowercased().contains(q) ?? false)
        }
    }

    private var filteredLogs: [FfiLogLine] {
        let q = logFilter.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if q.isEmpty { return appState.containerLogs }
        return appState.containerLogs.filter { $0.message.lowercased().contains(q) }
    }

    var body: some View {
        if let cid = appState.selectedContainerId {
            let activeContainer = appState.containers.first { $0.id == cid }
            DockerDetailWorkspace(
                containerId: cid,
                container: activeContainer,
                details: appState.selectedContainerDetails,
                isLoadingDetails: appState.isLoadingContainerDetails,
                history: appState.containerHistory[cid] ?? [],
                logs: filteredLogs,
                hostname: appState.selectedHost?.hostname ?? "localhost",
                detailTab: $detailTab,
                logFilter: $logFilter,
                logsPaused: $appState.logsPaused,
                onBack: { appState.closeContainerDrawer() },
                onAction: { action in appState.performContainerAction(id: cid, action: action) }
            )
        } else {
            VStack(spacing: 0) {
                HStack(spacing: 12) {
                    HStack(spacing: 6) {
                        Image(systemName: "magnifyingglass")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        TextField(L("docker.search"), text: $containerSearch)
                            .textFieldStyle(.plain)
                            .font(.callout)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .frame(maxWidth: 280)
                    .background(PiPalette.subSurface, in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 9, style: .continuous)
                            .stroke(PiPalette.border, lineWidth: 1)
                    )

                    Spacer()

                    let runningCount = appState.containers.filter { $0.state == .running }.count
                    PillBadge(
                        text: "\(runningCount) / \(appState.containers.count) running",
                        color: runningCount > 0 ? .green : .secondary
                    )
                }
                .padding(.horizontal, 18)
                .padding(.top, 14)
                .padding(.bottom, 6)

                ScrollView {
                    LazyVStack(spacing: 12) {
                        ForEach(filteredContainers, id: \.id) { container in
                            DockerContainerCard(
                                container: container,
                                history: appState.containerHistory[container.id] ?? [],
                                isSelected: false,
                                onAction: { action in
                                    appState.performContainerAction(id: container.id, action: action)
                                },
                                onOpenDetails: {
                                    appState.loadLogs(for: container.id)
                                }
                            )
                        }
                    }
                    .padding(.horizontal, 18)
                    .padding(.vertical, 12)
                }
            }
        }
    }
}

private struct DockerDetailWorkspace: View {
    let containerId: String
    let container: FfiDockerContainer?
    let details: FfiDockerContainerDetails?
    let isLoadingDetails: Bool
    let history: [ContainerMetricPoint]
    let logs: [FfiLogLine]
    let hostname: String
    @Binding var detailTab: DockerDetailTab
    @Binding var logFilter: String
    @Binding var logsPaused: Bool
    let onBack: () -> Void
    let onAction: (FfiContainerAction) -> Void

    private var displayName: String {
        container?.name ?? details?.name ?? containerId
    }

    private var isRunning: Bool {
        container?.state == .running
    }

    var body: some View {
        VStack(spacing: 0) {
            // Top Breadcrumb & Container Action Header
            HStack(spacing: 12) {
                Button(action: onBack) {
                    HStack(spacing: 5) {
                        Image(systemName: "chevron.left")
                            .font(.caption.weight(.bold))
                        Text(L("docker.all_containers"))
                            .font(.callout.weight(.medium))
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(PiPalette.subSurface, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                }
                .buttonStyle(.plain)
                .keyboardShortcut(.escape, modifiers: [])

                Rectangle()
                    .fill(PiPalette.border)
                    .frame(width: 1, height: 22)

                StatusDot(color: isRunning ? .green : .secondary, size: 9, glow: isRunning)

                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 8) {
                        Text(displayName)
                            .font(.headline.weight(.bold))

                        if let project = container?.composeProject {
                            let label = container?.composeService.map { "\(project)/\($0)" } ?? project
                            PillBadge(text: label, color: .blue)
                        }
                        if let health = container?.health {
                            HealthBadge(health: health)
                        }
                        if let restarts = container?.restartCount, restarts > 0 {
                            PillBadge(text: "↻ \(restarts)", color: .orange)
                        }
                        if container?.oomKilled == true {
                            PillBadge(text: "OOM", color: .red)
                        }
                    }

                    if let c = container {
                        Text("\(c.image) · \(c.statusText)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    } else if let d = details {
                        Text(d.image)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }

                Spacer()

                HStack(spacing: 8) {
                    if isRunning {
                        Button(L("action.restart")) { onAction(.restart) }
                            .controlSize(.small)
                        Button(L("action.stop"), role: .destructive) { onAction(.stop) }
                            .controlSize(.small)
                    } else {
                        Button(L("action.start")) { onAction(.start) }
                            .buttonStyle(.borderedProminent)
                            .controlSize(.small)
                    }
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 12)
            .background(PiPalette.card)

            Rectangle()
                .fill(PiPalette.border)
                .frame(height: 1)

            // Tab & Controls Sub-Bar
            HStack(spacing: 12) {
                HStack(spacing: 4) {
                    DetailTabButton(title: L("docker.metrics"), isSelected: detailTab == .metrics) { detailTab = .metrics }
                    DetailTabButton(title: L("action.logs"), isSelected: detailTab == .logs) { detailTab = .logs }
                    DetailTabButton(title: L("docker.details"), isSelected: detailTab == .details) { detailTab = .details }
                }
                .padding(3)
                .background(PiPalette.subSurface, in: Capsule())

                Spacer()

                if detailTab == .logs {
                    HStack(spacing: 6) {
                        Image(systemName: "magnifyingglass")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        TextField(L("search.logs"), text: $logFilter)
                            .textFieldStyle(.plain)
                            .font(.caption)
                    }
                    .padding(.horizontal, 9)
                    .padding(.vertical, 5)
                    .frame(width: 210)
                    .background(PiPalette.subSurface, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                            .stroke(PiPalette.border, lineWidth: 1)
                    )

                    Toggle("Pause", isOn: $logsPaused)
                        .toggleStyle(.button)
                        .controlSize(.small)

                    Button(L("action.copy_logs")) {
                        let text = logs
                            .map { [$0.timestamp, $0.message].compactMap { $0 }.joined(separator: " ") }
                            .joined(separator: "\n")
                        NSPasteboard.general.clearContents()
                        NSPasteboard.general.setString(text, forType: .string)
                    }
                    .controlSize(.small)
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 9)
            .background(PiPalette.topBar)

            Rectangle()
                .fill(PiPalette.border)
                .frame(height: 1)

            // Full-Height Content Area
            Group {
                switch detailTab {
                case .metrics:
                    DockerMetricsChartsPane(container: container, history: history)
                case .logs:
                    DockerLogsPane(logs: logs, autoScroll: !logsPaused, isPaused: logsPaused)
                case .details:
                    DockerDetailsPane(
                        details: details,
                        isLoading: isLoadingDetails,
                        hostname: hostname
                    )
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(PiPalette.canvas)
        }
    }
}

private struct DetailTabButton: View {
    let title: String
    let isSelected: Bool
    let action: () -> Void

    var body: some View {
        Button(title, action: action)
            .buttonStyle(.plain)
            .font(.caption.weight(isSelected ? .semibold : .medium))
            .padding(.horizontal, 12)
            .padding(.vertical, 5)
            .background(isSelected ? Color.accentColor : Color.clear, in: Capsule())
            .foregroundStyle(isSelected ? Color.white : Color.secondary)
    }
}

private struct DockerContainerCard: View {
    let container: FfiDockerContainer
    let history: [ContainerMetricPoint]
    let isSelected: Bool
    let onAction: (FfiContainerAction) -> Void
    let onOpenDetails: () -> Void

    var body: some View {
        PiCard(isHighlighted: isSelected, padding: 14) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 10) {
                    StatusDot(color: container.state == .running ? .green : .secondary, size: 8, glow: container.state == .running)

                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 8) {
                            Text(container.name)
                                .font(.headline.weight(.semibold))

                            if let project = container.composeProject {
                                let label = container.composeService.map { "\(project)/\($0)" } ?? project
                                PillBadge(text: label, color: .blue)
                            }
                            HealthBadge(health: container.health)
                            if let restarts = container.restartCount, restarts > 0 {
                                PillBadge(text: "↻ \(restarts)", color: .orange)
                            }
                            if container.oomKilled {
                                PillBadge(text: "OOM", color: .red)
                            }
                        }
                        Text("\(container.image) · \(container.statusText)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }

                    Spacer()

                    HStack(spacing: 6) {
                        if container.state == .running {
                            Button(L("action.restart")) { onAction(.restart) }
                                .controlSize(.small)
                            Button(L("action.stop"), role: .destructive) { onAction(.stop) }
                                .controlSize(.small)
                        } else {
                            Button(L("action.start")) { onAction(.start) }
                                .controlSize(.small)
                        }

                        Button(L("docker.details_logs")) { onOpenDetails() }
                            .buttonStyle(.borderedProminent)
                            .controlSize(.small)
                    }
                }

                // Inline live mini-sparklines
                HStack(spacing: 10) {
                    MiniChartTile(
                        title: "CPU",
                        value: container.cpuPercent.map { String(format: "%.1f%%", $0) } ?? "—",
                        values: history.map(\.cpuPercent),
                        domain: 0...100,
                        color: .blue
                    )
                    MiniChartTile(
                        title: "RAM",
                        value: ramSummary,
                        values: history.map(\.memoryPercent),
                        domain: 0...100,
                        color: .purple
                    )
                    MiniChartTile(
                        title: "Net I/O",
                        value: netSummary,
                        values: history.map { ($0.netRxPerSec + $0.netTxPerSec) / 1024.0 },
                        domain: nil,
                        color: .teal
                    )
                    MiniChartTile(
                        title: diskTitle,
                        value: diskSummary,
                        values: history.map { ($0.blockReadPerSec + $0.blockWritePerSec) / 1024.0 },
                        domain: nil,
                        color: .orange
                    )
                }
            }
        }
    }

    private var ramSummary: String {
        guard let mem = container.memoryBytes else { return "—" }
        let memStr = ByteCountFormatter.string(fromByteCount: Int64(mem), countStyle: .memory)
        let pctStr = container.memoryPercent.map { String(format: " (%.0f%%)", $0) } ?? ""
        return "\(memStr)\(pctStr)"
    }

    private var netSummary: String {
        guard let last = history.last else { return "—" }
        return "↓\(formatRate(last.netRxPerSec)) ↑\(formatRate(last.netTxPerSec))"
    }

    private var diskTitle: String {
        if let pids = container.pids, pids > 0 {
            return "Disk · \(pids) PIDs"
        }
        return "Disk I/O"
    }

    private var diskSummary: String {
        guard let last = history.last else { return "—" }
        return "R:\(formatRate(last.blockReadPerSec)) W:\(formatRate(last.blockWritePerSec))"
    }

    private func formatRate(_ bps: Double) -> String {
        if bps >= 1_048_576 {
            return String(format: "%.1fM/s", bps / 1_048_576.0)
        }
        return String(format: "%.0fK/s", bps / 1024.0)
    }
}

private struct MiniChartTile: View {
    let title: String
    let value: String
    let values: [Double]
    let domain: ClosedRange<Double>?
    let color: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(title)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                Spacer()
                Text(value)
                    .font(.caption2.monospacedDigit().weight(.semibold))
                    .lineLimit(1)
            }
            SparklineView(values: values, domain: domain, color: color)
                .frame(height: 28)
        }
        .padding(8)
        .frame(maxWidth: .infinity)
        .background(PiPalette.subSurface, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .stroke(PiPalette.border, lineWidth: 1)
        )
    }
}

private struct SparklineView: View {
    let values: [Double]
    let domain: ClosedRange<Double>?
    let color: Color

    var body: some View {
        if values.count < 2 {
            RoundedRectangle(cornerRadius: 3)
                .fill(color.opacity(0.10))
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            let chart = Chart(Array(values.enumerated()), id: \.offset) { idx, val in
                AreaMark(x: .value("t", idx), y: .value("v", val))
                    .foregroundStyle(
                        LinearGradient(colors: [color.opacity(0.28), color.opacity(0.02)], startPoint: .top, endPoint: .bottom)
                    )
                LineMark(x: .value("t", idx), y: .value("v", val))
                    .foregroundStyle(color)
                    .lineStyle(StrokeStyle(lineWidth: 1.6, lineCap: .round))
            }
            .chartXAxis(.hidden)
            .chartYAxis(.hidden)
            .chartPlotStyle { $0.clipped() }

            if let domain {
                chart.chartYScale(domain: domain)
            } else {
                chart
            }
        }
    }
}

private struct DockerMetricsChartsPane: View {
    let container: FfiDockerContainer?
    let history: [ContainerMetricPoint]

    var body: some View {
        ScrollView {
            LazyVGrid(columns: [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)], spacing: 14) {
                DetailChartCard(
                    title: "CPU (%)",
                    value: container?.cpuPercent.map { String(format: "%.1f%%", $0) } ?? "—"
                ) {
                    Chart(Array(history.enumerated()), id: \.offset) { idx, p in
                        AreaMark(x: .value("t", idx), yStart: .value("Min", 0), yEnd: .value("CPU", p.cpuPercent))
                            .foregroundStyle(LinearGradient(colors: [Color.blue.opacity(0.28), Color.blue.opacity(0.02)], startPoint: .top, endPoint: .bottom))
                        LineMark(x: .value("t", idx), y: .value("CPU", p.cpuPercent))
                            .foregroundStyle(.blue)
                            .lineStyle(StrokeStyle(lineWidth: 2, lineCap: .round))
                    }
                    .chartYScale(domain: 0...100)
                    .chartXAxis(.hidden)
                    .chartYAxis {
                        AxisMarks(values: [0, 50, 100]) { _ in
                            AxisGridLine(stroke: StrokeStyle(lineWidth: 0.75, dash: [3, 3]))
                                .foregroundStyle(Color.primary.opacity(0.09))
                            AxisValueLabel().font(.caption2.monospacedDigit()).foregroundStyle(.tertiary)
                        }
                    }
                    .chartPlotStyle { $0.clipped() }
                    .frame(height: 150)
                }

                DetailChartCard(
                    title: "RAM (%)",
                    value: ramHeadline
                ) {
                    Chart(Array(history.enumerated()), id: \.offset) { idx, p in
                        AreaMark(x: .value("t", idx), yStart: .value("Min", 0), yEnd: .value("RAM", p.memoryPercent))
                            .foregroundStyle(LinearGradient(colors: [Color.purple.opacity(0.28), Color.purple.opacity(0.02)], startPoint: .top, endPoint: .bottom))
                        LineMark(x: .value("t", idx), y: .value("RAM", p.memoryPercent))
                            .foregroundStyle(.purple)
                            .lineStyle(StrokeStyle(lineWidth: 2, lineCap: .round))
                    }
                    .chartYScale(domain: 0...100)
                    .chartXAxis(.hidden)
                    .chartYAxis {
                        AxisMarks(values: [0, 50, 100]) { _ in
                            AxisGridLine(stroke: StrokeStyle(lineWidth: 0.75, dash: [3, 3]))
                                .foregroundStyle(Color.primary.opacity(0.09))
                            AxisValueLabel().font(.caption2.monospacedDigit()).foregroundStyle(.tertiary)
                        }
                    }
                    .chartPlotStyle { $0.clipped() }
                    .frame(height: 150)
                }

                DetailChartCard(
                    title: "Network I/O (KB/s)",
                    value: history.last.map { String(format: "↓ %.0f · ↑ %.0f KB/s", $0.netRxPerSec / 1024, $0.netTxPerSec / 1024) } ?? "—"
                ) {
                    Chart(Array(history.enumerated()), id: \.offset) { idx, p in
                        LineMark(x: .value("t", idx), y: .value("RX", p.netRxPerSec / 1024.0))
                            .foregroundStyle(by: .value("Dir", "RX"))
                        LineMark(x: .value("t", idx), y: .value("TX", p.netTxPerSec / 1024.0))
                            .foregroundStyle(by: .value("Dir", "TX"))
                    }
                    .chartXAxis(.hidden)
                    .chartYAxis {
                        AxisMarks(position: .trailing) { _ in
                            AxisGridLine(stroke: StrokeStyle(lineWidth: 0.75, dash: [3, 3]))
                                .foregroundStyle(Color.primary.opacity(0.09))
                            AxisValueLabel().font(.caption2.monospacedDigit()).foregroundStyle(.tertiary)
                        }
                    }
                    .chartPlotStyle { $0.clipped() }
                    .frame(height: 150)
                }

                DetailChartCard(
                    title: "Disk / Block I/O (KB/s)",
                    value: history.last.map { String(format: "R %.0f · W %.0f KB/s", $0.blockReadPerSec / 1024, $0.blockWritePerSec / 1024) } ?? "—"
                ) {
                    Chart(Array(history.enumerated()), id: \.offset) { idx, p in
                        LineMark(x: .value("t", idx), y: .value("Read", p.blockReadPerSec / 1024.0))
                            .foregroundStyle(by: .value("Op", "Read"))
                        LineMark(x: .value("t", idx), y: .value("Write", p.blockWritePerSec / 1024.0))
                            .foregroundStyle(by: .value("Op", "Write"))
                    }
                    .chartXAxis(.hidden)
                    .chartYAxis {
                        AxisMarks(position: .trailing) { _ in
                            AxisGridLine(stroke: StrokeStyle(lineWidth: 0.75, dash: [3, 3]))
                                .foregroundStyle(Color.primary.opacity(0.09))
                            AxisValueLabel().font(.caption2.monospacedDigit()).foregroundStyle(.tertiary)
                        }
                    }
                    .chartPlotStyle { $0.clipped() }
                    .frame(height: 150)
                }
            }
            .padding(18)
        }
    }

    private var ramHeadline: String {
        guard let c = container, let mem = c.memoryBytes else { return "—" }
        let used = ByteCountFormatter.string(fromByteCount: Int64(mem), countStyle: .memory)
        let lim = c.memoryLimitBytes.map { " / \(ByteCountFormatter.string(fromByteCount: Int64($0), countStyle: .memory))" } ?? ""
        return "\(used)\(lim)"
    }
}

private struct DetailChartCard<Content: View>: View {
    let title: String
    let value: String
    @ViewBuilder let content: Content

    var body: some View {
        PiCard(padding: 14) {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Text(title).font(.caption.weight(.medium)).foregroundStyle(.secondary)
                    Spacer()
                    Text(value).font(.callout.monospacedDigit().weight(.semibold))
                }
                content
            }
        }
    }
}

private struct HealthBadge: View {
    let health: FfiContainerHealth

    var body: some View {
        switch health {
        case .healthy:
            PillBadge(text: "Healthy", color: .green)
        case .unhealthy:
            PillBadge(text: "Unhealthy", color: .red)
        case .starting:
            PillBadge(text: "Starting", color: .orange)
        case .none:
            EmptyView()
        }
    }
}

private struct DockerLogsPane: View {
    let logs: [FfiLogLine]
    let autoScroll: Bool
    let isPaused: Bool

    private let terminalBg = Color(red: 0.067, green: 0.082, blue: 0.110)
    private let terminalHeaderBg = Color(red: 0.094, green: 0.114, blue: 0.153)
    private let timestampColor = Color(red: 0.54, green: 0.59, blue: 0.67)
    private let normalTextColor = Color(red: 0.90, green: 0.93, blue: 0.96)
    private let errorTextColor = Color(red: 1.0, green: 0.48, blue: 0.45)
    private let warnTextColor = Color(red: 0.98, green: 0.80, blue: 0.36)

    var body: some View {
        VStack(spacing: 0) {
            // Terminal Status Header
            HStack(spacing: 8) {
                StatusDot(color: isPaused ? .orange : .green, size: 7, glow: !isPaused)
                Text(isPaused ? L("docker.paused") : L("docker.live"))
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(normalTextColor)
                Spacer()
                Text("\(logs.count) \(L("docker.lines"))")
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(timestampColor)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .background(terminalHeaderBg)

            Rectangle()
                .fill(Color.white.opacity(0.08))
                .frame(height: 1)

            if logs.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "text.alignleft")
                        .font(.title2)
                        .foregroundStyle(timestampColor)
                    Text(L("docker.no_logs"))
                        .font(.callout)
                        .foregroundStyle(timestampColor)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 2) {
                            ForEach(Array(logs.enumerated()), id: \.offset) { idx, line in
                                HStack(alignment: .top, spacing: 10) {
                                    if let ts = line.timestamp {
                                        Text(compactTimestamp(ts))
                                            .foregroundStyle(timestampColor)
                                            .frame(width: 108, alignment: .leading)
                                    }
                                    Text(line.message)
                                        .foregroundStyle(colorForMessage(line))
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                }
                                .font(.system(size: 12, design: .monospaced))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 2.5)
                                .background(idx.isMultiple(of: 2) ? Color.clear : Color.white.opacity(0.025))
                                .textSelection(.enabled)
                                .id(idx)
                            }
                        }
                        .padding(.vertical, 8)
                    }
                    .onChange(of: logs.count) { _, newCount in
                        if autoScroll && newCount > 0 {
                            proxy.scrollTo(newCount - 1, anchor: .bottom)
                        }
                    }
                }
            }
        }
        .background(terminalBg)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(Color.white.opacity(0.10), lineWidth: 1)
        )
        .shadow(color: Color.black.opacity(0.12), radius: 8, x: 0, y: 2)
        .padding(16)
    }

    private func compactTimestamp(_ raw: String) -> String {
        // Format "2026-12-26T18:09:19.581826027Z" -> "12-26 18:09:19"
        guard raw.count >= 19,
              let tIndex = raw.firstIndex(of: "T"),
              raw.distance(from: raw.startIndex, to: tIndex) == 10 else {
            return raw
        }
        let monthDayStart = raw.index(raw.startIndex, offsetBy: 5)
        let datePart = raw[monthDayStart..<tIndex]
        let timeStart = raw.index(after: tIndex)
        let timeEnd = raw.index(timeStart, offsetBy: 8)
        return "\(datePart) \(raw[timeStart..<timeEnd])"
    }

    private func colorForMessage(_ line: FfiLogLine) -> Color {
        let upper = line.message.uppercased()
        if upper.contains("ERROR") || upper.contains("FATAL") || line.stream == "stderr" {
            return errorTextColor
        }
        if upper.contains("WARN") {
            return warnTextColor
        }
        return normalTextColor
    }
}

private struct DockerDetailsPane: View {
    let details: FfiDockerContainerDetails?
    let isLoading: Bool
    let hostname: String

    var body: some View {
        if isLoading && details == nil {
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if let d = details {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    // Status & Lifecycle Card
                    PiCard(padding: 14) {
                        VStack(alignment: .leading, spacing: 10) {
                            HStack {
                                Text(L("docker.lifecycle"))
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                Spacer()
                                if d.oomKilled {
                                    PillBadge(text: L("docker.oom_killed"), color: .red)
                                }
                            }

                            HStack(spacing: 10) {
                                MetadataTile(label: "Policy", value: d.restartPolicy.isEmpty ? "no" : d.restartPolicy)
                                MetadataTile(label: L("docker.restarts"), value: "\(d.restartCount)x")
                                MetadataTile(label: "Exit Code", value: "\(d.exitCode)", accent: d.exitCode == 0 ? .green : .orange)
                                MetadataTile(label: "Started", value: compactDate(d.startedAt))
                            }
                        }
                    }

                    // Health Output Card
                    if let healthOut = d.healthLastOutput, !healthOut.isEmpty {
                        PiCard(padding: 14) {
                            VStack(alignment: .leading, spacing: 8) {
                                Text("Health Output")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                Text(healthOut)
                                    .font(.caption.monospaced())
                                    .textSelection(.enabled)
                                    .padding(10)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .background(PiPalette.subSurface, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                            }
                        }
                    }

                    // Ports & Networks Grid
                    if !d.ports.isEmpty || !d.networks.isEmpty {
                        LazyVGrid(columns: [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)], spacing: 14) {
                            if !d.ports.isEmpty {
                                PiCard(padding: 14) {
                                    VStack(alignment: .leading, spacing: 8) {
                                        Text(L("docker.ports"))
                                            .font(.caption.weight(.semibold))
                                            .foregroundStyle(.secondary)
                                        VStack(alignment: .leading, spacing: 6) {
                                            ForEach(d.ports, id: \.self) { port in
                                                if let url = webUrl(for: port, host: hostname) {
                                                    Link(destination: url) {
                                                        HStack(spacing: 6) {
                                                            Text(port).font(.caption.monospaced())
                                                            Image(systemName: "arrow.up.right.square")
                                                                .font(.caption2)
                                                        }
                                                    }
                                                } else {
                                                    Text(port)
                                                        .font(.caption.monospaced())
                                                        .foregroundStyle(.primary)
                                                }
                                            }
                                        }
                                    }
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                }
                            }

                            if !d.networks.isEmpty {
                                PiCard(padding: 14) {
                                    VStack(alignment: .leading, spacing: 8) {
                                        Text(L("docker.networks"))
                                            .font(.caption.weight(.semibold))
                                            .foregroundStyle(.secondary)
                                        VStack(alignment: .leading, spacing: 6) {
                                            ForEach(d.networks, id: \.name) { net in
                                                HStack {
                                                    Text(net.name)
                                                        .font(.caption.weight(.medium))
                                                    Spacer()
                                                    Text(net.ipAddress.isEmpty ? "—" : net.ipAddress)
                                                        .font(.caption.monospacedDigit())
                                                        .foregroundStyle(.secondary)
                                                }
                                            }
                                        }
                                    }
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                }
                            }
                        }
                    }

                    // Mounts & Volumes Card
                    if !d.mounts.isEmpty {
                        PiCard(padding: 14) {
                            VStack(alignment: .leading, spacing: 8) {
                                Text(L("docker.mounts"))
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.secondary)

                                VStack(alignment: .leading, spacing: 6) {
                                    ForEach(Array(d.mounts.enumerated()), id: \.offset) { idx, m in
                                        HStack(spacing: 8) {
                                            Text(m.source)
                                                .font(.caption.monospaced())
                                                .foregroundStyle(.secondary)
                                                .lineLimit(1)
                                                .truncationMode(.middle)
                                            Image(systemName: "arrow.right")
                                                .font(.caption2)
                                                .foregroundStyle(.tertiary)
                                            Text(m.destination)
                                                .font(.caption.monospaced().weight(.medium))
                                                .lineLimit(1)
                                                .truncationMode(.middle)
                                            Spacer()
                                            PillBadge(text: m.readOnly ? "RO" : "RW", color: m.readOnly ? .orange : .green)
                                            PillBadge(text: m.mountType, color: .secondary)
                                        }
                                        .textSelection(.enabled)
                                        if idx < d.mounts.count - 1 {
                                            Divider().opacity(0.4)
                                        }
                                    }
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }

                    // Environment Variables Card
                    if !d.envMasked.isEmpty {
                        PiCard(padding: 14) {
                            VStack(alignment: .leading, spacing: 8) {
                                Text(L("docker.env"))
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.secondary)

                                VStack(alignment: .leading, spacing: 4) {
                                    ForEach(Array(d.envMasked.enumerated()), id: \.offset) { idx, env in
                                        let parts = env.split(separator: "=", maxSplits: 1)
                                        HStack(alignment: .top, spacing: 10) {
                                            Text(parts.first.map(String.init) ?? env)
                                                .font(.caption.monospaced().weight(.semibold))
                                                .foregroundStyle(.secondary)
                                                .frame(width: 200, alignment: .leading)
                                            HStack(spacing: 4) {
                                                let val = parts.count > 1 ? String(parts[1]) : ""
                                                if val == "••••••" {
                                                    Image(systemName: "lock.fill")
                                                        .font(.caption2)
                                                        .foregroundStyle(.orange)
                                                }
                                                Text(val)
                                                    .font(.caption.monospaced())
                                                    .textSelection(.enabled)
                                            }
                                            Spacer()
                                        }
                                        .padding(.vertical, 2)
                                        if idx < d.envMasked.count - 1 {
                                            Divider().opacity(0.35)
                                        }
                                    }
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }
                }
                .padding(18)
            }
        } else {
            Text("No details available")
                .font(.caption)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    private func compactDate(_ iso: String) -> String {
        guard iso.count >= 16, let tIdx = iso.firstIndex(of: "T") else {
            return iso.isEmpty ? "—" : iso
        }
        let datePart = iso[..<tIdx]
        let timeStart = iso.index(after: tIdx)
        let timeEnd = iso.index(timeStart, offsetBy: 5)
        return "\(datePart) \(iso[timeStart..<timeEnd])"
    }

    private func webUrl(for portMapping: String, host: String) -> URL? {
        guard let arrow = portMapping.split(separator: "->").first,
              let colon = arrow.split(separator: ":").last,
              let portNum = Int(colon),
              [80, 443, 3000, 8080, 8123, 8443, 9000].contains(portNum) else {
            return nil
        }
        let scheme = (portNum == 443 || portNum == 8443) ? "https" : "http"
        return URL(string: "\(scheme)://\(host):\(portNum)")
    }
}

private struct MetadataTile: View {
    let label: String
    let value: String
    var accent: Color = .primary

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label)
                .font(.caption2)
                .foregroundStyle(.secondary)
            Text(value)
                .font(.callout.monospacedDigit().weight(.semibold))
                .foregroundStyle(accent)
                .lineLimit(1)
        }
        .padding(10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(PiPalette.subSurface, in: RoundedRectangle(cornerRadius: 9, style: .continuous))
    }
}
