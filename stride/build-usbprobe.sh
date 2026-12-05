#!/usr/bin/env bash
# Build StrideUsbProbe (dev.stride.usbprobe) with a manual aapt2/kotlinc/d8/apksigner
# pipeline, ported to minSdk 24 (console is Android 7.0 / API 24).
# Source is the vendored subtree in stride/app/; toolchain location via TREADMILL_TC.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -W 2>/dev/null || pwd)"
TC="$(cygpath -m "${TREADMILL_TC:-$HOME/.treadmill-toolchain}")"   # Windows-form path: it goes into ;-separated classpaths
BT="$TC/android-12"                                   # aapt2.exe, zipalign.exe, lib/d8.jar, lib/apksigner.jar
AJAR="$TC/platform34-extract/android-34/android.jar"  # API 34 stubs (RECEIVER_NOT_EXPORTED etc.)
JDK="$TC/jdk-17.0.21+9"
JAVA="$JDK/bin/java"
JAR="$JDK/bin/jar"
KOT="$TC/kotlinc"
STDLIB="$KOT/lib/kotlin-stdlib.jar"

SRCAPP="$HERE/app/console/usbprobe/app"
MAN="$SRCAPP/src/main/AndroidManifest.xml"
RES="$SRCAPP/src/main/res"
KT="$SRCAPP/src/main/java/dev/stride/usbprobe/MainActivity.kt"

KS="$HERE/../launcher/treadmill.keystore"   # reuse existing debug keystore
OUTDIR="$HERE/out/usbprobe"
FINAL="$OUTDIR/stride-usbprobe.apk"

rm -rf "$OUTDIR"; mkdir -p "$OUTDIR/classes" "$OUTDIR/dex"

echo "[*] aapt2 compile resources"
"$BT/aapt2" compile --dir "$RES" -o "$OUTDIR/res.zip"

echo "[*] patch manifest: add legacy package attr (AGP keeps it in namespace=)"
sed 's#<manifest xmlns:android="http://schemas.android.com/apk/res/android">#<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="dev.stride.usbprobe">#' "$MAN" > "$OUTDIR/AndroidManifest.xml"

echo "[*] aapt2 link -> base.apk (minSdk 24, targetSdk 28)"
"$BT/aapt2" link \
  --manifest "$OUTDIR/AndroidManifest.xml" \
  -I "$AJAR" \
  --min-sdk-version 24 --target-sdk-version 28 \
  -o "$OUTDIR/base.apk" \
  "$OUTDIR/res.zip"

echo "[*] kotlinc compile (jvm-target 1.8, against API34)"
"$JAVA" -cp "$KOT/lib/kotlin-preloader.jar" org.jetbrains.kotlin.preloading.Preloader \
  -cp "$KOT/lib/kotlin-compiler.jar" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -jvm-target 1.8 \
  -classpath "$AJAR" \
  -d "$OUTDIR/classes" \
  "$KT"

echo "[*] jar app classes"
"$JAR" cf "$OUTDIR/app.jar" -C "$OUTDIR/classes" .

echo "[*] d8 (app + kotlin-stdlib -> classes.dex, min-api 24)"
"$JAVA" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
  --min-api 24 --lib "$AJAR" \
  --output "$OUTDIR/dex" \
  "$OUTDIR/app.jar" "$STDLIB"

echo "[*] insert classes.dex into apk root"
( cd "$OUTDIR/dex" && "$JAR" uf "$OUTDIR/base.apk" classes.dex )

echo "[*] zipalign + sign"
"$BT/zipalign" -f 4 "$OUTDIR/base.apk" "$OUTDIR/aligned.apk"
"$JAVA" -jar "$BT/lib/apksigner.jar" sign \
  --ks "$KS" --ks-pass pass:treadmill --key-pass pass:treadmill \
  --min-sdk-version 24 \
  --out "$FINAL" "$OUTDIR/aligned.apk"

echo "[+] built: $FINAL"