# Contributing to Pi-Desk

Thank you for your interest in contributing to **Pi-Desk**!

## Prerequisites

- **Rust**: stable toolchain (`rustc`, `cargo`)
- **macOS App**: macOS 14+ with Xcode or Apple CommandLineTools (`swift`)
- **Android App**: JDK 17+, Android SDK (`ANDROID_HOME` configured)

## Repository Layout

- `crates/pidesk-domain`: Shared domain models and errors (no transport/UI dependencies)
- `crates/pidesk-core`: `HostBackend` trait, `SshBackend` (`russh`), `DemoPiBackend`, `AgentBackend`, parsers, LAN discovery, encrypted export
- `crates/pidesk-ffi`: UniFFI bindings for Swift and Kotlin
- `crates/pidesk-agent`: Optional lightweight Raspberry Pi telemetry & history daemon
- `apps/macos`: Native SwiftUI + `MenuBarExtra` macOS app
- `apps/android`: Native Jetpack Compose Material 3 Android app

## Development & Verification

```bash
# 1. Rust tests & lints
cargo test --workspace
cargo clippy --workspace --all-targets

# 2. Rebuild macOS FFI + .app bundle
./scripts/build-macos-app.sh

# 3. Android unit tests & debug APK
cd apps/android
ANDROID_HOME="$HOME/Library/Android/sdk" ./gradlew testDebugUnitTest assembleDebug
```

### Important macOS SwiftPM Note
When building with Apple CommandLineTools (without full `Xcode.app`), `SwiftUIMacros` (`@State`) is unavailable. Use `@ViewState` (defined in `apps/macos/Sources/PiDeskApp/Models/ViewState.swift`) in SwiftUI views so both Xcode and CommandLineTools builds succeed.

## Pull Request Checklist
- Keep `pidesk-domain` free of platform-specific dependencies.
- Add unit tests for new parsers, crypto, or backend logic.
- Never commit personal paths, LAN IPs, private keys, or credentials.
- Run `cargo test --workspace`, `cargo clippy --workspace --all-targets`, and relevant app builds before submitting.
