package za.co.moneycoach.notify

import android.content.Context
import org.json.JSONArray
import za.co.moneycoach.data.Cats
import za.co.moneycoach.data.Kind
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import za.co.moneycoach.engine.Month
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/**
 * The salary month as a journey: Week 1 start strong, Week 2 halfway, Week 3 hold the line, Payday = treat.
 * One message per stage, sent by the daily evening check.
 */
object Journey {
    data class Stats(val leak: Double, val top: List<Pair<String, Double>>, val kept: Double, val goalLeft: Double, val weekTarget: Double)

    private fun goalTotal(): Pair<Double, Set<String>> = runCatching {
        val a = JSONArray(Prefs.goal)
        if (a.length() == 0) throw Exception()
        var t = 0.0; val cats = HashSet<String>()
        for (i in 0 until a.length()) { val o = a.getJSONObject(i); t += o.optDouble("amount", 0.0)
            val c = o.getJSONArray("cats"); for (j in 0 until c.length()) cats += c.getString(j) }
        t to cats
    }.getOrElse {
        val needs = Cats.all.filter { it.kind == Kind.NEED }.map { it.key }
        needs.sumOf { Prefs.budgets[it] ?: 0.0 } to needs.toSet()
    }

    fun stats(from: LocalDate, to: LocalDate, monthStart: LocalDate): Stats {
        val (goal, inGoal) = goalTotal()
        val spendCats = Cats.all.filter { it.kind == Kind.NEED || it.kind == Kind.WANT }.map { it.key }.toSet()
        val txns = Store.txnsBetween(Month.startTs(from), Month.startTs(to)).filter { it.category in spendCats }
        val leakBy = txns.filter { it.category !in inGoal }.groupBy { it.category }.mapValues { e -> -e.value.sumOf { it.amount } }.filter { it.value > 1 }
        val leak = leakBy.values.sum()
        val monthTx = Store.txnsBetween(Month.startTs(monthStart), Month.startTs(to)).filter { it.category in spendCats }
        val goalSpent = -monthTx.filter { it.category in inGoal }.sumOf { it.amount }
        val monthLeak = -monthTx.filter { it.category !in inGoal }.sumOf { it.amount }
        val goalLeft = Prefs.salary - goal
        // A fair "life" allowance: a quarter of what's left after your goal, spread over 4 weeks (at least R250 a week).
        val weekTarget = maxOf(250.0, goalLeft * 0.25 / 4)
        val kept = Prefs.salary - maxOf(goal, goalSpent) - monthLeak
        return Stats(leak, leakBy.entries.sortedByDescending { it.value }.take(2).map { Cats.get(it.key).label to it.value }, kept, goalLeft, weekTarget)
    }

    private fun r(x: Double) = "R%,d".format(x.roundToInt()).replace(',', ' ')
    private fun tops(s: Stats) = s.top.joinToString(" and ") { "${it.first.lowercase()} (${r(it.second)})" }

    fun check(ctx: Context) {
        val today = LocalDate.now()
        val (start, end) = Month.period(today)
        val day = ChronoUnit.DAYS.between(start, today).toInt()
        val sent = Prefs.raw("journey_sent").split(';').toMutableSet()
        fun once(key: String, block: () -> Unit) { if (key !in sent) { block(); sent += key; Prefs.putRaw("journey_sent", sent.toList().takeLast(30).joinToString(";")) } }

        // PAYDAY: the treat for last month (first 3 days of the new month).
        if (day <= 2) {
            val (ps, pe) = Month.period(start.minusDays(1))
            once("treat-$ps") {
                val s = stats(ps, pe, ps)
                val good = s.kept >= s.goalLeft * 0.85
                val treat = (if (good) s.kept * 0.10 else 100.0).coerceIn(100.0, 800.0)
                val pick = Treats.list().filter { it.price in (treat * 0.5)..treat }.maxByOrNull { it.price }
                val idea = pick?.let { " How about ${it.name} (${r(it.price)})?" } ?: ""
                val text = if (good) "You kept ${r(s.kept)} for your trip last month. You earned it: treat yourself up to ${r(treat)}.$idea"
                           else "Last month ${r(s.leak)} leaked outside your goal — but you still get a small treat: ${r(treat)}.$idea This month, let's beat that leak."
                Notify.postJourney(ctx, 2201, if (good) "🎁 Payday — you made it!" else "🎁 Payday — new month, fresh start", text, pick)
            }
        }
        if (day >= 7) once("w1-$start") {
            val s = stats(start, start.plusDays(7), start)
            val text = if (s.leak <= s.weekTarget) "🎉 Week 1 done — only ${r(s.leak)} outside your goal. Numbers are looking good." +
                (if (s.top.isNotEmpty()) " Keep an eye on ${tops(s)}." else " Clean week!")
            else "Week 1: ${r(s.leak)} outside your goal (aim: ${r(s.weekTarget)} a week). Work on ${tops(s)}. Week 2 is a fresh start."
            Notify.postJourney(ctx, 2202, if (s.leak <= s.weekTarget) "🎉 Week 1 — strong start" else "📋 Week 1 report", text, null)
        }
        if (day >= 14) once("w2-$start") {
            val s = stats(start.plusDays(7), start.plusDays(14), start)
            val text = if (s.leak <= s.weekTarget) "💪 Halfway and holding — only ${r(s.leak)} outside your goal in week 2. You're resisting the urge."
            else "Week 2: ${r(s.leak)} outside your goal (aim ${r(s.weekTarget)}). Two weeks to pull it back — skip ${s.top.firstOrNull()?.first?.lowercase() ?: "the small buys"} this week."
            Notify.postJourney(ctx, 2203, "⏳ Week 2 — halfway", text, null)
        }
        // Week 3 motivation lands in the middle of week 3, when it's needed.
        if (day >= 17) once("w3-$start") {
            val s = stats(start.plusDays(14), today.plusDays(1), start)
            val left = ChronoUnit.DAYS.between(today, end).coerceAtLeast(1)
            val trip = Prefs.tripGoal
            val text = "Week 3 is where it slips. Payday in $left day${if (left == 1L) "" else "s"}. Remember why: your overseas trip (${r(trip)}). " +
                (if (s.kept > 0) "This month you're on track to keep ${r(s.kept)} for it." else "Every rand you don't spend from today goes back to it.") + " Hold the line — there's a treat waiting on payday. 🎁"
            Notify.postJourney(ctx, 2204, "🔥 Week 3 — hold the line", text, Treats.list().filter { it.price > 1500 }.maxByOrNull { it.price })
        }
    }
}
