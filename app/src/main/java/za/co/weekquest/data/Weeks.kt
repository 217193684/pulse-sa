package za.co.weekquest.data

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** Weeks run Sunday to Saturday. A week is identified by the ISO date of its Sunday. */
object Weeks {
    fun startOf(d: LocalDate): LocalDate = d.minusDays((d.dayOfWeek.value % 7).toLong())
    fun keyOf(d: LocalDate): String = startOf(d).toString()
    fun current(): String = keyOf(LocalDate.now())
    fun parse(key: String): LocalDate = LocalDate.parse(key)
    fun next(key: String): String = parse(key).plusWeeks(1).toString()
    fun prev(key: String): String = parse(key).minusWeeks(1).toString()
    fun between(a: String, b: String): Long = ChronoUnit.WEEKS.between(parse(a), parse(b))

    private val dm = DateTimeFormatter.ofPattern("d MMM")
    private val dmy = DateTimeFormatter.ofPattern("d MMM yyyy")

    fun label(key: String): String {
        val s = parse(key)
        val e = s.plusDays(6)
        return "${s.format(dm)} – ${e.format(if (e.year != LocalDate.now().year) dmy else dm)}"
    }

    fun friendly(key: String): String {
        val cur = current()
        return when (key) {
            cur -> "This week"
            next(cur) -> "Next week"
            prev(cur) -> "Last week"
            else -> "Week of ${parse(key).format(dmy)}"
        }
    }

    /** Week number within the year, counting Sunday-weeks that start in that year (1-based). */
    fun weekOfYear(key: String): Int = (parse(key).dayOfYear - 1) / 7 + 1
}
