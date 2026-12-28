import AppKit
import Charts
import PiDeskFFI
import SwiftUI

private enum DockerDrawerTab: String, CaseIterable, Identifiable {
    case metrics
    case logs
    case details

    var id: String { rawValue }
}

struct DockerView: View {
    @Bindable var appState: AppState
    @ViewState private var logFilter = ""
    @ViewState private var drawerTab: DockerDrawerTab = .metrics

    private var filteredLogs: [FfiLogLine] {
        if logFilter.isEmpty { return appState.containerLogs }
        let q = logFilter.lowercased()
        return appState.containerLogs.filter { $0.message.lowercased().contains(q) }
    }

    var body: some View {
        VSplitView {
            List(appState.containers, id: \.id) { container in
                DockerContainerRow(
                    container: container,
                    history: appState.containerHistory[container.id] ?? [],
                    isSelected: appState.selectedContainerId == container.id,
                    onAction: { action in
                        appState.performContainerAction(id: container.id, action: action)
                    },
                    onOpenDetails: {
                        appState.loadLogs(for: container.id)
                    }
                )
            }

            if let cid = appState.selectedContainerId {
                VStack(spacing: 0) {
                    HStack {
                        Text(appState.selectedContainerDetails?.name ?? cid)
                            .font(.caption.monospaced().weight(.semibold))

                        Picker("", selection: $drawerTab) {
                            Text(L("docker.metrics")).tag(DockerDrawerTab.metrics)
                            Text(L("action.logs")).tag(DockerDrawerTab.logs)
                            Text(L("docker.details")).tag(DockerDrawerTab.details)
                        }
                        .pickerStyle(.segmented)
                        .frame(width: 260)

                        Spacer()

                        if drawerTab == .logs {
                            TextField(L("search.logs"), text: $logFilter)
                                .textFieldStyle(.roundedBorder)
                                .frame(maxWidth: 200)
                            Toggle("Pause", isOn: $appState.logsPaused)
                                .toggleStyle(.button)
                            Button(L("action.copy_logs")) {
                                let text = filteredLogs
                                    .map { [$0.timestamp, $0.message].compactMap { $0 }.joined(separator: " ") }
                                    .joined(separator: "\n")
                                NSPasteboard.general.clearContents()
                                NSPasteboard.general.setString(text, forType: .string)
                            }
                        }

                        Button {
                            appState.closeContainerDrawer()
                        } label: {
                            Image(systemName: "xmark")
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(8)
                    .background(.background.secondary)

                    switch drawerTab {
                    case .metrics:
                        DockerMetricsChartsPane(
                            container: appState.containers.first { $0.id == cid },
                            history: appState.containerHistory[cid] ?? []
                        )
                    case .logs:
                        DockerLogsPane(logs: filteredLogs, autoScroll: !appState.logsPaused)
                    case .details:
                        DockerDetailsPane(
                            details: appState.selectedContainerDetails,
                            isLoading: appState.isLoadingContainerDetails,
                            hostname: appState.selectedHost?.hostname ?? "localhost"
                        )
                    }
                }
                .frame(minHeight: 240)
            }
        }
    }
}

private struct DockerContainerRow: View {
    let container: FfiDockerContainer
    let history: [ContainerMetricPoint]
    let isSelected: Bool
    let onAction: (FfiContainerAction) -> Void
    let onOpenDetails: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                Circle()
                    .fill(container.state == .running ? Color.green : Color.secondary)
                    .frame(width: 9, height: 9)

                Text(container.name)
                    .font(.headline)

                if let project = container.composeProject {
                    let label = container.composeService.map { "\(project)/\($0)" } ?? project
                    BadgePill(text: label, color: .blue)
                }

                HealthBadge(health: container.health)

                if let restarts = container.restartCount, restarts > 0 {
                    BadgePill(text: "↻ \(restarts)", color: .orange)
                }

                if container.oomKilled {
                    BadgePill(text: "OOM", color: .red)
                }

                Spacer()

                if container.state == .running {
                    Button(L("action.restart")) { onAction(.restart) }
                    Button(L("action.stop"), role: .destructive) { onAction(.stop) }
                } else {
                    Button(L("action.start")) { onAction(.start) }
                }

                Button(L("docker.details_logs")) { onOpenDetails() }
                    .buttonStyle(.borderedProminent)
                    .tint(isSelected ? .accentColor : .blue)
            }

            Text("\(container.image) · \(container.statusText)")
                .font(.caption)
                .foregroundStyle(.secondary)

            // Inline live mini-sparklines for CPU, RAM, Net I/O, and Disk I/O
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
        .padding(.vertical, 6)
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
        .background(.background.secondary, in: RoundedRectangle(cornerRadius: 8))
        .overlay(
            RoundedRectangle(cornerRadius: 8)
                .stroke(.separator.opacity(0.35), lineWidth: 1)
        )
    }
}

private struct SparklineView: View {
    let values: [Double]
    let domain: ClosedRange<Double>?
    let color: Color

