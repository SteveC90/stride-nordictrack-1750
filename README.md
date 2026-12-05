# Treadmill console takeover — STRIDE on a NordicTrack 1750

Replaces the locked **iFit / GlassOS** software on a **NordicTrack Commercial 1750 (Gen-5
console, Android 7.0)** with an open treadmill HUD and a custom overlay dock, so the machine
boots straight into a clean, self-controlled interface — **fully hands-free, and fully reversible.**

## The problem this solves

Out of the box, the console boots into iFit and locks you out of Android. Reaching the OS meant a
privileged unlock-code dance (10 taps → wait → 10 taps → a response code) **and** re-enabling USB
debugging **on every single reboot**, because iFit's watchdog (`com.ifit.eru`) re-enables iFit and
re-locks adb at each boot. The console is otherwise a capable Android tablet wired to the treadmill's
control board.

This project turns it into exactly that: it boots directly to **STRIDE** — an open-source HUD
([keranm/strideApp](https://github.com/keranm/strideApp)) that talks to the treadmill's FitPro
control board natively (belt speed, incline, distance, calories, FTMS) — with a minimal floating dock
for launching streaming apps and overlaying live stats on top of them. No code entry, no USB-debug
toggle, no permission tap. And because nothing touches the firmware, bootloader, or control board, a
single doc puts it all back to stock.

## Screenshots

**STRIDE as the home screen** — boots straight here; the minimal `● STRIDE` pill floats at
top-center over everything.

![STRIDE home screen with the floating dock pill](screenshots/01-stride-home.png)

**The dock, expanded** — tap the pill and it opens to `⌂ STRIDE · Netflix · YouTube · STATS · ⌃`.
`⌂ STRIDE` jumps back to the HUD from anywhere, and `STATS` toggles the telemetry overlay. A
**long-press on `⌂ STRIDE`** is a hidden shortcut to the stock Android launcher — kept off the bar so
other users don't wander off into Android.

![The expanded dock menu](screenshots/02-dock-expanded.png)

**Live stats overlay** — with `STATS` on, a slim incline / speed / distance / calories strip floats
over whatever else you're using (the app behind it is blurred here) — fed live from STRIDE. It hides itself when
STRIDE is in front, since the HUD already shows the numbers.

![The stats overlay floating over another app](screenshots/03-stats-overlay.png)

**Who's walking, then how** — each person keeps their own history and race plan. `PROGRESS` on the
second screen opens that person's record.

![The profile picker](screenshots/04-who-walks.png)
![Casual, Guided or Train, with the Progress button](screenshots/05-mode-picker.png)

**A race plan** — today's run with its stretches drawn out. After a run that felt too hard or too
easy, the note at the bottom says how far the paces have moved.

![Plan home showing the next run](screenshots/06-plan-home.png)

**A training run** — the belt follows the plan. Before each change of pace the console counts down,
beeps, and says which way the belt is going.

![A training run in progress](screenshots/07-training-run.png)
![The countdown before a pace change](screenshots/08-pace-change-cue.png)

**How did that feel?** — asked once after a plan run that counted. The answer nudges the paces of
the runs still ahead, and the summary says what moved.

![The summary asking how the run felt](screenshots/09-summary-how-did-that-feel.png)
![The summary after answering "too hard"](screenshots/10-summary-paces-retuned.png)

**Progress** — totals, the last eight weeks, bests and every recorded workout, per person.

![The progress screen](screenshots/11-progress.png)

**Coach settings** — the voice and the distance marks can each be turned off.

![Coach settings](screenshots/12-coach-settings.png)

## What it does

- **Boots straight to STRIDE** — the HUD is the console's home app; it comes back after reboot, after
  being dismissed, or after being killed.
- **Drives the treadmill natively** — STRIDE reads/writes the FitPro board over USB-HID (speed,
  incline, distance, calories; broadcasts FTMS so apps/watches can read it). Real limits read from the
  board: 0.8–19.31 km/h, −3…+15% incline.
- **Floating dock** — a top-center pill expands to launch **Netflix** and **YouTube** (SmartTube),
  toggle the **stats overlay**, and jump **back to STRIDE** from inside any app. A hidden **long-press
  on ⌂ STRIDE** reaches the stock Android launcher (and from there, Settings) — no visible button for
  others to stumble into.
- **Race training, progress and a voice** — a per-profile race plan whose paces adjust to how each
  run felt, a progress screen (weekly distance, pace trend, bests, recent workouts), and spoken
  cues from recordings in the APK: distance marks, coach lines, and "Speeding up. Fast." before
  the belt changes pace on a training run.
- **Nothing leaves the console** — upstream STRIDE's Home Assistant / MQTT link (and the phone-fed
  routes that rode on it) is removed in this fork. The app holds no network permission.
- **Stats-while-streaming** — the incline/speed/distance/calories strip overlays other apps on demand.
- **Hands-free from power-on** — no unlock code, no USB-debug toggle, and no USB-permission tap
  (see below). adb-over-Wi-Fi persists for maintenance.
- **Fully reversible** — everything is adb-level; [`RESTORE-TO-STOCK.md`](RESTORE-TO-STOCK.md) returns
  the console to stock iFit with no hardware reset.

## How it works

- **STRIDE is the HOME app.** It self-enables its own `HomeAlias` on resume (the shell can't toggle a
  release app's components on this Android-7 build), and the home preference is pinned to it.
- **iFit's boot watchdog is neutralized.** `com.ifit.eru` is disabled, so iFit stays out of the boot
  path and adb stays unlocked — reversibly (`pm enable com.ifit.eru`).
- **The dock** (`com.treadmill.home`) is a system-overlay app: a pill + stats strip drawn over
  everything, fed by a broadcast from STRIDE. It is *not* the launcher — it floats over STRIDE and the
  streaming apps.
- **The boot USB-permission dialog is auto-confirmed.** The board enumerates before STRIDE exists at
  boot, so Android never grants USB access silently, and the board reports no serial (so no persistent
  grant can be saved) — and this is a locked `user` build with no root. A tightly-scoped
  **AccessibilityService** in the dock (`UsbGrantService`) clicks OK on *only* that one SystemUI dialog
  (~190 ms), with zero taps from you.
- **STRIDE is built from our own fork**, vendored in `stride/app/` as a git subtree of
  [keranm/strideApp](https://github.com/keranm/strideApp). Our changes are ordinary source edits there:
  the dock telemetry broadcast, the HomeAlias self-enable, a HUD layout shim, a USB connect-flow
  improvement, the FitPro write-recovery fix and the keep-alive service.

## Repository layout

| Path | What's in it |
|---|---|
| `stride/` | STRIDE (`dev.stride.hud`) build pipeline (`build-stride.sh`) and the stage write-ups below |
| `stride/app/` | Our fork of the STRIDE source (git subtree of keranm/strideApp, Apache-2.0) |
| `launcher/` | The companion dock (`com.treadmill.home`): overlay pill + stats strip, `UsbGrantService`, manual `build.sh` |
| `console-backup/` | Captured stock device state + a restore helper |
| `REBUILD-FROM-FACTORY.md` | Re-apply this whole setup to a factory console, step by step |
| `RESTORE-TO-STOCK.md` | Revert everything back to stock iFit (no hardware reset) |

### Training mode

A third tile beside Casual and Guided. Answer five questions (race, target, plan length, runs a
week, where you are now) and STRIDE builds a multi-week plan per profile, runs each workout with
the belt following the plan's pace (three-second countdown, cancellable), and ticks it off. See
[`stride/TRAINING-SPEC.md`](stride/TRAINING-SPEC.md). Plan logic is tested off the treadmill with
`bash stride/training-test/run.sh`.

### Deeper docs

- [`stride/README.md`](stride/README.md) — STRIDE build overview
- [`stride/PROBE-RESULTS.md`](stride/PROBE-RESULTS.md) — board/USB probe findings
- [`stride/STAGE1-BUILD.md`](stride/STAGE1-BUILD.md) — building STRIDE for Android 7
- [`stride/FIRST-RUN-RESULTS.md`](stride/FIRST-RUN-RESULTS.md) — first on-console run
- [`stride/STAGE1.5-PATCH.md`](stride/STAGE1.5-PATCH.md) — belt-STOP / write-recovery patch
- [`stride/STAGE2-DOCK.md`](stride/STAGE2-DOCK.md) — the takeover + the dock + the USB auto-confirm

## Build & install

The APKs build with a manual aapt2 / javac / kotlinc / d8 / apksigner pipeline — no Android Studio:

```bash
cd stride   && bash build-stride.sh     # -> stride/out/stride-hud.apk
cd launcher && bash build.sh            # -> launcher/treadmill-home.apk
```

Built/signed APKs are git-ignored (keep your own copies). The full device-side setup — from a factory
console to the hands-free result — is in [`REBUILD-FROM-FACTORY.md`](REBUILD-FROM-FACTORY.md).

## Notes & credits

- **STRIDE** is [keranm/strideApp](https://github.com/keranm/strideApp) — an open-source treadmill
  HUD, Apache-2.0. A modified copy lives in `stride/app/` with its `LICENSE` and `NOTICE`.
- **Hardware caution:** the FitPro control board is driven read-mostly; certain firmware commands
  (`Update` / `EnterBootloader`) can brick the board and are never sent. When testing belt motion,
  keep the hardware safety key reachable.
- This is a personal project for one specific console. Nothing here modifies firmware, the bootloader,
  `/system`, or the control board — only package states, a home preference, a few settings, one appop,
  one accessibility toggle, and app installs.

## License

Apache License 2.0 — see [`LICENSE`](LICENSE). The vendored STRIDE code in `stride/app/` keeps its own
[`LICENSE`](stride/app/LICENSE) and [`NOTICE`](stride/app/NOTICE). Not affiliated with or endorsed by
iFit or NordicTrack.
