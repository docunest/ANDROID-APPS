package com.docunest.dock.home

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale

/**
 * OpenStreetMap opening_hours, as far as shops use them: weekdays, several times a day, months and dates, public
 * holidays, "off", past midnight. Anything else (sunset, school holidays, every 2nd Sunday…) = null: the page then says
 * "hours unknown" and shows the text; it never guesses. Pure, tested.
 */
class Hours private constructor(private val rules: List<Rule>) {
    private class Rule(val months: List<IntRange>, val days: Set<Int>?, val ph: Boolean, val times: List<IntRange>, val add: Boolean, val easter: Boolean = false)

    enum class State { OPEN, CLOSED, UNKNOWN }
    data class Now(val state: State, val label: String, val untilMin: Int? = null)

    /** Does the text say anything about public holidays? If not, a holiday is a question mark. */
    val knowsHolidays = rules.any { it.ph } || rules.all { it.days == null && it.months.isEmpty() && it.times == ALL_DAY }

    /** Does the text settle this holiday: by "PH", by its date ("Dec 25 off") or as Easter? */
    fun knows(c: Calendar): Boolean {
        val md = (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH)
        return knowsHolidays || rules.any { r -> r.days == null && r.months.any { it.first == it.last && it.first == md } } ||
            (rules.any { it.easter } && dateKey(c) == dateKey(Holidays.easter(c.get(Calendar.YEAR))))
    }

    /** Open minutes of the day (0…, past 1440 = after midnight), sorted; empty = closed. */
    fun day(c: Calendar, holiday: Boolean): List<IntRange> {
        val dow = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7; val md = (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH)
        val inSeason = rules.filter { r -> !r.easter && (r.months.isEmpty() || r.months.any { md in it }) }
        if (rules.any { it.easter } && dateKey(c) == dateKey(Holidays.easter(c.get(Calendar.YEAR)))) return rules.last { it.easter }.times
        // A rule for holidays wins on a holiday, wherever it stands.
        val ph = inSeason.filter { it.ph }
        if (holiday && ph.isNotEmpty()) return ph.last().times
        var out = emptyList<IntRange>()
        for (r in inSeason) if (if (r.days == null) !r.ph else dow in r.days) out = if (r.add) out + r.times else r.times
        return out.sortedBy { it.first }
    }

