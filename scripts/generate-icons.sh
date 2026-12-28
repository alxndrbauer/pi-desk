#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
ICON_SRC="$ROOT_DIR/assets/icons/pi-desk-icon.svg"
DOCK_SRC="$ROOT_DIR/assets/icons/pi-desk-macos-dock.svg"
FULLBLEED_SRC="$ROOT_DIR/assets/icons/pi-desk-icon-fullbleed.svg"
FAVICON_SRC="$ROOT_DIR/assets/icons/pi-desk-favicon.svg"
SOCIAL_SRC="$ROOT_DIR/assets/icons/pi-desk-social-preview.svg"

if ! command -v rsvg-convert >/dev/null 2>&1; then
  echo "Error: rsvg-convert is required (brew install librsvg)." >&2
  exit 1
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

echo "==> Generating macOS .icns and in-app logo..."
MACOS_ICONSET="$TMP_DIR/AppIcon.iconset"
mkdir -p "$MACOS_ICONSET" "$ROOT_DIR/assets/icons/macos" "$ROOT_DIR/apps/macos/Sources/PiDeskApp/Resources"

for sz in 16 32 128 256 512; do
  rsvg-convert -w "$sz" -h "$sz" "$DOCK_SRC" -o "$MACOS_ICONSET/icon_${sz}x${sz}.png"
  sz2=$((sz * 2))
  rsvg-convert -w "$sz2" -h "$sz2" "$DOCK_SRC" -o "$MACOS_ICONSET/icon_${sz}x${sz}@2x.png"
done

if command -v iconutil >/dev/null 2>&1; then
  iconutil -c icns "$MACOS_ICONSET" -o "$ROOT_DIR/assets/icons/macos/AppIcon.icns"
else
  echo "Warning: iconutil not found; skipping AppIcon.icns generation."
fi

rsvg-convert -w 128 -h 128 "$ICON_SRC" -o "$ROOT_DIR/apps/macos/Sources/PiDeskApp/Resources/PiDeskLogo.png"

echo "==> Generating iOS AppIcon.appiconset (opaque RGB PNGs)..."
IOS_DIR="$ROOT_DIR/assets/icons/ios/AppIcon.appiconset"
mkdir -p "$IOS_DIR"

for sz in 40 58 60 76 80 87 120 152 167 180 1024; do
  rsvg-convert -w "$sz" -h "$sz" "$FULLBLEED_SRC" -o "$TMP_DIR/ios_${sz}_rgba.png"
done

python3 - "$TMP_DIR" "$IOS_DIR" <<'PY'
import glob, os, struct, sys, zlib

tmp_dir, ios_dir = sys.argv[1], sys.argv[2]

def paeth(a, b, c):
    p = a + b - c
    pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
    if pa <= pb and pa <= pc:
        return a
    return b if pb <= pc else c

