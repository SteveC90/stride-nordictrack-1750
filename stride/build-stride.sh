#!/usr/bin/env bash
# Build the full STRIDE HUD (dev.stride.hud) from source with a manual
# aapt2/kotlinc/d8/apksigner pipeline, ported to minSdk 24 (console is Android
# 7.0 / API 24) purely via build flags -- no source changes needed.
#
# The STRIDE source is our own fork, vendored as a git subtree in stride/app/
# (upstream: github.com/keranm/strideApp). Edit it there directly.
#
# Toolchain (JDK 17, kotlinc 1.9.24, android-12 build-tools, API-34 android.jar)
# lives outside the repo; override its location with TREADMILL_TC.
#
# Run with:  bash build-stride.sh      (NOT with MSYS_NO_PATHCONV=1 -- that
# breaks the Windows aapt2/zipalign path handling, same as the launcher build.)
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -W 2>/dev/null || pwd)"
TC="$(cygpath -m "${TREADMILL_TC:-$HOME/.treadmill-toolchain}")"   # Windows-form path: it goes into ;-separated classpaths
BT="$TC/android-12"                                   # aapt2.exe, zipalign.exe, lib/d8.jar, lib/apksigner.jar
AJAR="$TC/platform34-extract/android-34/android.jar"  # API 34 stubs (compile against; runtime guarded for <34)
JDK="$TC/jdk-17.0.21+9"
JAVA="$JDK/bin/java"
JAVAC="$JDK/bin/javac"
JAR="$JDK/bin/jar"
KOT="$TC/kotlinc"
STDLIB="$KOT/lib/kotlin-stdlib.jar"

SRCAPP="$HERE/app/console/stride/app/src/main"
MAN="$SRCAPP/AndroidManifest.xml"
RES="$SRCAPP/res"
KTSRC="$SRCAPP/java"                                   # dev/stride/hud/*.kt

KS="$HERE/../launcher/treadmill.keystore"             # reuse existing keystore
OUTDIR="$HERE/out"
GEN="$OUTDIR/gen"            # aapt2-emitted R.java + our BuildConfig.java
GENCLS="$OUTDIR/gen-classes" # compiled R + BuildConfig
KTCLS="$OUTDIR/kt-classes"   # compiled kotlin
FINAL="$OUTDIR/stride-hud.apk"

MIN=24
TARGET=28
VCODE=4
VNAME="0.8.0"

rm -rf "$OUTDIR"; mkdir -p "$GEN/dev/stride/hud" "$GENCLS" "$KTCLS" "$OUTDIR/dex"

echo "[*] aapt2 compile resources"
"$BT/aapt2" compile --dir "$RES" -o "$OUTDIR/res.zip"

echo "[*] manifest: add the legacy package attr (AGP keeps it in namespace=)"
sed 's#<manifest xmlns:android="http://schemas.android.com/apk/res/android"#<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="dev.stride.hud"#' "$MAN"   > "$OUTDIR/AndroidManifest.xml"

echo "[*] aapt2 link -> base.apk (minSdk $MIN, targetSdk $TARGET, emit R.java)"
# NOTE: do NOT use aapt2 -A for assets on Windows -- it writes nested asset
# entries with backslashes (assets/ui\\foo.html), which AssetManager cannot
# resolve from file:///android_asset/ui/foo.html. We add assets via jar below,
# which always uses forward slashes.
"$BT/aapt2" link \
  --manifest "$OUTDIR/AndroidManifest.xml" \
  -I "$AJAR" \
  --min-sdk-version $MIN --target-sdk-version $TARGET \
  --version-code $VCODE --version-name "$VNAME" \
  --custom-package dev.stride.hud \
  --java "$GEN" \
  -o "$OUTDIR/base.apk" \
  "$OUTDIR/res.zip"

echo "[*] generate BuildConfig.java"
cat > "$GEN/dev/stride/hud/BuildConfig.java" <<EOF
package dev.stride.hud;
public final class BuildConfig {
  public static final boolean DEBUG = false;
  public static final String APPLICATION_ID = "dev.stride.hud";
  public static final String BUILD_TYPE = "release";
  public static final int VERSION_CODE = $VCODE;
  public static final String VERSION_NAME = "$VNAME";
}
EOF

echo "[*] javac R.java + BuildConfig.java"
"$JAVAC" -source 8 -target 8 -d "$GENCLS" \
  "$GEN/dev/stride/hud/R.java" "$GEN/dev/stride/hud/BuildConfig.java"

echo "[*] kotlinc compile app sources (against API34 + generated R/BuildConfig)"
KTFILES=$(find "$KTSRC" -name '*.kt')
"$JAVA" -cp "$KOT/lib/kotlin-preloader.jar" org.jetbrains.kotlin.preloading.Preloader \
  -cp "$KOT/lib/kotlin-compiler.jar" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -jvm-target 1.8 \
  -classpath "$AJAR;$GENCLS" \
  -d "$KTCLS" \
  $KTFILES

echo "[*] jar app + generated classes"
"$JAR" cf "$OUTDIR/app.jar" -C "$KTCLS" . -C "$GENCLS" .

echo "[*] d8 (app + kotlin-stdlib -> classes.dex, min-api $MIN)"
"$JAVA" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
  --min-api $MIN --lib "$AJAR" \
  --output "$OUTDIR/dex" \
  "$OUTDIR/app.jar" "$STDLIB"

echo "[*] add assets with forward-slash paths (jar always uses '/')"
( cd "$SRCAPP" && "$JAR" uf "$OUTDIR/base.apk" assets )

echo "[*] insert classes.dex into apk root"
( cd "$OUTDIR/dex" && "$JAR" uf "$OUTDIR/base.apk" classes.dex )

echo "[*] zipalign + sign"
"$BT/zipalign" -f 4 "$OUTDIR/base.apk" "$OUTDIR/aligned.apk"
"$JAVA" -jar "$BT/lib/apksigner.jar" sign \
  --ks "$KS" --ks-pass pass:treadmill --key-pass pass:treadmill \
  --min-sdk-version $MIN \
  --out "$FINAL" "$OUTDIR/aligned.apk"

echo "[+] built: $FINAL"
