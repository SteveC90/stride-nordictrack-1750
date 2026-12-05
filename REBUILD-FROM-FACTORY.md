# Rebuild our setup on a factory console

This takes a **stock NordicTrack Commercial 1750 Gen-5 console** (one that boots into iFit, e.g.
right after a factory/hardware reset, or one you just restored with `RESTORE-TO-STOCK.md`) and
re-applies everything we built:

- **STRIDE** (`dev.stride.hud`) as the console's home app — boots straight into the HUD, drives the
  belt/incline over the FitPro board.
- The **companion dock** (`com.treadmill.home`) — the floating "● STRIDE" pill → Netflix / YouTube /
  Apps / STATS, the telemetry strip, and the **`UsbGrantService`** that auto-confirms the boot USB
  dialog.
- iFit's boot watchdog (`eru`) **disabled**, so there's no unlock code and no USB-debug toggle on
  boot; adb-over-Wi-Fi persists.

End result: **power-on → STRIDE, fully hands-free.**

> To reverse all of this, see **`RESTORE-TO-STOCK.md`**.

---

## What you need

- A PC with **`adb`** (Android platform-tools) on PATH.
- The two app files:
  - `stride-hud.apk` (STRIDE)
  - `treadmill-home.apk` (the dock)
  - optional: `Netflix.apk`, SmartTube (`org.smarttube.stable`) for streaming.
- The console's privileged **unlock code** (your usual 10-tap → wait → 10-tap → response-code) — the
  only way into Android on a stock console.

### Getting the two APKs

**Easiest — use the prebuilt ones** from this repo:

- `stride/stride-hud.apk`
- `launcher/treadmill-home.apk`

(Keep copies somewhere safe — they're git-ignored, so a fresh clone won't have them.)

**Or rebuild from source** (no Android Studio; manual aapt2/javac/kotlinc/d8/apksigner):

```bash
cd stride   && bash build-stride.sh     # -> stride/out/stride-hud.apk
cd launcher && bash build.sh            # -> launcher/treadmill-home.apk
```

The build scripts expect a toolchain (JDK 17, Android build-tools r32 + platform-32, Kotlin 1.9.24,
platform-tools) in `~/.treadmill-toolchain` (override with `TREADMILL_TC`); STRIDE has no
library dependencies beyond the Kotlin standard library. If you're running in a fresh environment,
re-provision that toolchain first. STRIDE is built from our fork in `stride/app/`, which already
contains our changes (dock telemetry broadcast, HomeAlias self-enable, HUD layout shim, USB
connect-flow, write-recovery, keep-alive).

---

## Device setup (in this order)

Order matters: install the dock and enable its accessibility service **before** launching STRIDE, so
the very first USB-permission dialog is auto-confirmed instead of waiting on a tap.

### 0. Get into Android and connect adb

1. On the stock iFit welcome screen, enter the **privileged unlock code** to reach Android.
2. Enable **Settings → Developer options → USB debugging** (and plug a USB cable to the PC the first
   time if Wi-Fi adb isn't up yet).
3. Bring up adb over Wi-Fi and set a variable for the rest of the doc:

```bash
# with a USB cable attached the first time:
adb tcpip 5555
# then (replace `<console-ip>` with the console's IP — see your router's app or the console's Wi-Fi settings):
DEV=<console-ip>:5555
adb connect $DEV
adb -s $DEV get-state      # -> device
```

### 1. Make adb survive reboots

So you don't need the unlock dance again while setting up (and so remote access stays up afterward):

```bash
adb -s $DEV shell settings put global adb_enabled 1
adb -s $DEV shell settings put global development_settings_enabled 1
adb -s $DEV shell settings put global stay_on_while_plugged_in 7
adb -s $DEV shell setprop persist.adb.tcp.port 5555
```

### 2. Install the apps

```bash
adb -s $DEV install -r stride-hud.apk
adb -s $DEV install -r treadmill-home.apk
# optional streaming:
adb -s $DEV install -r Netflix.apk
adb -s $DEV install -r SmartTube.apk           # pkg org.smarttube.stable
```

### 3. Dock: grant the overlay and start it

The dock draws the pill as a system overlay. Grant the appop, then launch its bootstrap activity
once — that starts the overlay **and** clears the app's "stopped" state so its `BootReceiver` will
fire on future boots:

```bash
adb -s $DEV shell appops set com.treadmill.home SYSTEM_ALERT_WINDOW allow
adb -s $DEV shell am start -n com.treadmill.home/.HomeActivity
```

You should see the "● STRIDE" pill at top-center.

### 4. Enable the USB auto-confirm accessibility service

```bash
adb -s $DEV shell settings put secure enabled_accessibility_services com.treadmill.home/com.treadmill.home.UsbGrantService
adb -s $DEV shell settings put secure accessibility_enabled 1
# verify it bound:
adb -s $DEV shell dumpsys accessibility | grep -i "Treadmill Home"
#   -> Service[label=Treadmill Home, ...]
```

### 5. Make STRIDE the home app

Launch STRIDE once. On resume it enables its own `HomeAlias` (shell can't toggle a release app's
components on this Android-7 build). If the USB-permission dialog pops, the service from step 4
auto-confirms it within ~0.2 s; otherwise tap **OK** once. Then pin STRIDE as HOME:

```bash
adb -s $DEV shell am start -n dev.stride.hud/.MainActivity
# give it a couple of seconds, then:
adb -s $DEV shell cmd package set-home-activity dev.stride.hud/.HomeAlias
# verify:
adb -s $DEV shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN
#   -> dev.stride.hud/.HomeAlias   (isDefault=true)
```

### 6. Disable iFit's boot watchdog (the takeover)

`eru` is the system watchdog that re-enables iFit and re-locks adb on every boot. Disabling it is
what makes the takeover stick:

```bash
adb -s $DEV shell pm disable-user --user 0 com.ifit.eru
#   -> Package com.ifit.eru new state: disabled-user
```

> ⚠️ **Claude Code's safety classifier may refuse to run this** for you (disabling `eru` reads as
> "weaken security," since it governs adb locking). If it does, just run the command yourself in your
> own terminal (or type it with the `!` prefix in Claude Code) — it's your device. (The plain iFit
> app-disables in the optional block below are not security-sensitive and run without issue.)

