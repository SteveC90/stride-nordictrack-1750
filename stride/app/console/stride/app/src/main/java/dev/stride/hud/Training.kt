package dev.stride.hud

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.Locale

/**
 * Race training: a multi-week plan built from five answers, kept per profile.
 *
 * Everything here is deterministic and local. The same answers always produce
 * the same plan, nothing is fetched, and nothing in this file touches Android —
 * it is plain Kotlin over `org.json` and a directory, so the whole of it runs
 * under a desktop JVM (see stride/training-test/).
 *
 * The shape of a plan, the rules that build it and the reasons for them are in
 * stride/TRAINING-SPEC.md. The short version:
 *
 *  * A plan is an **ordered queue** of workouts, grouped into weeks. "Today's
 *    run" is the first one not yet done or skipped. There is no calendar, so
 *    nobody is ever behind, and a console whose clock is wrong loses nothing
 *    but the "Tuesday or later" hint.
 *  * A workout is a list of [Step]s, each a time or a distance at one belt
 *    speed. They are stored **fully resolved** in metres and km/h, so tuning
 *    the generator never rewrites a plan somebody is halfway through, and the
 *    km / miles setting only changes how it is labelled.
 */
object Training {

    const val M_PER_MI = 1609.344
    private const val DAY_MS = 86_400_000L
    /** Before this the console's clock has not been set — see MainActivity.sessionStartWall. */
    private const val SANE_EPOCH_MS = 1_600_000_000_000L
    /** A run counts once this much of it was covered. */
    const val DONE_FRACTION = 0.8
    private const val AWAY_DAYS = 10
    /** The longest any single run is allowed to take: three and a quarter hours. */
    const val LONG_MAX_SEC = 3.25 * 3600

    // --- races --------------------------------------------------------------

    class Race(
        val id: String,
        val name: String,
        val distM: Double,
        /** Weeks of easing off before race day. */
        val taperWeeks: Int,
        /** Week-one long run in km, by level: new, some, regular. */
        val longStartKm: DoubleArray,
        /** The longest run the plan will ever ask for, km. */
        val longMaxKm: Double,
        /** Plan lengths offered, by level. */
        val weeks: Array<IntArray>,
        /** How far a predicted race pace sits above easy pace. */
        val raceOverEasy: Double,
        /** Seconds one press of the target stepper moves the finish time. */
        val timeStepSec: Int,
        val minPerWeek: Int,
    )

    val RACES = listOf(
        Race("5k", "5K", 5000.0, 1, doubleArrayOf(2.5, 3.5, 4.5), 7.0,
            arrayOf(intArrayOf(8, 10, 12), intArrayOf(6, 8, 10, 12), intArrayOf(4, 6, 8, 10)),
            1.25, 15, 2),
        Race("10k", "10K", 10000.0, 1, doubleArrayOf(3.0, 5.0, 7.0), 12.0,
            arrayOf(intArrayOf(10, 12, 14), intArrayOf(8, 10, 12), intArrayOf(6, 8, 10, 12)),
            1.20, 30, 2),
        Race("half", "Half marathon", 21097.5, 2, doubleArrayOf(5.0, 8.0, 10.0), 18.0,
            arrayOf(intArrayOf(14, 16, 20), intArrayOf(12, 14, 16), intArrayOf(8, 10, 12, 16)),
            1.13, 60, 2),
        Race("full", "Marathon", 42195.0, 2, doubleArrayOf(8.0, 11.0, 14.0), 32.0,
            arrayOf(intArrayOf(20, 24), intArrayOf(16, 18, 20), intArrayOf(12, 16, 18, 20)),
            1.07, 300, 3),
    )

    fun race(id: String): Race = RACES.firstOrNull { it.id == id } ?: RACES[1]

    val LEVELS = listOf("new", "some", "regular")
    private fun levelIndex(level: String) = LEVELS.indexOf(level).let { if (it < 0) 1 else it }
    /** A comfortable running pace for somebody at each level, km/h. */
    private val EASY_KPH = doubleArrayOf(7.0, 8.0, 9.0)

    // --- the five answers ---------------------------------------------------

    data class Answers(
        val race: String = "10k",
        /** "finish" (no target), "time" or "pace" — the last two are one number seen two ways. */
        val goal: String = "time",
        val targetSec: Int = 0,
        val weeks: Int = 0,
        val perWeek: Int = 3,
        val level: String = "some",
    ) {
        fun json(): JSONObject = JSONObject()
            .put("race", race).put("goal", goal).put("targetSec", targetSec)
            .put("weeks", weeks).put("perWeek", perWeek).put("level", level)

        companion object {
            fun from(o: JSONObject) = Answers(
                race = o.optString("race", "10k"),
                goal = o.optString("goal", "time"),
                targetSec = o.optInt("targetSec", 0),
                weeks = o.optInt("weeks", 0),
                perWeek = o.optInt("perWeek", 3),
                level = o.optString("level", "some"),
            )
            fun parse(text: String): Answers = try {
                from(JSONObject(text.ifBlank { "{}" }))
            } catch (e: Exception) { Answers() }
        }
    }

    /** What the board says it can do. A plan never asks for more. */
    data class Limits(val minKph: Double = 0.8, val maxKph: Double = 19.3)

    private fun defaultTargetSec(r: Race, level: Int): Int {
        val kph = EASY_KPH[level] * r.raceOverEasy
        val raw = r.distM / kph * 3.6
        return (Math.round(raw / r.timeStepSec) * r.timeStepSec).toInt()
    }

    /** Fastest and slowest finish the stepper will go to. */
    private fun targetRange(r: Race, lim: Limits): IntRange {
        val fastest = Math.ceil(r.distM / lim.maxKph * 3.6).toInt()
        val slowest = (r.distM / 5.5 * 3.6).toInt()
        return fastest..slowest
    }

    /** Make any set of answers a legal one, filling in defaults for whatever is missing. */
    fun normalize(a: Answers, lim: Limits = Limits()): Answers {
        val r = race(a.race)
        val li = levelIndex(a.level)
        val allowed = r.weeks[li]
        val weeks = if (a.weeks in allowed) a.weeks
                    else allowed.minByOrNull { Math.abs(it - (if (a.weeks > 0) a.weeks else allowed[allowed.size / 2])) }!!
        val perWeek = a.perWeek.coerceIn(r.minPerWeek, 5)
        val goal = if (a.goal in listOf("finish", "time", "pace")) a.goal else "time"
        val range = targetRange(r, lim)
        val target = (if (a.targetSec > 0) a.targetSec else defaultTargetSec(r, li))
            .coerceIn(range.first, range.last)
        return Answers(r.id, goal, target, weeks, perWeek, LEVELS[li])
    }

