#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"

if ! command -v rustup >/dev/null 2>&1; then
  echo "Missing 'rustup'. Install rustup and Android targets first:"
  echo "  brew install rustup-init && rustup-init"
  echo "  rustup target add aarch64-linux-android x86_64-linux-android"
  exit 1
fi

if ! command -v cargo-ndk >/dev/null 2>&1; then
  echo "Missing 'cargo-ndk'. Install with: cargo install cargo-ndk"
  exit 1
fi

if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
  echo "ANDROID_NDK_HOME is not set. Install Android NDK via:"
  echo "  android sdk install ndk"
  exit 1
fi

JNI_DIR="$ROOT_DIR/apps/android/app/src/main/jniLibs"
KOTLIN_DIR="$ROOT_DIR/apps/android/app/src/main/java"

mkdir -p "$JNI_DIR"

echo "==> Building Android .so libraries..."
cargo ndk -t arm64-v8a -t x86_64 -o "$JNI_DIR" \
  build --manifest-path "$ROOT_DIR/Cargo.toml" -p pidesk-ffi --release

echo "==> Generating Kotlin UniFFI bindings..."
cargo run --manifest-path "$ROOT_DIR/Cargo.toml" -p pidesk-ffi --bin uniffi-bindgen -- \
  generate --library "$JNI_DIR/arm64-v8a/libpidesk_ffi.so" \
  --language kotlin \
  --out-dir "$KOTLIN_DIR"

echo "==> Done! Android jniLibs and Kotlin bindings updated."