    companion object {
        private val ALL_DAY = listOf(0..1440)
        private val DAYS = listOf("mo", "tu", "we", "th", "fr", "sa", "su")
        private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        private const val D = "(?:mo|tu|we|th|fr|sa|su|ph|sh)"
        private const val M = "(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)"
        private val TIME = Regex("(\\d{1,2}):(\\d{2})\\s*-\\s*(\\d{1,2}):(\\d{2})")
        private val MONTH_PART = Regex("^($M)(?:\\s*(\\d{1,2}))?(?:\\s*-\\s*(?:($M)\\s*)?(\\d{1,2})?)?$")
        private val HEAD = Regex("^((?:$M(?:\\s*\\d{1,2})?(?:\\s*-\\s*(?:$M(?:\\s*\\d{1,2})?|\\d{1,2}))?)(?:\\s*,\\s*$M(?:\\s*\\d{1,2})?(?:\\s*-\\s*(?:$M(?:\\s*\\d{1,2})?|\\d{1,2}))?)*)?\\s*:?\\s*($D(?:\\s*-\\s*$D)?(?:\\s*,\\s*$D(?:\\s*-\\s*$D)?)*)?\\s*:?\\s*(.*)$")

        fun parse(text: String?): Hours? {
            // Comments ("by appointment") mean something the car can't check.
            val s = text?.trim()?.lowercase(Locale.US)?.replace('–', '-')?.takeIf { it.isNotEmpty() && '"' !in it && "||" !in it } ?: return null
            val out = ArrayList<Rule>()
            for (whole in s.split(';').map { it.trim() }.filter { it.isNotEmpty() }) {
                // Portuguese supermarkets: "easter,Dec 25,Jan 01 off".
                var part = whole
                if (part.startsWith("easter")) {
                    val rest = part.removePrefix("easter").trim()
                    val t = rule(if (rest.startsWith(",")) rest.takeLastWhile { it != ' ' } else rest, false) ?: rule("mo-su $rest", false)
                    if (t == null || t.months.isNotEmpty()) return null
                    out += Rule(emptyList(), emptySet(), false, t.times, false, easter = true)
                    if (!rest.startsWith(",")) continue
                    part = rest.removePrefix(",").trim()
                }
                // "Mo-Fr 09:00-14:00, Sa 10:00-13:00": a comma and a day or month after a time begins a rule that adds.
                val pieces = part.split(Regex("(?<=\\d{2}:\\d{2}|off|closed)\\s*,\\s*(?=$D\\b|$M\\b)"))
                pieces.forEachIndexed { i, p -> out += rule(p.trim(), i > 0) ?: return null }
            }
            return out.takeIf { it.isNotEmpty() }?.let { Hours(it) }
        }

        private fun rule(p: String, add: Boolean): Rule? {
            if (p == "off" || p == "closed") return Rule(emptyList(), null, false, emptyList(), add)
            if (p == "24/7" || p == "open") return Rule(emptyList(), null, false, ALL_DAY, add)
            val m = HEAD.matchEntire(p) ?: return null
            val months = m.groupValues[1].takeIf { it.isNotEmpty() }?.split(',')?.flatMap { monthRange(it.trim()) ?: return null }.orEmpty()
            var days: MutableSet<Int>? = null; var ph = false
            m.groupValues[2].takeIf { it.isNotEmpty() }?.split(',')?.forEach { x ->
                val ab = x.trim().split('-').map { it.trim() }
                when {
                    ab == listOf("ph") -> ph = true
                    ab == listOf("sh") -> Unit // school holidays: the rest of the text stands
                    else -> { val a = DAYS.indexOf(ab[0]); val b = DAYS.indexOf(ab.last()); if (a < 0 || b < 0) return null
                        days = (days ?: sortedSetOf()).also { d -> var i = a; while (true) { d += i; if (i == b) break; i = (i + 1) % 7 } } }
                }
            }
            if (days == null && !ph && m.groupValues[2].isNotEmpty()) return Rule(months, emptySet(), false, emptyList(), true) // only "SH …"
            val t = m.groupValues[3].trim()
            val times = when {
                t == "off" || t == "closed" -> emptyList()
                t == "" && (days != null || ph || months.isNotEmpty()) -> ALL_DAY
                t == "24/7" || t == "open" -> ALL_DAY
                else -> t.split(',').map { x ->
                    val g = TIME.matchEntire(x.trim())?.groupValues?.drop(1)?.map { it.toInt() } ?: return null
                    val a = g[0] * 60 + g[1]; var b = g[2] * 60 + g[3]
                    if (a > 1440 || b > 2880 || g[1] > 59 || g[3] > 59) return null
                    if (b <= a) b += 1440
                    a..b
                }
            }
            return Rule(months, days, ph, times, add)
        }

        private fun monthRange(p: String): List<IntRange>? {
            val g = MONTH_PART.matchEntire(p)?.groupValues ?: return null
            val a = MONTHS.indexOf(g[1]) + 1; val dash = '-' in p
            val b = if (g[3].isNotEmpty()) MONTHS.indexOf(g[3]) + 1 else a
            val from = a * 100 + (g[2].toIntOrNull() ?: 1)
            val to = b * 100 + (g[4].toIntOrNull() ?: if (dash || g[2].isEmpty()) 31 else g[2].toInt())
            return if (to >= from) listOf(from..to) else listOf(from..1231, 101..to)
        }

        fun hm(min: Int) = "%02d:%02d".format(Locale.US, (min / 60) % 24, min % 60)
        fun dateKey(c: Calendar) = "%04d-%02d-%02d".format(Locale.US, c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
        private fun next(c: Calendar, n: Int) = (c.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, n) }

        /** One day's open minutes: a special day beats the rules; null = a holiday the text says nothing about. */
        private fun open(h: Hours?, special: Map<String, String>, c: Calendar, cc: String): List<IntRange>? {
            special[dateKey(c)]?.let { x -> return if (x == "off") emptyList() else parse(x)?.day(c, false) }
            if (h == null) return null
            val hol = Holidays.isHoliday(cc, c)
            return if (hol && !h.knows(c)) null else h.day(c, hol)
        }

        /** Open at [at]? With when that changes. [special]: date → "off" or times, from whoever checked them. */
        fun at(h: Hours?, special: Map<String, String>, at: Calendar, cc: String): Now {
            val min = at.get(Calendar.HOUR_OF_DAY) * 60 + at.get(Calendar.MINUTE)
            val today = open(h, special, at, cc)
            open(h, special, next(at, -1), cc)?.firstOrNull { min + 1440 in it.first until it.last }?.let { return Now(State.OPEN, "Open · closes ${hm(it.last)}", it.last - 1440 - min) }
            if (today == null) return Now(State.UNKNOWN, if (h != null && Holidays.isHoliday(cc, at)) "Holiday: hours not known" else "Hours unknown")
            today.firstOrNull { min in it.first until it.last }?.let { r ->
                if (r.first == 0 && r.last >= 1440) return Now(State.OPEN, if (h?.rules?.all { it.times == ALL_DAY } == true) "Open 24 h" else "Open all day")
                return Now(State.OPEN, "Open · closes ${hm(r.last)}", r.last - min)
            }
            today.firstOrNull { it.first > min }?.let { return Now(State.CLOSED, "Closed · opens ${hm(it.first)}") }
            for (n in 1..7) {
                val d = next(at, n); val o = open(h, special, d, cc) ?: continue
                o.firstOrNull()?.let { return Now(State.CLOSED, "Closed · opens ${if (n == 1) "tomorrow" else d.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.SHORT, Locale.US)} ${hm(it.first)}") }
            }
            return Now(State.CLOSED, "Closed")
        }

        /** The next seven days as text, for the details. */
        fun week(h: Hours?, special: Map<String, String>, from: Calendar, cc: String): List<Pair<String, String>> = (0..6).map { n ->
            val d = next(from, n); val o = open(h, special, d, cc)
            (if (n == 0) "Today" else d.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.SHORT, Locale.US)!!) + (if (Holidays.isHoliday(cc, d)) " (holiday)" else "") to
                (o?.let { l -> if (l.isEmpty()) "closed" else if (l == ALL_DAY) "24 h" else l.joinToString(", ") { "${hm(it.first)}–${hm(it.last)}" } } ?: "?")
        }
    }
}