    /** One press of the target stepper, in whichever of time or pace is being edited. */
    fun adjust(a0: Answers, dir: Int, metric: Boolean, lim: Limits = Limits()): Answers {
        val a = normalize(a0, lim)
        val r = race(a.race)
        val step = if (a.goal == "pace") {
            // Five seconds a kilometre (or a mile), expressed as finish time.
            val units = r.distM / (if (metric) 1000.0 else M_PER_MI)
            val perUnit = a.targetSec / units
            val next = (Math.round(perUnit / 5.0) + dir) * 5.0
            return normalize(a.copy(targetSec = Math.round(next * units).toInt()), lim)
        } else r.timeStepSec
        val snapped = Math.round(a.targetSec.toDouble() / step).toInt() * step
        return normalize(a.copy(targetSec = snapped + dir * step), lim)
    }

    private fun goalKph(a: Answers): Double {
        val r = race(a.race)
        return if (a.goal == "finish") EASY_KPH[levelIndex(a.level)]
               else r.distM / a.targetSec * 3.6
    }

    /** True when the target is well beyond what the level suggests. */
    private fun isStretch(a: Answers): Boolean {
        if (a.goal == "finish") return false
        val r = race(a.race)
        return goalKph(a) > EASY_KPH[levelIndex(a.level)] * r.raceOverEasy * 1.10
    }

    /** Everything the setup screen draws, for one set of answers. */
    fun options(a0: Answers, metric: Boolean, lim: Limits = Limits()): JSONObject {
        val a = normalize(a0, lim)
        val r = race(a.race)
        val li = levelIndex(a.level)
        val kph = goalKph(a)
        val range = targetRange(r, lim)
        val warning = when {
            a.goal != "finish" && a.targetSec <= range.first ->
                "That is as fast as this treadmill goes (${fmtSpeed(lim.maxKph, metric)})."
            isStretch(a) -> "Ambitious from where you are now. The plan will build toward it."
            else -> ""
        }
        return JSONObject()
            .put("answers", a.json())
            .put("races", JSONArray().apply { RACES.forEach { put(JSONObject().put("id", it.id).put("name", it.name)) } })
            .put("weeksAllowed", JSONArray().apply { r.weeks[li].forEach { put(it) } })
            .put("perWeekAllowed", JSONArray().apply { for (n in r.minPerWeek..5) put(n) })
            .put("timeLabel", fmtClock(a.targetSec.toDouble()))
            .put("paceLabel", fmtPace(kph, metric))
            .put("finishLabel", "about " + fmtClock(r.distM / kph * 3.6) + " at an easy pace")
            .put("warning", warning)
    }

    // --- the plan -----------------------------------------------------------

    /**
     * One stretch of a workout: a time or a distance, at one belt speed.
     *
     * @param byDist  true when [amount] is metres, false when it is seconds
     * @param main    the part the workout exists for, as opposed to warming up,
     *                recovering or cooling down — what the summary reports on
     */
    data class Step(
        val byDist: Boolean,
        val amount: Double,
        val kph: Double,
        val incline: Double,
        val label: String,
        val main: Boolean = false,
    ) {
        /** How long this should take, however it is measured. */
        val estSec: Double get() = if (byDist) amount / (kph / 3.6) else amount
        val estM: Double get() = if (byDist) amount else amount * kph / 3.6

        fun json(): JSONObject = JSONObject()
            .put("by", if (byDist) "d" else "t").put("amount", r1(amount))
            .put("kph", r1(kph)).put("incline", incline).put("label", label).put("main", main)

        companion object {
            fun from(o: JSONObject) = Step(
                o.optString("by") == "d", o.optDouble("amount", 0.0), o.optDouble("kph", 0.0),
                o.optDouble("incline", 0.0), o.optString("label"), o.optBoolean("main", false))
        }
    }

    class Workout(
        val id: String,
        val week: Int,
        /** easy, long, tempo, intervals, racepace, runwalk, shakeout */
        val type: String,
        /** Rewritten only by [retune], and only on a run that has not been done. */
        var steps: List<Step>,
        /** The numbers the title is made of, kept apart so it can be re-labelled in miles. */
        val mainM: Double = 0.0,
        val mainSec: Double = 0.0,
        val reps: Int = 0,
        /** todo, done, skipped, partial (stopped short, waiting for the runner to say which) */
        var status: String = "todo",
        var doneAt: Long = 0L,
        var actualSec: Double = 0.0,
        var actualM: Double = 0.0,
        /** How it felt, once done: [FEEL_EASY], [FEEL_RIGHT], [FEEL_HARD], or 0 for not asked. */
        var feel: Int = 0,
    ) {
        val estSec: Double get() = steps.sumOf { it.estSec }
        val estM: Double get() = steps.sumOf { it.estM }
        val mainKph: Double get() = steps.filter { it.main }.maxOfOrNull { it.kph } ?: 0.0

        fun json(): JSONObject = JSONObject()
            .put("id", id).put("week", week).put("type", type)
            .put("mainM", r1(mainM)).put("mainSec", r1(mainSec)).put("reps", reps)
            .put("status", status).put("doneAt", doneAt)
            .put("actualSec", Math.round(actualSec)).put("actualM", Math.round(actualM))
            .put("feel", feel)
            .put("steps", JSONArray().apply { steps.forEach { put(it.json()) } })

        companion object {
            fun from(o: JSONObject): Workout {
                val arr = o.optJSONArray("steps") ?: JSONArray()
                val steps = ArrayList<Step>(arr.length())
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { steps.add(Step.from(it)) }
                return Workout(o.optString("id"), o.optInt("week", 1), o.optString("type", "easy"), steps,
                    o.optDouble("mainM", 0.0), o.optDouble("mainSec", 0.0), o.optInt("reps", 0),
                    o.optString("status", "todo"), o.optLong("doneAt", 0L),
                    o.optDouble("actualSec", 0.0), o.optDouble("actualM", 0.0), o.optInt("feel", 0))
            }
        }
    }

    class TPlan(
        val id: String,
        val createdAt: Long,
        val answers: Answers,
        val goalKph: Double,
        val workouts: List<Workout>,
        /** When the "welcome back" question was last answered. */
        var awayAckAt: Long = 0L,
        var endedAt: Long = 0L,
        var completed: Boolean = false,
        /**
         * How far the paces of the runs still ahead have been moved from the
         * plan as built, by how the runs so far have felt: 1 is untouched, 0.96
         * is four percent slower. See [retune].
         */
        var tune: Double = 1.0,
    ) {
        val weeks: Int get() = answers.weeks
        fun byId(id: String): Workout? = workouts.firstOrNull { it.id == id }
        /** Today's run: the first one that is neither done nor skipped. */
        fun today(): Workout? = workouts.firstOrNull { it.status == "todo" || it.status == "partial" }
        fun doneCount(): Int = workouts.count { it.status == "done" }
        fun lastDone(): Workout? = workouts.filter { it.status == "done" }.maxByOrNull { workouts.indexOf(it) }

        fun json(): JSONObject = JSONObject()
            .put("id", id).put("createdAt", createdAt).put("answers", answers.json())
            .put("goalKph", r1(goalKph)).put("awayAckAt", awayAckAt)
            .put("endedAt", endedAt).put("completed", completed)
            .put("tune", Math.round(tune * 1000.0) / 1000.0)
            .put("workouts", JSONArray().apply { workouts.forEach { put(it.json()) } })

        companion object {
            fun from(o: JSONObject): TPlan {
                val arr = o.optJSONArray("workouts") ?: JSONArray()
                val ws = ArrayList<Workout>(arr.length())
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { ws.add(Workout.from(it)) }
                return TPlan(o.optString("id"), o.optLong("createdAt"),
                    Answers.from(o.optJSONObject("answers") ?: JSONObject()),
                    o.optDouble("goalKph", 0.0), ws, o.optLong("awayAckAt", 0L),
                    o.optLong("endedAt", 0L), o.optBoolean("completed", false),
                    o.optDouble("tune", 1.0))
            }
        }
    }

