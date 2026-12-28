import AppKit
import SwiftUI

/// Adaptive high-contrast surface palette for macOS Light & Dark modes.
enum PiPalette {
    private static func dynamic(light: NSColor, dark: NSColor) -> Color {
        Color(nsColor: NSColor(name: nil) { appearance in
            let match = appearance.bestMatch(from: [.darkAqua, .aqua])
            return match == .darkAqua ? dark : light
        })
    }

    static let canvas = dynamic(
        light: NSColor(srgbRed: 0.945, green: 0.955, blue: 0.972, alpha: 1),
        dark: NSColor(srgbRed: 0.059, green: 0.067, blue: 0.086, alpha: 1)
    )
    static let sidebar = dynamic(
        light: NSColor(srgbRed: 0.914, green: 0.927, blue: 0.949, alpha: 1),
        dark: NSColor(srgbRed: 0.078, green: 0.090, blue: 0.114, alpha: 1)
    )
    static let card = dynamic(
        light: NSColor.white,
        dark: NSColor(srgbRed: 0.106, green: 0.118, blue: 0.145, alpha: 1)
    )
    static let subSurface = dynamic(
        light: NSColor(srgbRed: 0.949, green: 0.957, blue: 0.976, alpha: 1),
        dark: NSColor(srgbRed: 0.141, green: 0.157, blue: 0.192, alpha: 1)
    )
    static let topBar = dynamic(
        light: NSColor(srgbRed: 0.980, green: 0.984, blue: 0.992, alpha: 1),
        dark: NSColor(srgbRed: 0.086, green: 0.098, blue: 0.125, alpha: 1)
    )
    static let border = dynamic(
        light: NSColor.black.withAlphaComponent(0.08),
        dark: NSColor.white.withAlphaComponent(0.09)
    )
    static let shadow = dynamic(
        light: NSColor.black.withAlphaComponent(0.05),
        dark: NSColor.black.withAlphaComponent(0.32)
    )
    static let drawerBg = dynamic(
        light: NSColor(srgbRed: 0.890, green: 0.908, blue: 0.938, alpha: 1),
        dark: NSColor(srgbRed: 0.047, green: 0.055, blue: 0.075, alpha: 1)
    )
    static let drawerShadow = dynamic(
        light: NSColor.black.withAlphaComponent(0.14),
        dark: NSColor.black.withAlphaComponent(0.55)
    )
}

/// High-contrast surface card with crisp border and soft shadow.
struct PiCard<Content: View>: View {
    var isHighlighted: Bool = false
    var highlightColor: Color = .accentColor
    var padding: CGFloat = 16
    @ViewBuilder let content: Content

    var body: some View {
        content
            .padding(padding)
            .background(PiPalette.card, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .stroke(
                        isHighlighted ? highlightColor.opacity(0.75) : PiPalette.border,
                        lineWidth: isHighlighted ? 1.5 : 1
                    )
            )
            .shadow(color: PiPalette.shadow, radius: 8, x: 0, y: 2)
    }
}

/// Glowing status dot.
struct StatusDot: View {
    let color: Color
    var size: CGFloat = 8
    var glow: Bool = true

    var body: some View {
        ZStack {
            if glow {
                Circle()
                    .fill(color.opacity(0.28))
                    .frame(width: size * 2, height: size * 2)
            }
            Circle()
                .fill(color)
                .frame(width: size, height: size)
        }
    }
}

/// Tinted capsule pill badge.
struct PillBadge: View {
    let text: String
    let color: Color
    var systemImage: String? = nil

    var body: some View {
        HStack(spacing: 4) {
            if let systemImage {
                Image(systemName: systemImage)
                    .font(.caption2)
            }
            Text(text)
                .font(.caption2.weight(.semibold))
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 3)
        .background(color.opacity(0.14), in: Capsule())
        .overlay(Capsule().stroke(color.opacity(0.28), lineWidth: 0.75))
        .foregroundStyle(color)
        .lineLimit(1)
        .fixedSize(horizontal: true, vertical: false)
    }
}

