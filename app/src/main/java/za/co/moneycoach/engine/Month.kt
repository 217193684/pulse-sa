package za.co.moneycoach.engine

import za.co.moneycoach.data.Cats
import za.co.moneycoach.data.Kind
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import za.co.moneycoach.data.Txn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max

data class Line(val key: String, val label: String, val emoji: String, val budget: Double, val spent: Double) {
    val over get() = spent - budget
}

data class PotLine(val key: String, val label: String, val emoji: String, val plan: Double, val used: Double, val isSaving: Boolean)

data class Gap(val account: String, val afterTs: Long, val beforeTs: Long, val amount: Double)

data class Challenge(val title: String, val text: String, val level: Int) // level 0 info, 1 warn, 2 bad

data class MonthView(
    val start: LocalDate,
    val end: LocalDate,
    val today: LocalDate,
    val salary: Double,
    val salaryLanded: Double,
    val needs: List<Line>,
    val wants: List<Line>,
    val pots: List<PotLine>,
    val needsBudget: Double,
    val needsSpent: Double,
    val wantsSpent: Double,
    val plannedLeftover: Double,
    val leftoverNow: Double,
    val freePerDay: Double,
    val balance: Double?,
    val balanceAccount: String,
    val balanceSeries: List<Pair<Long, Double>>,
    val txns: List<Txn>,
    val gaps: List<Gap>,
    val challenges: List<Challenge>,
    val savedThisMonth: Double,
) {
    val dayN get() = (today.toEpochDay() - start.toEpochDay() + 1).toInt()
    val daysTotal get() = (end.toEpochDay() - start.toEpochDay()).toInt()
    val daysLeft get() = max(1, (end.toEpochDay() - today.toEpochDay()).toInt())
}

data class PastMonth(val start: LocalDate, val end: LocalDate, val income: Double, val needs: Double, val wants: Double,
                     val byCat: Map<String, Double>, val count: Int, val complete: Boolean)

object Month {
    val FIXED = setOf("rent", "insurance", "wifi", "tracker", "claude", "playstation")

    /** Salary months back in time, for the "what you've been missing" picture. */
    fun history(maxMonths: Int = 8): List<PastMonth> {
        val all = Store.allTxns()
        if (all.isEmpty()) return emptyList()
        val salary = Prefs.salary
        val first = dateOf(all.first().ts)
        val starts = all.filter { it.category == "income" && salary > 0 && it.amount >= salary * 0.5 }
            .map { LocalDate.parse(it.date) }.distinct().sorted().toMutableList()
        // Fill months with no detected salary using the usual salary day.
        var d = LocalDate.now()
        val fill = ArrayList<LocalDate>()
        for (i in 0 until maxMonths + 1) {
            val s0 = d.withDayOfMonth(minOf(Prefs.salaryDay, d.lengthOfMonth()))
            if (starts.none { kotlin.math.abs(it.toEpochDay() - s0.toEpochDay()) < 20 }) fill += s0
            d = d.minusMonths(1)
        }
        val bounds = (starts + fill).filter { !it.isAfter(LocalDate.now()) }.distinct().sorted()
        val out = ArrayList<PastMonth>()
        for (i in bounds.indices) {
            val s = bounds[i]; val e = bounds.getOrNull(i + 1) ?: period().second
            if (e.isBefore(first)) continue
            val tx = all.filter { it.ts >= startTs(s) && it.ts < startTs(e) }
            if (tx.isEmpty()) continue
            val byCat = tx.filter { it.amount < 0 }.groupBy { it.category }.mapValues { en -> en.value.sumOf { -it.amount } }
            val needs = byCat.filterKeys { Cats.get(it).kind == Kind.NEED }.values.sum()
            val wants = byCat.filterKeys { Cats.get(it).kind == Kind.WANT }.values.sum()
            out += PastMonth(s, e, tx.filter { it.category == "income" }.sumOf { it.amount }, needs, wants, byCat, tx.size,
                complete = !s.isBefore(first) && !e.isAfter(LocalDate.now()))
        }
        return out.takeLast(maxMonths)
    }

