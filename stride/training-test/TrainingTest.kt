import dev.stride.hud.Training
import dev.stride.hud.Training.Answers
import java.io.File

/**
 * Desktop check of the training plan generator and its store.
 * Run with: bash stride/training-test/run.sh
 */
var failures = 0
fun check(ok: Boolean, msg: () -> String) { if (!ok) { failures++; println("FAIL: ${msg()}") } }

fun main() {
    val lim = Training.Limits()
    var plans = 0
    for (metric in listOf(true, false)) for (race in Training.RACES) for ((li, level) in Training.LEVELS.withIndex())
        for (weeks in race.weeks[li]) for (perWeek in race.minPerWeek..5) for (goal in listOf("time", "finish")) {
            val a = Training.normalize(Answers(race.id, goal, 0, weeks, perWeek, level), lim)
            val p = Training.build(a, metric, lim, 1_763_000_000_000L)
            plans++
            val tag = "${race.id}/$level/${weeks}w/${perWeek}x/$goal/${if (metric) "km" else "mi"}"
            val build = weeks - race.taperWeeks
            val quantum = if (metric) 500.0 else Training.M_PER_MI / 4

            check(p.workouts.size == weeks * perWeek) { "$tag: ${p.workouts.size} workouts" }
            check(p.workouts.last().type == "shakeout") { "$tag: last is ${p.workouts.last().type}" }
            check(p.workouts.map { it.id }.toSet().size == p.workouts.size) { "$tag: duplicate ids" }

            val longs = Training.longRuns(a, metric)
            check(longs.maxOrNull()!! <= race.longMaxKm * 1000 + quantum) { "$tag: long run ${longs.maxOrNull()} too far" }
            check(longs.take(build).maxOrNull() == longs[build - 1]) { "$tag: plan does not peak in its last build week" }
            for (w in 2..build) {
                val prev = longs[w - 2]; val cur = longs[w - 1]
                val afterCut = (w - 1) % 4 == 0 && (w - 1) < build
                val cut = w % 4 == 0 && w < build
                if (cut) check(cur < prev) { "$tag: week $w should be easier ($prev -> $cur)" }
                else if (!afterCut) check(cur <= prev * 1.15 + quantum) { "$tag: week $w long run jumps $prev -> $cur" }
            }
            val vol = (1..weeks).map { w -> p.workouts.filter { it.week == w }.sumOf { it.estM } }
            for (w in build + 1..weeks) check(vol[w - 1] < vol[build - 1]) { "$tag: taper week $w is not lighter than the peak" }

            for (w in p.workouts) {
                check(w.steps.any { it.main }) { "$tag ${w.id}: no main stretch" }
                check(w.steps.first().label == "Warm up" && w.steps.last().label == "Cool down") { "$tag ${w.id}: not bracketed" }
                check(w.steps.first().incline == 0.0 && w.steps.last().incline == 0.0) { "$tag ${w.id}: ends on a hill" }
                for (s in w.steps) {
                    check(s.kph >= lim.minKph && s.kph <= lim.maxKph) { "$tag ${w.id}: ${s.kph} km/h out of range" }
                    check(s.amount > 0) { "$tag ${w.id}: empty step ${s.label}" }
                    check(Math.abs(s.kph * 10 - Math.round(s.kph * 10)) < 1e-6) { "$tag ${w.id}: ${s.kph} not on a 0.1 step" }
                }
                check(Training.title(w, metric).isNotBlank()) { "$tag ${w.id}: no title" }
                check(w.estSec < Training.LONG_MAX_SEC + 600) { "$tag ${w.id}: ${w.estSec / 60} min is too long" }
            }
            if (goal == "finish") check(p.workouts.none { it.type in listOf("tempo", "intervals", "racepace") }) { "$tag: hard session in a just-finish plan" }
            if (goal == "time" && perWeek >= 3 && level != "new") check(p.workouts.any { it.type == "intervals" } && p.workouts.any { it.type == "tempo" }) { "$tag: no quality sessions" }
            // Round trip through JSON.
            val again = Training.TPlan.from(org.json.JSONObject(p.json().toString()))
            check(again.json().toString() == p.json().toString()) { "$tag: does not survive a save" }
            Training.display(p, metric, 1_763_000_000_000L)
        }
    println("checked $plans plans")

    // The spec's example.
    val ex = Training.normalize(Answers("10k", "time", 3300, 8, 3, "some"), lim)
    val p = Training.build(ex, true, lim, 1_763_000_000_000L)
    println("\n" + Training.headline(ex, true) + " — " + Training.display(p, true, 1_763_000_000_000L).getString("sub"))
    for (w in 1..p.weeks) println("  wk $w  " + p.workouts.filter { it.week == w }.joinToString("  |  ") {
        Training.title(it, true) + " (" + Training.fmtDur(it.estSec) + ")" })
    val tempo = p.workouts.first { it.type == "tempo" }
    println("\n  " + Training.card(p, tempo, true).toString(2).lines().joinToString("\n  "))
    println("  steps: " + tempo.steps.joinToString(" → ") { "${it.label} ${if (it.byDist) Training.fmtDist(it.amount, true) else Training.fmtDur(it.amount)} @${it.kph}" })
    val iv = p.workouts.last { it.type == "intervals" }
    println("  " + Training.title(iv, true) + ": " + iv.steps.joinToString(" → ") { "${it.label}@${it.kph}" })
    println("  in miles: " + Training.build(ex, false, lim, 0).workouts.take(6).joinToString(" | ") { Training.title(it, false) })
    val o = Training.options(Answers("10k", "pace", 3300, 8, 3, "some"), false, lim)
    println("  options: " + o.getString("timeLabel") + " / " + o.getString("paceLabel") + " weeks " + o.getJSONArray("weeksAllowed"))
    check(Training.adjust(ex, -1, true, lim).targetSec == 3270) { "stepper: " + Training.adjust(ex, -1, true, lim).targetSec }
    check(Training.options(Answers("5k", "time", 60, 8, 3, "some"), true, lim).getString("warning").contains("fast")) { "no top-speed warning" }

    // The store: a whole plan lived through.
    val dir = File(System.getProperty("java.io.tmpdir"), "stride-training-test-" + System.nanoTime()).apply { mkdirs() }
    val day = 86_400_000L
    var now = 1_763_000_000_000L
    val st = Training.Store(dir)
    check(st.active("Ann") == null) { "plan before one was made" }
    check(st.create("", ex, true, lim, now) == null) { "a guest got a plan" }
    st.create("Ann", ex, true, lim, now)
    val first = st.active("Ann")!!.today()!!
    var r = st.finish("Ann", first.id, 1400.0, first.estM, 1.0, now, first.mainKph, true, now)
    check(r.getString("state") == "done" && r.has("next")) { "finish: $r" }
    check(r.getJSONObject("next").getString("hint").contains("Tomorrow")) { "rest hint: $r" }
    val second = st.active("Ann")!!.today()!!
    check(second.id != first.id) { "queue did not advance" }
    now += 2 * day
    r = st.finish("Ann", second.id, 600.0, second.estM * 0.4, 0.4, now, 0.0, true, now)
    check(r.getString("state") == "ask" && r.getString("did").startsWith("You did")) { "partial: $r" }
    check(Training.Store(dir).active("Ann")!!.today()!!.id == second.id) { "partial run is not still today's after a reload" }
    r = st.resolve("Ann", second.id, false, true, now)
    check(r.getString("state") == "retry" && st.active("Ann")!!.today()!!.id == second.id) { "retry: $r" }
    st.skip("Ann", second.id)
    val third = st.active("Ann")!!.today()!!
    check(third.id != second.id) { "skip did not move on" }
    st.unskip("Ann", second.id)
    check(st.active("Ann")!!.today()!!.id == second.id) { "unskip" }
    r = st.finish("Ann", second.id, 30.0, 50.0, 0.01, now, 0.0, true, now)
    check(r.getString("state") == "none" && st.active("Ann")!!.today()!!.id == second.id) { "a false start changed the plan" }
    now += 12 * day
    check(Training.display(st.active("Ann")!!, true, now).has("away")) { "no welcome-back after 12 days" }
    check(st.repeatWeek("Ann", now) == 1 && st.active("Ann")!!.doneCount() == 0) { "repeat week" }
    check(!Training.display(st.active("Ann")!!, true, now).has("away")) { "welcome-back asked twice" }
    // Run it to the end.
    var guard = 0
    while (st.active("Ann") != null && guard++ < 100) {
        val w = st.active("Ann")!!.today()!!
        now += 2 * day
        r = st.finish("Ann", w.id, w.estSec, w.estM, 1.0, now, w.mainKph, true, now)
    }
    check(r.has("complete") && st.active("Ann") == null) { "plan did not complete: $r" }
    println("\n  " + r.getJSONObject("complete").toString())
    check(Training.Store(dir).active("Ann") == null) { "finished plan came back after a reload" }
    check(st.autoPace("Ann")) { "auto pace default" }
    st.setAutoPace("Ann", false)
    check(!Training.Store(dir).autoPace("Ann")) { "auto pace not saved" }
    dir.deleteRecursively()

    // Every stretch any plan can produce has something to be called out loud,
    // and every clip the app can ask for is a file in res/raw.
    val raw = File(System.getProperty("stride.raw") ?: "")
    val have = (raw.list() ?: emptyArray()).map { it.substringBeforeLast('.') }.toSet()
    check(have.isNotEmpty()) { "no clips found in $raw" }
    val wanted = HashSet<String>()
    for (race in Training.RACES) for ((li, level) in Training.LEVELS.withIndex()) for (weeks in race.weeks[li])
        for (goal in listOf("finish", "time")) for (metric in listOf(true, false)) {
            Training.build(Answers(race.id, goal, 0, weeks, 3, level), metric, lim, 0).workouts
                .flatMap { it.steps }.forEach { s ->
                    val clips = Training.cueClips(s.label)
                    check(clips.isNotEmpty()) { "nothing to say for \"${s.label}\"" }
                    wanted += clips
                }
        }
    check(Training.cueClips("Fast 6 of 6") == listOf("t_fast", "t_last")) { "last rep: " + Training.cueClips("Fast 6 of 6") }
    check(Training.cueClips("Fast 2 of 6") == listOf("t_fast")) { "mid rep: " + Training.cueClips("Fast 2 of 6") }
    wanted += listOf("t_faster", "t_slower", "t_done", "t_plan_done", "m_half_km", "m_half_mi")
    wanted += listOf("opening", "warmup_done", "cooldown", "resumed", "segment_up", "segment_down",
        "segment_flat", "pace_drop", "steady", "hr_climb", "hr_settled", "zone_low", "zone_high",
        "checkin", "summary").map { "c_$it" }
    wanted += (1..42).map { "km_$it" } + (1..26).map { "mi_$it" }
    check(have.containsAll(wanted)) { "clips missing from res/raw: " + (wanted - have) }

    feelChecks(lim)
    progressChecks(lim)
    runnerChecks()
    pacerChecks()

    println(if (failures == 0) "\nALL CHECKS PASSED" else "\n$failures CHECK(S) FAILED")
    if (failures > 0) System.exit(1)
}

