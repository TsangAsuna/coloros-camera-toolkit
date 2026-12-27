#!/usr/bin/env bash
# Build ColorOS Camera Toolkit (LSPosed module) without Gradle.
# Requires: JDK 17+, Android SDK (ANDROID_HOME / ANDROID_SDK_ROOT) with build-tools + a platform.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
if [ ! -d "$SDK" ]; then
  echo "Android SDK not found: $SDK" >&2
  exit 1
fi
BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)"
PLATFORM="$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)"
AJAR="$PLATFORM/android.jar"
OUT="$ROOT/build"

tool() {
  if [ -f "$BT/$1" ]; then echo "$BT/$1"; else echo "$BT/$1.bat"; fi
}
AAPT2="$(tool aapt2)"
D8="$(tool d8)"
APKSIGNER="$(tool apksigner)"

echo "build-tools: $BT"
echo "platform:    $PLATFORM"

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/stubclasses" "$OUT/dex"

# 1. Compile Xposed API stubs (compile-time only, not packaged)
STUB_SRC=()
while IFS= read -r f; do STUB_SRC+=("$f"); done < <(find "$ROOT/stubs" -name "*.java")
javac --release 8 -encoding UTF-8 -classpath "$AJAR" -d "$OUT/stubclasses" "${STUB_SRC[@]}"

# 2. Link manifest + assets
"$AAPT2" link -o "$OUT/app-unsigned.apk" -I "$AJAR" \
  --manifest "$ROOT/AndroidManifest.xml" \
  -A "$ROOT/assets" \
  --java "$OUT/gen"

# 3. Compile module sources
SRC=()
while IFS= read -r f; do SRC+=("$f"); done < <(find "$ROOT/src" "$OUT/gen" -name "*.java")
javac --release 8 -encoding UTF-8 -classpath "$AJAR:$OUT/stubclasses" -d "$OUT/classes" "${SRC[@]}"

# 4. Dex
( cd "$OUT/classes" && jar cf "$OUT/app.jar" . )
"$D8" --lib "$AJAR" --min-api 29 --output "$OUT/dex" "$OUT/app.jar"

# 5. Put classes.dex into APK
python3 "$ROOT/scripts/insert_dex.py" "$OUT/app-unsigned.apk" "$OUT/dex/classes.dex" "$OUT/app-with-dex.apk" 2>/dev/null \
  || python "$ROOT/scripts/insert_dex.py" "$OUT/app-unsigned.apk" "$OUT/dex/classes.dex" "$OUT/app-with-dex.apk"

# 6. Sign
KS="$ROOT/signing/release.keystore"
PROPS="$ROOT/signing/keystore.properties"
if [ -f "$KS" ] && [ -f "$PROPS" ]; then
  KS_PASS="$(grep '^storePassword=' "$PROPS" | cut -d= -f2-)"
  KEY_PASS="$(grep '^keyPassword=' "$PROPS" | cut -d= -f2-)"
  ALIAS="$(grep '^keyAlias=' "$PROPS" | cut -d= -f2-)"
  "$APKSIGNER" sign --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
    --ks-key-alias "$ALIAS" --out "$OUT/ColorOSCameraToolkit.apk" "$OUT/app-with-dex.apk"
else
  echo "No signing keystore found, copying unsigned APK" >&2
  cp "$OUT/app-with-dex.apk" "$OUT/ColorOSCameraToolkit-unsigned.apk"
fi

ls -la "$OUT"/*.apk
echo "done"
