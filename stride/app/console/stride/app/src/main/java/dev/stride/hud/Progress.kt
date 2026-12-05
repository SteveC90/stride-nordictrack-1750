package dev.stride.hud

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * The progress screen: one person's recorded workouts, turned into the few
 * things worth looking at between runs.
 *
 * Totals, the last eight weeks, how the pace has moved, bests, and the recent
 * workouts themselves. Everything is worked out here and handed to the page as
 * words and percentages, already in the walker's units — the same division of
 * labour as the training screens, so the km / miles setting lives in one place
 * and the page only lays things out.
 *
 * Plain Kotlin over `org.json`, like Training.kt, so it runs under a desktop
 * JVM (see stride/training-test/).
 *
 * **Dates are optional.** A walk recorded before the console's clock was set
 * has `startedAt == 0` — see MainActivity.sessionStartWall. It still counts
 * towards totals, bests and the recent list; it just cannot be put in a week.
 */
object Progress {

    /** How many weeks the bar chart shows, this one included. */
    const val WEEKS = 8
    /** How many workouts the pace trend looks back over. */
    const val TREND = 12
    /** How many workouts the list at the bottom holds. */
    const val RECENT = 40
    /**
     * Shorter than this and an average pace says more about the warm-up than
     * about the run, so it is left out of the trend and the "fastest" best.
     */
    const val MIN_PACE_M = 1000.0
    /** Below this a "most climb" best is measuring a flat walk's rounding. */
    private const val MIN_CLIMB_M = 10.0
    private const val DAY_MS = 86_400_000L
    /** Before this the console's clock had not been set. */
    private const val SANE_EPOCH_MS = 1_600_000_000_000L

    /** The Monday that begins the week [ms] falls in, at noon, so DST cannot move it a day. */
    private fun weekStart(ms: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        c.set(Calendar.HOUR_OF_DAY, 12); c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        // Calendar counts Sunday as 1; this walks back to Monday.
        val back = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7
        c.add(Calendar.DAY_OF_MONTH, -back)
        return c.timeInMillis
    }

    private fun weeksBetween(a: Long, b: Long) =
        Math.round((weekStart(b) - weekStart(a)).toDouble() / (7 * DAY_MS)).toInt()

    private fun dayLabel(ms: Long) = String.format(Locale.US, "%te %<tb", ms)
    private fun whenLabel(ms: Long) =
        if (ms < SANE_EPOCH_MS) "" else String.format(Locale.US, "%ta %<te %<tb", ms)

    private fun best(k: String, v: String, w: History.Walk?) = JSONObject()
        .put("k", k).put("v", v).put("when", w?.let { whenLabel(it.startedAt) } ?: "")

