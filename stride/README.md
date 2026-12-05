# STRIDE takeover — working notes

> **Source layout (since 2026-11-15).** STRIDE's source is vendored in `app/` as a git subtree of
> `github.com/keranm/strideApp` (imported at upstream `d9e1b53`, Apache-2.0). What used to be
> build-time patches (`patches/`, `apply-stride-patches.py`) are now ordinary commits on that tree,
> so the stage write-ups below that mention patches describe history. Edit the source in
> `app/console/stride/app/src/main/` and run `bash build-stride.sh` → `out/stride-hud.apk`.
> The toolchain lives in `~/.treadmill-toolchain` (override with `TREADMILL_TC`).
> **Training mode** (race plans) is ours, not upstream's: `Training.kt`, `stride-training.js`, and
> edits to `MainActivity.kt` / `original.html`. Design and as-built notes in `TRAINING-SPEC.md`;
> desktop tests with `bash training-test/run.sh`.
> **Home Assistant is gone from this fork (2026-11-16).** `MqttPublisher.kt`, `Routes.kt`, the
> `homeassistant/` scripts, the Paho dependency and the INTERNET permission were removed; the
> coach writes its own lines and speaks them from clips in `res/raw` (regenerate with
> `voice/make-voice.ps1`). Upstream's `app/README.md` and `app/docs/` still describe the Home
> Assistant features — they are upstream's documents, not a description of this build — and an
> upstream pull will now conflict wherever upstream touches those files.
> To take upstream changes: `git subtree pull --prefix=stride/app https://github.com/keranm/strideApp.git main --squash`.

Goal: eventually replace iFit/GlassOS with keranm/strideApp (STRIDE) so the console runs
software we own. Big picture, risks, and the full process live in memory
`strideapp-replace-ifit.md`. This dir holds the Stage-0 de-risk artifacts.

## Stage 0 — prove the board, non-destructively (IN PROGRESS)

**Part A — DONE (built, not yet installed).** `stride-usbprobe.apk` is STRIDE's own
`console/usbprobe` diagnostic, **ported to Android 7.0 (minSdk 24)** and signed. It is
**READ-ONLY**: it claims the treadmill's USB HID board, reads the USB + HID report
descriptors, and listens on the IN endpoint. It never writes to the board, never sends a
FitPro command, and cannot move the belt (verified by reading MainActivity.kt).

Build it from source again with `build-usbprobe.sh` (manual aapt2/kotlinc/d8/apksigner
pipeline; needs the toolchain in `~/.treadmill-toolchain` (or `$TREADMILL_TC`): kotlinc 1.9.24, API-34 android.jar,
android-12 build-tools, JDK 17). The `.apk` is gitignored; rebuild rather than commit it.

**Part B — DONE 2026-11-12. VERDICT: GREEN.** Board is byte-for-byte STRIDE's FitPro HID
transport (USAGE_PAGE 0xFF00, 64-byte IN + OUT reports, no report IDs; VID 0x213C/PID 0x0002;
iface0 HID; EP 0x81 IN / 0x02 OUT interrupt 64B). A no-root app claimed the interface
(force=true detaches iFit). "no data after 5s" was expected (FitPro is request/response; the
read-only probe sends no poll). Full decoded descriptors in `PROBE-RESULTS.md`. usbprobe was
uninstalled and the console rebooted to restore iFit. → proceed to Stage 1 when ready.

Original Part B runbook (kept for reference / re-probing):
This is first-ever motor-domain contact on untested Gen 5 hardware. Have the safety key reachable.

> ⚠️ Two reasons never to install-and-walk-away: usbprobe's manifest **auto-launches on
> USB attach**, and it claims the interface with **`claimInterface(force=true)`**, which
> *detaches whatever currently holds the board* (iFit's `rivendell`). A reboot could
> auto-launch it and yank the board from iFit unattended. So install + run only while present.

Rough Part B procedure (finalise together, live):
1. Reconnect ADB (toggle USB debugging if the reboot dropped :5555).
2. **Pull the safety key** so the motor is physically cut during the probe.
3. `adb install -r stride-usbprobe.apk`.
4. Free the HID interface: `adb shell am force-stop com.ifit.rivendell` (iFit holds the
   board; usbprobe can't claim it otherwise). `eru` (device owner) may relaunch it — that's
   part of what we're testing.
5. Launch: `adb shell am start -n dev.stride.usbprobe/.MainActivity`; read the on-screen
   result + `adb logcat -s StrideProbe`. Success = it claims the board and dumps a
   vendor-defined 64-byte HID report descriptor (matches FitPro). Screenshot it.
6. Restore: stop usbprobe and **reboot** to bring iFit/rivendell back cleanly.

If the board answers → Stage 1 (build the full STRIDE HUD, minSdk-ported, via Gradle).
If not → stop; StrideApp can't drive this machine, nothing was changed.

## Stage 1 — build the full STRIDE HUD (BUILD DONE)

`stride-hud.apk` is STRIDE v0.8.0 compiled from source and **ported to minSdk 24**, so it
installs on this Android-7 console. The 28→24 port needed **no source changes** — only build
flags. Built with `build-stride.sh` (manual aapt2/kotlinc/d8/apksigner, same toolchain as the
launcher). Full write-up, the port analysis, build gotchas, and the safety-gated on-console
first-run plan are in **`STAGE1-BUILD.md`**. Not yet installed on the console (that step is
behind the pulled safety key, with the user present).

## Known facts

- Board = USB `213c:0002` "ICON Fitness / ICON Generic HID" = exactly STRIDE's FitPro
  transport target. Hardware-comms layer very likely compatible.
- STRIDE release APK needs Android 9 (minSdk 28); our console is Android 7 → everything
  must be built from source with minSdk lowered to 24.
- NEVER send FitPro `Update`(9)/`EnterBootloader`(56) — `02 04 09 0F` bricks the brainboard.
  Only use read-only tools like usbprobe; never hand-craft frames.
