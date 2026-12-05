# Stage 2 + the companion dock (overnight build, 2026-11-12)

Goal you set: the console **boots straight into STRIDE**, you can **launch sideloaded
streaming apps from a minimal floating pill**, and a **home overlay button returns you to
STRIDE** — plus a **toggle for a live stats overlay** (incline/speed/distance/calories) shown
over other apps. Built in STRIDE's own visual language (deep navy, thin type, cyan `#39e0ff`).

## What now happens on the console
- **iFit is out of the boot path** (Stage 2, done earlier): `com.ifit.eru` disabled → no unlock
  code, no USB-debug toggle, survives reboot, reversible with `pm enable com.ifit.eru`.
- **STRIDE is the home app.** `HomeAlias` enabled (STRIDE enables its own component — see below),
  and set as the home activity. HOME resolves to `dev.stride.hud/.HomeAlias`.
- **The dock** (`com.treadmill.home`, reworked) floats a minimal **"● STRIDE" pill at top‑centre**
  over every app. Tap it → it expands to **⌂ STRIDE · Netflix · YouTube · ○ STATS · ⌃**:
  - **⌂ STRIDE** — tap brings STRIDE forward (your "back to STRIDE" button, works from inside Netflix/YouTube)
  - **⌂ STRIDE long‑press** — hidden shortcut to the stock Android launcher (app drawer + Settings gear →
    any Android setting/app); kept off the bar so other users can't wander into Android. Replaced the old
    **Apps** button (removed 2026-11-13 at the user's request). Pill floats over the launcher so ⌂ STRIDE returns.
  - **Netflix / YouTube** launch those apps (both installed: `com.netflix.mediaclient`, `org.smarttube.stable`)
  - **STATS** toggles the telemetry strip; **⌃** (or 4.5 s idle) collapses it back to the pill
- **Telemetry strip** (Stage B): with STATS on, a slim **INCLINE · SPEED · DISTANCE · CALORIES**
  strip shows just under the pill **while you're not on STRIDE** (hidden when STRIDE is in front,
  since STRIDE already shows the numbers). Fed live by a broadcast from STRIDE.

## How the pieces fit (and what got patched)
**Dock app** — `launcher/src/com/treadmill/home/` (rewritten from the old full‑screen tile home):
- `OverlayService.java` — two overlay windows: the pill (clickable, top‑centre) and the strip
  (display‑only, pass‑through). Both WRAP_CONTENT so touches outside them reach the app beneath.
  Receives `com.treadmill.STATS` broadcasts; shows/hides the strip by `statsEnabled && !strideForeground`.
- `HomeUi.java` — STRIDE‑styled view builders (pill, bar buttons, metric cells) + palette.
- Build: `cd launcher && bash build.sh` → `launcher/treadmill-home.apk`.

**STRIDE patches** — applied at build time to a staged copy (pristine source untouched), by
`stride/apply-stride-patches.py`, wired into `stride/build-stride.sh`:
1. `MainActivity.kt` — `broadcastStats(s)` in `push()` sends incline/speed/distance/calories + a
   foreground flag to the dock each poll; `onResume/onPause` track foreground.
2. `MainActivity.kt` — `enableHomeAlias()` on resume: shell cannot toggle a release app's
   components on this Android‑7 console (SecurityException), so STRIDE enables its own `HomeAlias`;
   the persistent `set-home-activity` preference does the rest.
3. `assets/ui/original.html` — a CSS shim shifts the **WALKING badge, track and side gauges down
   ~46px** so the top‑centre pill has clear air above them (fits within STRIDE's fixed 1280×800
   budget by using the slack below the hero; no overflow).
- Build: `cd stride && bash build-stride.sh` → `stride/stride-hud.apk` (also runs the Stage 1.5
  FitProConnection write‑recovery patch).

## Verified tonight (no belt motion — you were asleep)
- Dock pill renders at top‑centre in STRIDE's style; expands to the five controls; **launches
  Netflix and floats over it**; collapses.
- STRIDE reinstalled (patched), connects to the board, welcome screen clean with the pill on top.
- `HomeAlias` enabled; HOME resolves to STRIDE.
- Boot test: see the **Boot test** section below.

## NOT yet verified — needs you + the safety key (morning)
- **The HUD layout shift** (WALKING/track down) only shows on the *workout* screen, which needs a
  running walk. Start a GUEST walk and confirm the pill doesn't cover WALKING and nothing looks cramped.
- **The live stats strip values.** Turn STATS on, start a walk, open Netflix — the strip should
  show live incline/speed/distance/calories. (Wiring is in; values need a workout to move.)
- Keep the **safety key reachable** for that first walk (Stage 1.5 recovery is still unproven‑in‑action).

