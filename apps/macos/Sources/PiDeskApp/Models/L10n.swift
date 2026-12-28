import Foundation

/// Resolves localized strings from SwiftPM's `Bundle.module`.
func L(_ key: String) -> String {
    Bundle.module.localizedString(forKey: key, value: key, table: "Localizable")
}