    /**
     * @param walks  this person's workouts, newest first — History.all
     * @param plan   their race plan, if one is under way
     * @param now    wall clock; a clock that has not been set yet simply
     *               leaves the weekly chart out
     */
    fun build(who: String, walks: List<History.Walk>, plan: Training.TPlan?,
              metric: Boolean, now: Long): JSONObject {
        val o = JSONObject().put("who", who).put("count", walks.size)

        if (plan != null) {
            val today = plan.today()
            o.put("plan", JSONObject()
                .put("title", Training.headline(plan.answers, metric))
                .put("done", plan.doneCount())
                .put("total", plan.workouts.size)
                .put("week", today?.week ?: plan.weeks)
                .put("weeks", plan.weeks)
                .put("note", Training.tuneNote(plan)))
        }
        if (walks.isEmpty()) return o

        // --- totals -----------------------------------------------------------
        val totalM = walks.sumOf { it.distance }
        val totalSec = walks.sumOf { it.elapsed }
        o.put("totals", JSONObject()
            .put("workouts", walks.size)
            // To a tenth until it is a big number: whole kilometres turned a
            // first 3.54 km run into "4 km", next to a list that said 3.54.
            .put("distance", if (totalM < 100_000.0) Training.fmtDist(totalM, metric)
                             else Training.fmtTotal(totalM, metric))
            .put("time", Training.fmtDur(totalSec))
            .put("climb", "${Math.round(walks.sumOf { it.climbM })} m"))

        // --- the last weeks ---------------------------------------------------
        val dated = walks.filter { it.startedAt >= SANE_EPOCH_MS }
        var bigWeekM = 0.0
        var bigWeekAt = 0L
        if (now >= SANE_EPOCH_MS) {
            val perWeek = HashMap<Int, Double>()      // weeks ago -> metres
            val runs = HashMap<Int, Int>()
            for (w in dated) {
                val ago = weeksBetween(w.startedAt, now)
                if (ago < 0) continue                 // dated in the future: a clock that jumped
                perWeek[ago] = (perWeek[ago] ?: 0.0) + w.distance
                runs[ago] = (runs[ago] ?: 0) + 1
            }
            perWeek.forEach { (ago, m) ->
                if (m > bigWeekM) { bigWeekM = m; bigWeekAt = weekStart(now) - ago * 7 * DAY_MS }
            }
            val peak = (0 until WEEKS).maxOf { perWeek[it] ?: 0.0 }.takeIf { it > 0 } ?: 1.0
            val weeks = JSONArray()
            for (ago in WEEKS - 1 downTo 0) {
                val m = perWeek[ago] ?: 0.0
                weeks.put(JSONObject()
                    .put("label", if (ago == 0) "this wk" else dayLabel(weekStart(now) - ago * 7 * DAY_MS))
                    .put("text", if (m > 0) Training.fmtDist(m, metric) else "")
                    .put("runs", runs[ago] ?: 0)
                    .put("pct", Math.round(m / peak * 100)))
            }
            o.put("weeks", weeks)
            val four = (0 until 4).sumOf { perWeek[it] ?: 0.0 }
            val prior = (4 until 8).sumOf { perWeek[it] ?: 0.0 }
            o.put("weeksNote", when {
                four <= 0 && prior <= 0 -> "Nothing in the last eight weeks."
                prior <= 0 -> "${Training.fmtDist(four, metric)} in the last four weeks."
                else -> "${Training.fmtDist(four, metric)} in the last four weeks, " +
                        "${Training.fmtDist(prior, metric)} in the four before."
            })
        }

        // --- pace -------------------------------------------------------------
        val paced = walks.filter { it.distance >= MIN_PACE_M && it.paceKph > 0.5 }
        val window = paced.take(TREND).reversed()     // oldest first, as a chart reads
        if (window.size >= 2) {
            val lo = window.minOf { it.paceKph }
            val hi = window.maxOf { it.paceKph }
            val trend = JSONArray()
            for (w in window) {
                // Floored, so the slowest run is still a bar and not a gap.
                val pct = if (hi - lo < 0.05) 60 else 25 + Math.round((w.paceKph - lo) / (hi - lo) * 75).toInt()
                trend.put(JSONObject().put("pct", pct).put("pace", Training.fmtPace(w.paceKph, metric)))
            }
            o.put("trend", trend)
            if (window.size >= 6) {
                val early = window.take(3).map { it.paceKph }.average()
                val late = window.takeLast(3).map { it.paceKph }.average()
                o.put("trendNote", when {
                    Math.abs(late - early) < 0.15 -> "Holding steady around ${Training.fmtPace(late, metric)}."
                    late > early -> "Quicker lately: ${Training.fmtPace(late, metric)}, from ${Training.fmtPace(early, metric)}."
                    else -> "Easier lately: ${Training.fmtPace(late, metric)}, from ${Training.fmtPace(early, metric)}."
                })
            } else {
                o.put("trendNote", "Average pace of each workout, oldest to newest.")
            }
        }

        // --- bests ------------------------------------------------------------
        val bests = JSONArray()
        walks.maxByOrNull { it.distance }?.let {
            bests.put(best("Furthest", Training.fmtDist(it.distance, metric, true), it))
        }
        walks.maxByOrNull { it.elapsed }?.let {
            bests.put(best("Longest", Training.fmtClock(it.elapsed), it))
        }
        paced.maxByOrNull { it.paceKph }?.let {
            bests.put(best("Fastest average", Training.fmtPace(it.paceKph, metric), it))
        }
        walks.maxByOrNull { it.climbM }?.takeIf { it.climbM >= MIN_CLIMB_M }?.let {
            bests.put(best("Most climb", "${Math.round(it.climbM)} m", it))
        }
        if (bigWeekM > 0) {
            bests.put(JSONObject().put("k", "Biggest week")
                .put("v", Training.fmtDist(bigWeekM, metric))
                .put("when", "wk of ${dayLabel(bigWeekAt)}"))
        }
        o.put("bests", bests)

        // --- the workouts themselves --------------------------------------------
        val recent = JSONArray()
        for (w in walks.take(RECENT)) {
            recent.put(JSONObject()
                .put("when", whenLabel(w.startedAt))
                .put("title", w.plan.ifBlank { "Workout" })
                .put("dist", Training.fmtDist(w.distance, metric, true))
                .put("time", Training.fmtClock(w.elapsed))
                .put("pace", Training.fmtPace(w.paceKph, metric))
                .put("pulse", if (w.avgPulse > 0) "${w.avgPulse} bpm" else "")
                .put("feel", w.feel))
        }
        o.put("recent", recent)
        return o
    }
}
