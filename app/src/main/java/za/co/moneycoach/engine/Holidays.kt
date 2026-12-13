package za.co.moneycoach.engine

import java.time.DayOfWeek
import java.time.LocalDate

data class Holiday(val date: LocalDate, val name: String)
data class LongWeekend(val start: LocalDate, val end: LocalDate, val leaveNeeded: Int, val label: String) {
    val days get() = (end.toEpochDay() - start.toEpochDay() + 1).toInt()
}

/** South African public holidays (Sunday holidays move to Monday). */
object Holidays {
    val list = listOf(
        "2026-01-01" to "New Year's Day", "2026-03-21" to "Human Rights Day", "2026-04-03" to "Good Friday",
        "2026-04-06" to "Family Day", "2026-04-27" to "Freedom Day", "2026-05-01" to "Workers' Day", "2026-06-16" to "Youth Day",
        "2026-08-10" to "National Women's Day (observed)", "2026-09-24" to "Heritage Day",
        "2026-12-16" to "Day of Reconciliation", "2026-12-25" to "Christmas Day", "2026-12-26" to "Day of Goodwill",
        "2027-01-01" to "New Year's Day", "2027-03-22" to "Human Rights Day (observed)", "2027-03-26" to "Good Friday",
        "2027-03-29" to "Family Day", "2027-04-27" to "Freedom Day", "2027-05-01" to "Workers' Day",
        "2027-06-16" to "Youth Day", "2027-08-09" to "National Women's Day", "2027-09-24" to "Heritage Day",
        "2027-12-16" to "Day of Reconciliation", "2027-12-25" to "Christmas Day", "2027-12-27" to "Day of Goodwill (observed)",
        "2028-01-01" to "New Year's Day", "2028-03-21" to "Human Rights Day", "2028-04-14" to "Good Friday",
        "2028-04-17" to "Family Day", "2028-04-27" to "Freedom Day", "2028-05-01" to "Workers' Day",
        "2028-06-16" to "Youth Day", "2028-08-09" to "National Women's Day", "2028-09-25" to "Heritage Day (observed)",
        "2028-12-16" to "Day of Reconciliation", "2028-12-25" to "Christmas Day", "2028-12-26" to "Day of Goodwill",
    ).map { Holiday(LocalDate.parse(it.first), it.second) }

    private val set get() = list.map { it.date }.toSet()
    fun isOff(d: LocalDate) = off(d)
    private fun off(d: LocalDate) = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY || d in set

    /** Stretches of 3+ days off, and what 1-2 leave days could turn them into. */
    fun longWeekends(from: LocalDate, count: Int = 8): List<LongWeekend> {
        val out = ArrayList<LongWeekend>()
        for (h in list.filter { !it.date.isBefore(from) && it.date.dayOfWeek != DayOfWeek.SATURDAY && it.date.dayOfWeek != DayOfWeek.SUNDAY }) {
            var s = h.date; var e = h.date
            while (off(s.minusDays(1))) s = s.minusDays(1)
            while (off(e.plusDays(1))) e = e.plusDays(1)
            if (out.any { it.start == s }) continue
            // Try bridging a single working day on either side.
            var bridge: LongWeekend? = null
            for (gap in listOf(e.plusDays(1), s.minusDays(1))) {
                if (gap.dayOfWeek == DayOfWeek.SATURDAY || gap.dayOfWeek == DayOfWeek.SUNDAY) continue
                var bs = minOf(s, gap); var be = maxOf(e, gap)
                while (off(bs.minusDays(1))) bs = bs.minusDays(1)
                while (off(be.plusDays(1))) be = be.plusDays(1)
                val lw = LongWeekend(bs, be, 1, "${h.name} + 1 leave day")
                if (lw.days > (e.toEpochDay() - s.toEpochDay() + 1) + 1 && (bridge == null || lw.days > bridge.days)) bridge = lw
            }
            val base = LongWeekend(s, e, 0, h.name)
            if (base.days >= 3) out += base
            if (bridge != null) out += bridge
        }
        return out.distinctBy { it.start to it.end }.sortedBy { it.start }.take(count)
    }
}
