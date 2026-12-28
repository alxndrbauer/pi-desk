import AppKit
import PiDeskFFI
import SwiftUI

private enum ServiceFilter: String, CaseIterable, Identifiable {
    case all
    case active
    case failed
    case inactive

    var id: String { rawValue }

    var title: String {
        switch self {
        case .all: return L("services.filter.all")
        case .active: return L("services.filter.active")
        case .failed: return L("services.filter.failed")
        case .inactive: return L("services.filter.inactive")
        }
    }
}

struct ServicesView: View {
    @Bindable var appState: AppState
    @ViewState private var query = ""
    @ViewState private var filter: ServiceFilter = .all

    private var filteredServices: [FfiSystemdService] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return appState.services.filter { svc in
            let matchesFilter = switch filter {
            case .all: true
            case .active: svc.activeState == "active"
            case .failed: svc.activeState == "failed"
            case .inactive: svc.activeState != "active" && svc.activeState != "failed"
            }
            if !matchesFilter { return false }
            if q.isEmpty { return true }
            return svc.unit.lowercased().contains(q)
                || svc.description.lowercased().contains(q)
        }
    }

    var body: some View {
        Group {
            if let unit = appState.selectedServiceUnit {
                let svc = appState.services.first { $0.unit == unit }
                ServiceLogsDetailView(
                    unit: unit,
                    service: svc,
                    logs: appState.serviceLogs,
                    isLoading: appState.isLoadingServiceLogs,
                    onBack: { appState.closeServiceDetail() },
                    onRefresh: { appState.loadServiceLogs(unit: unit) },
                    onAction: { action in appState.performServiceAction(unit: unit, action: action) }
                )
            } else {
                VStack(spacing: 0) {
                    HStack(spacing: 10) {
                        HStack(spacing: 6) {
                            Image(systemName: "magnifyingglass")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            TextField(L("services.search"), text: $query)
                                .textFieldStyle(.plain)
                                .font(.callout)
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .frame(maxWidth: 260)
                        .background(PiPalette.subSurface, in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 9, style: .continuous)
                                .stroke(PiPalette.border, lineWidth: 1)
                        )

                        HStack(spacing: 4) {
                            ForEach(ServiceFilter.allCases) { f in
                                let selected = filter == f
                                Button {
                                    filter = f
                                } label: {
                                    Text(f.title)
                                        .font(.caption.weight(selected ? .semibold : .medium))
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 5)
                                        .background(selected ? Color.accentColor : Color.clear, in: Capsule())
                                        .foregroundStyle(selected ? Color.white : Color.secondary)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(3)
                        .background(PiPalette.subSurface, in: Capsule())

                        Spacer()

                        PillBadge(
                            text: "\(filteredServices.count)",
                            color: .blue
                        )

                        Button {
                            appState.refreshServices()
                        } label: {
                            Image(systemName: "arrow.clockwise")
                                .font(.callout)
                                .padding(6)
                                .background(PiPalette.subSurface, in: Circle())
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 18)
                    .padding(.top, 14)
                    .padding(.bottom, 8)

                    ScrollView {
                        LazyVStack(spacing: 10) {
                            ForEach(filteredServices, id: \.unit) { svc in
                                ServiceRowCard(
                                    service: svc,
                                    onAction: { action in
                                        appState.performServiceAction(unit: svc.unit, action: action)
                                    },
                                    onOpenLogs: {
                                        appState.loadServiceLogs(unit: svc.unit)
                                    }
                                )
                            }
                        }
                        .padding(.horizontal, 18)
                        .padding(.vertical, 10)
                    }
                }
            }
        }
        .onAppear {
            if appState.services.isEmpty {
                appState.refreshServices()
            }
        }
    }
}

private struct ServiceRowCard: View {
    let service: FfiSystemdService
    let onAction: (FfiServiceAction) -> Void
    let onOpenLogs: () -> Void

    private var statusColor: Color {
        switch service.activeState {
        case "active": return .green
        case "failed": return .red
        default: return .secondary
        }
    }

    var body: some View {
        PiCard(padding: 13) {
            HStack(spacing: 12) {
                StatusDot(color: statusColor, size: 8, glow: service.activeState == "active")

                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 8) {
                        Text(service.unit)
                            .font(.callout.monospaced().weight(.semibold))
                        PillBadge(text: "\(service.activeState) (\(service.subState))", color: statusColor)
                        if let enabled = service.enabledState {
                            PillBadge(text: enabled, color: enabled == "enabled" ? .blue : .secondary)
                        }
                    }
                    if !service.description.isEmpty {
                        Text(service.description)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }

                Spacer()

                HStack(spacing: 6) {
                    if service.activeState == "active" {
                        Button(L("action.restart")) { onAction(.restart) }
                            .controlSize(.small)
                        Button(L("action.stop"), role: .destructive) { onAction(.stop) }
                            .controlSize(.small)
                    } else {
                        Button(L("action.start")) { onAction(.start) }
                            .controlSize(.small)
                    }
                    Button(L("action.logs")) { onOpenLogs() }
                        .buttonStyle(.borderedProminent)
                        .controlSize(.small)
                }
            }
        }
    }
}

private struct ServiceLogsDetailView: View {
    let unit: String
    let service: FfiSystemdService?
    let logs: [FfiLogLine]
    let isLoading: Bool
    let onBack: () -> Void
    let onRefresh: () -> Void
    let onAction: (FfiServiceAction) -> Void

    private let terminalBg = Color(red: 0.067, green: 0.082, blue: 0.110)
    private let terminalHeaderBg = Color(red: 0.094, green: 0.114, blue: 0.153)
    private let timestampColor = Color(red: 0.54, green: 0.59, blue: 0.67)
    private let normalTextColor = Color(red: 0.90, green: 0.93, blue: 0.96)
    private let errorTextColor = Color(red: 1.0, green: 0.48, blue: 0.45)

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                Button(action: onBack) {
                    HStack(spacing: 5) {
                        Image(systemName: "chevron.left")
                            .font(.caption.weight(.bold))
                        Text(L("services.all_units"))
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

                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 8) {
                        Text(unit)
                            .font(.headline.monospaced().weight(.bold))
                        if let svc = service {
                            PillBadge(
                                text: "\(svc.activeState) (\(svc.subState))",
                                color: svc.activeState == "active" ? .green : (svc.activeState == "failed" ? .red : .secondary)
                            )
                        }
                    }
                    if let desc = service?.description, !desc.isEmpty {
                        Text(desc)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }

                Spacer()

                HStack(spacing: 6) {
                    Button(L("services.reload")) { onAction(.reload) }
                        .controlSize(.small)
                    Button(L("action.restart")) { onAction(.restart) }
                        .controlSize(.small)
                    Button(L("action.copy_logs")) {
                        let text = logs
                            .map { [$0.timestamp, $0.message].compactMap { $0 }.joined(separator: " ") }
                            .joined(separator: "\n")
                        NSPasteboard.general.clearContents()
                        NSPasteboard.general.setString(text, forType: .string)
                    }
                    .controlSize(.small)
                    Button(action: onRefresh) {
                        Image(systemName: "arrow.clockwise")
                    }
                    .controlSize(.small)
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 12)
            .background(PiPalette.card)

            Rectangle().fill(PiPalette.border).frame(height: 1)

            // Dark journalctl Terminal Card
            VStack(spacing: 0) {
                HStack(spacing: 8) {
                    StatusDot(color: isLoading ? .orange : .green, size: 7, glow: false)
                    Text("journalctl -u \(unit)")
                        .font(.caption.monospaced().weight(.semibold))
                        .foregroundStyle(normalTextColor)
                    Spacer()
                    Text("\(logs.count) \(L("docker.lines"))")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(timestampColor)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .background(terminalHeaderBg)

                Rectangle().fill(Color.white.opacity(0.08)).frame(height: 1)

                if isLoading && logs.isEmpty {
                    ProgressView()
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 2) {
                            ForEach(Array(logs.enumerated()), id: \.offset) { idx, line in
                                HStack(alignment: .top, spacing: 10) {
                                    if let ts = line.timestamp {
                                        Text(ts)
                                            .foregroundStyle(timestampColor)
                                            .frame(width: 175, alignment: .leading)
                                    }
                                    Text(line.message)
                                        .foregroundStyle(line.stream == "stderr" ? errorTextColor : normalTextColor)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                }
                                .font(.system(size: 12, design: .monospaced))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 2.5)
                                .background(idx.isMultiple(of: 2) ? Color.clear : Color.white.opacity(0.025))
                                .textSelection(.enabled)
                            }
                        }
                        .padding(.vertical, 8)
                    }
                }
            }
            .background(terminalBg)
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(Color.white.opacity(0.10), lineWidth: 1)
            )
            .padding(16)
        }
    }
}
