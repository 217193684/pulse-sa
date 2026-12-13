package za.co.moneycoach.engine

import za.co.moneycoach.data.Cats
import za.co.moneycoach.data.Kind
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Works out salary, salary day, every budget, the pots and the rent rule from your own history,
 * so nothing has to be typed in. It only fills blanks unless you ask it to redo everything.
 */
object AutoSetup {
    private fun up10(x: Double) = ceil(x / 10.0) * 10.0

    /**
     * The least a person living alone in Cape Town realistically spends on these a month (checked against shop prices:
     * a 36g chip packet ~R12, an 80g chocolate ~R24). A budget is never set below these — R80 for snacks is not a budget.
     */
    private val FLOOR = mapOf("groceries" to 2500.0, "treats" to 300.0, "takeaways" to 300.0, "electricity" to 500.0,
        "airtime" to 100.0, "bankfee" to 150.0, "care" to 150.0, "petrol" to 400.0, "water" to 100.0)

    fun run(force: Boolean = false): String {
        val all = Store.allTxns()
        if (all.size < 30) return "Import your statement first — I need a few months of history."
        val done = ArrayList<String>()

        // 1. Salary: the biggest regular credit that says SALARY (one per month), ignoring one-off payouts.
        if (force || Prefs.salary <= 0) {
            val named = all.filter { it.amount > 1000 && Regex("SALARY|PAYROLL|WAGES|SAL ").containsMatchIn((it.raw + " " + it.merchant).uppercase()) }
            // No payslip wording? Use the biggest money-in each month that isn't from your own accounts.
            val src = if (named.size >= 2) named else all.filter { it.amount > 3000 && it.category == "income" }
            val pay = src.groupBy { it.date.take(7) }.values.map { m -> m.maxByOrNull { it.amount }!! }.sortedBy { it.ts }
            if (pay.isNotEmpty()) {
                val amts = pay.map { it.amount }.sorted()
                val median = amts[amts.size / 2]
                val normal = pay.filter { it.amount < median * 1.6 }
                val latest = normal.lastOrNull() ?: pay.last()
                Prefs.salary = Math.round(latest.amount).toDouble()
                val days = normal.map { LocalDate.parse(it.date).dayOfMonth }.sorted()
                // Paydays only ever move earlier (weekends, holidays), so the real salary day is the latest one seen.
                Prefs.salaryDay = days.last()
                done += "salary R${Prefs.salary.toInt()} on the ${Prefs.salaryDay}th"
            }
        }

        // 2. Rent: the same big payment (R2 000+) around the same day in 3+ months.
        val bigFixed = all.filter { it.amount <= -2000 && it.category !in setOf("transfer", "savings") }
            .groupBy { Math.round(-it.amount) }.filter { (_, l) -> l.map { it.date.take(7) }.distinct().size >= 3 }
        for ((amt, l) in bigFixed) {
            val days = l.map { LocalDate.parse(it.date).dayOfMonth }
            if (days.max() - days.min() > 6 && days.count { abs(it - days.sorted()[days.size / 2]) <= 3 } < days.size * 0.7) continue
            for (name in l.map { Bills.key(it.merchant) }.distinct().filter { it.length >= 3 }) {
                if (Store.rules().none { it.first == name.uppercase() }) Store.putRule(name, "rent")
            }
            l.forEach { if (!it.note.startsWith("You:")) Store.setCategoryNote(it.id, "rent", "Auto: same R$amt around the same day every month") }
            if (force || (Prefs.budgets["rent"] ?: 0.0) <= 0) Prefs.budgets = Prefs.budgets + ("rent" to amt.toDouble())
            done += "rent R$amt"
            break
        }
        Resort.run()

        // 3. Budgets from full past months: needs at what they really cost, wants pushed 30% lower (the challenge).
        // Your own goal budget always wins: never guess budgets over it.
        if (Prefs.goal.isNotBlank() && !force) return if (done.isEmpty()) "Your goal budget is set — nothing to guess." else "Set up from your history: " + done.joinToString(", ")
        val hist = Month.history(8).filter { it.complete && it.count > 15 }
        if (hist.isNotEmpty()) {
            val b = Prefs.budgets.toMutableMap()
            var filled = 0
            for (c in Cats.all.filter { it.kind == Kind.NEED || it.kind == Kind.WANT }) {
                if (!force && (b[c.key] ?: 0.0) > 0) continue
                val vals = hist.map { it.byCat[c.key] ?: 0.0 }.sorted()
                // Median, not average: one odd month (a takeaway month, a month working from home) doesn't set the budget.
                val med = vals[vals.size / 2]
                val recent = hist.last().byCat[c.key] ?: 0.0          // life changes: a new job, a new commute
                val usual = maxOf(med, recent * 0.9)
                if (usual < 5 && c.key !in FLOOR) continue
                if (usual < 5 && c.key == "petrol" && vals.all { it < 5 }) continue   // no car spend at all
                val floor = FLOOR[c.key] ?: 0.0
                val v = when {
                    c.key in Month.FIXED -> up10(vals.filter { it > 0 }.let { if (it.isEmpty()) 0.0 else it[it.size / 2] })
                    c.key == "other" -> 0.0
                    c.kind == Kind.NEED -> up10(maxOf(usual, floor))
                    else -> up10(maxOf(usual * 0.85, floor))   // wants: a 15% challenge, never below what's realistic
                }
                if (v > 0) { b[c.key] = v; filled++ }
            }
            Prefs.budgets = b
            if (filled > 0) done += "$filled budgets from ${hist.size} months of history (wants set 30% below what you used to spend)"
        }

        // 4. Pots: spending pots = the wants budgets; what's left goes 60% trip, 40% buffer.
        if (force || Prefs.potPlan.values.sum() <= 0) {
            val b = Prefs.budgets
            val needs = Cats.needs.sumOf { b[it.key] ?: 0.0 }
            val treats = (b["takeaways"] ?: 0.0) + (b["treats"] ?: 0.0)
            val life = listOf("fun", "shopping", "apps", "people", "cash").sumOf { b[it] ?: 0.0 }
            val gym = b["gym"] ?: 0.0
            val rest = (Prefs.salary - needs - treats - life - gym).coerceAtLeast(0.0)
            Prefs.potPlan = mapOf("treats" to treats, "life" to life, "gym" to gym,
                "trip" to Math.floor(rest * 0.6 / 50) * 50, "buffer" to Math.floor(rest * 0.4 / 50) * 50)
            done += "pots"
        }
        return if (done.isEmpty()) "Everything was already set." else "Set up from your history: " + done.joinToString(", ")
    }
}
