# Stage 1 — building the full STRIDE HUD for Android 7 (2026-11-12)

**Status: BUILD DONE.** `stride-hud.apk` is the full STRIDE HUD (`dev.stride.hud`,
STRIDE v0.8.0) compiled from source and **ported to minSdk 24** so it installs on
this Gen 5 console (Android 7.0 / API 24). It is **not yet installed on the console** —
that's the next, safety-gated step (see bottom).

Built with `build-stride.sh` (gitignored `.apk`, rebuild from source).

## Why the 28→24 port needed no source changes
STRIDE's release APK is minSdk 28. Reading the whole app first, the port turned out
to be a **build-flag change only** — no Kotlin edits:
- The code is already version-aware: `SDK_INT` guards at 23 (runtime perms), 31
  (`PendingIntent.FLAG_IMMUTABLE`), 33 (`RECEIVER_NOT_EXPORTED` with a 2-arg fallback).
- **No `NotificationChannel`, no `startForegroundService`, no foreground service, no
  `<service>` at all.** (HeartRate's "notification" is a BLE GATT notify, not Android notifications.)
- Bluetooth GATT server (API 18), LE advertiser (API 21), WebView `evaluateJavascript`
  / `addJavascriptInterface` (API 19) — all present on API 24.
- `java.time`/streams only appear in comments → **no core-library desugaring needed.**
- Manifest already carries `maxSdkVersion` on the pre-31 BT/location perms and
  `tools:targetApi="31"` on the new ones; `usesCleartextTraffic=true`; no `uses-sdk` pin.
- `android.useAndroidX=false` and the only dependency is a **plain-Java** Paho MQTT jar —
  no AAR/resource merging. UI is all WebView + `assets/ui/*.html`; Kotlin references **zero**
  `R.*`. Theme parent is a platform theme (`@android:style/Theme.Black.NoTitleBar.Fullscreen`).

So minSdk 24 is passed to `aapt2 link --min-sdk-version 24` and `d8 --min-api 24`; the
source is untouched. (We still compile against API-34 stubs, exactly as the Gradle build's
`compileSdk 34` does; the deprecation warnings at build time are all for the pre-33
Bluetooth/WebView/UI methods the author deliberately uses because they work on API 24.)

## The build pipeline (manual; no Gradle/Android Studio)
Same toolchain as the launcher + usbprobe builds (`~/.treadmill-toolchain`, or `$TREADMILL_TC`: aapt2+zipalign+
d8+apksigner from android-12 build-tools, **kotlinc 1.9.24** = the project's exact Kotlin
version, **API-34 android.jar**, JDK 17). `build-stride.sh` does:
1. `aapt2 compile --dir res` → `res.zip`.
2. Patch a **copy** of the manifest to add `package="dev.stride.hud"` (AGP keeps it in
   `namespace=`; aapt2 needs the legacy attr). Never edits the untrusted source tree.
3. `aapt2 link --min-sdk-version 24 --target-sdk-version 28 --version-code 4
   --version-name 0.8.0 --custom-package dev.stride.hud --java <gen>` → `base.apk` + `R.java`.
4. Generate `BuildConfig.java` (DEBUG=false, VERSION_*, MQTT_* = "" — no broker baked in).
5. `javac` R.java + BuildConfig.java.
6. `kotlinc` all 13 `.kt` against `android.jar + paho.jar + generated R/BuildConfig`.
7. `d8 --min-api 24` over app classes + `kotlin-stdlib.jar` + `paho.jar` → `classes.dex`.
8. Add `assets/` with **`jar`** (forward slashes), add `classes.dex`, `zipalign`, sign with
   `launcher/treadmill.keystore` (CN=Treadmill Home).

### Gotchas baked into the script
- **Never `aapt2 -A` for assets on Windows** — it writes nested entries with backslashes
  (`assets/ui\foo.html`), which AssetManager can't resolve from `file:///android_asset/ui/foo.html`,
  so the WebView UI silently fails to load. We add assets with `jar` instead (always `/`).
- Run `bash build-stride.sh` **without** `MSYS_NO_PATHCONV=1` (that breaks the Windows
  aapt2/zipalign `/c/`→`C:\` path handling).
- The one dependency (Paho mqttv3 1.2.5) is fetched from Maven Central if missing.
- (Updated 2026-11-15) The source now lives in `stride/app/` and the toolchain in
  `~/.treadmill-toolchain` (override with `TREADMILL_TC`); no scratchpad paths remain.

## Verified
`aapt2 dump badging`: package `dev.stride.hud`, **sdkVersion 24**, targetSdk 28, versionCode 4,
label STRIDE, launchable `.MainActivity`, uses-feature usb.host. `apksigner verify` OK
(CN=Treadmill Home). APK contains `classes.dex`, `resources.arsc`, and `assets/ui/*.html|js`
with forward slashes. ~1.28 MB.

## NOT done yet — installing/running on the console (safety-gated)
STRIDE actively **drives** the board (incline directly; speed only when the UI asks), unlike
the read-only usbprobe. Startup is safe-by-design: `setSpeed()` is a `@JavascriptInterface`
called only from the UI, the FitPro connection is lazy, and there's deliberate STOP/decel/
idle-enforcement logic — launching reads board state and paints the HUD without moving the belt.
But a **first real launch still belongs behind the pulled safety key** (incline can move; this
is first active control of untested Gen 5 firmware).

First-run plan (do WITH the user at the treadmill, key reachable):
1. Safety key **out** (motor cut) for the very first launch.
2. `adb install -r stride-hud.apk`.
3. Free the board: `adb shell am force-stop com.ifit.rivendell` (STRIDE claims the HID iface,
   force=true, like usbprobe did).
4. Launch `dev.stride.hud/.MainActivity`; watch the HUD connect and read board state
   (`adb logcat -s Stride:I` — remember GlassOS caps logcat at Error, so
   `setprop log.tag.Stride VERBOSE` first). Confirm it reads speed/incline, belt NOT moving.
5. Only then, with the key in and standing clear, try a low speed from the UI, STOP ready.
6. This is still a *trial* install, not takeover. To remove: `adb uninstall dev.stride.hud`
   + reboot restores iFit. Kiosk/home-replacement (`HomeAlias`, `tools/unchain.sh`) is Stage 2.
