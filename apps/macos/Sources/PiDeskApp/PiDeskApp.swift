import AppKit
import SwiftUI

@MainActor
final class AppDelegate: NSObject, NSApplicationDelegate {
    func applicationDidFinishLaunching(_ notification: Notification) {
        NSApplication.shared.setActivationPolicy(.regular)
        NSApplication.shared.activate(ignoringOtherApps: true)
        DispatchQueue.main.async {
            NSApplication.shared.activate(ignoringOtherApps: true)
            NSApplication.shared.windows.first(where: { $0.canBecomeMain })?.makeKeyAndOrderFront(nil)
        }
    }

    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
        NSApplication.shared.activate(ignoringOtherApps: true)
        if !flag {
            NSApplication.shared.windows.first(where: { $0.canBecomeMain })?.makeKeyAndOrderFront(nil)
        }
        return true
    }
}

@main
struct PiDeskApp: App {
    @NSApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    private let appState = AppState()

    var body: some Scene {
        WindowGroup("Pi-Desk", id: "main") {
            MainDashboardView(appState: appState)
                .frame(minWidth: 1000, minHeight: 650)
        }
        .windowStyle(.hiddenTitleBar)

        // Option 1: Live CPU & Temperature status pill in the macOS menu bar
        MenuBarExtra {
            MenuBarPopoverView(appState: appState)
        } label: {
            HStack(spacing: 4) {
                Image(systemName: "cpu")
                if let m = appState.currentMetrics {
                    let tempText = m.socTempCelsius.map { String(format: " · %.0f°C", $0) } ?? ""
                    Text(String(format: "%.0f%%%@", m.cpuTotalPercent, tempText))
                        .monospacedDigit()
                } else {
                    Text("Pi-Desk")
                }
            }
        }
        .menuBarExtraStyle(.window)
    }
}
