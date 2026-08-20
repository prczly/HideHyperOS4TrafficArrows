#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

cd "$(dirname "$0")"

APP="HideHyperOS4TrafficArrows"
API_VER="102.0.0"
API_URL="https://repo1.maven.org/maven2/io/github/libxposed/api/${API_VER}/api-${API_VER}.aar"

# Official Google Android SDK Platform 35, revision 2.
PLATFORM_URL="https://dl.google.com/android/repository/platform-35_r02.zip"
PLATFORM_SHA256="0988cacad01b38a18a47bac14a0695f246bc76c1b06c0eeb8eb0dc825ab0c8e0"

BUILD="$PWD/build"
LIBS="$PWD/libs"
SDKCACHE="$PWD/sdk"
CLASSES="$BUILD/classes"
DEX="$BUILD/dex"
RES_ZIP="$BUILD/resources.zip"
BASE_APK="$BUILD/base.apk"
UNSIGNED="$BUILD/unsigned.apk"
ALIGNED="$BUILD/aligned.apk"
OUT="$PWD/${APP}.apk"
KS="$PWD/debug.keystore"

PLATFORM_ZIP="$SDKCACHE/platform-35_r02.zip"
ANDROID_JAR="$SDKCACHE/android.jar"

echo "== Hide HyperOS4 Traffic Arrows / Termux builder V7 / Release 1.3.2 =="
echo

for c in javac jar d8 aapt2 apksigner curl unzip zip keytool sha256sum; do
  if ! command -v "$c" >/dev/null 2>&1; then
    echo "Missing command: $c"
    echo "Install prerequisites with:"
    echo "  pkg install -y openjdk-21 d8 aapt2 apksigner curl unzip zip coreutils"
    exit 1
  fi
done

rm -rf "$BUILD"
mkdir -p "$BUILD" "$LIBS" "$SDKCACHE" "$CLASSES" "$DEX"

echo "[1/8] Preparing official Android SDK Platform 35..."
if [ ! -f "$ANDROID_JAR" ]; then
  if [ ! -f "$PLATFORM_ZIP" ]; then
    echo "      Downloading platform-35_r02.zip (~64 MB)..."
    curl -fL --retry 3 --connect-timeout 20 "$PLATFORM_URL" -o "$PLATFORM_ZIP"
  else
    echo "      Using cached platform ZIP."
  fi

  echo "      Verifying SHA-256..."
  ACTUAL="$(sha256sum "$PLATFORM_ZIP" | awk '{print $1}')"
  if [ "$ACTUAL" != "$PLATFORM_SHA256" ]; then
    echo "ERROR: Platform ZIP SHA-256 mismatch."
    echo "Expected: $PLATFORM_SHA256"
    echo "Actual:   $ACTUAL"
    echo "Delete $PLATFORM_ZIP and run again."
    exit 1
  fi

  echo "      Extracting framework android.jar..."
  rm -f "$ANDROID_JAR"
  # Platform ZIP stores it under an android-* directory.
  unzip -j "$PLATFORM_ZIP" '*/android.jar' -d "$SDKCACHE" >/dev/null
fi

if [ ! -s "$ANDROID_JAR" ]; then
  echo "ERROR: Failed to obtain a complete SDK android.jar."
  exit 1
fi

echo "      android.jar: $(du -h "$ANDROID_JAR" | awk '{print $1}')"

AAR="$LIBS/api-${API_VER}.aar"
API_JAR="$LIBS/libxposed-api-${API_VER}.jar"

if [ ! -f "$AAR" ]; then
  echo "[2/8] Downloading official libxposed API ${API_VER}..."
  curl -fL --retry 3 --connect-timeout 20 "$API_URL" -o "$AAR"
else
  echo "[2/8] Using cached libxposed API ${API_VER}."
fi

echo "[3/8] Extracting libxposed compile API..."
rm -f "$API_JAR"
unzip -p "$AAR" classes.jar > "$API_JAR"
if [ ! -s "$API_JAR" ]; then
  echo "ERROR: Failed to extract classes.jar from libxposed AAR."
  exit 1
fi

echo "[4/8] Compiling module Java..."
javac \
  -encoding UTF-8 \
  -source 11 -target 11 \
  -classpath "$ANDROID_JAR:$API_JAR" \
  -d "$CLASSES" \
  src/com/zyn/hidehyperostrafficarrows/MainModule.java

echo "[5/8] Converting bytecode to DEX..."
jar cf "$BUILD/module-classes.jar" -C "$CLASSES" .
d8 \
  --lib "$ANDROID_JAR" \
  --min-api 29 \
  --output "$DEX" \
  "$BUILD/module-classes.jar"

echo "[6/8] Compiling resources and packaging APK..."
aapt2 compile \
  --dir res \
  -o "$RES_ZIP"

aapt2 link \
  -o "$BASE_APK" \
  -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml \
  --min-sdk-version 29 \
  --target-sdk-version 37 \
  "$RES_ZIP"

cp "$BASE_APK" "$UNSIGNED"
(
  cd "$BUILD"
  mkdir -p apkadd/META-INF/xposed
  cp dex/classes.dex apkadd/classes.dex
  cp ../xposed/META-INF/xposed/java_init.list apkadd/META-INF/xposed/
  cp ../xposed/META-INF/xposed/scope.list apkadd/META-INF/xposed/
  cp ../xposed/META-INF/xposed/module.prop apkadd/META-INF/xposed/
  cd apkadd
  zip -q -u ../unsigned.apk classes.dex \
    META-INF/xposed/java_init.list \
    META-INF/xposed/scope.list \
    META-INF/xposed/module.prop
)

SIGN_INPUT="$UNSIGNED"
if command -v zipalign >/dev/null 2>&1; then
  echo "[7/8] Aligning APK..."
  zipalign -f 4 "$UNSIGNED" "$ALIGNED"
  SIGN_INPUT="$ALIGNED"
else
  echo "[7/8] zipalign unavailable; skipping alignment."
fi

if [ ! -f "$KS" ]; then
  echo "      Creating local debug signing key..."
  keytool -genkeypair \
    -keystore "$KS" \
    -storepass android \
    -keypass android \
    -alias androiddebugkey \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=HideTrafficArrows,O=Local Build,C=CN" \
    >/dev/null 2>&1
fi

echo "[8/8] Signing APK..."
rm -f "$OUT"
apksigner sign \
  --ks "$KS" \
  --ks-key-alias androiddebugkey \
  --ks-pass pass:android \
  --key-pass pass:android \
  --out "$OUT" \
  "$SIGN_INPUT"

echo
echo "Verifying signature..."
apksigner verify --verbose "$OUT" | head -n 10 || true

echo
echo "============================================="
echo "BUILD SUCCESS"
echo "APK:"
echo "$OUT"
echo "============================================="
echo
echo "Install the APK, enable it in LSPosed,"
echo "and keep scope limited to com.android.systemui."