    // --- building one ---------------------------------------------------------

    private class Zones(val walk: Double, val recovery: Double, val easy: Double,
                        val tempo: Double, val interval: Double, val goal: Double)

    private fun q(kph: Double, lim: Limits) =
        (Math.round(kph.coerceIn(lim.minKph, lim.maxKph) * 10.0) / 10.0)

    /**
     * Belt speeds for one week.
     *
     * Everything hangs off an equivalent 5K pace, reached from the target with
     * Riegel's formula. [ease] is the build-toward factor: below 1 in the early
     * weeks of a plan whose target is a stretch, 1 from the final third on.
     */
    private fun zones(a: Answers, ease: Double, lim: Limits): Zones {
        val r = race(a.race)
        if (a.goal == "finish") {
            val easy = q(EASY_KPH[levelIndex(a.level)], lim)
            val walk = q(minOf(5.5, easy - 1.0), lim)
            return Zones(walk, walk, easy, easy, easy, easy)
        }
        val t5 = a.targetSec * Math.pow(5000.0 / r.distM, 1.06)
        val p5 = 5000.0 / t5 * 3.6
        val easy = q(p5 / 1.30 * ease, lim)
        val walk = q(minOf(5.5, easy - 1.0), lim)
        return Zones(
            walk = walk,
            recovery = q(maxOf(walk, p5 / 1.50 * ease), lim),
            easy = easy,
            tempo = q(p5 / 1.08 * ease, lim),
            interval = q(p5 * ease, lim),
            goal = q(goalKph(a), lim),
        )
    }

    private const val RUN_GRADE = 1.0

    private fun warm(z: Zones, jog: Boolean): List<Step> =
        if (jog) listOf(Step(false, 180.0, z.walk, 0.0, "Warm up"),
                        Step(false, 300.0, z.easy, 0.0, "Warm-up jog"))
        else listOf(Step(false, 180.0, z.walk, 0.0, "Warm up"))

    private fun cool(z: Zones, jog: Boolean): List<Step> =
        if (jog) listOf(Step(false, 180.0, z.easy, 0.0, "Cool-down jog"),
                        Step(false, 300.0, z.walk, 0.0, "Cool down"))
        else listOf(Step(false, 180.0, z.walk, 0.0, "Cool down"))

    /** The long-run length for every week of the plan, in metres, already rounded. */
    internal fun longRuns(a: Answers, metric: Boolean, lim: Limits = Limits()): DoubleArray {
        val r = race(a.race)
        val li = levelIndex(a.level)
        val build = a.weeks - r.taperWeeks
        val start = r.longStartKm[li]
        // As fast as it takes to reach the peak, but never more than 15% a week.
        val g = if (build > 1) minOf(1.15, Math.pow(r.longMaxKm / start, 1.0 / (build - 1))) else 1.0
        val quantum = if (metric) 500.0 else M_PER_MI / 4
        // Nobody is asked to run for longer than this, however far the race is. A
        // slow marathon plan tops out on time on feet, not on distance.
        val capM = Math.floor(zones(a, 1.0, lim).easy / 3.6 * LONG_MAX_SEC / quantum) * quantum
        fun round(m: Double) = maxOf(quantum * 2, Math.round(minOf(m, capM) / quantum) * quantum)
        val out = DoubleArray(a.weeks)
        var peak = 0.0
        for (w in 1..a.weeks) {
            out[w - 1] = when {
                w <= build -> {
                    val trend = minOf(r.longMaxKm, start * Math.pow(g, (w - 1).toDouble())) * 1000.0
                    peak = maxOf(peak, trend)
                    if (isCutback(w, build)) {
                        // Easier than the week before, whatever rounding and the
                        // time cap have done to the two numbers.
                        minOf(round(minOf(trend, capM) * 0.75), maxOf(quantum * 2, out[w - 2] - quantum))
                    } else round(trend)
                }
                // Two-week tapers keep one shortened long run; the last week has none.
                w < a.weeks -> round(peak * 0.6)
                else -> 0.0
            }
        }
        return out
    }

    /** Every fourth week is an easier one, except the week the plan peaks. */
    private fun isCutback(w: Int, build: Int) = w % 4 == 0 && w < build

