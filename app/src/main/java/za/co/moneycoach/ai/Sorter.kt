package za.co.moneycoach.ai

import org.json.JSONArray
import org.json.JSONObject
import za.co.moneycoach.data.Cats
import za.co.moneycoach.data.Kind
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import za.co.moneycoach.data.Txn
import za.co.moneycoach.engine.Month
import java.time.Instant
import java.time.ZoneId

/**
 * Puts spends from "sells everything" shops (Checkers, Takealot, garages...) and unclear ones into the right bucket.
 * Uses the amount, time of day, your own past choices and, when there is one, the shop's receipt or order email.
 * Anything it isn't sure about goes to the Unclear bucket for you to sort.
 */
object Sorter {
    fun needsSorting(t: Txn): Boolean {
        if (t.amount >= 0) return false
        if (t.note.startsWith("AI:") || t.note.startsWith("You:")) return false
        val m = t.merchant.uppercase()
        if (Store.rules().any { m.contains(it.first) }) return false   // you already decided for this shop
        return t.category == "other" || Cats.mixed.containsMatchIn(m)
    }

    private fun hour(ts: Long) = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).let { "%02d:%02d".format(it.hour, it.minute) }

    /** Returns how many it sorted. receipts: txn id -> text of a matching receipt email. */
    suspend fun sort(txns: List<Txn>, receipts: Map<Long, String> = emptyMap()): Int {
        val todo = txns.filter { needsSorting(it) }.take(60)
        if (todo.isEmpty() || !Claude.ready() || !Prefs.aiSortOn) return 0
        val cats = Cats.all.filter { it.kind == Kind.NEED || it.kind == Kind.WANT }
            .joinToString(", ") { "${it.key} (${it.label})" }
        val mine = Store.rules().take(40).joinToString("; ") { "${it.first} -> ${it.second}" }
        val list = JSONArray()
        todo.forEach { t ->
            val o = JSONObject().put("id", t.id).put("shop", t.merchant).put("amount", -t.amount)
                .put("date", t.date).put("time", if (t.source == "import") "" else hour(t.ts)).put("now", t.category)
            receipts[t.id]?.let { o.put("receipt", it.take(1500)) }
            list.put(o)
        }
        val reply = Claude.ask(
            Claude.HAIKU,
            "You sort a South African's card spends into budget buckets. Reply with JSON only.",
            """Buckets: $cats.
Rules he set himself (shop -> bucket): ${mine.ifBlank { "none" }}
How to think:
- A receipt or order email, when given, decides it (e.g. Takealot order for a phone case = shopping; Checkers receipt mostly food = groceries).
- Garages (Shell, Engen, BP, Caltex, Sasol, Astron, "E and R Motor"): R250+ is usually petrol; under R150 is usually the shop (snacks/drinks = treats).
- Supermarkets (Checkers, Spar, PnP, Shoprite, Woolworths): a weekly-size shop is groceries; a small evening spend under ~R80 is often treats/snacks; Checkers Hyper big-ticket non-food is shopping.
- Takealot/Temu/Shein/Amazon/Mr Price/Payflex = shopping unless the receipt shows otherwise.
- Pharmacies (Dis-Chem, Clicks) = care.
- If you honestly can't tell, use "other" (the Unclear bucket) — don't guess.
Spends: $list

Return a JSON array: [{"id": number, "cat": bucket key, "sure": 0..1, "why": "max 12 words"}]""",
        )
        val arr = runCatching { Claude.jsonArray(reply) }.getOrElse { return 0 }
        var n = 0
        val valid = cats.split(", ").map { it.substringBefore(" (") }.toSet()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optLong("id", -1); var cat = o.optString("cat")
            if (id < 0 || cat !in valid) continue
            val sure = o.optDouble("sure", 0.0)
            if (sure < 0.6) cat = "other"
            Store.setCategoryNote(id, cat, "AI: " + o.optString("why").take(120) + if (receipts.containsKey(id)) " (from receipt)" else "")
            n++
        }
        return n
    }

    /** Button in the app: sort this month's unclear and mixed-shop spends in one cheap call. */
    suspend fun sortMonth(): Int {
        val (s, e) = Month.period()
        return sort(Store.txnsBetween(Month.startTs(s), Month.startTs(e)))
    }
}
