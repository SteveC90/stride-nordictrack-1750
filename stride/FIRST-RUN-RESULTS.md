# Stage 1 first run on the console — results (2026-11-12)

Installed the minSdk-24 `stride-hud.apk` on the Gen 5 console and ran it once with the
safety key pulled, then walked the belt briefly. **STRIDE natively drives this board.**
Trial install was uninstalled and the console rebooted afterward to restore iFit.

## What worked (confirmed live)
- Install + launch on Android 7; HTML UI ("original" theme) loaded from `assets/ui/` (the
  forward-slash asset packaging fix held). Log: `ui: original (available: original, ember, cluster, daylight, pacer)`.
- Board connect + handshake: `unlock: identity read, mlv=83 -> done`.
- **Board limits read live: `0.8..19.31 km/h, -3.0..15.0 %`** (~12 mph, −3%..+15% — 1750 spec).
- Drove **speed**: `workout chosen — warming up to 2.0 km/h` → `board WorkoutMode -> 2 (running)`
  → `ramp complete at 2.0 km/h`. Belt physically moved; odometer advanced (DISTANCE ticked up).
- Drove **incline**: 0% → 3.0% physically (deck tilted).
- **FTMS Bluetooth** published + advertising as a treadmill (Zwift-ready).
- Correct safety-key handling: `board WorkoutMode -> 8 (safetyKeyOut)` → STRIDE shows
  "Safety key removed · Insert the key to activate" and will not move the belt until re-clipped.

## Gen 5 firmware differences found (vs the author's Gen 6)
1. **Sleep timer**: `board will not report SLEEP_TIMER_STATE (length:5!=6)` — handled gracefully.
2. **Speed read-back**: the board's ActualKph response is a **7-byte** frame where STRIDE's Gen 6
   expects 9 → `speed probe: ActualKph reads 0 while the belt is moving`, each device rejected
   `(length:7!=9)`. STRIDE falls back to estimating belt speed from the odometer (works; DISTANCE
   tracked correctly). Raw frames seen:
   - dev 4 (treadmill): `04 07 02 02 00 00 0F ...`
   - dev 65/0x41 (speed): `41 07 02 02 00 00 4C ...`
   A Gen-5 patch could accept the 7-byte form to get true belt speed instead of an estimate.

## The blocker for daily use: USB write-endpoint wedge (SAFETY-RELEVANT)
After several rapid INCLINE taps, the board's USB **OUT (write) endpoint wedged**. STRIDE then
logged a continuous wall of:
```
write failed: 04 17 02 0D 00 00 00 00 00 00 00 00 00 00 00 00 04 01 03 63 34 13 DC
```
(devid 04 treadmill, len 0x17, cmd 02 ReadWriteData — a combined speed/incline target write.)
Reads recovered and STRIDE even re-handshook (`board is answering again on device 4` → re-unlock),
but **writes stayed failing**, so no further command — including STOP — could reach the board.
The belt kept running at its last good command (~2.6 km/h, incline stuck at 3%).

**Stopped safely with the hardware safety key** (motor cut, independent of USB/software). This is
exactly why the key is pulled/within reach for these runs.

### Why it matters
STRIDE's on-screen STOP uses the same write path, so a wedged endpoint means the software STOP is
unreliable. The safety key always works, but STRIDE's own STOP must be dependable before anyone
walks on this for real. **Do not treat STRIDE as usable for actual workouts until this is fixed.**

### Stage 1.5 fix (before any further belt use)
- On write failure: don't spin retrying the same frame. **Clear the endpoint halt**
  (`UsbDeviceConnection` → reopen / `releaseInterface`+`claimInterface`, or a control-transfer
  CLEAR_FEATURE(ENDPOINT_HALT) on EP 0x02) and re-establish before continuing.
- **Coalesce / rate-limit** incline (and speed) commands so a tap burst can't queue a storm of
  writes that wedges the OUT endpoint.
- Re-test with the same key-out → key-in → walk procedure; confirm software STOP works mid-run
  by deliberately bursting commands.
- Consider upstreaming to keranm/strideApp (Apache-2.0); it's a general robustness improvement.

## State after this run
STRIDE uninstalled; console rebooted (fresh USB enumeration clears the wedge); iFit + Treadmill
Home restored; user reinserts the safety key for normal use. `stride-hud.apk` + `build-stride.sh`
remain in this dir for the next build/test cycle.
