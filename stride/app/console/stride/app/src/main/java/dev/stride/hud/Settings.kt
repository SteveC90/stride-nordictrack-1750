package dev.stride.hud

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Everything about *this* installation, rather than about treadmills.
 *
 * Three rules this file exists to hold:
 *
 * * **A default must be a working treadmill.** Nothing here is required. With
 *   no people added and nothing changed, the deck still runs, still counts and
 *   still coaches — a fresh install is usable before it is configured.
 *
 * * **Preferences are not permissions.** Anything the *board* reports —
 *   incline range, speed range — is read from the machine and is not in here.
 *   Storing a max incline someone typed would be storing a way to ask the deck
 *   for something it cannot do.
 *
 * * **Per-person things belong to the person.** An age, a history and a race
 *   plan are properties of a walker, not of the console.
 *
 * Stored in SharedPreferences because it is a handful of scalars and one small
 * list, read at start-up and on every settings save. A database would be a
 * database to maintain.
 */
class Settings(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)

    companion object {
        // --- people ---
        const val PEOPLE = "people"
        const val DEFAULT_WALKER = "default_walker"
        const val ALLOW_GUEST = "allow_guest"

        /** Sentinel for "do not assume, ask on the welcome screen". */
        const val ASK = ""

        // --- units ---
        const val UNITS = "units"           // "km" | "mi"

        // --- deck ---
        const val WARMUP_MIN = "warmup_min"
        const val COOLDOWN_MIN = "cooldown_min"
        const val WARMUP_KPH = "warmup_kph"
        const val INCLINE_RATE = "incline_rate"   // "gentle" | "normal" | "quick"
        const val OPEN_LAP_MIN = "open_lap_min"

        // --- coach ---
        const val COACH_ON = "coach_on"
        const val COACH_TALK = "coach_talk"       // "sparing" | "normal" | "chatty"
        /** Whether lines and training cues are said out loud as well as shown. */
        const val COACH_SPOKEN = "coach_spoken"
        const val COACH_MILESTONES = "coach_milestones"

        // --- heart rate ---
        const val HR_SOURCE = "hr_source"         // "auto" | "strap" | "grips"
        const val HR_ADDR = "hr_addr"
        const val HR_NAME = "hr_name"

        // --- display ---
        const val SLEEP_MIN = "sleep_min"
        const val CLOCK_24 = "clock_24"
        const val BRIGHTNESS = "brightness"       // "dim" | "normal" | "bright"
        const val KEEP_AWAKE = "keep_awake"

        /**
         * How fast a guided walk may move the deck, as three named presets
         * rather than two millisecond fields.
         *
         * `INCLINE_STEP` and `INCLINE_EVERY_MS` are a safety-shaped pair: they
         * are the reason the biggest jump in any template takes half a minute
         * to arrive rather than landing under someone mid-stride. Exposed as
         * raw numbers, somebody eventually sets five percent every five hundred
         * milliseconds. Named presets keep the reasoning attached.
         */
        val INCLINE_RATES = mapOf(
            "gentle" to Pair(0.5, 4000L),
            "normal" to Pair(1.0, 3000L),
            "quick" to Pair(1.0, 1500L),
        )
    }

    // --- people ---------------------------------------------------------------

    /** One walker. */
    data class Person(
        val id: String,
        val name: String,
        /**
         * Years, or 0 for "has not said" — which is the default and stays the
         * default. It buys one thing: heart-rate zones, via the usual
         * 220-minus-age. That formula is crude enough (±10-12 bpm between two
         * people of the same age) that the coach talks in its terms rather than
         * quoting it, and a walker who leaves this alone still gets effort
         * coaching measured against their own session average instead. Nobody
         * has to tell a treadmill their age to be coached by it.
         *
         * Per person, not per console: there is a person registry here because
         * more than one person walks on this machine, and one shared age would
         * be wrong for all but one of them.
         */
        val age: Int = 0,
    ) {
        fun json(): JSONObject = JSONObject()
            .put("id", id).put("name", name)
            .put("age", age)

        /**
         * Maximum heart rate, or 0 if unknown.
         *
         * Clamped to an age this formula means anything for. Below about 13 and
         * above about 100 it is extrapolation, and a zone floor built on it
         * would be a number the console had made up.
         */
        val maxPulse: Int get() = if (age in 13..100) 220 - age else 0
    }

    /**
     * A stable identity, fixed when somebody is added and never derived again.
     *
     * The name is a label and can be respelled; the id is the thing. It is the
     * slug of the name at creation, made unique.
     */
    private fun freshId(name: String, taken: Set<String>): String {
        val base = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
            .ifBlank { "walker" }
        if (base !in taken) return base
        var n = 2
        while ("${base}_$n" in taken) n++
        return "${base}_$n"
    }

    fun addPerson(name: String): Person? {
        val clean = name.trim().take(20)
        if (clean.isBlank()) return null
        val list = people().toMutableList()
        if (list.any { it.name.equals(clean, ignoreCase = true) }) return null
        val p = Person(
            id = freshId(clean, list.map { it.id }.toSet()),
            name = clean,
        )
        list += p
        savePeople(list)
        return p
    }

    /**
     * Empty by default, and deliberately so.
     *
     * A console that ships with four strangers' names on the welcome screen is
     * worse than one that asks. When the list is empty the UI offers a single
     * guest walk and a way to add somebody.
     */
    fun people(): List<Person> {
        val raw = prefs.getString(PEOPLE, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val name = o.getString("name")
                Person(
                    // Older entries predate stable ids; fall back to the slug.
                    id = o.optString("id").ifBlank {
                        name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
                    },
                    name = name,
                    // Absent for everyone who existed before zones did, which
                    // is the same as declining to say — see Person.age.
                    age = o.optInt("age", 0),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun savePeople(list: List<Person>) {
        prefs.edit().putString(
            PEOPLE, JSONArray().apply { list.forEach { put(it.json()) } }.toString()
        ).apply()
        // A default that no longer names anybody would silently start every
        // walk as a guest. Drop it and let the welcome screen ask instead.
        if (list.none { it.name == defaultWalker() }) {
            prefs.edit().putString(DEFAULT_WALKER, ASK).apply()
        }
    }

    fun person(name: String): Person? = people().firstOrNull { it.name == name }
    fun personById(id: String): Person? = people().firstOrNull { it.id == id }

    fun defaultWalker(): String = prefs.getString(DEFAULT_WALKER, ASK) ?: ASK
    fun allowGuest(): Boolean = prefs.getBoolean(ALLOW_GUEST, true)

    // --- units ----------------------------------------------------------------

    fun units(): String = prefs.getString(UNITS, "km") ?: "km"
    fun metric(): Boolean = units() == "km"

    // --- deck -----------------------------------------------------------------

    fun warmupMs(): Long = prefs.getInt(WARMUP_MIN, 2) * 60_000L
    fun cooldownMs(): Long = prefs.getInt(COOLDOWN_MIN, 2) * 60_000L
    fun warmupKph(): Double = prefs.getFloat(WARMUP_KPH, 2.0f).toDouble()
    fun openLapMin(): Int = prefs.getInt(OPEN_LAP_MIN, 20)

    fun inclineStep(): Double =
        INCLINE_RATES[prefs.getString(INCLINE_RATE, "normal")]?.first ?: 1.0

    fun inclineEveryMs(): Long =
        INCLINE_RATES[prefs.getString(INCLINE_RATE, "normal")]?.second ?: 3000L

    // --- coach ----------------------------------------------------------------

    fun coachOn(): Boolean = prefs.getBoolean(COACH_ON, true)
    fun coachSpoken(): Boolean = prefs.getBoolean(COACH_SPOKEN, true)
    fun coachMilestones(): Boolean = prefs.getBoolean(COACH_MILESTONES, true)

    /** Multiplies every gap in [Coach]. Sparing talks about half as often. */
    fun coachGapScale(): Double = when (prefs.getString(COACH_TALK, "normal")) {
        "sparing" -> 2.0
        "chatty" -> 0.6
        else -> 1.0
    }

    // --- heart rate -----------------------------------------------------------

    fun hrSource(): String = prefs.getString(HR_SOURCE, "auto") ?: "auto"
    fun hrAddr(): String = prefs.getString(HR_ADDR, "") ?: ""
    fun hrName(): String = prefs.getString(HR_NAME, "") ?: ""

    fun saveStrap(addr: String, name: String) {
        prefs.edit().putString(HR_ADDR, addr).putString(HR_NAME, name).apply()
    }

    fun forgetStrap() {
        prefs.edit().remove(HR_ADDR).remove(HR_NAME).apply()
    }

    // --- display --------------------------------------------------------------

    fun sleepMs(): Long = prefs.getInt(SLEEP_MIN, 5) * 60_000L
    fun clock24(): Boolean = prefs.getBoolean(CLOCK_24, true)
    fun keepAwake(): Boolean = prefs.getBoolean(KEEP_AWAKE, true)

    fun brightness(): Float = when (prefs.getString(BRIGHTNESS, "normal")) {
        "dim" -> 0.35f
        "bright" -> 1.0f
        else -> 0.7f
    }

    // --- the whole thing, for the settings screen ------------------------------

    /**
     * One object the settings UI renders from, so the screen cannot drift from
     * the store by holding its own idea of a default.
     */
    fun json(): JSONObject = JSONObject()
        .put("people", JSONArray().apply { people().forEach { put(it.json()) } })
        .put(DEFAULT_WALKER, defaultWalker())
        .put(ALLOW_GUEST, allowGuest())
        .put(UNITS, units())
        .put(WARMUP_MIN, prefs.getInt(WARMUP_MIN, 2))
        .put(COOLDOWN_MIN, prefs.getInt(COOLDOWN_MIN, 2))
        .put(WARMUP_KPH, prefs.getFloat(WARMUP_KPH, 2.0f).toDouble())
        .put(INCLINE_RATE, prefs.getString(INCLINE_RATE, "normal"))
        .put(OPEN_LAP_MIN, openLapMin())
        .put(COACH_ON, coachOn())
        .put(COACH_TALK, prefs.getString(COACH_TALK, "normal"))
        .put(COACH_SPOKEN, coachSpoken())
        .put(COACH_MILESTONES, coachMilestones())
        .put(HR_SOURCE, hrSource())
        .put(HR_ADDR, hrAddr())
        .put(HR_NAME, hrName())
        .put(SLEEP_MIN, prefs.getInt(SLEEP_MIN, 5))
        .put(CLOCK_24, clock24())
        .put(BRIGHTNESS, prefs.getString(BRIGHTNESS, "normal"))
        .put(KEEP_AWAKE, keepAwake())

    /**
     * Save one value, typed by what the key expects rather than by what
     * JavaScript happened to send. A WebView bridge hands everything over as a
     * string, and `getInt` on a key written as a String throws at read time —
     * a long way from the settings screen that caused it.
     */
    fun set(key: String, value: String) {
        val e = prefs.edit()
        when (key) {
            ALLOW_GUEST, COACH_ON, COACH_SPOKEN, COACH_MILESTONES, CLOCK_24, KEEP_AWAKE ->
                e.putBoolean(key, value == "true" || value == "1")

            WARMUP_MIN, COOLDOWN_MIN, OPEN_LAP_MIN, SLEEP_MIN ->
                e.putInt(key, value.toIntOrNull() ?: 0)

            WARMUP_KPH ->
                e.putFloat(key, value.toFloatOrNull() ?: 2.0f)

            else -> e.putString(key, value)
        }
        e.apply()
    }

    /** Settings only. People, totals and history are not touched. */
    fun resetSettings() {
        val keep = prefs.getString(PEOPLE, null)
        val ui = prefs.getString(MainActivity.PREF_UI, MainActivity.DEFAULT_UI)
        prefs.edit().clear()
            .putString(PEOPLE, keep)
            .putString(MainActivity.PREF_UI, ui)
            .apply()
    }
}
