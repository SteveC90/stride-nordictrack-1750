# STRIDE Training Mode — spec

Status: **built, all five phases — not yet run on the treadmill** · Branch: `feature/training` ·
Written 2026-11-15

A third way to start a workout. Today a profile chooses **Casual** or **Guided**. Training
adds **Train**: tell the console what race you are preparing for, it builds a multi-week
plan, and every visit after that is "here is today's run — START".

Screens below are drawn for the `original` interface (the one this console runs), 1280 px
wide. Numbers in the mocks use one running example: **10K in 55:00, 8 weeks, 3 runs a week**.

---

## 0. As built

The sections below are the design as it was reviewed. The code follows it, with these
differences, each found while building:

| Spec said | Built | Why |
|---|---|---|
| A spoken countdown ("Rep three. Speeding up.") | **Beeps and a recorded voice**: one pip per second of the countdown, a two-note tone as the belt starts to change, and as the countdown begins a clip says which way the belt is going and what the stretch is ("Speeding up. Fast.", "Slowing down. Recover.", "Last one.") | The console has no speech engine, so the words are recordings shipped in the APK (`res/raw`, made by `stride/voice/make-voice.ps1`). The vocabulary is fixed: it names the stretch, not the rep number. |
| Tapping the pace flips the stepper to edit pace | A third Target chip: **Just finish / Finish time / Pace** | One tap fewer, and visible. |
| Default target taken from recent history | Default by race and starting point only | History so far is walks; projecting a race time from them would mislead. |
| Belt follows the plan, always | A per-profile switch on plan home, **BELT FOLLOWS THE PLAN: ON/OFF**. Off = the pace is offered and taken with a tap | Costs nothing and leaves the cautious mode available. |
| Long run grows about 10 % a week | Up to **15 %** a week, as slow as the plan length allows | Short plans cannot reach a useful long run at 10 %. Long plans come out at 8-10 %. |
| Long-run cap by distance only | Also capped at **3 h 15** on feet | A slow marathon plan otherwise asked for 4.5-hour runs. |
| Race pace runs 1-5 km | 20-40 % of race distance, at most 8 km | 1-5 km is too little for a half or a marathon. |
| Interval sessions every other week | Early weeks use timed reps (N x 1 min); "new to running" plans hold hard sessions back until run/walk is past 2-minute runs | Somebody who cannot yet run 5 minutes should not be doing 400 m reps. |
| `START RUN 1` on the preview | `SAVE AND GO TO RUN 1`, which lands on plan home | START on plan home stays the only button that moves the belt. |
| Dock strip flashes on a change | A **PLAN** cell on the strip, and the strip appears with a warm border for the countdown even when stats are off | The warning matters more than the toggle. |
| Run screen pace in the walker's units | Pace (min/km or min/mi) follows Settings; the big **speed dial stays km/h** | STRIDE's `original` interface does not apply the units setting to its dials at all today. Left alone rather than half-converted. |
| `Plan complete` screen with "Train for something else" | The completion block sits on the summary; DONE returns to the picker, where the Train tile is back to "build a plan" | One screen fewer. |

Also added: an early stop under 5 % of the run is treated as a false start and changes nothing.

**Added 2026-11-16 (after v1):**

- **"How did that feel?"** A run that counted is followed, on the summary, by three buttons:
  TOO EASY / ABOUT RIGHT / TOO HARD. *Too hard* slows every run still ahead by 2 %, *too easy*
  quickens them by 1.5 %, *about right* changes nothing. Walked stretches and finished runs are
  never touched, the total shift is bounded at -10 % / +6 %, and the summary says what moved
  ("next up at 5:46 /km, was 5:40 /km"). Plan home shows the running total ("Paces eased 4 %"),
  and a plan that finishes tuned gives a race plan at the pace the training settled at rather
  than the original target. Rules in `Training.retune` / `Training.Store.feel`.
- **Progress screen.** PROGRESS on the mode picker opens the profile's history: totals, the last
  eight weeks, pace trend, bests, plan progress and the recent workouts with how each felt.
  `Progress.kt` + `stride-progress.js`.
- **Spoken cues**, as in the table above, plus spoken coach lines and distance marks on every
  kind of workout. Settings → Coach → Spoken cues turns the voice off; the beeps stay.