/** "How did that feel?" — what each answer does to the runs still ahead. */
fun feelChecks(lim: Training.Limits) {
    val dir = File(System.getProperty("java.io.tmpdir"), "stride-feel-test-" + System.nanoTime()).apply { mkdirs() }
    val now = 1_763_000_000_000L
    val a = Training.normalize(Answers("10k", "time", 3300, 8, 3, "some"), lim)
    val st = Training.Store(dir)
    st.create("Bo", a, true, lim, now)
    fun plan() = st.active("Bo")!!
    fun runNext(): Training.Workout {
        val w = plan().today()!!
        st.finish("Bo", w.id, w.estSec, w.estM, 1.0, now, w.mainKph, true, now)
        return w
    }
    fun paces() = plan().workouts.map { w -> w.steps.map { it.kph } }

    val w1 = runNext()
    val before = paces()
    var r = st.feel("Bo", w1.id, Training.FEEL_RIGHT, true, lim)
    check(paces() == before && plan().tune == 1.0) { "\"about right\" moved the plan" }
    check(r.getInt("feel") == 2 && r.getString("line").contains("stays")) { "right: $r" }
    r = st.feel("Bo", w1.id, Training.FEEL_HARD, true, lim)
    check(paces() == before) { "answering twice for one run moved the plan" }

    val w2 = runNext()
    val doneBefore = plan().byId(w2.id)!!.steps.map { it.kph }
    val nextBefore = plan().today()!!.mainKph
    r = st.feel("Bo", w2.id, Training.FEEL_HARD, true, lim)
    val p = plan()
    check(Math.abs(p.tune - 0.98) < 1e-9) { "tune after one hard: ${p.tune}" }
    check(p.byId(w2.id)!!.steps.map { it.kph } == doneBefore) { "a finished run was rewritten" }
    check(p.today()!!.mainKph < nextBefore) { "the next run did not get slower" }
    check(r.getString("line").contains("slower") && r.getString("line").contains("was")) { "hard line: $r" }
    for (w in p.workouts) for (s in w.steps) {
        check(Math.abs(s.kph * 10 - Math.round(s.kph * 10)) < 1e-6) { "${w.id}: ${s.kph} off the 0.1 step after a retune" }
        check(s.kph >= lim.minKph && s.kph <= lim.maxKph) { "${w.id}: ${s.kph} out of range after a retune" }
    }
    // Walked stretches are not part of how a run felt.
    val fresh = Training.build(a, true, lim, now)
    for ((i, w) in p.workouts.withIndex()) for ((j, s) in w.steps.withIndex()) {
        if (s.label in setOf("Warm up", "Cool down", "Walk"))
            check(s.kph == fresh.workouts[i].steps[j].kph) { "${w.id}: walking pace moved (${s.label})" }
    }
    check(Training.Store(dir).active("Bo")!!.tune == p.tune) { "tune not saved" }
    check(Training.display(p, true, now).getString("tuneNote").contains("eased 2%")) { "tune note: " + Training.display(p, true, now).getString("tuneNote") }

    // Easy moves it the other way, by less.
    val w3 = runNext()
    st.feel("Bo", w3.id, Training.FEEL_EASY, true, lim)
    check(Math.abs(plan().tune - 0.98 * 1.015) < 1e-9) { "tune after easy: ${plan().tune}" }

    // It stops at the bound, and says so.
    var guard = 0
    var line = ""
    while (plan().today() != null && plan().workouts.count { it.status != "done" } > 2 && guard++ < 40) {
        val w = runNext()
        line = st.feel("Bo", w.id, Training.FEEL_HARD, true, lim).getString("line")
    }
    check(Math.abs(plan().tune - Training.TUNE_MIN) < 1e-9) { "did not stop at the bound: ${plan().tune}" }
    check(line.contains("already as gentle")) { "no word at the bound: $line" }
    // The finish line of the plan tells the truth about where the paces ended up.
    var last = org.json.JSONObject()
    while (st.active("Bo") != null) {
        val w = plan().today()!!
        last = st.finish("Bo", w.id, w.estSec, w.estM, 1.0, now, w.mainKph, true, now)
    }
    check(last.getJSONObject("complete").getString("race").contains("settled at")) { "race line ignores the tune: $last" }
    println("  feel: " + last.getJSONObject("complete").getString("race"))
    dir.deleteRecursively()
}

