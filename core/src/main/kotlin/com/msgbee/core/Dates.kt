package com.msgbee.core

/** A calendar day without a time zone, enough for due dates and monthly totals. */
data class Day(val year: Int, val month: Int, val day: Int) : Comparable<Day> {
    override fun compareTo(other: Day) = compareValuesBy(this, other, Day::year, Day::month, Day::day)
    override fun toString() = "$year-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"

    fun epochDay(): Long {
        val y = if (month <= 2) year - 1 else year
        val era = y.floorDiv(400)
        val yoe = y - era * 400
        val doy = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097L + doe - 719468
    }

    companion object {
        /** India is the primary market; callers on a device pass their real offset. */
        const val IST_OFFSET_MS = 19_800_000L

        fun of(epochMillis: Long, offsetMillis: Long = IST_OFFSET_MS): Day {
            val z = (epochMillis + offsetMillis).floorDiv(86_400_000L) + 719468
            val era = z.floorDiv(146097)
            val doe = z - era * 146097
            val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
            val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
            val mp = (5 * doy + 2) / 153
            val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
            val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
            return Day((yoe + era * 400 + if (m <= 2) 1 else 0).toInt(), m, d)
        }

        private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        private const val MONTH = "(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*"
        private val numeric = Regex("\\b(\\d{1,2})[-/.](\\d{1,2})[-/.](\\d{4}|\\d{2})\\b")
        private val dayMonth = Regex("\\b(\\d{1,2})(?:st|nd|rd|th)?[- ]?$MONTH(?:[- ,']{0,2}(\\d{4}|\\d{2}))?(?![\\d:])", RegexOption.IGNORE_CASE)
        private val monthDay = Regex("\\b$MONTH[- ](\\d{1,2})(?:st|nd|rd|th)?(?:[- ,']{1,2}(\\d{4}))?(?![\\d:])", RegexOption.IGNORE_CASE)

        /** Finds the first date written in [text]. A missing year is taken from [reference], rolling forward. */
        fun find(text: String, reference: Day): Day? {
            val hits = mutableListOf<Pair<Int, Day>>()
            numeric.find(text)?.let { m ->
                build(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3], reference)
                    ?.let { hits += m.range.first to it }
            }
            dayMonth.find(text)?.let { m ->
                build(m.groupValues[1].toInt(), monthNumber(m.groupValues[2]), m.groupValues[3], reference)
                    ?.let { hits += m.range.first to it }
            }
            monthDay.find(text)?.let { m ->
                build(m.groupValues[2].toInt(), monthNumber(m.groupValues[1]), m.groupValues[3], reference)
                    ?.let { hits += m.range.first to it }
            }
            return hits.minByOrNull { it.first }?.second
        }

        private fun monthNumber(name: String) = months.indexOf(name.lowercase()) + 1

        private fun build(day: Int, month: Int, yearText: String, reference: Day): Day? {
            if (month !in 1..12 || day !in 1..31) return null
            if (yearText.isNotEmpty()) {
                val y = yearText.toInt()
                return Day(if (y < 100) 2000 + y else y, month, day)
            }
            val candidate = Day(reference.year, month, day)
            // "due on 5 Jan" sent in late December means next year.
            return if (candidate.epochDay() < reference.epochDay() - 60) candidate.copy(year = reference.year + 1) else candidate
        }
    }
}