**Tested:** `bash stride/training-test/run.sh` builds all 604 plan combinations in km and
miles and checks the rules above, lives through a whole plan in the store, runs the
engine and the auto-pace rules against a simulated belt, and checks the re-tuning rules,
the progress screen's numbers and that every clip the app can ask for exists. The screens were rendered in a
desktop browser with sample data. **Not tested:** anything on the console itself — the
belt, the beeps, the dock strip over a video app.

---

## 1. What changes from the flow you described

Your flow is kept end to end. These are the places I'd change or add something, and why.

| # | You described | Recommended | Why |
|---|---|---|---|
| 1 | Target = pace or completion time | One screen, both shown; edit either and the other follows. Plus a **"Just finish"** option | They are the same number. And a first-time 10K runner often has no target. |
| 2 | Four questions | A fifth: **"Where are you now?"** (3 chips) | A plan built only from the goal starts everyone at the same volume. This one answer sets week-1 distance and whether early runs are run/walk. |
| 3 | Duration in months | Duration in **weeks**, with a floor per race (see §4.2) | Plans are built in weeks. A 1-month marathon plan can't be made safe, so it isn't offered. |
| 4 | "Lets users know when the next workout is" | Plan is an **ordered queue**, not a calendar. "Next: Tempo run — Thursday or later" | Nobody gets "you are 3 days behind". Missed a week? The next run is simply still next. It also survives the console's clock being wrong after a power cut (STRIDE already guards against that in `History`). |
| 5 | Train tile opens the plan | The **tile itself shows today's run** once a plan exists | One glance from the profile screen answers "what am I doing today". |
| 6 | Workout becomes a guided workout | Same engine, but training segments carry an **absolute pace** and the belt **follows it, announced** (see §5) | Guided walks today only *suggest* speed. That works for one pace per walk; it doesn't for 6 × 400 m intervals. This is the one real safety decision in the spec — see §9, Q1. |
| 7 | Marked completed when done | Completed at **≥ 80 %** of the planned run; a shorter stop asks *Count it / Try again later* | Stopping 200 m short of 8 km shouldn't void the day; stopping at 1 km shouldn't tick the box. |
| 8 | — | The plan **ends on the last taper run**; the race is yours to run outdoors | Decided 2026-11-15. The final screen sends you off with your goal pace rather than staging the race on the belt. |
| 9 | — | Guests can't train | Same rule as history: no profile, nothing to save against. The tile is hidden for Guest. |

---

## 2. User experience flows

### 2.1 Profile → mode picker (step 2), no plan yet

```
┌──────────────────────────────────────────────────────────────────────────────┐
│ 7:42                                                             Sun 15 Nov  │
│                                                                              │
│                                    Alex                                      │
│                          On your own, or guided?                             │
│                                                                              │
│        ┌──────────────┐      ┌──────────────┐      ┌──────────────┐          │
│        │      🚶      │      │      ⛰️      │      │      🏁      │          │
│        │    CASUAL    │      │    GUIDED    │      │    TRAIN     │          │
│        │  you choose  │      │  the hill is │      │ build a plan │          │
│        │  everything  │      │  handled for │      │  for a race  │          │
│        │              │      │     you      │      │              │          │
│        └──────────────┘      └──────────────┘      └──────────────┘          │
│                                                                              │
│  ← BACK                                                                      │
└──────────────────────────────────────────────────────────────────────────────┘
```

(`My routes` still appears between Casual and Guided when routes exist — four tiles fit at
the current 212 px tile width.)

### 2.2 First tap on TRAIN — setup (one screen, five rows of chips)

Everything is a chip. No keyboard appears anywhere in setup.

```
┌──────────────────────────────────────────────────────────────────────────────┐
│                         What are you training for?                           │
│                                                                              │
│  RACE        [ 5K ]  [•10K•]  [ Half ]  [ Marathon ]                         │
│                                                                              │
│  TARGET      [ Just finish ]   [•Finish in•]                                 │
│                    ( − )   55:00   ( + )        that is 5:30 /km             │
│                                                                              │
│  HOW LONG    [ 6 wk ]  [•8 wk•]  [ 10 wk ]  [ 12 wk ]                        │
│                                                                              │
│  HOW OFTEN   [ 2 ]  [•3•]  [ 4 ]  [ 5 ]   runs a week                        │
│                                                                              │
│  RIGHT NOW   [ New to running ]  [•I run sometimes•]  [ I run every week ]   │
│                                                                              │
│  ← BACK                                                    BUILD MY PLAN →   │
└──────────────────────────────────────────────────────────────────────────────┘
```