/** The progress screen's numbers, from a made-up history. */
fun progressChecks(lim: Training.Limits) {
    val day = 86_400_000L
    val now = 1_763_000_000_000L          // Thursday 13 November 2025
    fun walk(daysAgo: Int, km: Double, kph: Double, plan: String = "", feel: Int = 0, climb: Double = 0.0) =
        dev.stride.hud.History.Walk("Cy", if (daysAgo < 0) 0L else now - daysAgo * day, km / kph * 3600, km * 1000,
            km * 60, climb, kph, kph + 1, 2.0, 140, 160, plan, feel)
    val walks = listOf(
        walk(0, 5.0, 9.0, "Easy 5 km", 2), walk(2, 8.0, 8.8, "Long 8 km", 3, 40.0), walk(4, 0.6, 5.0),
        walk(9, 6.0, 8.5), walk(16, 4.0, 8.2), walk(23, 4.0, 8.0), walk(30, 3.0, 7.9), walk(-1, 10.0, 7.5),
        walk(400, 2.0, 7.0))
    val o = dev.stride.hud.Progress.build("Cy", walks, null, true, now)
    check(o.getInt("count") == 9 && !o.has("plan")) { "progress head: $o" }
    val weeks = o.getJSONArray("weeks")
    check(weeks.length() == dev.stride.hud.Progress.WEEKS) { "weeks: ${weeks.length()}" }
    val thisWeek = weeks.getJSONObject(weeks.length() - 1)
    // Monday 10th to Thursday 13th holds today's 5 km and Tuesday's 8 km; Sunday's 600 m is last week.
    check(thisWeek.getInt("runs") == 2 && thisWeek.getString("text") == "13 km" && thisWeek.getInt("pct") == 100) { "this week: $thisWeek" }
    check(weeks.getJSONObject(weeks.length() - 2).getInt("runs") == 2) { "last week: " + weeks.getJSONObject(weeks.length() - 2) }
    check(weeks.getJSONObject(0).getInt("runs") == 0) { "eight weeks ago should be empty" }
    val bests = o.getJSONArray("bests")
    val byKey = (0 until bests.length()).associate { bests.getJSONObject(it).let { b -> b.getString("k") to b } }
    // The undated 10 km is still the furthest; it just has no date to show.
    check(byKey["Furthest"]!!.getString("v") == "10 km" && byKey["Furthest"]!!.getString("when") == "") { "furthest: " + byKey["Furthest"] }
    check(byKey["Fastest average"]!!.getString("v") == "6:40 /km") { "fastest: " + byKey["Fastest average"] }
    check(byKey["Most climb"]!!.getString("v") == "40 m") { "climb: " + byKey["Most climb"] }
    check(byKey["Biggest week"]!!.getString("v") == "13 km") { "biggest week: " + byKey["Biggest week"] }
    // The 600 m stroll is in the list but not in the pace trend.
    check(o.getJSONArray("trend").length() == 8) { "trend: " + o.getJSONArray("trend").length() }
    check(o.getString("trendNote").startsWith("Quicker lately")) { "trend note: " + o.getString("trendNote") }
    check(o.getJSONArray("recent").length() == 9) { "recent" }
    check(o.getJSONArray("recent").getJSONObject(1).getInt("feel") == 3) { "feel not carried" }
    check(o.getJSONObject("totals").getString("distance") == "42.6 km") { "total: " + o.getJSONObject("totals") }
    // In miles, and with a clock that was never set.
    val mi = dev.stride.hud.Progress.build("Cy", walks, null, false, 0L)
    check(!mi.has("weeks") && mi.getJSONArray("bests").length() == 4) { "unset clock: $mi" }
    check(mi.getJSONArray("recent").getJSONObject(0).getString("pace").endsWith("/mi")) { "miles" }
    // Nobody yet, and somebody with a plan.
    val plan = Training.build(Training.normalize(Answers("5k", "time", 0, 8, 3, "some"), lim), true, lim, now)
    val empty = dev.stride.hud.Progress.build("Di", emptyList(), plan, true, now)
    check(empty.getInt("count") == 0 && !empty.has("totals") && empty.getJSONObject("plan").getInt("total") == 24) { "empty: $empty" }
    println("  progress: " + o.getString("weeksNote") + " " + o.getString("trendNote"))
}

