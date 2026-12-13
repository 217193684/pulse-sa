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
    const val VERSION = 5

    fun run(): Int {
        var n = 0
        for (t in Store.allTxns()) {
            if (t.note.startsWith("You:") || t.source == "manual") continue
            val raw = t.raw.uppercase()
            var merchant = t.merchant
            val line = if (t.source == "import" && raw.isNotBlank()) raw else t.merchant.uppercase()
            val own = Importer.ownAccount(line, t.account)
            if (own != null && !merchant.startsWith("To my") && !merchant.startsWith("From my")) {
                merchant = Importer.ownLabel(own, t.amount)
            }
            var cat = if (own != null) "transfer" else AlertParser.categorize(Parsed(t.amount, t.account, merchant, t.kind, t.date, t.balance))
            // Keep the AI's call unless the rules now give a firm answer.
            if (t.note.startsWith("AI:") && cat == "other") cat = t.category
            if (raw.contains("DECLINED") || raw.contains("UNPAID") || raw.contains("HONOURING")) cat = "bankfee"
            if (cat != t.category || merchant != t.merchant) { Store.fix(t.id, merchant, cat); n++ }
        }
        return n
    }
}
