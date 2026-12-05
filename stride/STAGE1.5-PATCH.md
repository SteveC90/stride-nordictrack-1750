# Stage 1.5 — write-endpoint recovery patch (2026-11-12)

**Status: BUILT + re-tested on the console (2026-11-12).** Software STOP confirmed working
(belt eased to a controlled halt on command, `WorkoutMode -> 3 pause`, no write failures). The
specific wedge **did not reproduce** — not under hand-tapping, nor under an adb-driven 28-tap
machine-speed incline hammer — so the recovery path (`clearHalt`/`reopen`) was **not observed
firing**. The fix is therefore defensive/unproven-in-action rather than demonstrated. The wedge
looks intermittent and board-state-dependent; keep the safety key within reach during early real
use until the recovery has been seen to fire (or the wedge recurs and self-heals). See the re-test
notes at the bottom of this file.

## The bug it fixes
First on-console run (`FIRST-RUN-RESULTS.md`): a burst of INCLINE taps halted the board's USB
interrupt **OUT** endpoint. The stock `FitProConnection.exchange()` logged `write failed` and
returned, and the poll loop (`MainActivity.pollLoop`, which keeps `pendingWrite` until a frame
lands) retried the same frame on the still-halted pipe **forever**. Result: no command — including
the on-screen **STOP** — could reach the board. The belt kept running; we stopped it with the
hardware safety key. Safety-relevant: STRIDE's software STOP must be dependable.

## The fix (one file: `patches/dev/stride/hud/FitProConnection.kt`)
`exchange()` now recovers a stalled pipe instead of giving up:
1. Write fails → **`CLEAR_FEATURE(ENDPOINT_HALT)`** on the OUT (and IN) endpoint
   (`controlTransfer(0x02, 0x01, 0x00, endpointAddress, …)`) → retry the write.
2. Still failing → **reopen** the device (`close()` + `open()`; the session's USB permission
   still holds, so no new prompt) → retry once more.
3. Only then give up for this cycle (logs `write failed (unrecovered)`).
New log lines to watch for: `write stalled, recovering`, `clearHalt ep=0x02 -> …`,
`write pipe recovered` (and `reopen ok` / `reopen failed` if it escalates).

Because the poll loop holds `pendingWrite` until it lands, once the pipe recovers the *current*
command lands — so a STOP pressed during a wedge now gets through.

## Why nothing else needed changing
- **No rate-limiting added.** Commands already coalesce: every tap overwrites a single
  `@Volatile pendingWrite` slot, and the poll loop sends the latest target once per cycle. A tap
  burst can't queue a flood; the stall was a pipe fault, not volume.
- The fix is confined to the transport (`exchange()`); the protocol (`FitPro.kt`), poll loop, and
  command model are untouched. Pristine upstream source is left as-is — the patch is overlaid at
  build time (`build-stride.sh` copies the source to `out/src`, then copies `patches/` over it).

## Verified at build time
Rebuilt via `build-stride.sh` (log shows `applying patches: ./dev/stride/hud/FitProConnection.kt`).
APK: `dev.stride.hud`, sdkVersion 24, signed OK. The recovery code is present in `classes.dex`
(string literals `write stalled, recovering`, `clearHalt ep=`, `write pipe recovered`, `reopen ok`).

## Re-test plan (on the console, user present, key in hand)
Same procedure as `FIRST-RUN-RESULTS.md`:
1. Key out; `adb install -r stride-hud.apk`; `setprop log.tag.Stride VERBOSE`; free the board
   (`am force-stop com.ifit.rivendell`); launch; grant USB.
2. Key in → KEY IS BACK IN → GUEST → walk at ~2 km/h on the rails.
3. **Deliberately burst INCLINE +** (the gesture that wedged it before). Watch `logcat -s Stride:I`:
   expect `write stalled, recovering` → `write pipe recovered` (or a `reopen ok`), not an endless
   `write failed`.
4. **Confirm software STOP works** mid-run: tap STOP, watch the belt ease to a halt via STRIDE
   (not the key). If it stops on command, the blocker is cleared.
5. Uninstall + reboot to restore iFit (until we're ready for Stage 2 takeover).

If STOP still can't land after a burst, the next lever is to also clear the halt proactively
in the poll loop on repeated reject, and/or widen `WRITE_TIMEOUT_MS`. But clear-halt-then-reopen
is the standard cure and should hold.

Upstreamable to keranm/strideApp (Apache-2.0) — it's a general robustness fix.

## Re-test notes (2026-11-12)
Installed patched APK, key out → connected (limits 0.8–19.31 km/h, −3..+15 %, FTMS up). Key in →
GUEST → warm-up to 2.0 km/h.
- Hand-tapped INCLINE + burst → incline tracked 0→7.0 % cleanly, **no `write failed`**.
- adb-driven hammer: `for i in $(seq 1 14); do input tap 813 722; done` (INCLINE +) then x14
  INCLINE − → incline ran up toward 15 % max and back to ~2 %, all tracked, **no stall**.
- Tapped STOP → *"Workout paused · the belt has stopped"*, `WorkoutMode -> 3 (pause)`, **no write
  failures** — software STOP landed and stopped the belt without the key.
- Recovery markers (`write stalled, recovering` / `clearHalt ep=` / `write pipe recovered` /
  `reopen ok`) count = **0** the whole run: the wedge never happened, so recovery never ran.
Uninstalled + rebooted to restore iFit.

**Takeaway:** normal command + STOP paths are solid even under heavy bursts; the wedge is
intermittent and we couldn't force it. To actually validate the recovery code, either catch the
wedge in the wild (the patch should self-heal and log it) or add a debug hook that injects a
simulated endpoint stall to drive the recovery path on demand.
