#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
IS_DEV=false
SWIFT_CONFIG="release"
FFI_FLAGS="--release"
CONFIG_EXPLICIT=false

for arg in "$@"; do
  case "$arg" in
    --dev)
      IS_DEV=true
      if [[ "$CONFIG_EXPLICIT" == false ]]; then
        SWIFT_CONFIG="debug"
        FFI_FLAGS=""
      fi
      ;;
    --debug)
      SWIFT_CONFIG="debug"
      FFI_FLAGS=""
      CONFIG_EXPLICIT=true
      ;;
    --release)
      SWIFT_CONFIG="release"
      FFI_FLAGS="--release"
      CONFIG_EXPLICIT=true
      ;;
    *)
      echo "Unknown option: $arg" >&2
      echo "Usage: $0 [--dev] [--debug|--release]" >&2
      exit 1
      ;;
  esac
done

if [[ "$IS_DEV" == true ]]; then
  APP_NAME="Pi-Desk Dev"
  BUNDLE_ID="dev.pidesk.app.dev"
else
  APP_NAME="Pi-Desk"
  BUNDLE_ID="dev.pidesk.app"
fi

APP_DIR="$ROOT_DIR/dist/${APP_NAME}.app"
CONTENTS="$APP_DIR/Contents"
MACOS_DIR="$CONTENTS/MacOS"
RESOURCES_DIR="$CONTENTS/Resources"

APP_VERSION="${PIDESK_VERSION:-}"
if [[ -z "$APP_VERSION" ]]; then
  APP_VERSION="$(sed -nE 's/^version = "([^"]+)"/\1/p' "$ROOT_DIR/Cargo.toml" | head -n1)"
fi
APP_VERSION="${APP_VERSION:-0.1.0-beta.3}"
if [[ "$IS_DEV" == true && "$APP_VERSION" != *-dev ]]; then
  APP_VERSION="${APP_VERSION}-dev"
fi
BUILD_NUMBER="${PIDESK_BUILD_NUMBER:-1}"

"$ROOT_DIR/scripts/build-macos-ffi.sh" $FFI_FLAGS

echo "==> Building macOS SwiftPM binary ($SWIFT_CONFIG)..."
cd "$ROOT_DIR/apps/macos"
swift build -c "$SWIFT_CONFIG"
BIN_DIR="$(swift build -c "$SWIFT_CONFIG" --show-bin-path)"
BIN_PATH="$BIN_DIR/PiDeskApp"
BUNDLE_PATH="$BIN_DIR/PiDeskApp_PiDeskApp.bundle"

rm -rf "$APP_DIR"
mkdir -p "$MACOS_DIR" "$RESOURCES_DIR"

cp "$BIN_PATH" "$MACOS_DIR/PiDeskApp"
chmod +x "$MACOS_DIR/PiDeskApp"

if [[ -d "$BUNDLE_PATH" ]]; then
  cp -R "$BUNDLE_PATH" "$RESOURCES_DIR/"
fi

if [[ -f "$ROOT_DIR/assets/icons/macos/AppIcon.icns" ]]; then
  cp "$ROOT_DIR/assets/icons/macos/AppIcon.icns" "$RESOURCES_DIR/AppIcon.icns"
fi

cat > "$CONTENTS/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleDevelopmentRegion</key>
    <string>en</string>
    <key>CFBundleLocalizations</key>
    <array>
        <string>en</string>
        <string>de</string>
    </array>
    <key>CFBundleExecutable</key>
    <string>PiDeskApp</string>
    <key>CFBundleIconFile</key>
    <string>AppIcon</string>
    <key>CFBundleIdentifier</key>
    <string>${BUNDLE_ID}</string>
    <key>CFBundleInfoDictionaryVersion</key>
    <string>6.0</string>
    <key>CFBundleName</key>
    <string>${APP_NAME}</string>
    <key>CFBundleDisplayName</key>
    <string>${APP_NAME}</string>
    <key>CFBundlePackageType</key>
    <string>APPL</string>
    <key>CFBundleShortVersionString</key>
    <string>${APP_VERSION}</string>
    <key>CFBundleVersion</key>
    <string>${BUILD_NUMBER}</string>
    <key>LSMinimumSystemVersion</key>
    <string>14.0</string>
    <key>NSPrincipalClass</key>
    <string>NSApplication</string>
    <key>NSLocalNetworkUsageDescription</key>
    <string>Pi-Desk uses the local network to discover Raspberry Pi devices via Bonjour/mDNS and connect over SSH.</string>
    <key>NSBonjourServices</key>
    <array>
        <string>_ssh._tcp</string>
        <string>_pidesk._tcp</string>
    </array>
</dict>
</plist>
PLIST

if [[ -n "${MACOS_SIGN_IDENTITY:-}" ]]; then
  echo "==> Signing macOS bundle with Developer ID..."
  codesign --force --deep --options runtime --timestamp --sign "$MACOS_SIGN_IDENTITY" "$APP_DIR"
else
  echo "==> Ad-hoc signing macOS bundle..."
  codesign --force --deep --sign - "$APP_DIR"
fi

echo "==> Built clickable app bundle at: $APP_DIR (v${APP_VERSION} build ${BUILD_NUMBER})"
