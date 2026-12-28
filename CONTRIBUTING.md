# Contributing to Pi-Desk

Thanks for helping improve Pi-Desk.

## Prerequisites

- Rust stable toolchain (`rustc`, `cargo`)
- macOS 14+ with Xcode or Apple CommandLineTools (`swift`)
- JDK 17+ and Android SDK (`ANDROID_HOME` configured)

## Repository Layout

- `crates/pidesk-domain`: Shared domain models and errors (no transport or UI dependencies)
- `crates/pidesk-core`: `HostBackend` trait, `SshBackend` (`russh`), `DemoPiBackend`, `AgentBackend`, parsers, LAN discovery, encrypted export
- `crates/pidesk-ffi`: UniFFI bindings for Swift and Kotlin
- `crates/pidesk-agent`: Optional lightweight Raspberry Pi telemetry and history daemon
- `apps/macos`: Native SwiftUI and `MenuBarExtra` macOS app
- `apps/android`: Native Jetpack Compose Material 3 Android app

## Development and Verification

```bash
# 1. Rust tests and lints
cargo test --workspace --locked
cargo clippy --workspace --all-targets --locked

# 2. Rebuild macOS FFI and .app bundle
./scripts/build-macos-app.sh

# 3. Android unit tests and debug APKs (GitHub and F-Droid flavors)
cd apps/android
ANDROID_HOME="$HOME/Library/Android/sdk" ./gradlew testGithubDebugUnitTest testFdroidDebugUnitTest assembleGithubDebug assembleFdroidDebug
```

### Important macOS SwiftPM Note
When building with Apple CommandLineTools (without full `Xcode.app`), `SwiftUIMacros` (`@State`) is unavailable. Always use `@ViewState` (defined in `apps/macos/Sources/PiDeskApp/Models/ViewState.swift`) in SwiftUI views so both Xcode and CommandLineTools builds work.

## Pull Request Checklist
- Keep `pidesk-domain` free of platform-specific dependencies.
- Add unit tests for new parsers, crypto, or backend logic.
- Never commit personal paths, LAN IPs, private keys, or credentials.
- Run `cargo test --workspace --locked`, `cargo clippy --workspace --all-targets --locked`, and the affected app builds before opening a PR.
