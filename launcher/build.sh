#!/usr/bin/env bash
# Build treadmill-home.apk with a minimal aapt2/javac/d8/apksigner pipeline.
# Toolchain lives outside the repo; override with TREADMILL_TC (or TC) if needed.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TC="$(cygpath -m "${TC:-${TREADMILL_TC:-$HOME/.treadmill-toolchain}}")"
JAVA_HOME="${JAVA_HOME:-$TC/jdk-17.0.21+9}"
BT="${BT:-$TC/android-12}"
AJAR="$BT/android.jar"
JAVA="$JAVA_HOME/bin/java"
JAVAC="$JAVA_HOME/bin/javac"
KEYTOOL="$JAVA_HOME/bin/keytool"

OUT="$HERE/build"
KS="$HERE/treadmill.keystore"
rm -rf "$OUT"; mkdir -p "$OUT/classes"

# 1. Debug-ish keystore (persisted so updates install over each other).
if [ ! -f "$KS" ]; then
  echo "[*] creating keystore"
  "$KEYTOOL" -genkeypair -v -keystore "$KS" -alias treadmill \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass treadmill -keypass treadmill \
    -dname "CN=Treadmill Home" >/dev/null 2>&1
fi

# 2. Compile local resources (res/xml accessibility config + strings), then
#    link them with the manifest into a base apk.
echo "[*] aapt2 compile res"
"$BT/aapt2" compile --dir "$HERE/res" -o "$OUT/res.zip"
echo "[*] aapt2 link"
"$BT/aapt2" link \
  --manifest "$HERE/AndroidManifest.xml" \
  -I "$AJAR" \
  --min-sdk-version 24 --target-sdk-version 29 \
  -o "$OUT/base.apk" \
  "$OUT/res.zip"

# 3. Compile Java against android.jar, Java 8 bytecode for d8.
echo "[*] javac"
"$JAVAC" -source 8 -target 8 -nowarn -encoding UTF-8 \
  -classpath "$AJAR" \
  -d "$OUT/classes" \
  $(find "$HERE/src" -name '*.java')

# 4. Dex.
echo "[*] d8"
"$JAVA" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
  --min-api 24 --lib "$AJAR" \
  --output "$OUT" \
  $(find "$OUT/classes" -name '*.class')

# 5. Add classes.dex into the apk at root (use JDK jar; zip may be absent).
echo "[*] package dex"
( cd "$OUT" && "$JAVA_HOME/bin/jar" uf base.apk classes.dex )

# 6. Align + sign.
echo "[*] zipalign + sign"
"$BT/zipalign" -f 4 "$OUT/base.apk" "$OUT/aligned.apk"
"$JAVA" -jar "$BT/lib/apksigner.jar" sign \
  --ks "$KS" --ks-pass pass:treadmill --key-pass pass:treadmill \
  --min-sdk-version 24 \
  --out "$HERE/treadmill-home.apk" "$OUT/aligned.apk"

echo "[+] built: $HERE/treadmill-home.apk"