/**
 * The run engine, fed a simulated belt at the 5 Hz the console polls at.
 * The belt here does what the plan says, with a whole-metre odometer like the real one.
 */
fun runnerChecks() {
    val S = Training::Step
    val steps = listOf(
        S(false, 10.0, 5.0, 0.0, "Warm up", false),
        S(true, 100.0, 10.0, 1.0, "Fast 1 of 2", true),
        S(false, 6.0, 6.0, 1.0, "Recover", false),
        S(true, 100.0, 10.0, 1.0, "Fast 2 of 2", true),
        S(false, 5.0, 5.0, 0.0, "Cool down", false),
    )
    val r = Training.Runner(steps)
    check(r.index == -1 && !r.finished) { "runner started before its first tick" }
    check(Math.abs(r.estTotal - (10 + 36 + 6 + 36 + 5)) < 0.01) { "estimated length ${r.estTotal}" }

    var t = 0.0; var m = 0.0
    val entered = ArrayList<Pair<Int, Double>>()
    var lastPos = -1.0
    var guard = 0
    while (!r.finished && guard++ < 5000) {
        if (r.tick(t, Math.floor(m))) entered.add(r.index to t)
        check(r.estPos >= lastPos - 1e-9) { "position went backwards at t=$t" }
        lastPos = r.estPos
        val kph = r.current()?.kph ?: 0.0
        // A pause in the middle of the first rep: the clock and the belt both stop.
        if (r.index == 1 && Math.abs(t - 20.0) < 0.05) {
            val before = r.left
            repeat(50) { r.tick(t, Math.floor(m)) }
            check(r.left == before && r.index == 1) { "a paused run moved on" }
        }
        t += 0.2; m += kph / 3.6 * 0.2
    }
    check(r.finished) { "runner never finished" }
    check(entered.map { it.first } == listOf(0, 1, 2, 3, 4)) { "stretches entered: $entered" }
    check(Math.abs(entered[1].second - 10.0) < 0.3) { "warm-up ended at ${entered[1].second}" }
    check(Math.abs(entered[2].second - 46.0) < 0.8) { "100 m at 10 km/h ended at ${entered[2].second}" }
    check(Math.abs(entered[3].second - entered[2].second - 6.0) < 0.3) { "recovery lasted ${entered[3].second - entered[2].second}" }
    check(Math.abs(r.mainKph() - 10.0) < 0.4) { "main pace measured as ${r.mainKph()}" }
    check(r.fraction() == 1.0 && r.left == 0.0) { "not complete at the end" }
    check(!r.tick(t + 100, m + 1000)) { "ticked on after finishing" }

    // Stopping two fifths of the way through is two fifths, whatever the units.
    val half = Training.Runner(steps)
    half.tick(0.0, 0.0); half.tick(10.0, 14.0); half.tick(28.0, 64.0)
    check(half.index == 1 && Math.abs(half.left - 50.0) < 0.01) { "half a rep: ${half.index} ${half.left}" }
    check(Math.abs(half.fraction() - 28.0 / 93.0) < 0.01) { "fraction ${half.fraction()}" }
    check(Math.abs(half.secondsLeft(10.0) - 18.0) < 0.01) { "seconds left ${half.secondsLeft(10.0)}" }

    // A bench run is the same workout, squeezed.
    val b = Training.bench(steps)
    check(b.size == steps.size && b.all { (it.byDist && it.amount <= 60.0) || (!it.byDist && it.amount <= 20.0) }) { "bench: $b" }
    check(Training.Runner(emptyList()).let { !it.tick(1.0, 1.0) && !it.finished }) { "empty workout" }
    println("runner checks done")
}