/** National public holidays where the car's offline map reaches. */
object Holidays {
    private val FIXED = mapOf(
        "es" to "0101 0106 0501 0815 1012 1101 1206 1208 1225", "pt" to "0101 0425 0501 0610 0815 1005 1101 1201 1208 1225",
        "fr" to "0101 0501 0508 0714 0815 1101 1111 1225", "it" to "0101 0106 0425 0501 0602 0815 1101 1208 1225 1226", "de" to "0101 0501 1003 1225 1226",
    ).mapValues { e -> e.value.split(' ').map { it.toInt() }.toSet() }
    /** Days after Easter Sunday. */
    private val MOVING = mapOf("es" to setOf(-2), "pt" to setOf(-2, 60), "fr" to setOf(1, 39, 50), "it" to setOf(1), "de" to setOf(-2, 1, 39, 50))

    private val ZONES = mapOf("es" to "Europe/Madrid", "pt" to "Europe/Lisbon", "fr" to "Europe/Paris", "it" to "Europe/Rome", "de" to "Europe/Berlin")
    /** The time on that country's shop doors, whatever the unit's clock is set to. */
    fun clock(cc: String): Calendar = ZONES[cc]?.let { Calendar.getInstance(java.util.TimeZone.getTimeZone(it)) } ?: Calendar.getInstance()

    fun isHoliday(cc: String, c: Calendar): Boolean {
        if ((c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH) in (FIXED[cc] ?: setOf(101, 1225))) return true
        val e = easter(c.get(Calendar.YEAR))
        return MOVING[cc]?.any { n -> (e.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, n) }.let { it.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR) } } == true
    }

    fun easter(y: Int): Calendar {
        val a = y % 19; val b = y / 100; val c = y % 100; val d = b / 4; val e = b % 4; val g = (8 * b + 13) / 25; val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4; val k = c % 4; val l = (32 + 2 * e + 2 * i - h - k) % 7; val m = (a + 11 * h + 22 * l) / 451; val n = h + l - 7 * m + 114
        return GregorianCalendar(y, n / 31 - 1, n % 31 + 1)
    }
}
