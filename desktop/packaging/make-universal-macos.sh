#!/usr/bin/env bash
set -euo pipefail

if [[ "$(uname -s)" != "Darwin" ]]; then
  echo "make-universal-macos.sh must run on macOS" >&2
  exit 1
fi

ARM_APP="${1:-}"
X64_APP="${2:-}"
OUT_DMG="${3:-CleanPVE-macos-universal.dmg}"

if [[ -z "$ARM_APP" || -z "$X64_APP" ]]; then
  echo "usage: $0 <arm64 CleanPVE.app> <x64 CleanPVE.app> [output.dmg]" >&2
  exit 1
fi

if [[ ! -d "$ARM_APP/Contents/MacOS" || ! -d "$X64_APP/Contents/MacOS" ]]; then
  echo "both inputs must be CleanPVE.app bundles" >&2
  exit 1
fi

ROOT="$(cd "$(dirname "$0")" && pwd)"
WORKDIR="$(mktemp -d "${TMPDIR:-/tmp}/cleanpve-universal.XXXXXX")"
trap 'rm -rf "$WORKDIR"' EXIT

WRAPPER="$WORKDIR/CleanPVE.app"
DMGROOT="$WORKDIR/dmg"
LAUNCHER_SRC="$ROOT/macos-universal-launcher.c"

mkdir -p \
  "$WRAPPER/Contents/MacOS" \
  "$WRAPPER/Contents/Resources" \
  "$WRAPPER/Contents/Apps/arm64" \
  "$WRAPPER/Contents/Apps/x64" \
  "$DMGROOT"

ditto "$ARM_APP/Contents/Info.plist" "$WRAPPER/Contents/Info.plist"
if [[ -d "$ARM_APP/Contents/Resources" ]]; then
  ditto "$ARM_APP/Contents/Resources" "$WRAPPER/Contents/Resources"
fi
if [[ -f "$ARM_APP/Contents/PkgInfo" ]]; then
  ditto "$ARM_APP/Contents/PkgInfo" "$WRAPPER/Contents/PkgInfo"
fi

ditto "$ARM_APP" "$WRAPPER/Contents/Apps/arm64/CleanPVE.app"
ditto "$X64_APP" "$WRAPPER/Contents/Apps/x64/CleanPVE.app"

clang -arch x86_64 -arch arm64 -O2 -Wall -Wextra -Werror \
  -o "$WRAPPER/Contents/MacOS/CleanPVE" \
  "$LAUNCHER_SRC"
chmod +x "$WRAPPER/Contents/MacOS/CleanPVE"

echo "Universal launcher architectures:"
lipo -info "$WRAPPER/Contents/MacOS/CleanPVE"
lipo -info "$WRAPPER/Contents/MacOS/CleanPVE" | grep -q 'x86_64'
lipo -info "$WRAPPER/Contents/MacOS/CleanPVE" | grep -q 'arm64'

# Keep the nested runtimes signed, then seal the wrapper.
codesign --force --deep --sign - "$WRAPPER/Contents/Apps/arm64/CleanPVE.app"
codesign --force --deep --sign - "$WRAPPER/Contents/Apps/x64/CleanPVE.app"
codesign --force --deep --sign - "$WRAPPER"
codesign --verify --deep --strict "$WRAPPER"

ditto "$WRAPPER" "$DMGROOT/CleanPVE.app"
ln -s /Applications "$DMGROOT/Applications"

rm -f "$OUT_DMG"
hdiutil create \
  -volname "CleanPVE" \
  -srcfolder "$DMGROOT" \
  -ov \
  -format UDZO \
  "$OUT_DMG"

test -f "$OUT_DMG"
echo "Wrote $OUT_DMG"