/** A belt that does what the pacer asks, at the console's 1 km/h per second ramp. */
class Belt(val steps: List<Training.Step>) {
    val runner = Training.Runner(steps)
    val pacer = Training.Pacer(runner)
    var t = 0.0; var m = 0.0
    var kph = 0.0; var goal = 0.0
    val changes = ArrayList<Triple<Int, Double, Double>>()   // stretch, time, speed asked for
    val counts = ArrayList<Pair<Int, Int>>()                 // stretch, countdown value
    var ticksBeeped = 0

    init { goal = steps.first().kph }

    /** Run until [until] returns true or the workout ends. */
    fun run(until: (Belt) -> Boolean = { false }) {
        var guard = 0
        while (!runner.finished && guard++ < 20000) {
            val entered = runner.tick(t, Math.floor(m))
            if (runner.finished) break
            val act = pacer.update(entered, goal)
            if (act.setKph > 0.0) {
                check(entered) { "speed changed mid-stretch at t=$t" }
                goal = act.setKph
                changes.add(Triple(runner.index, t, act.setKph))
            }
            if (act.beep == Training.Pacer.BEEP_TICK) ticksBeeped++
            if (pacer.countdown > 0 && (counts.isEmpty() || counts.last() != runner.index to pacer.countdown))
                counts.add(runner.index to pacer.countdown)
            if (until(this)) return
            kph += (goal - kph).coerceIn(-0.2, 0.2)
            t += 0.2; m += kph / 3.6 * 0.2
        }
    }
}