    private val zone = ZoneId.systemDefault()
    fun startTs(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
    fun dateOf(ts: Long): LocalDate = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()

    /** The salary month: from the last salary that landed (or the usual salary day) to the next. */
    fun period(today: LocalDate = LocalDate.now()): Pair<LocalDate, LocalDate> {
        val salary = Prefs.salary
        val recent = Store.txnsBetween(startTs(today.minusDays(40)), startTs(today.plusDays(1)))
            .filter { it.category == "income" && it.amount >= salary * 0.5 && salary > 0 }
            .maxByOrNull { it.ts }
        val start = recent?.let { LocalDate.parse(it.date) } ?: run {
            val day = Prefs.salaryDay
            var s = today.withDayOfMonth(minOf(day, today.lengthOfMonth()))
            if (s.isAfter(today)) s = today.minusMonths(1).let { it.withDayOfMonth(minOf(day, it.lengthOfMonth())) }
            s
        }
        val next = start.plusMonths(1).let { it.withDayOfMonth(minOf(Prefs.salaryDay, it.lengthOfMonth())) }
        return start to if (next.isAfter(start.plusDays(20))) next else start.plusMonths(1)
    }

    fun build(now: LocalDate = LocalDate.now(), range: Pair<LocalDate, LocalDate>? = null): MonthView {
        val (start, end) = range ?: period(now)
        val today = if (now.isBefore(end)) now else end.minusDays(1)
        val txns = Store.txnsBetween(startTs(start), startTs(end))
        // For a week or any custom range, budgets are scaled to the number of days.
        val days = (end.toEpochDay() - start.toEpochDay()).toDouble()
        val factor = if (range != null && (days < 26 || days > 35)) days / 30.44 else 1.0
        val paidIn = txns.filter { it.amount < 0 }.map { it.category }.toSet()
        val budgets = Prefs.budgets.mapValues { (k, v) -> if (k in FIXED && k in paidIn) v else v * factor }
        val spentBy = txns.filter { it.amount < 0 }.groupBy { it.category }.mapValues { e -> e.value.sumOf { -it.amount } }
        // Refunds and reversals into a spending category reduce that category.
        val refunds = txns.filter { it.amount > 0 && Cats.get(it.category).kind != Kind.INCOME && Cats.get(it.category).kind != Kind.MOVE }
            .groupBy { it.category }.mapValues { e -> e.value.sumOf { it.amount } }
        fun spent(k: String) = (spentBy[k] ?: 0.0) - (refunds[k] ?: 0.0)

        val needs = Cats.needs.map { Line(it.key, it.label, it.emoji, budgets[it.key] ?: 0.0, spent(it.key)) }
            .filter { it.budget > 0 || it.spent > 0 }
        val wants = Cats.wants.map { Line(it.key, it.label, it.emoji, budgets[it.key] ?: 0.0, spent(it.key)) }
            .filter { it.budget > 0 || it.spent > 0 }

        val salary = Prefs.salary * factor
        val landed = txns.filter { it.category == "income" }.sumOf { it.amount }
        val needsBudget = needs.sumOf { it.budget }
        val needsSpent = needs.sumOf { it.spent }
        val wantsSpent = wants.sumOf { it.spent }
        val needsOver = needs.sumOf { max(0.0, it.over) }
        val planned = salary - needsBudget
        val leftoverNow = planned - wantsSpent - needsOver
        val savedThisMonth = spent("savings")

        val plan = Prefs.potPlan.mapValues { it.value * factor }
        val pots = Cats.pots.map { p ->
            val used = if (p.isSaving) {
                if (p.key == "trip") savedThisMonth else 0.0
            } else wants.filter { Cats.get(it.key).pot == p.key }.sumOf { it.spent }
            PotLine(p.key, p.label, p.emoji, plan[p.key] ?: 0.0, used, p.isSaving)
        }

        val withBal = txns.filter { it.balance != null }
        val primary = withBal.groupBy { it.account }.maxByOrNull { it.value.size }?.key ?: ""
        val latest = Store.allTxns().filter { it.balance != null && (primary.isEmpty() || it.account == primary) }.maxByOrNull { it.ts }
        val series = withBal.filter { it.account == primary }.map { it.ts to it.balance!! }

        val view = MonthView(
            start, end, today, salary, landed, needs, wants, pots, needsBudget, needsSpent, wantsSpent,
            planned, leftoverNow, 0.0, latest?.balance, latest?.account ?: "", series,
            txns.sortedByDescending { it.ts }, gaps(txns), emptyList(), savedThisMonth,
        )
        val freePerDay = max(0.0, leftoverNow - pots.filter { it.isSaving }.sumOf { max(0.0, it.plan - it.used) }) / view.daysLeft
        return view.copy(freePerDay = freePerDay, challenges = challenges(view, txns))
    }

    /** Uses the balance in each alert to spot money that moved without an alert (fees, debit orders...). */
    fun gaps(txns: List<Txn>): List<Gap> {
        val out = ArrayList<Gap>()
        txns.filter { it.balance != null }.groupBy { it.account }.forEach { (acc, list) ->
            val s = list.sortedBy { it.ts }
            for (i in 1 until s.size) {
                val a = s[i - 1]; val b = s[i]
                val diff = b.balance!! - (a.balance!! + b.amount)
                if (abs(diff) >= 1.0) out += Gap(acc, a.ts, b.ts, diff)
            }
        }
        return out.sortedByDescending { it.beforeTs }
    }

    private fun r(x: Double) = "R" + String.format("%,.0f", x).replace(',', ' ')

    private fun challenges(v: MonthView, txns: List<Txn>): List<Challenge> {
        val out = ArrayList<Challenge>()
        val progress = v.dayN.toDouble() / max(1, v.daysTotal)
        for (p in v.pots.filter { !it.isSaving && it.plan > 0 }) {
            if (p.used > p.plan) out += Challenge("${p.emoji} ${p.label} pot is empty",
                "You've used ${r(p.used)} of ${r(p.plan)}. The extra ${r(p.used - p.plan)} now comes out of your trip and buffer money.", 2)
            else if (p.used > p.plan * (progress + 0.25)) out += Challenge("${p.emoji} ${p.label} is running fast",
                "${r(p.used)} of ${r(p.plan)} gone and the month is ${(progress * 100).toInt()}% through. ${r(p.plan - p.used)} left for ${v.daysLeft} days.", 1)
        }
        for (n in v.needs.filter { it.budget > 0 }) {
            if (n.spent > n.budget * 1.05) out += Challenge("${n.emoji} ${n.label} over budget",
                "${r(n.spent)} against ${r(n.budget)}. A need that runs over eats the leftover just like a takeaway does.", 2)
            else if (n.key == "groceries" && n.spent > n.budget * (progress + 0.2)) out += Challenge("🛒 Groceries pace",
                "${r(n.spent)} spent, ${(progress * 100).toInt()}% of the month gone. At this pace you'll land near ${r(n.spent / max(progress, 0.05))}. Plan meals for the next week before the next shop.", 1)
        }
        val take = txns.filter { it.category == "takeaways" && it.amount < 0 }
        if (take.size >= 3) out += Challenge("🍔 ${take.size} takeaways this month",
            "${r(take.sumOf { -it.amount })} so far. Two cooked meals instead of two orders is roughly a fishing day out.", 1)
        val small = txns.filter { it.amount < 0 && -it.amount < 60 && Cats.get(it.category).kind == Kind.WANT }
        if (small.size >= 8) out += Challenge("🪙 ${small.size} small buys under R60",
            "They add up to ${r(small.sumOf { -it.amount })}. Small taps are the easiest money to lose track of.", 1)
        val fees = txns.filter { it.category == "bankfee" }
        val instant = fees.filter { it.merchant.contains("IMMEDIATE", true) }
        if (instant.isNotEmpty()) out += Challenge("⚡ Instant-payment fees",
            "${instant.size} instant payments cost ${r(instant.sumOf { -it.amount })}. A normal transfer between your own accounts or a scheduled payment avoids this.", 1)
        if (fees.any { it.merchant.contains("UNPAID", true) || it.merchant.contains("HONOUR", true) })
            out += Challenge("🚫 A debit order bounced", "Unpaid/honouring fees mean a stop order ran when the money wasn't there. Move its date to just after salary day.", 2)
        if (fees.any { it.merchant.contains("DECLINED", true) })
            out += Challenge("💳 Declined card fees", "Each declined tap costs you. Check the balance in the app before paying when it's low.", 1)
        // Keeping the main account empty is safe, but debit orders that bounce cost money.
        val since = System.currentTimeMillis() - 92L * 86_400_000L
        val bounced = Store.txnsBetween(since, System.currentTimeMillis() + 86_400_000L).filter {
            val x = (it.raw + " " + it.merchant).uppercase()
            it.amount < 0 && (x.contains("DECLINED") || x.contains("UNPAID") || x.contains("HONOURING"))
        }
        if (bounced.size >= 2) {
            val b = Prefs.budgets
            val float = listOf("insurance", "tracker", "claude", "playstation", "apps").sumOf { b[it] ?: 0.0 }
            out += Challenge("🧱 Empty account fees: ${r(bounced.sumOf { -it.amount })} in 3 months",
                "${bounced.size} times a debit order or subscription hit an empty main account (declined card, unpaid stop order, honouring fee). " +
                    "Keep about ${r(if (float > 0) float else 2000.0)} in the main account from salary day until the debit orders have gone through, then move the rest to savings.", 2)
        }
        val gapSum = v.gaps.filter { it.amount < 0 }.sumOf { -it.amount }
        if (gapSum >= 5) out += Challenge("🕳️ ${r(gapSum)} left without an alert",
            "The balances in your alerts don't add up — usually bank fees or a debit order. See 'Possibly missing' below.", 1)
        if (v.leftoverNow < 0) out += Challenge("🔴 Leftover is negative",
            "You've spent ${r(-v.leftoverNow)} more than the month allows after needs. Pause the life pot until salary day.", 2)
        if (out.isEmpty() && txns.isNotEmpty()) out += Challenge("✅ On track", "Nothing is running ahead of plan. Keep going.", 0)
        return out
    }
}