def strip_alpha_png(src_path, dst_path):
    with open(src_path, "rb") as f:
        data = f.read()
    assert data[:8] == b"\x89PNG\r\n\x1a\n"
    pos = 8
    idat = bytearray()
    w = h = 0
    while pos < len(data):
        length = struct.unpack(">I", data[pos:pos+4])[0]
        ctype = data[pos+4:pos+8]
        chunk = data[pos+8:pos+8+length]
        pos += 12 + length
        if ctype == b"IHDR":
            w, h, bit_depth, color_type, comp, filt, interlace = struct.unpack(">IIBBBBB", chunk)
            if bit_depth == 8 and color_type == 2 and interlace == 0:
                with open(dst_path, "wb") as out_f:
                    out_f.write(data)
                return
            assert bit_depth == 8 and color_type == 6 and interlace == 0, f"Unexpected PNG format: {(bit_depth, color_type, interlace)}"
        elif ctype == b"IDAT":
            idat.extend(chunk)
        elif ctype == b"IEND":
            break

    raw = zlib.decompress(bytes(idat))
    stride = w * 4
    prev = bytearray(stride)
    rgb_rows = bytearray()
    idx = 0
    for _ in range(h):
        ftype = raw[idx]
        idx += 1
        row = bytearray(raw[idx:idx+stride])
        idx += stride
        if ftype == 1:
            for i in range(4, stride):
                row[i] = (row[i] + row[i-4]) & 0xFF
        elif ftype == 2:
            for i in range(stride):
                row[i] = (row[i] + prev[i]) & 0xFF
        elif ftype == 3:
            for i in range(stride):
                a = row[i-4] if i >= 4 else 0
                row[i] = (row[i] + ((a + prev[i]) >> 1)) & 0xFF
        elif ftype == 4:
            for i in range(stride):
                a = row[i-4] if i >= 4 else 0
                b = prev[i]
                c = prev[i-4] if i >= 4 else 0
                row[i] = (row[i] + paeth(a, b, c)) & 0xFF
        prev = row
        rgb_rows.append(0)
        for i in range(0, stride, 4):
            rgb_rows.extend(row[i:i+3])

    def mk_chunk(ctype, payload):
        return struct.pack(">I", len(payload)) + ctype + payload + struct.pack(">I", zlib.crc32(ctype + payload) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)
    compressed = zlib.compress(bytes(rgb_rows), 9)
    out = b"\x89PNG\r\n\x1a\n" + mk_chunk(b"IHDR", ihdr) + mk_chunk(b"IDAT", compressed) + mk_chunk(b"IEND", b"")
    with open(dst_path, "wb") as f:
        f.write(out)

for sz in (40, 58, 60, 76, 80, 87, 120, 152, 167, 180, 1024):
    strip_alpha_png(os.path.join(tmp_dir, f"ios_{sz}_rgba.png"), os.path.join(ios_dir, f"icon-{sz}.png"))
PY

cat > "$IOS_DIR/Contents.json" <<'JSON'
{
  "images" : [
    { "filename" : "icon-40.png", "idiom" : "iphone", "scale" : "2x", "size" : "20x20" },
    { "filename" : "icon-60.png", "idiom" : "iphone", "scale" : "3x", "size" : "20x20" },
    { "filename" : "icon-58.png", "idiom" : "iphone", "scale" : "2x", "size" : "29x29" },
    { "filename" : "icon-87.png", "idiom" : "iphone", "scale" : "3x", "size" : "29x29" },
    { "filename" : "icon-80.png", "idiom" : "iphone", "scale" : "2x", "size" : "40x40" },
    { "filename" : "icon-120.png", "idiom" : "iphone", "scale" : "3x", "size" : "40x40" },
    { "filename" : "icon-120.png", "idiom" : "iphone", "scale" : "2x", "size" : "60x60" },
    { "filename" : "icon-180.png", "idiom" : "iphone", "scale" : "3x", "size" : "60x60" },
    { "filename" : "icon-76.png", "idiom" : "ipad", "scale" : "1x", "size" : "76x76" },
    { "filename" : "icon-152.png", "idiom" : "ipad", "scale" : "2x", "size" : "76x76" },
    { "filename" : "icon-167.png", "idiom" : "ipad", "scale" : "2x", "size" : "83.5x83.5" },
    { "filename" : "icon-1024.png", "idiom" : "ios-marketing", "scale" : "1x", "size" : "1024x1024" }
  ],
  "info" : {
    "author" : "xcode",
    "version" : 1
  }
}
JSON

echo "==> Generating Android mipmaps and Play Store icon..."
ROUND_SVG="$TMP_DIR/pi-desk-round.svg"
python3 - "$FULLBLEED_SRC" "$ROUND_SVG" <<'PY'
import sys
src, dst = sys.argv[1], sys.argv[2]
svg = open(src, "r", encoding="utf-8").read()
svg = svg.replace("<defs>", "<defs><clipPath id=\"roundClip\"><circle cx=\"512\" cy=\"512\" r=\"512\"/></clipPath>", 1)
svg = svg.replace("</defs>", "</defs><g clip-path=\"url(#roundClip)\">", 1)
svg = svg.replace("</svg>", "</g></svg>")
open(dst, "w", encoding="utf-8").write(svg)
PY