    fun build(a0: Answers, metric: Boolean, lim: Limits = Limits(), now: Long = 0L): TPlan {
        val a = normalize(a0, lim)
        val r = race(a.race)
        val li = levelIndex(a.level)
        val build = a.weeks - r.taperWeeks
        val longs = longRuns(a, metric, lim)
        val stretch = isStretch(a)
        val finish = a.goal == "finish"
        val quantum = if (metric) 500.0 else M_PER_MI / 4
        fun round(m: Double, min: Double) = maxOf(min, Math.round(m / quantum) * quantum)
        val minEasy = quantum * (if (metric) 4 else 5)        // 2 km, or 1.25 mi
        val closeBy = Math.ceil(a.weeks * 2.0 / 3.0).toInt()
        val workouts = ArrayList<Workout>()

        for (w in 1..a.weeks) {
            val f = if (build > 1) ((w - 1).toDouble() / (build - 1)).coerceIn(0.0, 1.0) else 1.0
            val ease = if (!stretch) 1.0
                       else 1.0 - 0.08 * (1.0 - (w - 1).toDouble() / maxOf(1, closeBy - 1)).coerceIn(0.0, 1.0)
            val z = zones(a, ease, lim)
            val last = w == a.weeks
            val taper = w > build
            val cutback = isCutback(w, build)
            val peakLong = longs.take(build).maxOrNull() ?: longs[0]
            val easyM = if (last) round(peakLong * 0.4, minEasy).coerceAtMost(8000.0)
                        else round(longs[w - 1] * 0.6, minEasy).coerceAtMost(10000.0)
            // Somebody new to running starts by alternating running and walking.
            val runMin = if (li != 0) 0 else when {
                f < 0.25 -> 2; f < 0.5 -> 4; f < 0.75 -> 8; else -> 0
            }

            fun id(slot: Int) = "w${w}r$slot"

            fun steady(slot: Int, type: String, m: Double, label: String): Workout {
                if (runMin > 0) {
                    val most = ((LONG_MAX_SEC - 360) / ((runMin + 1) * 60.0)).toInt()
                    val reps = Math.round(m / (z.easy / 3.6) / (runMin * 60.0)).toInt().coerceIn(2, most)
                    val steps = ArrayList<Step>(warm(z, false))
                    for (i in 1..reps) {
                        steps += Step(false, runMin * 60.0, z.easy, RUN_GRADE, "Run $i of $reps", true)
                        if (i < reps) steps += Step(false, 60.0, z.walk, RUN_GRADE, "Walk")
                    }
                    steps += cool(z, false)
                    return Workout(id(slot), w, "runwalk", steps, mainSec = runMin * 60.0, reps = reps)
                }
                val steps = warm(z, false) + Step(true, m, z.easy, RUN_GRADE, label, true) + cool(z, false)
                return Workout(id(slot), w, type, steps, mainM = m)
            }

            fun tempo(slot: Int): Workout {
                val cap = when (r.id) { "5k" -> 20; "10k" -> 25; else -> 30 }
                var min = (Math.round((10 + (cap - 10) * f) / 5.0) * 5).toInt()
                if (cutback) min = maxOf(10, min - 5)
                val steps = warm(z, true) + Step(false, min * 60.0, z.tempo, RUN_GRADE, "Tempo", true) + cool(z, true)
                return Workout(id(slot), w, "tempo", steps, mainSec = min * 60.0)
            }

            fun intervals(slot: Int): Workout {
                val reps = 4 + Math.round(4 * f).toInt()
                // Early on, and for anyone not running every week, reps are by the clock.
                val timed = f < 0.34 && li < 2
                val long = r.id == "half" || r.id == "full"
                val repM = (if (metric) 400.0 else M_PER_MI / 4) * (if (long) 2 else 1)
                val rep = if (timed) Step(false, 60.0, z.interval, RUN_GRADE, "", true)
                          else Step(true, repM, z.interval, RUN_GRADE, "", true)
                val rest = if (timed) 60.0 else if (long) 120.0 else 90.0
                val steps = ArrayList<Step>(warm(z, true))
                for (i in 1..reps) {
                    steps += rep.copy(label = "Fast $i of $reps")
                    steps += Step(false, rest, z.recovery, RUN_GRADE, "Recover")
                }
                steps += cool(z, true)
                return Workout(id(slot), w, "intervals", steps,
                    mainM = if (timed) 0.0 else repM, mainSec = if (timed) 60.0 else 0.0, reps = reps)
            }

            fun racePace(slot: Int, short: Boolean): Workout {
                val km = r.distM / 1000.0
                val m = if (short) round(km * 200.0, quantum * 2).coerceAtMost(4000.0)
                        else round(km * 1000.0 * (0.2 + 0.2 * f), quantum * 2).coerceAtMost(8000.0)
                val steps = warm(z, true) + Step(true, m, z.goal, RUN_GRADE, "Race pace", true) + cool(z, true)
                return Workout(id(slot), w, "racepace", steps, mainM = m)
            }

            fun shakeout(slot: Int): Workout {
                val m = if (r.id == "5k") quantum * 4 else quantum * 6
                val steps = ArrayList<Step>(warm(z, false))
                steps += Step(true, m, z.easy, RUN_GRADE, "Easy run", true)
                if (!finish) for (i in 1..4) {
                    steps += Step(false, 20.0, z.goal, RUN_GRADE, "Stride $i of 4")
                    steps += Step(false, 60.0, z.easy, RUN_GRADE, "Easy")
                }
                steps += cool(z, false)
                return Workout(id(slot), w, "shakeout", steps, mainM = m)
            }

            fun quality(slot: Int): Workout = when {
                // No hard running until running itself is established.
                finish || runMin in 1..2 -> steady(slot, "easy", easyM, "Easy run")
                last -> racePace(slot, true)
                taper -> racePace(slot, false)
                cutback -> tempo(slot)
                w > build * 2 / 3 -> if (w % 2 == 1) racePace(slot, false) else intervals(slot)
                else -> if (w % 2 == 1) intervals(slot) else tempo(slot)
            }

            // Easy first, the hard one second, the long one (or the shakeout) last.
            for (slot in 1..a.perWeek) {
                workouts += when {
                    slot == a.perWeek && last -> shakeout(slot)
                    slot == a.perWeek -> steady(slot, "long", longs[w - 1], "Long run")
                    slot == 2 && a.perWeek >= 3 -> quality(slot)
                    else -> steady(slot, "easy", easyM, "Easy run")
                }
            }
        }
        return TPlan("p-${now / 1000}", now, a, r1(goalKph(a)), workouts)
    }

    /** The same workout with every stretch squeezed, for testing on the belt. */
    fun bench(steps: List<Step>): List<Step> = steps.map {
        if (it.byDist) it.copy(amount = minOf(it.amount, 60.0)) else it.copy(amount = minOf(it.amount, 20.0))
    }

    // --- saying it -----------------------------------------------------------

    /**
     * The recordings that name a stretch out loud, from its label.
     *
     * Labels are written by [build] — "Fast 3 of 6", "Recover", "Cool-down
     * jog" — and the last of a set is worth saying so, because that is the one
     * sentence anybody on their final rep wants to hear. The names are files in
     * `res/raw`; see CoachVoice and stride/voice/make-voice.ps1.
     */
    fun cueClips(label: String): List<String> {
        val l = label.lowercase(Locale.US)
        val counted = Regex("(\\d+) of (\\d+)").find(l)
        val last = counted != null && counted.groupValues[2] != "1" &&
            counted.groupValues[1] == counted.groupValues[2]
        val clip = when {
            l.startsWith("warm-up jog") || l.startsWith("cool-down jog") -> "t_jog"
            l.startsWith("warm up") -> "t_warm_up"
            l.startsWith("cool down") -> "t_cool_down"
            l.startsWith("fast") -> "t_fast"
            l.startsWith("run") -> "t_run"
            l.startsWith("walk") -> "t_walk"
            l.startsWith("recover") -> "t_recover"
            l.startsWith("tempo") -> "t_tempo"
            l.startsWith("race pace") -> "t_race"
            l.startsWith("stride") -> "t_stride"
            l.startsWith("long run") -> "t_long"
            l.startsWith("easy") -> "t_easy"
            else -> ""
        }
        return listOfNotNull(clip.takeIf { it.isNotEmpty() }, "t_last".takeIf { last })
    }

    // --- how it felt -----------------------------------------------------------

    const val FEEL_EASY = 1
    const val FEEL_RIGHT = 2
    const val FEEL_HARD = 3

    /**
     * What one answer is worth. "Too hard" slows the runs ahead by two percent,
     * "too easy" quickens them by one and a half: getting slower is the safer
     * mistake, so it is the easier one to make. Two percent is about seven
     * seconds a kilometre at an easy jog — enough to feel, small enough that
     * one bad night of sleep cannot rewrite a plan.
     */
    const val TUNE_HARD = 0.98
    const val TUNE_EASY = 1.015
    /** As far as answers alone can move a plan. Past this it wants a different target. */
    const val TUNE_MIN = 0.90
    const val TUNE_MAX = 1.06

    /** Stretches that are walked. How a run felt says nothing about these. */
    private val WALKED = setOf("Warm up", "Cool down", "Walk")

