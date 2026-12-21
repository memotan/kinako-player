#!/usr/bin/env bash
# Build きなこプレイヤー APK without Gradle:
# aapt2 -> javac -> d8 -> zipalign -> apksigner (debug key)
set -euo pipefail
cd "$(dirname "$0")"

TOOLCHAIN="${TOOLCHAIN:-$HOME/workspace/toolchain}"
export JAVA_HOME="${JAVA_HOME:-$TOOLCHAIN/jdk}"
export PATH="$JAVA_HOME/bin:$PATH"
ANDROID_JAR="$TOOLCHAIN/android-sdk/platforms/android-34/android.jar"
BUILD_TOOLS="$TOOLCHAIN/android-sdk/build-tools/34.0.0"
export JAVA_TOOL_OPTIONS="-Xmx512m"

BUILD=build
rm -rf "$BUILD"
mkdir -p "$BUILD/res" "$BUILD/gen" "$BUILD/classes" "$BUILD/dex" out

echo "== aapt2 compile/link =="
"$BUILD_TOOLS/aapt2" compile --dir res -o "$BUILD/res.zip"
"$BUILD_TOOLS/aapt2" link \
  -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml \
  --java "$BUILD/gen" \
  -o "$BUILD/unsigned.apk" \
  "$BUILD/res.zip"

echo "== javac =="
find src "$BUILD/gen" -name '*.java' > "$BUILD/sources.txt"
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 8 -target 8 \
  -classpath "$ANDROID_JAR" \
  -d "$BUILD/classes" @"$BUILD/sources.txt"

echo "== d8 =="
find "$BUILD/classes" -name '*.class' > "$BUILD/classes.txt"
"$BUILD_TOOLS/d8" --lib "$ANDROID_JAR" --min-api 29 \
  --output "$BUILD/dex" @"$BUILD/classes.txt"

echo "== package =="
cp "$BUILD/unsigned.apk" "$BUILD/with-dex.apk"
(cd "$BUILD/dex" && zip -q ../with-dex.apk classes.dex)
"$BUILD_TOOLS/zipalign" -p -f 4 "$BUILD/with-dex.apk" "$BUILD/aligned.apk"

if [ ! -f debug.keystore ]; then
  echo "== generate debug keystore =="
  "$JAVA_HOME/bin/keytool" -genkeypair -v \
    -keystore debug.keystore -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Kinako,C=JP" >/dev/null
fi

echo "== sign =="
"$BUILD_TOOLS/apksigner" sign \
  --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
  --out out/kinako-player.apk "$BUILD/aligned.apk"

echo "== verify =="
"$BUILD_TOOLS/apksigner" verify --verbose out/kinako-player.apk
"$BUILD_TOOLS/aapt2" dump badging out/kinako-player.apk | sed -n '1,5p'
ls -lh out/kinako-player.apk
sha256sum out/kinako-player.apk