- **Target stepper**: − / + move the finish time in sensible steps (15 s for 5K, 30 s for
  10K, 1 min for half, 5 min for marathon); hold to repeat. Tapping the pace on the right
  flips the stepper to edit pace instead; the other value follows live.
- **Defaults** are pre-selected so `BUILD MY PLAN →` works on the first tap. The default
  target comes from the profile's recent history when there is any (average pace of the
  last few workouts, projected to the race distance), otherwise a gentle per-race default.
- **How long** only offers durations that make sense for the chosen race and level (§4.2).
  Changing the race re-draws that row.
- **Units** follow Settings → Units (km or miles) for pace and distance everywhere.
- **Reality check**, inline under TARGET, only when warranted:
  `That is quicker than this treadmill's 19.3 km/h top speed` (blocks BUILD), or
  `Ambitious from where you are now — the plan will build toward it` (does not block).

### 2.3 Plan preview — "here is what you signed up for"

Built instantly, on the console, offline. **Not saved until START PLAN / SAVE is tapped.**

```
┌──────────────────────────────────────────────────────────────────────────────┐
│  10K in 55:00            8 weeks · 3 runs a week · 24 runs · 162 km          │
│                                                                              │
│  km/wk  ▂▃▄▃▅▆▅▂    ← builds, eases every 4th week, tapers into race week    │
│                                                                              │
│  WK 1   ○ Easy 3 km          ○ Intervals 6×1 min     ○ Long 5 km             │
│  WK 2   ○ Easy 4 km          ○ Tempo 15 min          ○ Long 6 km             │
│  WK 3   ○ Easy 4 km          ○ Intervals 5×400 m     ○ Long 7 km             │
│  WK 4   ○ Easy 3 km          ○ Tempo 15 min          ○ Long 5 km    easier   │
│  WK 5   ○ Easy 5 km          ○ Intervals 6×400 m     ○ Long 8 km             │
│   ⋮     (swipe)                                                              │
│  WK 8   ○ Easy 4 km          ○ Race pace 2 km        ○ Shakeout 3 km         │
│                                                                              │
│  FIRST UP   Easy 3 km · about 24 min · 7:10 /km                              │
│                                                                              │
│  ← CHANGE            SAVE FOR LATER                START RUN 1 →             │
└──────────────────────────────────────────────────────────────────────────────┘
```

- Tapping any workout opens its detail card (§2.5) read-only.
- `← CHANGE` returns to setup with the answers intact.
- `SAVE FOR LATER` stores the plan and returns to the profile picker — for setting it up
  in the evening and running in the morning.
- `START RUN 1 →` stores the plan and goes to the pre-run card (§2.5).

### 2.4 Returning — the TRAIN tile now shows today's run

```
        ┌──────────────┐      ┌──────────────┐      ┌──────────────┐
        │      🚶      │      │      ⛰️      │      │      🏁      │
        │    CASUAL    │      │    GUIDED    │      │    TRAIN     │
        │  you choose  │      │  the hill is │      │ Tempo 15 min │
        │  everything  │      │  handled for │      │ week 2·run 2 │
        │              │      │     you      │      │ ▰▰▰▰▱▱▱▱ 4/24│
        └──────────────┘      └──────────────┘      └──────────────┘
```

With a plan in progress the Train tile takes the accent border (the "recommended" look
Guided has today). Tapping it goes to the plan home:

```
┌──────────────────────────────────────────────────────────────────────────────┐
│  10K in 55:00                                   Week 2 of 8 · 4 of 24 done   │
│  ▰▰▰▰▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱                                                    │
│                                                                              │
│  ┌─ TODAY ────────────────────────────────────────────────────────────────┐  │
│  │  TEMPO 15 MIN                                     about 31 min · 4.9 km│  │
│  │  Comfortably hard: you could speak a sentence, not hold a chat.        │  │
│  │                                                                        │  │
│  │   ▁▁▁▁▁▆▆▆▆▆▆▆▆▆▆▁▁▁▁     ← pace profile                               │  │
│  │   warm up 8 min   ·   15 min at 5:45 /km   ·   cool down 8 min         │  │
│  └────────────────────────────────────────────────────────────────────────┘  │
│                                                                              │
│  LAST   ✓ Easy 4 km · Fri · 28:40                                            │
│  NEXT   Long 6 km                                                            │
│                                                                              │
│  ← BACK        WHOLE PLAN        SKIP THIS ONE              START →          │
└──────────────────────────────────────────────────────────────────────────────┘
```