fun pacerChecks() {
    val S = Training::Step
    val steps = listOf(
        S(false, 20.0, 5.0, 0.0, "Warm up", false),
        S(true, 200.0, 12.0, 1.0, "Fast 1 of 2", true),
        S(false, 20.0, 7.0, 1.0, "Recover", false),
        S(true, 200.0, 12.0, 1.0, "Fast 2 of 2", true),
        S(false, 20.0, 7.0, 1.0, "Recover", false),
        S(false, 20.0, 7.0, 0.0, "Easy", false),          // same speed: no change, no countdown
        S(false, 20.0, 5.0, 0.0, "Cool down", false),
    )

    // Left alone, the belt follows every change, each one counted down first.
    val a = Belt(steps); a.run()
    check(a.runner.finished) { "auto run did not finish" }
    check(a.changes.map { it.first } == listOf(1, 2, 3, 4, 6)) { "changes at stretches ${a.changes.map { it.first }}" }
    check(a.changes.map { it.third } == listOf(12.0, 7.0, 12.0, 7.0, 5.0)) { "speeds asked for: ${a.changes.map { it.third }}" }
    for (i in listOf(0, 1, 2, 3, 5)) check(a.counts.filter { it.first == i }.map { it.second } == listOf(3, 2, 1)) {
        "countdown in stretch $i: ${a.counts.filter { it.first == i }}" }
    check(a.counts.none { it.first == 4 }) { "counted down to a change that is not one" }
    check(a.ticksBeeped == 15) { "${a.ticksBeeped} countdown pips" }
    check(a.pacer.auto) { "auto lost on an untouched run" }

    // A hand on the speed buttons keeps the pace for that stretch only.
    val b = Belt(steps)
    b.run { it.runner.index == 1 && it.t > 30.0 }
    b.pacer.manual(); b.goal = 9.0
    b.run { it.runner.index == 2 }
    check(b.changes.last().first == 2 && b.goal == 7.0 && b.pacer.auto) { "next stretch did not take speed back: ${b.changes}" }
    b.pacer.manual(); b.goal = 6.0
    val before = b.changes.size
    b.run { it.runner.index == 2 && it.runner.left < 5.0 }
    check(b.changes.size == before && b.goal == 6.0) { "plan fought a manual speed" }
    check(b.pacer.rejoin() == 7.0 && b.pacer.auto) { "rejoin" }

    // "Stay at this pace" during the countdown skips that change and only that one.
    val c = Belt(steps)
    c.run { it.pacer.countdown == 2 && it.runner.index == 0 }
    c.pacer.stay()
    check(c.pacer.countdown == 0) { "banner stayed up after STAY" }
    c.run { it.runner.index == 1 && it.runner.left < 100.0 }
    check(c.changes.isEmpty() && c.goal == 5.0 && !c.pacer.auto) { "STAY did not hold the pace: ${c.changes}" }
    c.run { it.runner.index == 2 && it.runner.left < 10.0 }
    check(c.changes.size == 1 && c.changes[0].first == 2 && c.goal == 7.0) { "the stretch after STAY was not the plan's: ${c.changes}" }

    // STAY with no countdown showing lets go of the pace, like a speed button.
    val d = Belt(steps)
    d.run { it.runner.index == 1 && it.t > 30.0 }
    d.pacer.stay()
    check(!d.pacer.auto && !d.pacer.holdNext) { "STAY outside a countdown" }
    println("pacer checks done")
}
