# Pi-Desk

Native cross-platform Raspberry Pi & Linux server management tool — local-first, agentless over SSH in v1, with a shared Rust core (`pidesk-core`) and native UIs for **macOS** (SwiftUI + MenuBarExtra) and **Android** (Jetpack Compose).

## Monorepo Structure

```text
pi-desk/
├── crates/
│   ├── pidesk-domain/   # Shared domain models & errors (also reusable by a future Pi-Agent)
│   ├── pidesk-core/     # HostBackend trait, SSH backend (russh), parsers, Demo-Pi, ring buffer
│   └── pidesk-ffi/      # UniFFI bindings (Swift & Kotlin)
├── apps/
│   ├── macos/           # Native SwiftUI app + MenuBarExtra (SwiftPM)
│   ├── android/         # Native Jetpack Compose Material 3 app (Gradle)
│   ├── linux/           # Planned (v2+)
│   └── ios/             # Planned (v2+)
├── scripts/
│   ├── build-macos-ffi.sh
│   └── build-android-ffi.sh
└── docs/
    └── ARCHITECTURE.md
```

## Quick Start

### 1. Run Rust Core Tests
```bash
cargo test --workspace
```

### 2. Build & Run macOS App (links live to Rust `libpidesk_ffi.a`)
```bash
./scripts/build-macos-ffi.sh
cd apps/macos && swift run
```

### 3. Build Android App
```bash
cd apps/android
ANDROID_HOME=/Users/abauer/Library/Android/sdk ./gradlew assembleDebug
```

For wiring live Rust FFI into Android, see `scripts/build-android-ffi.sh`.
