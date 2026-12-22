#!/usr/bin/env bash
# Build the Tracky (Etsy Store Tracker) Android APK. Manual pipeline:
# aapt2 -> javac -> d8 -> zipalign -> apksigner. No Gradle, no network.
#
# Optional credentials (never committed to git):
#   TRACKY_USER=... TRACKY_PASS=... bash app/build-apk.sh
# or put TRACKY_USER / TRACKY_PASS in gitignored app/local.auth.
set -euo pipefail

TOOLING="${ANDROID_TOOLING:-$HOME/workspace/android-tooling}"
if [ -d "$TOOLING/sdk" ]; then
    SDK_ROOT="$TOOLING/sdk"
    export JAVA_HOME="${JAVA_HOME:-$TOOLING/jdk}"
else
    SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
    export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-amd64}"
fi
if [ -d "$SDK_ROOT/build-tools/35.0.0" ]; then
    BT="$SDK_ROOT/build-tools/35.0.0"
else
    BT="$SDK_ROOT/build-tools/34.0.0"
fi
ANDROID_JAR="$SDK_ROOT/platforms/android-34/android.jar"
export PATH="$JAVA_HOME/bin:$BT:$PATH"

HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="$HERE/out"
rm -rf "$OUT"
mkdir -p "$OUT/gen/shop/stillambitious/tracky" "$OUT/classes" "$OUT/dex"

if [ -f "$HERE/local.auth" ]; then
    set -a
    # shellcheck disable=SC1091
    source "$HERE/local.auth"
    set +a
fi

python3 - "$OUT/gen/shop/stillambitious/tracky/AuthConfig.java" <<'PY'
import json, os, sys
u = json.dumps(os.environ.get("TRACKY_USER", ""))
p = json.dumps(os.environ.get("TRACKY_PASS", ""))
with open(sys.argv[1], "w", encoding="utf-8") as f:
    f.write(
        "package shop.stillambitious.tracky;\n"
        "final class AuthConfig {\n"
        f"    static final String USER = {u};\n"
        f"    static final String PASS = {p};\n"
        "}\n"
    )
PY

aapt2 compile --dir "$HERE/res" -o "$OUT/res.zip"
aapt2 link -o "$OUT/app-unsigned.apk" \
    -I "$ANDROID_JAR" \
    --manifest "$HERE/AndroidManifest.xml" \
    --java "$OUT/gen" \
    -A "$HERE/assets" \
    "$OUT/res.zip"

javac -encoding UTF-8 -source 11 -target 11 -classpath "$ANDROID_JAR" -d "$OUT/classes" \
    "$HERE/src/shop/stillambitious/tracky/MainActivity.java" \
    "$OUT/gen/shop/stillambitious/tracky/AuthConfig.java" \
    "$OUT/gen/shop/stillambitious/tracky/R.java"

"$BT/d8" --min-api 26 --lib "$ANDROID_JAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')

zip -0 -jq "$OUT/app-unsigned.apk" "$OUT/dex/classes.dex"

"$BT/zipalign" -f 4 "$OUT/app-unsigned.apk" "$OUT/app-aligned.apk"
if [ ! -f "$HERE/debug.keystore" ]; then
    keytool -genkeypair -keystore "$HERE/debug.keystore" -storepass android \
        -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 \
        -validity 10950 -dname "CN=Manish Personal Build,O=Personal,C=US" > /dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$HERE/debug.keystore" --ks-pass pass:android \
    --key-pass pass:android --out "$HERE/tracky-etsy-tracker.apk" "$OUT/app-aligned.apk"

"$BT/apksigner" verify --print-certs "$HERE/tracky-etsy-tracker.apk" | head -3
ls -la "$HERE/tracky-etsy-tracker.apk"
echo "APK_BUILD_OK"
