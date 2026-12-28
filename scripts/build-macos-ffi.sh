#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
PROFILE="debug"
CARGO_FLAGS=""

if [[ "${1:-}" == "--release" ]]; then
  PROFILE="release"
  CARGO_FLAGS="--release"
fi

echo "==> Building pidesk-ffi ($PROFILE)..."
cargo build --locked --manifest-path "$ROOT_DIR/Cargo.toml" -p pidesk-ffi $CARGO_FLAGS

LIB_PATH="$ROOT_DIR/target/$PROFILE/libpidesk_ffi.a"
SWIFT_GEN_DIR="$ROOT_DIR/apps/macos/Sources/PiDeskFFI/Generated"
C_INCLUDE_DIR="$ROOT_DIR/apps/macos/Sources/CPiDeskFFI/include"
VENDOR_DIR="$ROOT_DIR/apps/macos/Vendor"

mkdir -p "$SWIFT_GEN_DIR" "$C_INCLUDE_DIR" "$VENDOR_DIR"

echo "==> Generating Swift UniFFI bindings..."
cargo run --locked --manifest-path "$ROOT_DIR/Cargo.toml" -p pidesk-ffi --bin uniffi-bindgen -- \
  generate --library "$LIB_PATH" \
  --language swift \
  --out-dir "$SWIFT_GEN_DIR"

cp "$SWIFT_GEN_DIR/pidesk_ffiFFI.h" "$C_INCLUDE_DIR/pidesk_ffiFFI.h"
cp "$SWIFT_GEN_DIR/pidesk_ffiFFI.modulemap" "$C_INCLUDE_DIR/module.modulemap"
rm -f "$SWIFT_GEN_DIR/pidesk_ffiFFI.h" "$SWIFT_GEN_DIR/pidesk_ffiFFI.modulemap"

cp "$LIB_PATH" "$VENDOR_DIR/libpidesk_ffi.a"

echo "==> Done! Static library and Swift bindings updated."
