import SwiftUI

/// Property-wrapper alias to `SwiftUI.State` that bypasses the `SwiftUIMacros`
/// `@State` macro lookup when building with Command Line Tools without `Xcode.app`.
typealias ViewState<Value> = SwiftUI.State<Value>
