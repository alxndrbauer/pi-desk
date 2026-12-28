import PiDeskFFI
import SwiftUI

struct GpioView: View {
    @Bindable var appState: AppState
    @ViewState private var selectedPhysicalPin: UInt8?

    private var selectedPin: FfiGpioPin? {
        guard let phys = selectedPhysicalPin else { return nil }
        return appState.gpioPins.first { $0.physicalPin == phys }
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                Text(L("gpio.title"))
                    .font(.headline.weight(.bold))
                Spacer()
                HStack(spacing: 6) {
                    PillBadge(text: "5V", color: .red)
                    PillBadge(text: "3.3V", color: .orange)
                    PillBadge(text: "GND", color: .secondary)
                    PillBadge(text: "HIGH", color: .green)
                    PillBadge(text: "LOW", color: .blue)
                }
                Button {
                    appState.refreshGpio()
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .controlSize(.small)
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 10)
            .background(PiPalette.topBar)

            Rectangle().fill(PiPalette.border).frame(height: 1)

            HStack(spacing: 16) {
                // Left: 2x20 Physical 40-Pin Header Board
                ScrollView {
                    PiCard(padding: 14) {
                        VStack(spacing: 6) {
                            ForEach(0..<20, id: \.self) { row in
                                let leftPin = appState.gpioPins.first { $0.physicalPin == UInt8(row * 2 + 1) }
                                let rightPin = appState.gpioPins.first { $0.physicalPin == UInt8(row * 2 + 2) }
                                HStack(spacing: 12) {
                                    if let lp = leftPin {
                                        GpioPinCell(
                                            pin: lp,
                                            alignRight: true,
                                            isSelected: selectedPhysicalPin == lp.physicalPin,
                                            onTap: { selectedPhysicalPin = lp.physicalPin }
                                        )
                                    }
                                    if let rp = rightPin {
                                        GpioPinCell(
                                            pin: rp,
                                            alignRight: false,
                                            isSelected: selectedPhysicalPin == rp.physicalPin,
                                            onTap: { selectedPhysicalPin = rp.physicalPin }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    .padding(16)
                }
                .frame(maxWidth: .infinity)

                // Right: Selected Pin Inspector & Controls
                VStack(alignment: .leading, spacing: 14) {
                    if let pin = selectedPin {
                        PiCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 12) {
                                HStack {
                                    Text("Pin \(pin.physicalPin)")
                                        .font(.title3.monospacedDigit().weight(.bold))
                                    Spacer()
                                    if let bcm = pin.bcmGpio {
                                        PillBadge(text: "BCM \(bcm)", color: .blue)
                                    }
                                }
                                Text(pin.name)
                                    .font(.headline)

                                HStack(spacing: 8) {
                                    PillBadge(text: "Mode: \(pin.mode)", color: .purple)
                                    if let level = pin.level {
                                        PillBadge(text: level ? "HIGH (1)" : "LOW (0)", color: level ? .green : .secondary)
                                    }
                                    if let pull = pin.pull {
                                        PillBadge(text: "Pull: \(pull)", color: .secondary)
                                    }
                                }

                                if let bcm = pin.bcmGpio, pin.controllable {
                                    Divider()
                                    VStack(spacing: 8) {
                                        HStack(spacing: 8) {
                                            Button("Set HIGH") {
                                                appState.performGpioAction(bcmGpio: bcm, action: .setHigh)
                                            }
                                            .buttonStyle(.borderedProminent)
                                            .tint(.green)
                                            Button("Set LOW") {
                                                appState.performGpioAction(bcmGpio: bcm, action: .setLow)
                                            }
                                            .buttonStyle(.bordered)
                                        }
                                        HStack(spacing: 8) {
                                            Button("Set INPUT") {
                                                appState.performGpioAction(bcmGpio: bcm, action: .setInput)
                                            }
                                            .buttonStyle(.bordered)
                                            Button("Set OUTPUT") {
                                                appState.performGpioAction(bcmGpio: bcm, action: .setOutput)
                                            }
                                            .buttonStyle(.bordered)
                                        }
                                    }
                                    Text(L("gpio.warning"))
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    } else {
                        PiCard(padding: 16) {
                            Text(L("gpio.select_hint"))
                                .font(.callout)
                                .foregroundStyle(.secondary)
                                .frame(maxWidth: .infinity, alignment: .center)
                                .padding(.vertical, 24)
                        }
                    }
                    Spacer()
                }
                .frame(width: 300)
                .padding(.top, 16)
                .padding(.trailing, 16)
            }
        }
        .onAppear {
            if appState.gpioPins.isEmpty {
                appState.refreshGpio()
            }
        }
    }
}

private struct GpioPinCell: View {
    let pin: FfiGpioPin
    let alignRight: Bool
    let isSelected: Bool
    let onTap: () -> Void

    private var pinColor: Color {
        if pin.mode == "PWR" {
            return pin.name.contains("5V") ? .red : .orange
        }
        if pin.mode == "GND" {
            return .gray
        }
        if pin.level == true {
            return .green
        }
        if pin.mode == "ALT" {
            return .purple
        }
        return .blue
    }

    var body: some View {
        Button(action: onTap) {
            HStack(spacing: 6) {
                if alignRight {
                    Spacer(minLength: 0)
                    Text(pin.name)
                        .font(.caption.monospaced())
                        .lineLimit(1)
                    PillBadge(text: pin.mode, color: pinColor)
                    Text("\(pin.physicalPin)")
                        .font(.caption2.monospacedDigit().weight(.bold))
                        .frame(width: 22)
                    Circle()
                        .fill(pinColor)
                        .frame(width: 11, height: 11)
                } else {
                    Circle()
                        .fill(pinColor)
                        .frame(width: 11, height: 11)
                    Text("\(pin.physicalPin)")
                        .font(.caption2.monospacedDigit().weight(.bold))
                        .frame(width: 22)
                    PillBadge(text: pin.mode, color: pinColor)
                    Text(pin.name)
                        .font(.caption.monospaced())
                        .lineLimit(1)
                    Spacer(minLength: 0)
                }
            }
            .padding(.horizontal, 8)
            .padding(.vertical, 5)
            .background(
                isSelected ? Color.accentColor.opacity(0.14) : PiPalette.subSurface,
                in: RoundedRectangle(cornerRadius: 8, style: .continuous)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 8, style: .continuous)
                    .stroke(isSelected ? Color.accentColor : Color.clear, lineWidth: 1.2)
            )
        }
        .buttonStyle(.plain)
        .frame(maxWidth: .infinity)
    }
}