    var body: some View {
        if values.count < 2 {
            RoundedRectangle(cornerRadius: 2)
                .fill(color.opacity(0.12))
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            let chart = Chart(Array(values.enumerated()), id: \.offset) { idx, val in
                AreaMark(x: .value("t", idx), y: .value("v", val))
                    .foregroundStyle(color.opacity(0.18))
                LineMark(x: .value("t", idx), y: .value("v", val))
                    .foregroundStyle(color)
                    .lineStyle(StrokeStyle(lineWidth: 1.5))
            }
            .chartXAxis(.hidden)
            .chartYAxis(.hidden)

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
            LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 12) {
                DetailChartCard(
                    title: "CPU (%)",
                    value: container?.cpuPercent.map { String(format: "%.1f%%", $0) } ?? "—"
                ) {
                    Chart(Array(history.enumerated()), id: \.offset) { idx, p in
                        AreaMark(x: .value("t", idx), y: .value("CPU", p.cpuPercent))
                            .foregroundStyle(.blue.opacity(0.18))
                        LineMark(x: .value("t", idx), y: .value("CPU", p.cpuPercent))
                            .foregroundStyle(.blue)
                    }
                    .chartYScale(domain: 0...100)
                    .chartXAxis(.hidden)
                    .frame(height: 95)
                }

                DetailChartCard(
                    title: "RAM (%)",
                    value: ramHeadline
                ) {
                    Chart(Array(history.enumerated()), id: \.offset) { idx, p in
                        AreaMark(x: .value("t", idx), y: .value("RAM", p.memoryPercent))
                            .foregroundStyle(.purple.opacity(0.18))
                        LineMark(x: .value("t", idx), y: .value("RAM", p.memoryPercent))
                            .foregroundStyle(.purple)
                    }
                    .chartYScale(domain: 0...100)
                    .chartXAxis(.hidden)
                    .frame(height: 95)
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
                    .frame(height: 95)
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
                    .frame(height: 95)
                }
            }
            .padding(12)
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
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(title).font(.caption).foregroundStyle(.secondary)
                Spacer()
                Text(value).font(.caption.monospacedDigit().weight(.semibold))
            }
            content
        }
        .padding(10)
        .background(.background.secondary, in: RoundedRectangle(cornerRadius: 10))
        .overlay(
            RoundedRectangle(cornerRadius: 10)
                .stroke(.separator.opacity(0.35), lineWidth: 1)
        )
    }
}

private struct BadgePill: View {
    let text: String
    let color: Color

    var body: some View {
        Text(text)
            .font(.caption2.weight(.medium))
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(color.opacity(0.15), in: Capsule())
            .foregroundStyle(color)
    }
}

private struct HealthBadge: View {
    let health: FfiContainerHealth

    var body: some View {
        switch health {
        case .healthy:
            BadgePill(text: "Healthy", color: .green)
        case .unhealthy:
            BadgePill(text: "Unhealthy", color: .red)
        case .starting:
            BadgePill(text: "Starting", color: .orange)
        case .none:
            EmptyView()
        }
    }
}

private struct DockerLogsPane: View {
    let logs: [FfiLogLine]
    let autoScroll: Bool

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 2) {
                    ForEach(Array(logs.enumerated()), id: \.offset) { idx, line in
                        HStack(alignment: .top, spacing: 8) {
                            if let ts = line.timestamp {
                                Text(ts).foregroundStyle(.secondary)
                            }
                            Text(line.message)
                                .foregroundStyle(line.stream == "stderr" ? .orange : .primary)
                        }
                        .font(.caption.monospaced())
                        .textSelection(.enabled)
                        .id(idx)
                    }
                }
                .padding(8)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .onChange(of: logs.count) { _, newCount in
                if autoScroll && newCount > 0 {
                    proxy.scrollTo(newCount - 1, anchor: .bottom)
                }
            }
        }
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
                VStack(alignment: .leading, spacing: 12) {
                    HStack(spacing: 16) {
                        Text("Restart Policy: \(d.restartPolicy) (\(d.restartCount)x)")
                        Text("Exit Code: \(d.exitCode)")
                        if d.oomKilled {
                            Text("OOM Killed").foregroundStyle(.red).fontWeight(.semibold)
                        }
                    }
                    .font(.caption.monospaced())

                    if let healthOut = d.healthLastOutput {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("Health Output").font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                            Text(healthOut).font(.caption.monospaced()).textSelection(.enabled)
                        }
                    }

                    if !d.ports.isEmpty {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(L("docker.ports")).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                            ForEach(d.ports, id: \.self) { port in
                                if let url = webUrl(for: port, host: hostname) {
                                    Link(port, destination: url).font(.caption.monospaced())
                                } else {
                                    Text(port).font(.caption.monospaced())
                                }
                            }
                        }
                    }

                    if !d.networks.isEmpty {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(L("docker.networks")).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                            ForEach(d.networks, id: \.name) { net in
                                Text("\(net.name) → \(net.ipAddress.isEmpty ? "—" : net.ipAddress)")
                                    .font(.caption.monospaced())
                            }
                        }
                    }

                    if !d.mounts.isEmpty {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(L("docker.mounts")).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                            ForEach(d.mounts, id: \.destination) { m in
                                Text("\(m.source) → \(m.destination) [\(m.readOnly ? "ro" : "rw")]")
                                    .font(.caption.monospaced())
                                    .textSelection(.enabled)
                            }
                        }
                    }

                    if !d.envMasked.isEmpty {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(L("docker.env")).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                            ForEach(d.envMasked, id: \.self) { env in
                                Text(env).font(.caption.monospaced()).textSelection(.enabled)
                            }
                        }
                    }
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        } else {
            Text("No details available")
                .font(.caption)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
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