    /**
     * Move the pace of every run still to do by [factor], within the bounds.
     *
     * Only what is ahead: a run that has been done keeps the paces it was done
     * at. Walked stretches are left alone, and every speed stays on the belt's
     * 0.1 km/h step and inside what the board can do.
     *
     * @return false when the plan was already at the bound and nothing moved.
     */
    internal fun retune(p: TPlan, factor: Double, lim: Limits = Limits()): Boolean {
        val to = (p.tune * factor).coerceIn(TUNE_MIN, TUNE_MAX)
        val ratio = to / p.tune
        if (Math.abs(ratio - 1.0) < 1e-6) return false
        p.tune = to
        for (w in p.workouts) {
            if (w.status == "done") continue
            w.steps = w.steps.map { if (it.label in WALKED) it else it.copy(kph = q(it.kph * ratio, lim)) }
        }
        return true
    }

    /** "Paces eased 4% from how your runs have felt", or empty for an untouched plan. */
    fun tuneNote(p: TPlan): String {
        val pct = Math.round(Math.abs(p.tune - 1.0) * 100).toInt()
        return when {
            pct < 1 -> ""
            // The second sentence is there because the totals move too: a
            // stretch measured in minutes covers less ground at an easier
            // pace, and a plan that quietly went from 169 km to 168 km looked
            // like a mistake rather than a consequence.
            p.tune < 1.0 -> "Paces eased $pct% from how your runs have felt, " +
                            "so timed stretches cover a little less ground."
            else -> "Paces lifted $pct% from how your runs have felt, " +
                    "so timed stretches cover a little more ground."
        }
    }

    // --- running one ----------------------------------------------------------

    /**
     * Walks a workout's stretches as time and ground go by.
     *
     * Each stretch is measured from where it began, in its own unit: a 400 m
     * rep ends after 400 m however fast it was run, and a 90-second recovery
     * ends after 90 seconds however far it went. Session time already excludes
     * anything spent paused, so a workout interrupted for two minutes is still
     * the workout that was chosen.
     *
     * Knows nothing about the belt. MainActivity feeds it the clock and the
     * odometer and decides what to do about what it says.
     */
    class Runner(val steps: List<Step>) {
        /** Which stretch is under way; -1 before the first tick. */
        var index = -1
            private set
        private var startSec = 0.0
        private var startM = 0.0
        /** What is left of the current stretch, in its own unit. */
        var left = 0.0
            private set
        /** True once the last stretch has been run out. */
        var finished = false
            private set
        /** Time and ground spent in the stretches the workout exists for. */
        var mainSec = 0.0
            private set
        var mainM = 0.0
            private set
        private var lastSec = 0.0
        private var lastM = 0.0

        /** Where each stretch begins on an estimated-seconds axis, for drawing. */
        val estStart = DoubleArray(steps.size)
        val estTotal: Double
        /** Position along that axis. */
        var estPos = 0.0
            private set

        init {
            var at = 0.0
            for ((i, s) in steps.withIndex()) { estStart[i] = at; at += s.estSec }
            estTotal = at
        }

        fun current(): Step? = steps.getOrNull(index)
        fun next(): Step? = if (index < 0) null else steps.getOrNull(index + 1)
        /** How much of the workout has been covered, 0..1. */
        fun fraction(): Double = if (finished) 1.0 else if (estTotal > 0) (estPos / estTotal).coerceIn(0.0, 1.0) else 0.0
        /** Average belt speed over the main stretches, or 0 before there is enough to say. */
        fun mainKph(): Double = if (mainSec > 20.0) mainM / mainSec * 3.6 else 0.0

        /** Seconds until the current stretch ends, at [kph] if it is measured in metres. */
        fun secondsLeft(kph: Double): Double {
            val s = current() ?: return Double.MAX_VALUE
            return if (!s.byDist) left else if (kph > 0.3) left / (kph / 3.6) else Double.MAX_VALUE
        }

        /**
         * Advance to session time [elapsed] and distance [metres].
         * @return true when this tick began a new stretch.
         */
        fun tick(elapsed: Double, metres: Double): Boolean {
            if (steps.isEmpty() || finished) return false
            var entered = false
            if (index < 0) { enter(0, elapsed, metres); entered = true }

            if (steps[index].main) {
                // Bounded, so a clock or an odometer that jumps cannot be
                // credited as a minute of running.
                mainSec += (elapsed - lastSec).coerceIn(0.0, 5.0)
                mainM += (metres - lastM).coerceIn(0.0, 50.0)
            }
            lastSec = elapsed
            lastM = metres

            var cur = steps[index]
            var done = if (cur.byDist) metres - startM else elapsed - startSec
            while (done >= cur.amount) {
                if (index + 1 >= steps.size) {
                    finished = true
                    left = 0.0
                    estPos = estTotal
                    return entered
                }
                enter(index + 1, elapsed, metres)
                entered = true
                cur = steps[index]
                done = 0.0
            }
            left = (cur.amount - done).coerceAtLeast(0.0)
            estPos = estStart[index] + (done / cur.amount).coerceIn(0.0, 1.0) * cur.estSec
            return entered
        }

        private fun enter(i: Int, elapsed: Double, metres: Double) {
            index = i
            startSec = elapsed
            startM = metres
            left = steps[i].amount
        }
    }

    /**
     * Decides when the belt's speed is the plan's to change, and when it is not.
     *
     * The rules, all of them here so they can be read in one place and tested
     * without a treadmill:
     *
     *  * Speed changes only as a new stretch begins, never part-way through one.
     *  * The change is counted down for [leadSec] seconds first, so it is seen
     *    and heard before the belt moves.
     *  * A hand on the speed buttons takes speed away from the plan until the
     *    next stretch. "Stay at this pace" during the countdown skips the change
     *    that was coming, and the stretch after it is the plan's again.
     *  * Nothing here stops, pauses or starts the belt. Those stay with the
     *    runner, the safety key and the code that already owns them.
     *
     * Like [Runner], it knows nothing about the belt: it returns what it would
     * like done and MainActivity decides whether the moment allows it.
     */
    class Pacer(private val runner: Runner, private val leadSec: Int = 3) {
        /** True while speed belongs to the plan for the current stretch. */
        var auto = true
            private set
        /** The change now being counted down has been declined. */
        var holdNext = false
            private set
        /** Whole seconds until the next change of speed; 0 when none is close. */
        var countdown = 0
            private set
        /** The speed being counted down to, and the stretch it belongs to. */
        var nextKph = 0.0
            private set
        var nextLabel = ""
            private set

        /** @param setKph a speed to ease the belt to, or 0 for no change */
        class Action(val setKph: Double = 0.0, val beep: Int = 0)

