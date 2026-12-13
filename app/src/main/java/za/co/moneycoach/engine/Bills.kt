package za.co.moneycoach.engine

import za.co.moneycoach.data.Cats
import za.co.moneycoach.data.Kind
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import za.co.moneycoach.data.Txn
import java.time.LocalDate
import kotlin.math.abs

data class Bill(
    val key: String,
    val name: String,
    val category: String,
    val amount: Double,          // 0 when the bank never let it through (amount unknown)
    val day: Int,                // day of the month it usually goes off (the early end, to be safe)
    val manual: Boolean,         // you pay it yourself (e.g. rent) rather than a debit order
    val lastPaid: LocalDate?,
    val nextDue: LocalDate,
    val paidThisCycle: Boolean,
    val failures: Int,           // declined / unpaid attempts in the last 3 months
    val retries: Boolean,        // the shop keeps retrying every few days after a decline
)

data class BillPlan(val bills: List<Bill>, val mainAccount: String, val mainBalance: Double?, val dueSoon: Double, val shortfall: Double, val moveBy: LocalDate?,
                    val salaryDate: LocalDate, val keepOnSalaryDay: Double,
                    val bounceTotal: Double, val bounceCount: Int, val bounceSince: String, val bounceByMonth: Map<String, Double>)

/** Learns your debit orders, subscriptions and regular payments from history, and when each goes off. */
object Bills {
    private val FAIL = Regex("DECLINED|UNPAID|HONOURING")
    private val SKIP_CATS = setOf("transfer", "savings", "income", "groceries", "takeaways", "treats", "people", "cash", "other", "fun", "shopping", "petrol", "airtime", "electricity", "water")

    fun key(merchant: String): String {
        var d = merchant.uppercase()
        d = d.replace(Regex("\\d{4}\\*\\d{4}.*"), "").replace(Regex("\\s+[A-Z]{3}\\s+\\d{2}-\\d{2}-\\d{4}.*"), "")
        d = d.replace(Regex("[\\d*#_]+"), " ")
        d = d.replace(Regex("IMMEDIATE PAYMENT|CHEQUE CARD PURCHASE|DEBICHECK|DEBIT ORDER|RE-PRES|INSURANCE PREMIUM|ACCOUNT PAYMENT|LONDON|GBR|USA|SAN FRANCISC|ZAF|S#SMC|SMC|FEE-?.*"), " ")
        d = d.replace(Regex("\\s+"), " ").trim()
        return d.take(10)
    }

    private fun nice(merchant: String, cat: String): String {
        val c = Cats.get(cat)
        return when (cat) {
            "rent" -> "Rent"; "insurance" -> "Car insurance"; "tracker" -> "Tracker"; "wifi" -> "Wifi"
            "claude" -> "Claude"; "playstation" -> "PlayStation"
            else -> merchant.split(' ').take(3).joinToString(" ").lowercase().replaceFirstChar { it.uppercase() }.ifBlank { c.label }
        }
    }