ANDROID_RES="$ROOT_DIR/apps/android/app/src/main/res"
for pair in "mdpi:48" "hdpi:72" "xhdpi:96" "xxhdpi:144" "xxxhdpi:192"; do
  density="${pair%%:*}"
  px="${pair##*:}"
  dir="$ANDROID_RES/mipmap-$density"
  mkdir -p "$dir"
  rm -f "$dir/ic_launcher.webp" "$dir/ic_launcher_round.webp"
  rsvg-convert -w "$px" -h "$px" "$ICON_SRC" -o "$dir/ic_launcher.png"
  rsvg-convert -w "$px" -h "$px" "$ROUND_SVG" -o "$dir/ic_launcher_round.png"
done

mkdir -p "$ROOT_DIR/assets/icons/android" "$ROOT_DIR/fastlane/metadata/android/en-US/images"
rsvg-convert -w 512 -h 512 "$FULLBLEED_SRC" -o "$ROOT_DIR/assets/icons/android/playstore-icon-512.png"
cp "$ROOT_DIR/assets/icons/android/playstore-icon-512.png" "$ROOT_DIR/fastlane/metadata/android/en-US/images/icon.png"
rsvg-convert -w 1024 -h 500 "$SOCIAL_SRC" -o "$ROOT_DIR/fastlane/metadata/android/en-US/images/featureGraphic.png"

echo "==> Generating Linux hicolor icons..."
for sz in 16 24 32 48 64 128 256 512; do
  dir="$ROOT_DIR/assets/icons/linux/hicolor/${sz}x${sz}/apps"
  mkdir -p "$dir"
  rsvg-convert -w "$sz" -h "$sz" "$ICON_SRC" -o "$dir/pidesk.png"
done
mkdir -p "$ROOT_DIR/assets/icons/linux/hicolor/scalable/apps"
cp "$ICON_SRC" "$ROOT_DIR/assets/icons/linux/hicolor/scalable/apps/pidesk.svg"

echo "==> Generating Website favicons, PWA icons, and Social Preview..."
cp "$FAVICON_SRC" "$ROOT_DIR/website/favicon.svg"
rsvg-convert -w 180 -h 180 "$FULLBLEED_SRC" -o "$ROOT_DIR/website/apple-touch-icon.png"
rsvg-convert -w 192 -h 192 "$ICON_SRC" -o "$ROOT_DIR/website/icon-192.png"
rsvg-convert -w 512 -h 512 "$ICON_SRC" -o "$ROOT_DIR/website/icon-512.png"
rsvg-convert -w 1280 -h 640 "$SOCIAL_SRC" -o "$ROOT_DIR/assets/icons/social-preview.png"
cp "$ROOT_DIR/assets/icons/social-preview.png" "$ROOT_DIR/website/og-image.png"

for sz in 16 32 48; do
  rsvg-convert -w "$sz" -h "$sz" "$FAVICON_SRC" -o "$TMP_DIR/fav_${sz}.png"
done

python3 - "$TMP_DIR" "$ROOT_DIR/website/favicon.ico" <<'PY'
import os, struct, sys

tmp_dir, out_ico = sys.argv[1], sys.argv[2]
sizes = [16, 32, 48]
pngs = [open(os.path.join(tmp_dir, f"fav_{s}.png"), "rb").read() for s in sizes]
header = struct.pack("<HHH", 0, 1, len(sizes))
offset = 6 + 16 * len(sizes)
entries = bytearray()
for s, data in zip(sizes, pngs):
    entries.extend(struct.pack("<BBBBHHII", s, s, 0, 0, 1, 32, len(data), offset))
    offset += len(data)
with open(out_ico, "wb") as f:
    f.write(header + bytes(entries) + b"".join(pngs))
PY

echo "==> All icons generated successfully!"
