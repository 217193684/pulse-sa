package za.co.moneycoach.engine

import za.co.moneycoach.data.Store
import za.co.moneycoach.parse.AlertParser
import za.co.moneycoach.parse.Importer
import za.co.moneycoach.parse.Parsed

/**
 * Re-sorts everything with today's rules (after a setup paste, an import, or an app update).
 * Never touches a spend you sorted yourself.
 */
object Resort {
    const val VERSION = 9

    fun run(): Int {
        var n = 0
        for (t in Store.allTxns()) {
            // Long statements used to push late rows past midnight into the next day.
            if (t.source == "import" && Month.dateOf(t.ts).toString() != t.date)
                Store.fixTs(t.id, Month.startTs(java.time.LocalDate.parse(t.date)) + 8 * 3_600_000L + (t.id % 36_000) * 1000L)
            if (t.note.startsWith("You:") || t.source == "manual") continue
            val raw = t.raw.uppercase()
            var merchant = t.merchant
            val line = if (t.source == "import" && raw.isNotBlank()) raw else t.merchant.uppercase()
            val own = Importer.ownAccount(line, t.account)
            if (own != null && !merchant.startsWith("To my") && !merchant.startsWith("From my")) {
                merchant = Importer.ownLabel(own, t.amount)
            }
            if (own == null && t.source == "import") Importer.feeName(t.raw)?.let { merchant = it }
            var cat = if (own != null) "transfer" else AlertParser.categorize(Parsed(t.amount, t.account, merchant, t.kind, t.date, t.balance))
            // Keep the AI's call unless the rules now give a firm answer.
            // Keep the AI's (receipt-based) call for mixed shops unless it's clearly a transfer, fee or income.
            if (t.note.startsWith("AI:") && cat !in setOf("transfer", "bankfee", "income")) cat = t.category
            // Same for "Auto:" rent the app worked out from your history.
            if (t.note.startsWith("Auto:") && cat == "other") cat = t.category
            if (raw.contains("DECLINED") || raw.contains("UNPAID") || raw.contains("HONOURING")) cat = "bankfee"
            if (cat != t.category || merchant != t.merchant) { Store.fix(t.id, merchant, cat); n++ }
        }
        return n
    }
}
