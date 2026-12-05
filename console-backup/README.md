# Console backup — NordicTrack Commercial 1750 (Gen 5, GlassOS)

Captured 2026-11-11 via ADB over Wi-Fi (no root available, so this is **not** a
re-flashable partition image — see "Recovery" below).

## What's here

- `apks/` — exact base.apk for every iFit package currently installed
  (gitignored; ~520 MB). Lets us reinstall the **exact** versions if one gets
  uninstalled or corrupted.
- `state/` — text snapshot of the console's configuration:
  - `all-packages.txt` — every package + its apk path
  - `disabled-packages.txt` — packages disabled **as found** (baseline):
    `com.ifit.launcher`, `com.ifit.standalone` were ALREADY disabled before we
    touched anything. Anything beyond these two that appears disabled later was
    changed by us.
  - `enabled-packages.txt`, `default-launcher.txt` (baseline HOME =
    `com.android.launcher3`), `device-admins.txt`, `settings-*.txt`, `getprop.txt`

## Architecture notes (as found)

- iFit home screen UI = `com.ifit.mithlond` (DashboardComposeActivity), launched
  on top of the stock launcher. It is NOT the HOME app.
- `com.ifit.eru` = enforcer/admin; draws a SYSTEM_ALERT_WINDOW overlay, re-enables
  disabled iFit apps, re-locks ADB after reboot. The thing that fights changes.
- `com.ifit.gandalf` has a live MainActivity on this Gen 5 — part of active UI,
  NOT safe to blindly disable (differs from Gen 6 guidance).
- `com.ifit.rivendell` + `com.ifit.glassos_service` = motor/hardware path. DO NOT TOUCH.
- Belt-control gRPC (port 54321) is NOT open while idle.

## Restore (undo our changes)

Run `restore-stock.ps1` (re-enables everything, resets HOME to stock, reinstalls
any missing iFit APK). This reverses software changes we make.

## Recovery (nuclear option, if the console won't boot/behave)

Factory reset from the console's own recovery restores NordicTrack's software.
On Gen 5 this is the only true "flash back to factory" path (no root = no image
backup). It is less proven on Gen 5 than Gen 6 — treat as a real but not
guaranteed net. Steps: pull safety key, power off at the wall, enter recovery
via the console's reset procedure.
