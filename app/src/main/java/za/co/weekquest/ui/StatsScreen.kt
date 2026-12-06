package za.co.weekquest.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import za.co.weekquest.data.Weeks
import za.co.weekquest.data.toLocalDate
import za.co.weekquest.engine.Stats
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.time.temporal.IsoFields
import java.util.Locale

private val periods = listOf("Week", "Month", "Quarter", "Year")

private fun range(p: Int, t: LocalDate): Pair<LocalDate, LocalDate> = when (p) {
    0 -> Weeks.startOf(t).let { it to it.plusDays(6) }
    1 -> t.withDayOfMonth(1).let { it to it.plusMonths(1).minusDays(1) }
    2 -> {
        val q = t.get(IsoFields.QUARTER_OF_YEAR)
        val s = LocalDate.of(t.year, (q - 1) * 3 + 1, 1)
        s to s.plusMonths(3).minusDays(1)
    }
    else -> LocalDate.of(t.year, 1, 1) to LocalDate.of(t.year, 12, 31)
}

private fun mon(m: Int) = Month.of(m).getDisplayName(TextStyle.SHORT, Locale.getDefault()).take(3)

@Composable
fun StatsScreen() {
    val s = rememberStats()
    var period by rememberSaveable { mutableIntStateOf(1) }
    val t = s.today
    val (from, to) = range(period, t)
    val planned = s.createdIn(from, to)
    val doneIn = s.completedIn(from, to)
    val unfinished = planned.count { !it.isDone }
    val xpIn = s.ledger.filter { val d = it.at.toLocalDate(); !d.isBefore(from) && !d.isAfter(to) }.sumOf { it.amount }
    val photosIn = s.photos.count { val d = it.takenAt.toLocalDate(); !d.isBefore(from) && !d.isAfter(to) }
    val pct = if (planned.isEmpty()) 0 else planned.count { it.isDone } * 100 / planned.size

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Column(Modifier.padding(top = 16.dp)) {
            Text("PROGRESS", style = Eyebrow, color = MaterialTheme.colorScheme.secondary)
            Text("Your life in numbers", style = MaterialTheme.typography.headlineMedium)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            periods.forEachIndexed { i, l -> FilterChip(period == i, { period = i }, label = { Text("This ${l.lowercase()}") }) }
        }

        Row(horizontalArrangement = SpacedRow) {
            StatTile("Completed", "${doneIn.size}", "✅", Modifier.weight(1f), Wq.green)
            StatTile("Completion", "$pct%", "🎯", Modifier.weight(1f))
            StatTile("XP earned", "%,d".format(xpIn), "⚡", Modifier.weight(1f), Wq.goldDeep)
        }
        Gap(10)
        Row(horizontalArrangement = SpacedRow) {
            StatTile("Planned", "${planned.size}", "🗓️", Modifier.weight(1f))
            StatTile("Photos", "$photosIn", "📸", Modifier.weight(1f), Wq.sky)
            StatTile("New things", "${doneIn.count { it.isNew }}", "🌱", Modifier.weight(1f), Wq.green)
        }

        Gap(8)
        // 1. weekly completion
        val weeks = (11 downTo 0).map { Weeks.startOf(t).minusWeeks(it.toLong()).toString() }
        val byWeek = s.goals.groupBy { it.weekStart }
        ChartCard("Weekly completion", "Last 12 weeks · completed over planned") {
            BarChart(
                values = weeks.map { w -> (byWeek[w]?.count { it.isDone } ?: 0).toFloat() },
                behind = weeks.map { w -> (byWeek[w]?.size ?: 0).toFloat() },
                labels = weeks.map { Weeks.parse(it).dayOfMonth.toString() },
                color = Wq.green,
                describe = { i -> "${Weeks.label(weeks[i])}: ${byWeek[weeks[i]]?.count { it.isDone } ?: 0} of ${byWeek[weeks[i]]?.size ?: 0}" },
            )
        }

        // 4. XP over time
        val xpWeeks = (25 downTo 0).map { Weeks.startOf(t).minusWeeks(it.toLong()) }
        val cumulative = xpWeeks.map { w -> s.ledger.filter { !it.at.toLocalDate().isAfter(w.plusDays(6)) }.sumOf { it.amount }.toFloat() }
        ChartCard("XP progression", "Total XP over the last 6 months · Level ${s.level.level} ${s.level.title}") {
            LineChart(cumulative, xpWeeks.map { it.toString() }, describe = { i -> "Week of ${xpWeeks[i].dayOfMonth} ${mon(xpWeeks[i].monthValue)}: %,d XP".format(cumulative[i].toInt()) })
        }

        // 6. completed vs unfinished
        ChartCard("Completed vs unfinished", "Goals planned this ${periods[period].lowercase()}") {
            Donut(
                listOf(Triple("Completed", (planned.size - unfinished).toFloat(), Wq.green), Triple("Still open", unfinished.toFloat(), Wq.coral)),
                "$pct%", "done",
            )
        }

        // 5. category distribution
        val catRows = doneIn.groupBy { it.categoryId }.map { (id, gs) ->
            val c = s.categories[id]
            Triple("${c?.emoji ?: "✨"} ${c?.name ?: "Other"}", gs.size, c?.color?.asColor() ?: Wq.violet)
        }.sortedByDescending { it.second }
        ChartCard("Categories", "What you spent this ${periods[period].lowercase()} doing") {
            if (catRows.isEmpty()) Text("Complete a goal to see your mix.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else HBars(catRows)
        }

        // 7. monthly activity comparison
        val thisYear = (1..12).map { m -> s.completed.count { val d = it.completedAt!!.toLocalDate(); d.year == t.year && d.monthValue == m }.toFloat() }
        val lastYear = (1..12).map { m -> s.completed.count { val d = it.completedAt!!.toLocalDate(); d.year == t.year - 1 && d.monthValue == m }.toFloat() }
        ChartCard("Monthly activity", "${t.year} (bars) against ${t.year - 1} (shadow)") {
            BarChart(thisYear, (1..12).map { mon(it).take(1) }, behind = lastYear,
                describe = { i -> "${mon(i + 1)}: ${thisYear[i].toInt()} in ${t.year}, ${lastYear[i].toInt()} in ${t.year - 1}" })
        }

        // 2. monthly achievements
        val achMonths = (1..12).map { m -> s.unlocked.values.count { val d = it.first.toLocalDate(); d.year == t.year && d.monthValue == m }.toFloat() }
        ChartCard("Achievements by month", "Unlocked in ${t.year}") {
            BarChart(achMonths, (1..12).map { mon(it).take(1) }, color = Wq.gold, describe = { i -> "${mon(i + 1)}: ${achMonths[i].toInt()} unlocked" })
        }

        // 3. annual goal completion
        val yrs = (s.goals.map { Weeks.parse(it.weekStart).year } + t.year).distinct().sorted().takeLast(6)
        ChartCard("Goals per year", "Completed over planned") {
            BarChart(
                values = yrs.map { y -> s.goals.count { Weeks.parse(it.weekStart).year == y && it.isDone }.toFloat() },
                behind = yrs.map { y -> s.goals.count { Weeks.parse(it.weekStart).year == y }.toFloat() },
                labels = yrs.map { "$it" }, color = Wq.violet,
                describe = { i -> "${yrs[i]}: ${s.goals.count { Weeks.parse(it.weekStart).year == yrs[i] && it.isDone }} of ${s.goals.count { Weeks.parse(it.weekStart).year == yrs[i] }} completed" },
            )
        }

        // 8. consistency
        val gridWeeks = (15 downTo 0).map { Weeks.startOf(t).minusWeeks(it.toLong()) }
        val perDay = s.completed.groupingBy { it.completedAt!!.toLocalDate() }.eachCount()
        ChartCard("Consistency", "Last 16 weeks · each square is a day (Sun at top)") {
            HeatGrid(gridWeeks.map { w -> (0..6).map { d -> perDay[w.plusDays(d.toLong())] ?: 0 } })
            Gap(6)
            Text("Current streak ${s.currentStreak} week${if (s.currentStreak == 1) "" else "s"} · best ${s.longestStreak}",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        PersonalStats(s)
        Gap(30)
    }
}

@Composable
private fun PersonalStats(s: Stats) {
    ChartCard("Curious statistics", "Patterns only you would care about") {
        val rows = listOf(
            "Most active day" to (s.mostActiveWeekday()?.getDisplayName(TextStyle.FULL, Locale.getDefault()) ?: "—"),
            "Favourite category" to (s.favouriteCategory()?.let { "${it.emoji} ${it.name}" } ?: "—"),
            "Average start → finish" to (s.averageHoursToComplete()?.let { h -> if (h < 48) "%.1f hours".format(h) else "%.1f days".format(h / 24) } ?: "—"),
            "Longest streak" to "${s.longestStreak} weeks",
            "Most postponed category" to (s.mostPostponedCategory() ?: "Nothing postponed"),
            "Categories explored" to "${s.distinctCategories}",
            "Places documented" to "${s.distinctLocations}",
            "Five-star experiences" to "${s.fiveStars}",
        )
        rows.forEach { (k, v) ->
            Row(Modifier.padding(vertical = 5.dp)) {
                Text(k, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(v, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