/// Animated circular progress ring gauge.
struct RingGauge: View {
    let progress: Double // 0.0 ... 1.0
    let color: Color
    var centerLabel: String? = nil
    var size: CGFloat = 52

    private var clamped: Double {
        max(0, min(1, progress))
    }

    var body: some View {
        ZStack {
            Circle()
                .stroke(Color.primary.opacity(0.08), lineWidth: 5.5)
            Circle()
                .trim(from: 0, to: clamped)
                .stroke(color.gradient, style: StrokeStyle(lineWidth: 5.5, lineCap: .round))
                .rotationEffect(.degrees(-90))
                .animation(.easeOut(duration: 0.35), value: clamped)

            if let centerLabel {
                Text(centerLabel)
                    .font(.system(size: 11, weight: .semibold, design: .monospaced))
                    .foregroundStyle(.primary)
            }
        }
        .frame(width: size, height: size)
    }
}

/// Custom floating pill tab bar replacing the default macOS segmented picker.
struct FloatingTabBar: View {
    @Binding var selection: DashboardSection
    var processCount: Int
    var runningContainerCount: Int
    var serviceCount: Int = 0

    var body: some View {
        HStack(spacing: 4) {
            ForEach(DashboardSection.allCases) { section in
                let isSelected = selection == section
                Button {
                    withAnimation(.snappy(duration: 0.2)) {
                        selection = section
                    }
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: section.systemImage)
                            .font(.caption.weight(.medium))
                        Text(section.localizedTitle)
                            .font(.callout.weight(isSelected ? .semibold : .medium))
                            .lineLimit(1)
                        if section == .processes && processCount > 0 {
                            Text("\(processCount)")
                                .font(.caption2.monospacedDigit())
                                .lineLimit(1)
                                .padding(.horizontal, 5)
                                .padding(.vertical, 1)
                                .background(
                                    isSelected ? Color.white.opacity(0.22) : Color.primary.opacity(0.08),
                                    in: Capsule()
                                )
                        } else if section == .docker && runningContainerCount > 0 {
                            Text("\(runningContainerCount)")
                                .font(.caption2.monospacedDigit())
                                .lineLimit(1)
                                .padding(.horizontal, 5)
                                .padding(.vertical, 1)
                                .background(
                                    isSelected ? Color.white.opacity(0.22) : Color.primary.opacity(0.08),
                                    in: Capsule()
                                )
                        } else if section == .services && serviceCount > 0 {
                            Text("\(serviceCount)")
                                .font(.caption2.monospacedDigit())
                                .lineLimit(1)
                                .padding(.horizontal, 5)
                                .padding(.vertical, 1)
                                .background(
                                    isSelected ? Color.white.opacity(0.22) : Color.primary.opacity(0.08),
                                    in: Capsule()
                                )
                        }
                    }
                    .fixedSize(horizontal: true, vertical: false)
                    .padding(.horizontal, 9)
                    .padding(.vertical, 5)
                    .background(
                        isSelected ? AnyShapeStyle(Color.accentColor) : AnyShapeStyle(Color.clear),
                        in: Capsule()
                    )
                    .foregroundStyle(isSelected ? Color.white : Color.secondary)
                }
                .buttonStyle(.plain)
            }
        }
        .fixedSize(horizontal: true, vertical: false)
        .padding(3)
        .background(PiPalette.subSurface, in: Capsule())
        .overlay(Capsule().stroke(PiPalette.border, lineWidth: 1))
    }
}

enum MetricThresholds {
    static func cpuColor(_ pct: Double) -> Color {
        if pct >= 85 { return .red }
        if pct >= 65 { return .orange }
        return .blue
    }

    static func tempColor(_ celsius: Double) -> Color {
        if celsius >= 75 { return .red }
        if celsius >= 62 { return .orange }
        return .green
    }

    static func ramColor(_ pct: Double) -> Color {
        if pct >= 88 { return .red }
        if pct >= 72 { return .orange }
        return .purple
    }
}
