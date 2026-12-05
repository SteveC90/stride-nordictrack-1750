# Restore the treadmill console to stock (iFit), without a hardware reset

This undoes everything we did to the **NordicTrack Commercial 1750 Gen-5 console** and hands it
back to iFit/GlassOS exactly as it shipped — all over adb, no factory/hardware reset.

**Why this is safe and complete:** we never flashed firmware or touched the control board. Every
change was one of: a package enabled/disabled state, the HOME preference, a couple of Settings
values, an appop, an accessibility toggle, or an app we installed. All of it is listed below and all
of it is reversible from adb. (A full capture of the original state is also in `console-backup/`.)

> The companion doc — rebuilding our setup from a factory console — is **`REBUILD-FROM-FACTORY.md`**.

---

## Before you start

- A PC with **`adb`** on PATH (Android platform-tools). The console talks adb over Wi-Fi.
- The console reachable over ADB at **`<console-ip>:5555`**. Find its IP in your router's app or the
  console's Wi-Fi settings, and substitute it below.
- Set a shell variable so the commands paste cleanly:

```bash
DEV=<console-ip>:5555
adb connect $DEV
adb -s $DEV get-state      # should print: device
```

**If adb does NOT connect** (e.g. you already partly reverted and the console booted back into
iFit with adb locked): get into Android with the **privileged unlock code** you normally use — the
10-tap → wait → 10-tap → response-code dance on the iFit welcome screen — then re-enable
**Developer options → USB debugging**, and `adb connect $DEV` again. Do all the steps below while
adb is still working; the very last reboot is what returns you to the locked stock behavior.

---

## The order that matters

Do steps 1–5 **while adb still works**. Step 6 (the reboot) is what actually drops you back into
stock iFit, where adb is locked again — so leave it for last.

### 1. Turn off the USB-dialog auto-confirm (accessibility service)

```bash
adb -s $DEV shell settings put secure enabled_accessibility_services ""
adb -s $DEV shell settings put secure accessibility_enabled 0
```

### 2. Re-enable the iFit packages we disabled

**All eight** iFit packages are disabled (as of 2026-11-15). `eru` is the boot watchdog, `launcher`
is iFit's home app, `standalone` is the welcome screen; the other five (`rivendell` = belt control,
`mithlond` = iFit home UI, `arda`, `gandalf`, `glassos_service`) are iFit's app/UI stack:

```bash
for p in eru launcher standalone rivendell mithlond arda gandalf glassos_service; do
  adb -s $DEV shell pm enable com.ifit.$p
done
```

### 3. Hand HOME back to iFit

```bash
adb -s $DEV shell cmd package set-home-activity com.ifit.launcher/.MainActivity
# verify:
adb -s $DEV shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN
#   -> should now print: com.ifit.launcher/.MainActivity
```

### 4. Remove the apps we installed

```bash
adb -s $DEV shell pm uninstall dev.stride.hud      # STRIDE (also removes its HomeAlias)
adb -s $DEV shell pm uninstall com.treadmill.home  # the dock (overlay + UsbGrantService)
```

Optional — the sideloaded streaming apps (only if you want a truly stock app list):

```bash
adb -s $DEV shell pm uninstall com.netflix.mediaclient
adb -s $DEV shell pm uninstall org.smarttube.stable
```

Uninstalling the dock removes its overlay appop and accessibility service automatically, so there's
nothing extra to clean up there.

### 5. (Optional) Revert the adb-persistence tweaks

You usually **don't need this** — once `eru` is back, it re-locks adb on boot by itself, which is
the stock behavior. Do it only if you want to zero out the values we set:

```bash
adb -s $DEV shell settings put global stay_on_while_plugged_in 0
adb -s $DEV shell settings put global adb_enabled 0
adb -s $DEV shell settings put global development_settings_enabled 0
# persist.adb.tcp.port clears on the reboot once eru controls boot; to blank it now:
adb -s $DEV shell setprop persist.adb.tcp.port ""
```

> ⚠️ Turning `adb_enabled` off **ends your remote access immediately**. Only run step 5 after steps
> 1–4 are done and verified, or skip it and let the reboot in step 6 lock adb the stock way.

### 6. Reboot into stock

```bash
adb -s $DEV reboot
```

The console should come back booting into **iFit**, just like new. From here on, getting into
Android again requires the privileged unlock code (the stock escape hatch) — exactly as it was
before we started.

---

## Verify you're back to stock

Before the final reboot (while adb still works), you can confirm:

```bash
adb -s $DEV shell cmd package list packages -d        # should NOT list any com.ifit.* now
adb -s $DEV shell pm list packages | grep -E "stride|treadmill"   # should print nothing
adb -s $DEV shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN
                                                       # -> com.ifit.launcher/.MainActivity
adb -s $DEV shell settings get secure enabled_accessibility_services   # -> null / empty
```

After the reboot: the console boots to the iFit experience and asks for the unlock code to reach
Android. That's stock.

---

## Quick reference — everything we changed (and its undo)

| What we changed | Undo (above) |
|---|---|
| `com.ifit.eru` disabled (boot watchdog) | `pm enable com.ifit.eru` (step 2) |
| `com.ifit.launcher` disabled (iFit home) | `pm enable com.ifit.launcher` (step 2) |
| `com.ifit.standalone` disabled (iFit app) | `pm enable com.ifit.standalone` (step 2) |
| `com.ifit.{rivendell,mithlond,arda,gandalf,glassos_service}` disabled (2026-11-15) | `pm enable com.ifit.<pkg>` (step 2) |
| Netflix AOT-compiled to `speed` (JIT-crash fix) | harmless; auto-removed if Netflix is uninstalled, else `cmd package compile --reset -f com.netflix.mediaclient` |
| HOME → `dev.stride.hud/.HomeAlias` | `set-home-activity com.ifit.launcher/.MainActivity` (step 3) |
| Installed STRIDE `dev.stride.hud` | `pm uninstall dev.stride.hud` (step 4) |
| Installed dock `com.treadmill.home` | `pm uninstall com.treadmill.home` (step 4) |
| Dock overlay appop `SYSTEM_ALERT_WINDOW: allow` | removed with the dock uninstall (step 4) |
| Accessibility svc `UsbGrantService` enabled | cleared in step 1 (and removed with the dock) |
| Sideloaded Netflix / SmartTube | optional `pm uninstall` (step 4) |
| adb persistence (`adb_enabled`, `development_settings_enabled`, `stay_on_while_plugged_in=7`, `persist.adb.tcp.port=5555`) | optional step 5; otherwise `eru` re-locks adb on boot |

Nothing else was modified. No firmware, no bootloader, no control-board writes, no changes under
`/system`.