        /**
         * Call once per tick, after [Runner.tick].
         *
         * @param entered      what [Runner.tick] returned
         * @param commandedKph the speed the belt is being held at or eased to
         */
        fun update(entered: Boolean, commandedKph: Double): Action {
            val cur = runner.current()
            if (cur == null || runner.finished) { countdown = 0; return Action() }
            if (entered) {
                countdown = 0
                // The opening stretch is started by the tap that chose the workout.
                if (runner.index == 0) { auto = true; holdNext = false; return Action() }
                auto = !holdNext
                holdNext = false
                return if (auto && Math.abs(cur.kph - commandedKph) >= MIN_CHANGE_KPH)
                    Action(cur.kph, BEEP_GO) else Action()
            }
            val next = runner.next()
            val before = countdown
            countdown = 0
            if (next != null && !holdNext && Math.abs(next.kph - commandedKph) >= MIN_CHANGE_KPH) {
                val left = runner.secondsLeft(commandedKph)
                if (left <= leadSec) {
                    countdown = Math.ceil(left).toInt().coerceIn(1, leadSec)
                    nextKph = next.kph
                    nextLabel = next.label
                }
            }
            return if (countdown != 0 && countdown != before) Action(beep = BEEP_TICK) else Action()
        }

        /** A speed button was pressed: the pace is the runner's until the next stretch. */
        fun manual() { auto = false }

        /** "Stay at this pace": decline the change being counted down, or let go of the plan's pace. */
        fun stay() {
            if (countdown > 0) { holdNext = true; countdown = 0 } else auto = false
        }

        /** Hand speed back to the plan. @return the pace of the current stretch, to ease to. */
        fun rejoin(): Double {
            auto = true
            holdNext = false
            return runner.current()?.kph ?: 0.0
        }

        companion object {
            const val BEEP_TICK = 1
            const val BEEP_GO = 2
            /** Smaller than this is not a change worth announcing. */
            const val MIN_CHANGE_KPH = 0.15
        }
    }

    // --- words ----------------------------------------------------------------

    private fun r1(v: Double) = Math.round(v * 10.0) / 10.0
    private fun trim(v: Double, dp: Int): String {
        val s = String.format(Locale.US, "%.${dp}f", v)
        return if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s
    }

    fun fmtDist(m: Double, metric: Boolean, exact: Boolean = false): String =
        if (metric) {
            if (m < 1000.0 && !exact) "${Math.round(m)} m" else trim(m / 1000.0, if (exact) 2 else 1) + " km"
        } else trim(m / M_PER_MI, 2) + " mi"

    /** A big distance, to the nearest whole kilometre or mile. */
    fun fmtTotal(m: Double, metric: Boolean): String =
        if (metric) "${Math.round(m / 1000.0)} km" else "${Math.round(m / M_PER_MI)} mi"