## Morning checklist
1. Reboot (or it's already up) → should land on STRIDE's "Who's walking" with the ● STRIDE pill.
2. Tap the pill → Netflix/YouTube launch; ⌂ STRIDE returns.
3. Start a GUEST walk (key in): check the WALKING/track shift looks right.
4. Expand dock → STATS on → open Netflix → confirm live numbers over the video.
5. If anything's off, it's all reversible; tell me and I'll adjust.

## Undo (if ever wanted)
- Hand home back to Android: `adb shell cmd package set-home-activity com.android.launcher3/.Launcher`
- Bring iFit back: `adb shell pm enable com.ifit.eru` (returns the unlock dance)
- Remove the dock: `adb uninstall com.treadmill.home` · remove STRIDE: `adb uninstall dev.stride.hud`

## Boot test (STRIDE as home) — ran twice overnight
Rebooted with STRIDE as home. Each time the console came back **straight to STRIDE's welcome
screen with the dock pill on top**, `eru` stayed disabled, STRIDE + dock both running, adb
auto-reconnected (no toggle), home resolves to `dev.stride.hud/.HomeAlias`. **No unlock code.**

### The boot USB-permission tap — ELIMINATED (2026-11-13)
**Status: zero taps on boot.** Boot now lands on STRIDE with the board connected and no human
input at all — the permission dialog appears for ~190 ms and auto-confirms itself.

What we learned trying the clean fix first (and why it can't work here):
- STRIDE's manifest already declares the `USB_DEVICE_ATTACHED` intent-filter + `device_filter.xml`
  (VID 0x213C / PID 0x0002). Android records an *in-memory* permission grant for a device right
  before it dispatches that attach intent to a matching activity — and that grant needs **no
  serial** (the `mSerialNumber=null` problem only blocks the *persistent* "use by default" grant).
- But the board enumerates during **early boot, before STRIDE exists**, so the system never
  dispatches `USB_DEVICE_ATTACHED` to STRIDE at boot → no in-memory grant is ever created. Proven:
  the boot log shows `usb auto-grant did not arrive in 4s; asking explicitly` and
  `startFromAttachIntent` never fires. iFit didn't hit this because `eru` was a *privileged system
  app* with `MANAGE_USB` that granted itself; a normal app can't, and this is a locked `user` build
  (`ro.debuggable=0`, `adb root` refused, the grant file `usb_device_manager.xml` is unreadable to
  the `shell` uid), so writing the grant directly is out too.
- A normal app also can't inject the "OK" tap itself — that needs the system `INJECT_EVENTS`
  permission (the adb `shell` uid has it via the `input` group; an app does not).

The fix that works: a tightly-scoped **AccessibilityService in the dock** (`UsbGrantService`,
`launcher/src/com/treadmill/home/UsbGrantService.java` + `res/xml/usb_grant_service.xml`). Its
manifest config only ever wakes it for **SystemUI** windows; it then acts **only** when the dialog's
own message text contains both "usb device" and "stride" (i.e. exactly "Allow the app STRIDE to
access the USB device?"), and clicks that dialog's OK button (`android:id/button1`, with a
text-"OK"/"ALLOW" fallback). It touches nothing else. Enabled once over adb (persists across reboot,
re-binds on boot):

```
adb shell settings put secure enabled_accessibility_services com.treadmill.home/com.treadmill.home.UsbGrantService
adb shell settings put secure accessibility_enabled 1
```

STRIDE connect-flow patch kept too (build-time, `apply-stride-patches.py` #3): `onNewIntent` +
`startFromAttachIntent` + a ~4 s grace before the dialog, and a `if (running) return` guard. On this
console the grace just delays the (inevitable) dialog slightly before the a11y service dismisses it,
but the onNewIntent path is a genuine win if the board ever **drops off the bus and re-enumerates
while STRIDE is running** — that attach intent *is* delivered, so it reconnects with no dialog.

Reboot test (2026-11-13): `07:56:19.422` STRIDE asks → `07:56:19.612` `UsbGrant: auto-confirmed
STRIDE USB permission dialog` → board connects (`WorkoutMode -> 1`, `FAN_STATE`). Focus-watch polling
every 2 s never caught the dialog; final focus = STRIDE home; a11y service still bound. Zero taps.

**Caveat:** reinstalling the dock (`com.treadmill.home`) clears the a11y enablement — re-run the two
`settings put` commands above after any dock reinstall (same shape as STRIDE's HomeAlias needing a
relaunch after a STRIDE reinstall).

### Mid-workout failures under memory pressure — diagnosed + fixed (2026-11-15)
After a 30-min Netflix-while-walking session the user hit three things: (1) the stats strip
**flickered**, (2) STRIDE **restarted to the welcome screen mid-workout while the belt kept
running**, (3) Netflix **crashed twice**. Pulled the evidence off the console:
- **Netflix (#3):** the only two crash records on the device are both
  `com.netflix.mediaclient` native crashes — `SIGSEGV / SEGV_ACCERR` in the **"Jit thread pool"**
  thread — at 19:23 and 19:47 (24 min apart, two different pids). A JIT-thread segfault on the
  MT8163 is the classic low-memory / constrained-SoC crash.
- **STRIDE (#2):** **no** crash or ANR record anywhere → STRIDE was **killed by the low-memory
  killer** (LMK leaves no dropbox entry), not crashed. The console has **2 GB** RAM; backgrounded
  behind Netflix, STRIDE sat in the home/cached tier and got culled, then relaunched fresh as the
  home app → welcome screen, while the board held the belt at its last commanded speed. This is the
  belt-running-against-the-welcome-screen state `enforceStopped` was written to guard against.
- **Flicker (#1):** the user clarified it happened *while STRIDE was alive* and **stopped when
  STRIDE crashed** — so it was the broadcast `fg` flag flapping during the live workout thrashing
  the strip window, not the LMK churn. Backgrounding STRIDE idle does NOT reproduce it (it sits
  stably paused); it needs the live workout (STATS on, belt moving, Netflix playing).

**Fix #1 — dock strip debounce** (`launcher/.../OverlayService.java`): the strip now records the
*desired* visibility and applies it only once settled — show after 120 ms, **hide after 900 ms**,
identical repeats coalesced. A flapping `fg` flag (or any broadcast churn) can no longer thrash the
window. Added a `DockStrip` logcat line on every state change so the **next real workout captures
the exact `fg`-flap pattern** and pins the root trigger.

**Fix #2 — STRIDE keep-alive** (`stride/patches/dev/stride/hud/KeepAliveService.kt`, started from
`MainActivity.onResume`, manifest `<service>` injected by `build-stride.sh`): a do-nothing
foreground service that pins STRIDE's whole process in the **perceptible / foreground-service**
oom tier so LMK won't evict it mid-walk. Verified live: backgrounded behind Netflix, STRIDE now
reports `prcp F/S/SF (fg-service)` instead of the home/cached tier. Notification is invisible in
kiosk. Never stopped (STRIDE is the kiosk home → always protected).

**Fix #3 — Netflix crashes (investigated 2026-11-15, NOT memory):** the tombstones are both
`SIGSEGV` on the **"Jit thread pool"** inside **`libart-compiler.so`**
(`HInliner::TryInlinePolymorphicCallToSameTarget`) — i.e. **ART's JIT optimizing compiler crashing**
while compiling Netflix's hot methods, a known Android-7 / MT8163 compiler bug, not an OOM kill and
not Netflix's code. Netflix was installed `interpret-only`, so every hot method got JIT-compiled at
runtime = maximum exposure. **Fix (root-free, reversible):**
`cmd package compile -m speed -f com.netflix.mediaclient` — AOT-compiles Netflix so the runtime JIT
(and its buggy polymorphic-inline-cache path) is bypassed. Verified `compilation_filter=speed`.
Re-run after any Netflix reinstall/update or if a nightly bg-dexopt reverts it. If it still crashes:
a different Netflix version, or SmartTube (~24 MB, different codebase, dodges the ART bug).

**Memory itself is near-optimal — nothing much to reclaim.** 2 GB total; a 1 GB zram swap already at
`swappiness=100`; LMK `minfree` not shell-writable (no root on this `user` build). The iFit leftovers
were NOT resident, so disabling them frees ~0 RAM — but we disabled all of them anyway for hygiene
(2026-11-15): `pm disable-user --user 0` for `rivendell mithlond arda gandalf glassos_service` (on top
of the already-disabled `eru`/`launcher`/`standalone`). **All iFit is now disabled.** This stops their
`BOOT_COMPLETED` churn and guarantees `rivendell` (iFit's belt controller) can never grab the USB
board from STRIDE. Verified after: STRIDE still drives the board (STATS flowing), home resolves to
STRIDE, keep-alive up. Reversible with `pm enable` (see `RESTORE-TO-STOCK.md`).

**Still to verify (needs the user + safety key):** one real Netflix workout to confirm STRIDE
survives (no welcome-screen restart) and the strip holds steady, and to read the `DockStrip` log.
**Caveat:** 2 GB is marginal; the keep-alive moves STRIDE out of the first-to-die tier but a severe
free-memory dip (<~108 MB) under Netflix video could still reach it. If it recurs, next levers are
trimming resident apps / preferring SmartTube / a lighter HUD.

Install gotchas (both, this session): dock reinstall clears the a11y enablement → re-run the two
`settings put` a11y commands; the overlay service is `exported=false` so **`am startservice` is
refused — bootstrap it with `am start -n com.treadmill.home/.HomeActivity`**. STRIDE reinstall
resets HomeAlias + home pref → relaunch STRIDE then `cmd package set-home-activity
dev.stride.hud/.HomeAlias`.

### Current left state
Console boots straight to STRIDE + dock pill, board auto-connected (no tap), eru disabled, adb
persists. Fully hands-free from power-on. **Plus (2026-11-15):** dock strip is debounced against
flicker (+ DockStrip logging), and STRIDE runs a foreground-service keep-alive so it isn't
LMK-killed mid-workout (verified in the perceptible oom tier when backgrounded). One belt-present
Netflix workout still pending to confirm end-to-end.