- `START →` is the only button that moves the belt; the existing foot line ("Clip the
  safety key on first — the belt eases up as soon as you start") shows on this screen.
- `WHOLE PLAN` is the §2.3 grid with ✓ / ○ / – (skipped) marks, plus `END PLAN` (confirm
  twice; the plan is archived, not deleted).
- `SKIP THIS ONE` marks it skipped and shows the next. Skipped runs stay visible in the
  grid and can be tapped and run later.
- **Ran yesterday?** A quiet line replaces nothing and blocks nothing:
  `You ran yesterday — a rest day would be normal here.` START still works.
- **Been away 10+ days?** Offer once: `Welcome back. Pick up where you left off, or repeat
  week 2 first?`  `[ CARRY ON ]  [ REPEAT WEEK 2 ]`

### 2.5 During the run

The existing guided HUD, with the path drawn from **pace** instead of incline (taller =
faster), and the suggestion line promoted to a target line.

```
┌──────────────────────────────────────────────────────────────────────────────┐
│ 7:51                           ● RUNNING                         Sun 15 Nov  │
│                                                                              │
│  INCLINE              TEMPO  ·  segment 2 of 3                    SPEED      │
│                       9:42 left in this segment                              │
│    1.0                                                             10.4      │
│     %                ▁▁▁▁▁▁▆▆▆▆█▆▆▆▆▆▆▆▁▁▁▁▁▁                      km/h      │
│  target 1.0                    ▲ you                             target 10.4 │
│                                                                              │
│                  on pace · 5:45 /km      next: cool down 8 min               │
│                                                                              │
│   12:18          2.04 km          148 kcal          ♥ 156                    │
│                                                                              │
│  [ PAUSE ]     [ − ]  SPEED  [ + ]     [ − ]  INCLINE  [ + ]      [ STOP ]   │
└──────────────────────────────────────────────────────────────────────────────┘
```

**At every segment change** (the moment that matters when Netflix is in front):

```
        ┌────────────────────────────────────────────────────┐
        │   FAST 400 m  ·  rep 3 of 6                        │
        │   speeding up to 12.0 km/h in  3…                  │
        │                              [ STAY AT THIS PACE ] │
        └────────────────────────────────────────────────────┘
```

- The coach voice says it too ("Rep three. Speeding up."), using the existing `CoachVoice`.
- The belt then ramps at the existing ramp rate — never a step change.
- `STAY AT THIS PACE`, or touching speed − / + at any point, **hands speed back to you for
  the rest of that segment** (same rule incline already follows in guided walks). The
  target line turns grey and reads `your pace · tap to rejoin 5:45 /km`.
- **Over Netflix/YouTube**: the dock's telemetry strip gains one field — segment name and
  time/distance left — and flashes on a segment change. The voice cue is the primary
  signal there.
- Pause, STOP and the safety key behave exactly as they do today.

### 2.6 Finishing — summary with the plan on it

```
┌──────────────────────────────────────────────────────────────────────────────┐
│                               TEMPO 15 MIN  ✓                                │
│                                                                              │
│        31:04            4.92 km           372 kcal          ♥ avg 151        │
│                                                                              │
│        Tempo segment: 5:43 /km against a 5:45 target — right on it.          │
│        ★ 3 workouts this week                                                │
│                                                                              │
│  ─────────────────────────────────────────────────────────────────────────   │
│   10K in 55:00      ▰▰▰▰▰▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱▱   5 of 24 · week 2 of 8         │
│                                                                              │
│   NEXT UP    Long 6 km  ·  about 43 min  ·  easy pace                        │
│              Tuesday or later — take tomorrow off.                           │
│                                                                              │
│                                 [ DONE ]                                     │
└──────────────────────────────────────────────────────────────────────────────┘
```

**Stopped early** (under 80 % of the planned run):

```
   You did 1.6 of 4.9 km.
   [ COUNT IT ANYWAY ]        [ I'LL TRY IT AGAIN ]
```

`I'LL TRY IT AGAIN` leaves the run as today's run. The workout is still recorded in
ordinary history either way.

**After the last workout (the final taper run):**

```
                          YOU ARE READY FOR YOUR 10K

        8 weeks · 23 of 24 runs · 158 km · easy pace 7:10 → 6:52 /km

        Race plan: hold 5:30 /km and you finish in 55:00. Go and run it.

              [ DONE ]          [ TRAIN FOR SOMETHING ELSE ]
```

The plan is archived; the Train tile returns to "build a plan for a race".

### 2.7 Flow at a glance

```
 profile ──▶ mode picker ──▶ TRAIN
                               │
              no plan ─────────┼───────── plan exists
                 ▼                           ▼
              setup (2.2)                plan home (2.4) ◀──────────────┐
                 ▼                           │                          │
              preview (2.3)                  │ START                    │
                 │ START RUN 1               ▼                          │
                 └──────────────────────▶ run (2.5) ──▶ summary (2.6) ──┘
                                                         │ last run
                                                         ▼
                                                    plan complete
```

---

## 3. Behaviour rules

1. **One active plan per profile.** Starting another asks to end the current one first.
2. **Queue, not calendar.** "Today's run" = first workout that is neither done nor skipped.
   Week numbers are positions in the plan, not dates. The "X or later" hint is
   `last completed date + 1 rest day` (2 after a long run or the race-pace session) and is
   omitted entirely when the console's clock isn't trustworthy.
3. **Completion** = finished the last segment, or covered ≥ 80 % of planned distance (or
   time, for time-based workouts). Below that the user chooses (§2.6).
4. **Speed authority.** The plan may change belt speed only (a) at a segment boundary,
   (b) after the 3-second announced countdown, (c) through the existing ramp, (d) clamped
   to the board's reported min/max, and (e) while speed is still "auto" for that segment.
   Any manual speed input wins until the next segment. Pause/STOP/safety key outrank it
   always.
5. **Incline.** Training runs hold 1.0 % (the usual treadmill stand-in for outdoor air
   resistance); warm-up and cool-down at 0 %. Manual incline works as today. No hill
   workouts in v1.
6. **Every workout carries its own warm-up and cool-down segments**, so it starts straight
   into ACTIVE like guided walks do (no separate 2-minute warm-up phase stacked on top).
7. **Casual and Guided are untouched**, and a workout done in those modes never ticks a
   plan box.
8. **Everything is local and offline** — plan generation, storage, progress. No network,
   no account, no model call.

---

## 4. Plan generation

Deterministic, rule-based, in Kotlin. Same answers always produce the same plan.

### 4.1 Workout types

| Type | Shape | Pace |
|---|---|---|
| Easy | warm-up walk 3 min → steady run → cool-down walk 3 min | easy |
| Long | as Easy, longer; the week's biggest run | easy |
| Tempo | warm-up 8 min → 10–30 min continuous → cool-down 8 min | tempo |
| Intervals | warm-up 8 min → N × (fast rep / recovery jog-walk) → cool-down 8 min | interval / recovery |
| Race pace | warm-up → 1–5 km at goal pace → cool-down | goal |
| Run/walk | N × (run 1–5 min / walk 1–2 min) — replaces Easy early on for "New to running" | easy / walk |
| Shakeout | 2–4 km easy with 4 × 20 s at goal pace — always the plan's last run | easy / goal |

### 4.2 Allowed durations (weeks)

| Race | New to running | Run sometimes | Run every week |
|---|---|---|---|
| 5K | 8, 10, 12 | 6, 8, 10, 12 | 4, 6, 8, 10 |
| 10K | 10, 12, 14 | 8, 10, 12 | 6, 8, 10, 12 |
| Half | 14, 16, 20 | 12, 14, 16 | 8, 10, 12, 16 |
| Marathon | 20, 24 | 16, 18, 20 | 12, 16, 18, 20 |

Frequency: 2–5 a week (marathon: 3–5).

### 4.3 Weekly structure

- One **Long** run every week, placed last in the week.
- One **quality** session (alternating Intervals / Tempo; Race pace in the final third)
  when frequency ≥ 3. At 2 a week: Easy + Long only, with strides folded into Easy.
- Remaining slots are **Easy**.
- **Volume**: week-1 long run from level (e.g. 10K: 3 / 5 / 7 km); grows ≈ 10 % a week;
  every 4th week drops ≈ 25 %; final week (two for half/marathon) tapers 40–50 %.
- Long-run peak: 5K → 7 km, 10K → 12 km, Half → 18 km, Marathon → 32 km.

### 4.4 Paces

Goal pace `GP` = target time ÷ distance. Convert to an equivalent 5K pace `P5` with the
Riegel formula (`t₂ = t₁ × (d₂/d₁)^1.06`), then:

| Zone | Pace | Example (10K in 55:00 → GP 5:30, P5 ≈ 5:17) |
|---|---|---|
| Interval | P5 | 5:17 /km · 11.4 km/h |
| Tempo | P5 × 1.08 | 5:42 /km · 10.5 km/h |
| Goal | GP | 5:30 /km · 10.9 km/h |
| Easy / Long | P5 × 1.30 | 6:52 /km · 8.7 km/h |
| Recovery jog | P5 × 1.50 | 7:55 /km · 7.6 km/h |
| Walk | fixed 5.5 km/h | |

- **"Just finish"** plans have no quality paces: everything is easy pace, set from the
  level chip.
- **Build-toward**: when the level chip says the goal is a stretch, quality paces start
  8 % slower in week 1 and close linearly to the table values by the final third.
- All speeds are rounded to the board's 0.1 km/h step and clamped to its reported range
  (0.8–19.3 km/h on this console). A target that needs more than the top speed is refused
  at setup.

These constants are starting values, expected to be tuned after a few real runs.

---

## 5. Technical design

### 5.1 Where it lives

STRIDE's source is our fork in `stride/app/` (git subtree of keranm/strideApp), so training is
ordinary source work under `stride/app/console/stride/app/src/main/`:

| Piece | How it lands |
|---|---|
| `Training.kt` — plan model, generator, store | **new file** in `java/dev/stride/hud/` |
| `MainActivity.kt` — bridge methods, tick, finish hook, snapshot fields | direct edits |
| `assets/ui/stride-training.js` — setup / preview / plan-home screens | **new file** in `assets/ui/` |
| `original.html` — Train tile, `<script>` include, summary block, segment-change banner | direct edits |
| Dock strip segment field | extra extras on the existing `com.treadmill.STATS` broadcast + `launcher/…/OverlayService.java` |

Only the `original` interface gets the Train tile in v1. The other four UIs build their
picker from `stride-core.js flow()` and simply won't show it.

### 5.2 Data model (`files/training.json`, one object per profile)

```json
{
  "Alex": {
    "active": {
      "id": "p-1763192520",
      "createdAt": 1763192520000,
      "race": "10k", "targetSec": 3300, "weeks": 8, "perWeek": 3, "level": "sometimes",
      "workouts": [
        { "id": "w1r1", "week": 1, "type": "easy", "title": "Easy 3 km",
          "status": "done", "doneAt": 1763280000000,
          "actual": { "elapsed": 1462, "distance": 3010, "avgKph": 8.4 },
          "steps": [
            { "by": "time", "amount": 180,  "kph": 5.5, "incline": 0.0, "label": "Warm up" },
            { "by": "dist", "amount": 3000, "kph": 8.4, "incline": 1.0, "label": "Easy run" },
            { "by": "time", "amount": 180,  "kph": 5.5, "incline": 0.0, "label": "Cool down" }
          ] }
      ]
    },
    "archive": [ ]
  }
}
```

- Steps are stored fully resolved at creation, so tuning the generator later never rewrites
  a plan somebody is halfway through.
- `status`: `todo` | `done` | `skipped`.
- Written whole to a temp file and renamed into place — the same power-cut-safe pattern
  `History.save()` uses.

### 5.3 Bridge (JS → Kotlin, on `Stride`)

| Call | Does |
|---|---|
| `trainingState()` | JSON: active plan summary, today's workout, last, next — drives the tile and plan home |
| `trainingPreview(answersJson)` | generate, return the plan; **nothing saved** |
| `trainingCreate(answersJson)` | generate + save as active |
| `trainingPlan()` | full active plan for the grid |
| `chooseTraining(workoutId)` | start it — the only one of these that moves the belt |
| `trainingSkip(workoutId)` · `trainingResolve(workoutId, "count" \| "retry")` · `trainingRepeatWeek(n)` · `trainingEnd()` | plan management |

### 5.4 Run engine

`chooseTraining` mirrors `chooseGuided`: same session setup, straight to ACTIVE, `planName`
set to the workout title so history labels it without changes.

New `trainingTick(elapsed, metres)` beside `planTick` / `routeTick`:

- tracks the current step and where it began (seconds *and* metres), so time-based and
  distance-based steps can be mixed in one workout;
- on step change: `inclineAuto = true`, `speedAuto = true`, start the 3 s countdown, then
  set `rampTo = step.kph` through the existing ramp;
- incline through the existing `driveIncline`;
- after the last step: `requestFinish()` — the existing wind-down.

`speedAuto` is cleared by the manual speed bridge calls (the same place `rampTo` is
cancelled today) and by `STAY AT THIS PACE`.

For the HUD the steps are also sent as `Plan.Step`s on an estimated-seconds axis
(`dist ÷ kph` for distance steps) so the existing path canvas draws them; the snapshot
adds `targetPace`, `speedAuto`, `segmentLeft` + its unit, and a `countdown` field.

`finishWorkout()` gains one call after `history.record(...)`: `training.finish(workoutId,
actuals)` → returns the block the summary draws (completed or needs-a-decision, progress,
next workout and its "or later" hint).

### 5.5 Not changing

FitPro transport, write-recovery patch, safety-key handling, KeepAliveService, FTMS,
history format, Casual and Guided behaviour.

---

## 6. Build order

| Phase | Deliverable | Belt moves? |
|---|---|---|
| 1 | `Training.kt` generator + store, with a JVM-only test harness that prints plans for every race × level × duration × frequency and asserts the rules in §4 | no |
| 2 | Train tile, setup, preview, plan home, whole-plan grid (`trainingPreview/Create/State`) | no |
| 3 | `chooseTraining` + `trainingTick` with speed **suggest-only** (tap to take, as guided does today); completion + summary block | yes — existing behaviour only |
| 4 | Announced auto-pace (countdown, voice, hand-back), dock strip segment field | yes — new behaviour |
| 5 | Polish: early-stop decision, skip/repeat week, away-10-days prompt, plan-complete screen | — |

Phase 3 is a usable feature on its own; phase 4 is the part to test with the safety key
clipped on and a hand near STOP.

**Bench mode** for testing: a hidden long-press on the plan-home title starts today's run
with every step compressed to 20 s / 60 m, so a full interval session can be exercised in
a few minutes without altering the saved plan.

---

## 7. Out of scope for v1

- Hill workouts and incline-based training.
- Heart-rate-zone targets (the strap data exists; a later version could steer easy runs by HR).
- Race date / calendar scheduling and reminders.
- Outdoor or non-treadmill workouts, cross-training days.
- Syncing or exporting the plan. Nothing leaves the console: Home Assistant / MQTT support was
  removed from this fork on 2026-11-16.
- The other four STRIDE interfaces.

---

## 8. Risks

| Risk | Mitigation |
|---|---|
| Belt speeds up when the runner isn't expecting it (esp. with Netflix in front) | 3 s on-screen + spoken countdown, ramp-limited, one-tap cancel, manual input always wins; shipped as its own phase after suggest-only is proven |
| USB write wedge recurs mid-interval (seen once in Stage 1, not reproduced since) | Training writes speed far less often than rapid taps do; the Stage 1.5 recovery path stays in; safety key remains the backstop |
| Over-ambitious target → plan that is too hard | Level chip, build-toward pacing, floor on plan length, inline reality check, "Just finish" option |
| Long sessions on the 2 GB console (a marathon long run is 3 h+) | Nothing new held in memory per second; KeepAliveService already holds the process; worth one long soak run before trusting a 30 km session |
| Upstream STRIDE changes conflict with ours on a subtree pull | Upstream has been quiet since Sept 2026; new logic is concentrated in new files |

---

## 9. Decisions (settled 2026-11-15)

1. **Belt speed** — a training run changes belt speed by itself, announced and cancellable
   as in §2.5 and §3 rule 4. Still delivered as phase 4, after suggest-only is proven.
2. **End of plan** — the plan ends on the last taper run. No race-day workout on the belt.
3. **Units** — everything follows Settings → Units (km or miles): distances, paces, the
   target stepper, the workout titles ("Easy 2 mi") and the voice cues. Plans are stored
   in metres and km/h, so switching the setting mid-plan re-labels it without rebuilding.
4. **Incline** — training runs hold 1.0 %; warm-up and cool-down are flat.
5. **Profiles** — one active plan per profile.
