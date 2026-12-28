import Foundation

/// Separates local development builds (`dev.pidesk.app.dev`) from installed release builds (`dev.pidesk.app`).
enum AppEnvironment {
    static let bundleIdentifier: String = Bundle.main.bundleIdentifier ?? "dev.pidesk.app.dev"

    static var isDev: Bool {
        if ProcessInfo.processInfo.environment["PIDESK_ENV"]?.lowercased() == "dev" {
            return true
        }
        if bundleIdentifier.hasSuffix(".dev") {
            return true
        }
        #if DEBUG
        return true
        #else
        return false
        #endif
    }

    static var appDisplayName: String {
        isDev ? "Pi-Desk Dev" : "Pi-Desk"
    }

    static var appSupportFolderName: String {
        isDev ? "PiDesk-Dev" : "PiDesk"
    }

    static var keychainService: String {
        isDev ? "dev.pidesk.app.dev.credentials" : "dev.pidesk.app.credentials"
    }
}