    /** h:mm:ss, or m:ss under an hour. */
    fun fmtClock(sec: Double): String {
        val s = Math.round(sec).toInt().coerceAtLeast(0)
        val h = s / 3600; val m = s % 3600 / 60; val ss = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, ss)
               else String.format(Locale.US, "%d:%02d", m, ss)
    }

    fun fmtPace(kph: Double, metric: Boolean): String {
        if (kph <= 0.0) return "—"
        val per = 3600.0 / kph * (if (metric) 1.0 else M_PER_MI / 1000.0)
        return fmtClock(per) + if (metric) " /km" else " /mi"
    }

    fun fmtSpeed(kph: Double, metric: Boolean): String =
        if (metric) String.format(Locale.US, "%.1f km/h", kph)
        else String.format(Locale.US, "%.1f mph", kph * 1000.0 / M_PER_MI)

    /** "24 min", "1 h 05", or "20 s" for the short ones. */
    fun fmtDur(sec: Double): String {
        val s = Math.round(sec).toInt()
        return when {
            s < 60 -> "$s s"
            s < 3600 -> "${Math.round(s / 60.0)} min"
            else -> String.format(Locale.US, "%d h %02d", s / 3600, Math.round(s % 3600 / 60.0))
        }
    }

    fun title(w: Workout, metric: Boolean): String = when (w.type) {
        "easy" -> "Easy ${fmtDist(w.mainM, metric)}"
        "long" -> "Long ${fmtDist(w.mainM, metric)}"
        "tempo" -> "Tempo ${fmtDur(w.mainSec)}"
        "intervals" -> "Intervals ${w.reps}×" +
                (if (w.mainM > 0) fmtDist(w.mainM, metric) else fmtDur(w.mainSec))
        "racepace" -> "Race pace ${fmtDist(w.mainM, metric)}"
        "runwalk" -> "Run/walk ${w.reps}×${fmtDur(w.mainSec)}"
        "shakeout" -> "Shakeout ${fmtDist(w.mainM, metric)}"
        else -> "Run"
    }

    private fun note(type: String): String = when (type) {
        "easy" -> "Relaxed. You should be able to hold a conversation."
        "long" -> "The longest run of the week. Keep it easy and let the distance do the work."
        "tempo" -> "Comfortably hard: you could speak a sentence, not hold a chat."
        "intervals" -> "Short and fast, with a recovery after each one."
        "racepace" -> "Practice at the pace you want to race at."
        "runwalk" -> "Run, then walk, and repeat. This builds up to running without breaks."
        "shakeout" -> "Short and easy, with a few quick bursts. The work is done."
        else -> ""
    }

    /** "warm up 8 min · 15 min at 5:45 /km · cool down 8 min" */
    private fun parts(w: Workout, metric: Boolean): String {
        val first = w.steps.indexOfFirst { it.main }
        val lastMain = w.steps.indexOfLast { it.main }
        if (first < 0) return ""
        val before = w.steps.take(first).sumOf { it.estSec }
        val after = w.steps.drop(lastMain + 1).filter { it.label.startsWith("Cool") }.sumOf { it.estSec }
        val m = w.steps[first]
        val pace = fmtPace(m.kph, metric)
        val middle = when (w.type) {
            "intervals" -> "${w.reps} × ${if (m.byDist) fmtDist(m.amount, metric) else fmtDur(m.amount)} at $pace"
            "runwalk" -> "${w.reps} × run ${fmtDur(m.amount)}, walk 1 min"
            else -> "${if (m.byDist) fmtDist(m.amount, metric) else fmtDur(m.amount)} at $pace"
        }
        return "warm up ${fmtDur(before)} · $middle · cool down ${fmtDur(after)}"
    }

    /** One workout as the plan-home card draws it. */
    fun card(p: TPlan, w: Workout, metric: Boolean): JSONObject = JSONObject()
        .put("id", w.id)
        .put("title", title(w, metric))
        .put("type", w.type)
        .put("status", w.status)
        .put("week", w.week)
        .put("run", p.workouts.filter { it.week == w.week }.indexOf(w) + 1)
        .put("meta", "about ${fmtDur(w.estSec)} · ${fmtDist(w.estM, metric)}")
        .put("pace", fmtPace(w.mainKph, metric))
        .put("note", note(w.type))
        .put("parts", parts(w, metric))
        .put("profile", JSONArray().apply {
            w.steps.forEach { put(JSONArray().put(Math.round(it.estSec)).put(it.kph)) }
        })

    private fun dayOf(ms: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        c.set(Calendar.HOUR_OF_DAY, 12); c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }
    private fun daysBetween(a: Long, b: Long) = Math.round((dayOf(b) - dayOf(a)).toDouble() / DAY_MS).toInt()
    private fun dayName(ms: Long) = String.format(Locale.US, "%tA", ms)

    /**
     * When the next run would sensibly be, as words — or empty when there is
     * nothing useful to say, which includes whenever the clock cannot be trusted.
     */
    fun restHint(p: TPlan, now: Long): String {
        val last = p.lastDone() ?: return ""
        if (last.doneAt < SANE_EPOCH_MS || now < SANE_EPOCH_MS) return ""
        val rest = if (last.type == "long") 2 else 1
        val since = daysBetween(last.doneAt, now)
        if (since < 0 || since >= rest) return ""
        val earliest = dayOf(last.doneAt) + rest * DAY_MS
        val ahead = daysBetween(now, earliest)
        return when {
            ahead <= 0 -> ""
            ahead == 1 -> "Tomorrow or later. A rest day would be normal here."
            else -> "${dayName(earliest)} or later. Take tomorrow off."
        }
    }

    private fun whenLabel(ms: Long, now: Long): String {
        if (ms < SANE_EPOCH_MS || now < SANE_EPOCH_MS) return ""
        val d = daysBetween(ms, now)
        return when {
            d == 0 -> "today"
            d == 1 -> "yesterday"
            d in 2..6 -> dayName(ms)
            else -> String.format(Locale.US, "%te %<tb", ms)
        }
    }

    fun headline(a: Answers, metric: Boolean): String {
        val r = race(a.race)
        return when (a.goal) {
            "finish" -> "Finish a ${r.name}"
            "pace" -> "${r.name} at ${fmtPace(goalKph(a), metric)}"
            else -> "${r.name} in ${fmtClock(a.targetSec.toDouble())}"
        }
    }

    /** The whole plan as the preview, the grid and plan home draw it. */
    fun display(p: TPlan, metric: Boolean, now: Long): JSONObject {
        val today = p.today()
        val last = p.lastDone()
        val totalM = p.workouts.sumOf { it.estM }
        val perWeek = (1..p.weeks).map { w -> p.workouts.filter { it.week == w }.sumOf { it.estM } }
        val peak = perWeek.maxOrNull()?.takeIf { it > 0 } ?: 1.0
        val build = p.weeks - race(p.answers.race).taperWeeks

        val grid = JSONArray()
        for (w in 1..p.weeks) {
            val runs = JSONArray()
            p.workouts.filter { it.week == w }.forEach {
                runs.put(JSONObject().put("id", it.id).put("title", title(it, metric))
                    .put("status", it.status).put("today", it === today))
            }
            grid.put(JSONObject().put("n", w).put("runs", runs).put("note", when {
                w > build -> "taper"
                isCutback(w, build) -> "easier week"
                else -> ""
            }))
        }

        // Ten days away with a plan under way: ask once whether to pick up or step back.
        val seen = maxOf(last?.doneAt ?: 0L, p.awayAckAt)
        val away = today != null && last != null && seen >= SANE_EPOCH_MS && now >= SANE_EPOCH_MS &&
                   daysBetween(seen, now) >= AWAY_DAYS

        val o = JSONObject()
            .put("id", p.id)
            .put("title", headline(p.answers, metric))
            .put("sub", "${p.weeks} weeks · ${p.answers.perWeek} runs a week · " +
                        "${p.workouts.size} runs · ${fmtTotal(totalM, metric)}")
            .put("done", p.doneCount())
            .put("total", p.workouts.size)
            .put("weeks", p.weeks)
            .put("weekNow", today?.week ?: p.weeks)
            .put("vol", JSONArray().apply { perWeek.forEach { put(Math.round(it / peak * 100)) } })
            .put("grid", grid)
            .put("hint", restHint(p, now))
            .put("tuneNote", tuneNote(p))
        if (today != null) o.put("today", card(p, today, metric))
        if (last != null) o.put("last", JSONObject()
            .put("title", title(last, metric))
            .put("when", whenLabel(last.doneAt, now))
            .put("time", fmtClock(last.actualSec)))
        val next = today?.let { t -> p.workouts.drop(p.workouts.indexOf(t) + 1).firstOrNull { it.status == "todo" } }
        if (next != null) o.put("next", JSONObject().put("title", title(next, metric)))
        if (away) o.put("away", JSONObject().put("week", repeatWeek(p)))
        return o
    }

    /** The week "repeat this week" would go back to: the one in progress, or the one just finished. */
    internal fun repeatWeek(p: TPlan): Int {
        val t = p.today() ?: return p.weeks
        val begun = p.workouts.any { it.week == t.week && it.status == "done" }
        return if (begun) t.week else maxOf(1, t.week - 1)
    }

    // --- keeping it -----------------------------------------------------------

    /**
     * Each profile's plan, on the console.
     *
     * One file, written whole and moved into place — the same reasoning as
     * [History.save]: a console losing power mid-write is an ordinary event,
     * and a half-written plan would cost somebody weeks of ticks.
     */
    class Store(dir: File) {
        private val file = File(dir, "training.json")
        private var root = JSONObject()
        private val plans = HashMap<String, TPlan?>()

        init {
            try {
                if (file.exists()) root = JSONObject(file.readText().ifBlank { "{}" })
            } catch (e: Exception) {
                root = JSONObject()
            }
        }

        private fun profile(who: String): JSONObject =
            root.optJSONObject(who) ?: JSONObject().also { root.put(who, it) }

        @Synchronized fun active(who: String): TPlan? {
            if (who.isBlank()) return null
            if (!plans.containsKey(who)) {
                plans[who] = root.optJSONObject(who)?.optJSONObject("active")?.let { TPlan.from(it) }
            }
            return plans[who]
        }

        /** Whether the belt changes speed for this runner, or only suggests. On unless turned off. */
        @Synchronized fun autoPace(who: String): Boolean =
            root.optJSONObject(who)?.optBoolean("autoPace", true) ?: true

        @Synchronized fun setAutoPace(who: String, on: Boolean) {
            if (who.isBlank()) return
            profile(who).put("autoPace", on)
            save()
        }

        @Synchronized fun create(who: String, a: Answers, metric: Boolean, lim: Limits, now: Long): TPlan? {
            if (who.isBlank()) return null
            active(who)?.let { archive(who, it, now, false) }
            val p = build(a, metric, lim, now)
            plans[who] = p
            persist(who)
            return p
        }

        private fun archive(who: String, p: TPlan, now: Long, completed: Boolean) {
            p.endedAt = now
            p.completed = completed
            val prof = profile(who)
            val arr = prof.optJSONArray("archive") ?: JSONArray().also { prof.put("archive", it) }
            arr.put(p.json())
            // Bounded, so a console nobody looks at cannot grow this for ever.
            while (arr.length() > 10) arr.remove(0)
            prof.remove("active")
            plans[who] = null
        }

        @Synchronized fun end(who: String, now: Long) {
            active(who)?.let { archive(who, it, now, false); save() }
        }

        @Synchronized fun skip(who: String, id: String) {
            val w = active(who)?.byId(id) ?: return
            if (w.status == "todo" || w.status == "partial") { w.status = "skipped"; persist(who) }
        }

        /** Put a skipped run back in the queue so it can be run after all. */
        @Synchronized fun unskip(who: String, id: String) {
            val w = active(who)?.byId(id) ?: return
            if (w.status == "skipped") { w.status = "todo"; persist(who) }
        }

        @Synchronized fun ackAway(who: String, now: Long) {
            active(who)?.let { it.awayAckAt = now; persist(who) }
        }

        @Synchronized fun repeatWeek(who: String, now: Long): Int {
            val p = active(who) ?: return 0
            val week = repeatWeek(p)
            p.workouts.filter { it.week >= week }.forEach {
                it.status = "todo"; it.doneAt = 0L; it.actualSec = 0.0; it.actualM = 0.0; it.feel = 0
            }
            p.awayAckAt = now
            persist(who)
            return week
        }

        /**
         * A training run has ended. Mark it, and say what the summary should show.
         *
         * @param fraction  how much of the planned run was covered, 0..1
         * @param mainKph   average belt speed over the main stretches, or 0
         */
        @Synchronized fun finish(who: String, id: String, elapsedSec: Double, distanceM: Double,
                                 fraction: Double, startedAt: Long, mainKph: Double,
                                 metric: Boolean, now: Long): JSONObject {
            val p = active(who) ?: return JSONObject().put("state", "none")
            val w = p.byId(id) ?: return JSONObject().put("state", "none")
            w.actualSec = elapsedSec
            w.actualM = distanceM
            w.doneAt = if (startedAt >= SANE_EPOCH_MS) startedAt else 0L
            // Barely started is not a decision worth asking about.
            if (fraction < 0.05) {
                w.status = "todo"; w.doneAt = 0L
                persist(who)
                return JSONObject().put("state", "none")
            }
            w.status = if (fraction >= DONE_FRACTION) "done" else "partial"
            val out = result(who, p, w, mainKph, metric, now)
            persist(who)
            return out
        }

        /** The runner's answer to "count it, or try again?". */
        @Synchronized fun resolve(who: String, id: String, count: Boolean, metric: Boolean, now: Long): JSONObject {
            val p = active(who) ?: return JSONObject().put("state", "none")
            val w = p.byId(id) ?: return JSONObject().put("state", "none")
            if (w.status != "partial") return JSONObject().put("state", "none")
            if (count) w.status = "done" else { w.status = "todo"; w.doneAt = 0L }
            val out = result(who, p, w, 0.0, metric, now)
            if (!count) out.put("state", "retry")
            persist(who)
            return out
        }

        /**
         * The runner's answer to "how did that feel?", after a run that counted.
         *
         * "About right" changes nothing. Either of the others moves the pace of
         * every run still ahead — see [retune] — and says so in one line, with
         * the next run's pace before and after so the change is a number rather
         * than a promise. Answering twice for the same run moves nothing twice.
         */
        @Synchronized fun feel(who: String, id: String, feel: Int, metric: Boolean, lim: Limits): JSONObject {
            val f = feel.coerceIn(FEEL_EASY, FEEL_HARD)
            val out = JSONObject().put("feel", f)
            // The last run of a plan archives it; there is nothing ahead to move.
            val p = active(who) ?: return out.put("line", "Noted.")
            val w = p.byId(id) ?: return out.put("line", "Noted.")
            if (w.status != "done" || w.feel != 0) return out.put("line", "Noted.")
            w.feel = f
            if (f == FEEL_RIGHT) {
                persist(who)
                return out.put("line", "Good. The plan stays as it is.")
            }
            val hard = f == FEEL_HARD
            val next = p.today()
            val was = next?.mainKph ?: 0.0
            val moved = retune(p, if (hard) TUNE_HARD else TUNE_EASY, lim)
            persist(who)
            val now = next?.mainKph ?: 0.0
            val how = if (hard) "a little slower" else "a little quicker"
            return out.put("line", when {
                !moved && hard -> "Noted. The plan is already as gentle as it goes. " +
                                  "A slower target would suit it better."
                !moved -> "Noted. The plan is already as quick as it goes. " +
                          "A faster target would suit it better."
                next != null && Math.abs(now - was) >= 0.05 ->
                    "Noted. The runs ahead are $how: next up at " +
                    "${fmtPace(now, metric)}, was ${fmtPace(was, metric)}."
                else -> "Noted. The runs ahead are $how."
            })
        }

        private fun result(who: String, p: TPlan, w: Workout, mainKph: Double,
                           metric: Boolean, now: Long): JSONObject {
            val o = JSONObject()
                .put("id", w.id)
                .put("title", title(w, metric))
                .put("plan", headline(p.answers, metric))
                .put("total", p.workouts.size)
                .put("weeks", p.weeks)
                .put("week", w.week)
            if (w.status == "partial") {
                return o.put("state", "ask").put("done", p.doneCount())
                    .put("did", "You did ${fmtDist(w.actualM, metric, true).substringBefore(' ')} of " +
                                fmtDist(w.estM, metric, true) + ".")
            }
            o.put("state", "done").put("done", p.doneCount())
            if (mainKph > 0.0 && w.mainKph > 0.0 && w.type != "runwalk") {
                val diff = Math.abs(mainKph - w.mainKph)
                o.put("line", "${fmtPace(mainKph, metric)} against a ${fmtPace(w.mainKph, metric)} target" +
                              if (diff <= 0.2) ". Right on it." else ".")
            }
            val next = p.today()
            if (next != null) {
                o.put("next", JSONObject()
                    .put("title", title(next, metric))
                    .put("meta", "about ${fmtDur(next.estSec)} · ${fmtDist(next.estM, metric)}")
                    .put("hint", restHint(p, now)))
            } else {
                // Nothing left to do: the plan is finished, whatever was skipped on the way.
                val ran = p.workouts.filter { it.status == "done" }
                o.put("complete", JSONObject()
                    .put("head", "You are ready for your ${race(p.answers.race).name}")
                    .put("stats", "${p.weeks} weeks · ${ran.size} of ${p.workouts.size} runs · " +
                                  fmtTotal(ran.sumOf { it.actualM }, metric))
                    .put("race", when {
                        p.answers.goal == "finish" -> "Start easy, stay easy, and enjoy it."
                        // The paces were moved along the way, so the honest race
                        // plan is the one the training actually settled at.
                        Math.abs(p.tune - 1.0) >= 0.01 ->
                            "Race plan: your training settled at ${fmtPace(p.goalKph * p.tune, metric)}. " +
                            "Hold that and you finish in about " +
                            "${fmtClock(p.answers.targetSec / p.tune)}."
                        else -> "Race plan: hold ${fmtPace(p.goalKph, metric)} and you finish in " +
                                "${fmtClock(p.answers.targetSec.toDouble())}."
                    }))
                archive(who, p, now, true)
            }
            return o
        }

        private fun persist(who: String) {
            val p = plans[who]
            if (p != null) profile(who).put("active", p.json())
            save()
        }

        private fun save() {
            try {
                val tmp = File(file.parentFile, "training.json.tmp")
                tmp.writeText(root.toString())
                if (!tmp.renameTo(file)) { file.writeText(root.toString()); tmp.delete() }
            } catch (e: Exception) {
                // Nothing to do but carry on with what is in memory.
            }
        }
    }
}