**Optional, for a fully iFit-free app list** (we did this on 2026-11-15; not required — with `eru`
disabled, iFit is already out of the boot path). STRIDE owns the FitPro board directly, so none of
these are needed, including `rivendell` (iFit's belt controller — dead weight once STRIDE drives the
board; disabling it also prevents any USB-board contention). All are resident-free at steady state,
so this is hygiene (stops `BOOT_COMPLETED` churn), not a RAM saving. Reversible with `pm enable`:

```bash
for p in launcher standalone rivendell mithlond arda gandalf glassos_service; do
  adb -s $DEV shell pm disable-user --user 0 com.ifit.$p
done
```

### 6b. (Optional) AOT-compile Netflix so it doesn't crash mid-workout

Netflix installs `interpret-only` and relies on the runtime JIT, which on this Android-7 / MT8163
build **crashes in ART's optimizing compiler** (`HInliner::TryInlinePolymorphicCallToSameTarget`,
SIGSEGV on the "Jit thread pool") while compiling Netflix's hot methods — killing Netflix mid-play.
Pre-compiling ahead-of-time bypasses the runtime JIT and the bug. Root-free, reversible:

```bash
adb -s $DEV shell cmd package compile -m speed -f com.netflix.mediaclient
# verify -> compilation_filter=speed:
adb -s $DEV shell "dumpsys package dexopt | grep -A1 netflix | grep compilation_filter"
```

Re-run this after any Netflix reinstall/update (a new APK resets it to `interpret-only`), or if a
nightly background-dexopt reverts it. If Netflix still crashes, try a different Netflix version or
prefer SmartTube (lighter, different codebase, dodges the ART bug).

### 7. Reboot and confirm hands-free

```bash
adb -s $DEV reboot
```

It should come back straight to STRIDE's "Who's walking" screen with the dock pill — no unlock code,
no USB-debug toggle. The USB dialog flashes for ~0.2 s and auto-confirms; STRIDE connects to the
board on its own.

---

## Verify

```bash
adb -s $DEV shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN   # dev.stride.hud/.HomeAlias
adb -s $DEV shell cmd package list packages -d | grep ifit.eru      # com.ifit.eru (disabled)
adb -s $DEV shell dumpsys accessibility | grep -i "Treadmill Home"  # service bound
adb -s $DEV shell ps | grep -E "stride.hud|treadmill.home"          # both running
```

To watch the USB auto-confirm actually fire on a boot (debug only; the tags reset unless you make
them persistent):

```bash
adb -s $DEV shell setprop persist.log.tag.UsbGrant VERBOSE
adb -s $DEV shell setprop persist.log.tag.Stride   VERBOSE
# after a reboot:
adb -s $DEV logcat -d -s UsbGrant   # -> "auto-confirmed STRIDE USB permission dialog"
```

---

## Gotchas / when to re-apply

- **After reinstalling STRIDE** (`install -r stride-hud.apk`): its `HomeAlias` resets to disabled and
  the HOME preference clears. Re-do **step 5** (launch STRIDE, then `set-home-activity`).
- **After reinstalling the dock** (`install -r treadmill-home.apk`): the overlay appop and the
  accessibility enablement are cleared. Re-do **steps 3 and 4**.
- **IP changes:** the console's IP is a DHCP lease; if it moves, update `$DEV`. Consider
  a DHCP reservation in your router to pin it.
- **Safety for belt-motion testing:** keep the hardware safety key reachable the first time STRIDE
  drives the belt after a rebuild (the STOP path is proven, but there's no reason not to).
- **Never** send FitPro `Update(9)` / `EnterBootloader(56)` frames to the board — they can brick it.
  Nothing in this setup does; this is only a caution if you ever poke the board with other tools.

---

## What this touches (and what it doesn't)

Everything here is adb-level: package enable/disable states, the HOME preference, a few Settings
values, one appop, one accessibility toggle, and app installs. **No firmware, bootloader, `/system`,
or control-board writes** are involved — which is exactly why `RESTORE-TO-STOCK.md` can put it all
back.
