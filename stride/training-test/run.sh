#!/usr/bin/env bash
# Desktop test of the training plan generator and store, the pace re-tuning,
# the progress screen's numbers and the voice clip list (no Android, no treadmill).
# Run with:  bash stride/training-test/run.sh
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -W 2>/dev/null || pwd)"
TC="$(cygpath -m "${TREADMILL_TC:-$HOME/.treadmill-toolchain}")"
JAVA="$TC/jdk-17.0.21+9/bin/java"
KOT="$TC/kotlinc"
JSON="$TC/libs/json-20231013.jar"     # a real org.json; android.jar only has stubs
AJAR="$TC/platform34-extract/android-34/android.jar"
SRC="$HERE/../app/console/stride/app/src/main/java/dev/stride/hud"
OUT="$HERE/../out/training-test"
if [ ! -f "$JSON" ]; then
  echo "[*] fetching org.json"
  curl -fsSL -o "$JSON" "https://repo1.maven.org/maven2/org/json/json/20231013/json-20231013.jar"
fi
rm -rf "$OUT"; mkdir -p "$OUT"
"$JAVA" -cp "$KOT/lib/kotlin-preloader.jar" org.jetbrains.kotlin.preloading.Preloader \
  -cp "$KOT/lib/kotlin-compiler.jar" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -jvm-target 1.8 -nowarn -classpath "$JSON;$AJAR" -d "$OUT" \
  "$SRC/Training.kt" "$SRC/Progress.kt" "$SRC/History.kt" "$HERE/TrainingTest.kt"
# android.jar is on the compile path only, for History's imports. Nothing the
# tests touch at run time is Android: History.Walk is plain data.
"$JAVA" -Dstride.raw="$HERE/../app/console/stride/app/src/main/res/raw" \
  -cp "$OUT;$JSON;$KOT/lib/kotlin-stdlib.jar" TrainingTestKt