    fun plan(today: LocalDate = LocalDate.now()): BillPlan {
        val all = Store.allTxns()
        val since = today.minusDays(200)
        val out = all.filter { it.amount < 0 && !LocalDate.parse(it.date).isBefore(since) }
        val fails = out.filter { FAIL.containsMatchIn((it.raw + " " + it.merchant).uppercase()) }
        val normal = out.filter { it !in fails && it.category !in SKIP_CATS && Cats.get(it.category).kind == Kind.NEED || (it !in fails && it.category == "apps") }

        val bills = ArrayList<Bill>()
        val usedFails = HashSet<Long>()
        fun groupKey(t: Txn) = if (t.category in Month.FIXED) t.category else key(t.merchant)
        for ((k, list) in normal.groupBy { groupKey(it) }) {
            if (k.length < 3) continue
            val months = list.map { it.date.take(7) }.distinct()
            if (months.size < 2) continue
            if (list.size > months.size * 1.6) continue   // too frequent to be a monthly bill
            val amounts = list.map { -it.amount }.sorted()
            val median = amounts[amounts.size / 2]
            if (amounts.count { abs(it - median) <= median * 0.15 + 1 } < list.size * 0.7) continue
            val days = list.map { LocalDate.parse(it.date).dayOfMonth }.sorted()
            val typical = days[days.size / 4]                 // early end of the usual window, to warn in time
            if (days.last() - days.first() > 8 && days.count { abs(it - days[days.size / 2]) <= 4 } < days.size * 0.7) continue
            val keys6 = list.map { key(it.merchant).take(6) }.toSet()
            val f = fails.filter { key(it.merchant).take(6) in keys6 && LocalDate.parse(it.date).isAfter(today.minusDays(92)) }
            f.forEach { usedFails += it.id }
            bills += make(k, nice(list.last().merchant, list.last().category), list.last().category, median, typical, list, f, today,
                manual = list.any { it.raw.uppercase().contains("IMMEDIATE PAYMENT") || it.category == "rent" })
        }
        // Debit orders that bounce a lot (subscriptions retried every few days, an unpaid stop order) show up mainly as fees.
        for ((k, list) in fails.filter { it.id !in usedFails && !(it.raw + it.merchant).uppercase().contains("HONOURING") }.groupBy { key(it.merchant).take(6) }) {
            if (k.length < 3) continue
            val months = list.map { it.date.take(7) }.distinct()
            if (months.size < 2) continue
            val days = list.map { LocalDate.parse(it.date).dayOfMonth }.sorted()
            val isStop = list.any { (it.raw + it.merchant).uppercase().contains("STOP ORDER") }
            val paid = normal.filter { key(it.merchant).take(6) == k }
            val amt = paid.map { -it.amount }.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }
            val cat = paid.lastOrNull()?.category ?: "bankfee"
            val name = if (isStop) "Stop order (" + list.last().merchant.split(' ').take(2).joinToString(" ").lowercase() + ")"
                else nice(paid.lastOrNull()?.merchant ?: list.last().merchant, cat)
            bills += make(k, name, cat, amt, days[days.size / 4], paid, list.filter { LocalDate.parse(it.date).isAfter(today.minusDays(92)) }, today, manual = false)
        }
        bills.sortBy { it.nextDue }

        val main = Prefs.trackedAccounts().firstOrNull() ?: ""
        val bal = all.filter { it.balance != null && (main.isEmpty() || it.account == main) }.maxByOrNull { it.ts }?.balance
        // Bills on or after salary day are covered by the salary itself — as long as you leave enough of it in the main account.
        val salaryDay = Month.period(today).second
        val coveredBySalary = { b: Bill -> !b.nextDue.isBefore(salaryDay) }
        val soon = bills.filter { !it.paidThisCycle && !it.nextDue.isAfter(today.plusDays(7)) && !coveredBySalary(it) }
        val due = soon.sumOf { it.amount }
        val short = if (bal != null) (due - bal).coerceAtLeast(0.0) else 0.0
        val keep = bills.filter { !it.manual && !it.nextDue.isBefore(salaryDay) && !it.nextDue.isAfter(salaryDay.plusDays(10)) }.sumOf { it.amount }
        // What bounced debit orders have cost: declined-card, unpaid stop order and honouring fees, all history.
        val allFails = all.filter { it.amount < 0 && FAIL.containsMatchIn((it.raw + " " + it.merchant).uppercase()) }
        return BillPlan(bills, main, bal, due, short, soon.minOfOrNull { it.nextDue }, salaryDay, keep,
            allFails.sumOf { -it.amount }, allFails.size, allFails.minByOrNull { it.ts }?.date ?: "",
            allFails.groupBy { it.date.take(7) }.mapValues { e -> e.value.sumOf { -it.amount } }.toSortedMap())
    }

    private fun make(k: String, name: String, cat: String, amount: Double, day: Int, paid: List<Txn>, fails: List<Txn>, today: LocalDate, manual: Boolean): Bill {
        val last = paid.maxByOrNull { it.ts }?.let { LocalDate.parse(it.date) }
        fun dueIn(month: LocalDate) = month.withDayOfMonth(minOf(day, month.lengthOfMonth()))
        var due = dueIn(today)
        // Already paid for this cycle if a payment landed within ~12 days of this month's due date.
        val paidNow = last != null && abs(last.toEpochDay() - due.toEpochDay()) <= 12 && !last.isBefore(today.minusDays(25))
        if (paidNow || due.isBefore(today.minusDays(3))) due = dueIn(today.plusMonths(1))
        val retry = fails.groupBy { it.date.take(7) }.values.any { it.size >= 3 }
        return Bill(k, name, cat, amount, day, manual, last, due, paidNow, fails.size, retry)
    }
}
