package za.co.moneycoach.parse

import za.co.moneycoach.data.Cats
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store

data class Parsed(
    val amount: Double,     // signed: negative = out
    val account: String,
    val merchant: String,
    val kind: String,
    val date: String,       // yyyy-MM-dd
    val balance: Double?,
)

/**
 * Reads Standard Bank MyUpdates alert text. Formats seen so far:
 *  "An amount of R129.90 was paid from Standard Bank account ending in 1111 to SterKineko Johannesburg ZAF 12-12-2026 2 on 2026-12-12.
 *   The actual balance at the time of the above transaction was R100.00."
 *  "A prepaid recharge to the amount of R50.00 was purchased for VAS00000000000 from Standard Bank account ending in 1111 on 2026-12-12.
 *   The available balance at the time of the above transaction was R100.00."
 *  "Standard Bank: R209.95 paid from Acc. 1111 to Checkers S Cape Town ZAF 06-12-2026 14H3. Acl bal R100.00"
 */
object AlertParser {
    private const val AMT = "(-?[0-9][0-9 ,]*\\.[0-9]{2})"
    private val P1 = Regex(
        "an amount of R\\s?$AMT was (paid|deposited|received|transferred|credited|debited|withdrawn|reversed|refunded)\\s+(from|into|to)\\s+(?:your\\s+)?Standard Bank account ending in (\\d{4})(?:\\s+(?:to|from|by|at)\\s+(.+?))?\\s+on\\s+(\\d{4}-\\d{2}-\\d{2})",
        RegexOption.IGNORE_CASE,
    )
    private val P2 = Regex(
        "an? ([a-z ]+?) to the amount of R\\s?$AMT was purchased for (\\S+) from Standard Bank account ending in (\\d{4}) on (\\d{4}-\\d{2}-\\d{2})",
        RegexOption.IGNORE_CASE,
    )
    private val P3 = Regex(
        "R\\s?$AMT (paid|withdrawn|received|deposited|reversed|purchased|transferred)\\s+(from|to|into)\\s+Acc\\.?\\s*(\\d{4})(?:\\s+(?:to|from|by|at)\\s+(.+?))?\\s+(\\d{2})-(\\d{2})-(\\d{4})",
        RegexOption.IGNORE_CASE,
    )
    private val BAL = Regex("(?:actual|available|acl|avl|avail)\\.?\\s+bal(?:ance)?.{0,60}?(-)?R\\s?$AMT", RegexOption.IGNORE_CASE)
    private val ACCOUNT = Regex("(?:ending in|acc\\.?|account)\\s*(\\d{4})", RegexOption.IGNORE_CASE)
    private val ISO_DATE = Regex("(\\d{4}-\\d{2}-\\d{2})")
    private val ANY_AMT = Regex("R\\s?$AMT")

    /** Money moving between your own accounts: never spending. */
    val OWN = Regex("^(TO|FROM) MY ACCOUNT|IB TRANSFER|INTER-?ACCOUNT TRANSFER|OWN ACCOUNT", RegexOption.IGNORE_CASE)

    fun clean(t: String) = t.replace(' ', ' ').replace(Regex("\\s+"), " ").trim()

    private fun num(s: String) = s.replace(" ", "").replace(",", "").toDouble()

    fun cleanMerchant(m: String): String = m
        .replace(Regex("\\s+[A-Z]{3}\\s+\\d{2}-\\d{2}-\\d{4}.*$"), "")
        .replace(Regex("\\s+\\d{2}-\\d{2}-\\d{4}.*$"), "")
        .replace(Regex("\\s+\\d{4}\\*\\d{4}.*$"), "")
        .trim().trimEnd('.', ',')

    private fun balance(t: String): Double? = BAL.find(t)?.let { m ->
        val v = num(m.groupValues[2]); if (m.groupValues[1] == "-") -v else v
    }

    fun parse(raw: String): Parsed? {
        val t = clean(raw)
        P1.find(t)?.let { m ->
            val amt = num(m.groupValues[1])
            val verb = m.groupValues[2].lowercase()
            val prep = m.groupValues[3].lowercase()
            val incoming = prep == "into" || prep == "to" || verb in setOf("deposited", "received", "credited", "refunded", "reversed")
            val merchant = cleanMerchant(m.groupValues[5]).ifBlank { if (incoming) "Money in" else "Payment" }
            return Parsed(if (incoming) amt else -amt, m.groupValues[4], merchant,
                if (incoming) "deposit" else "card", m.groupValues[6], balance(t))
        }
        P2.find(t)?.let { m ->
            val what = m.groupValues[1].lowercase()
            val ref = m.groupValues[3].uppercase()
            // Standard Bank calls both airtime and electricity a "prepaid recharge". Airtime references name the network
            // (VAS...VODA0647...); electricity references are just VAS numbers.
            val phone = Regex("VODA|MTN|CELL|TELKOM|RAIN|AIRTIME|DATA|0[678]\\d{8}").containsMatchIn(ref + " " + what.uppercase())
            val kind = if ("electric" in what || !phone) "electricity" else "prepaid"
            val merchant = if (kind == "electricity") "Prepaid electricity" else "Airtime / data"
            return Parsed(-num(m.groupValues[2]), m.groupValues[4], merchant, kind, m.groupValues[5], balance(t))
        }
        P3.find(t)?.let { m ->
            val amt = num(m.groupValues[1])
            val verb = m.groupValues[2].lowercase()
            val prep = m.groupValues[3].lowercase()
            val incoming = prep == "into" || prep == "to" || verb in setOf("received", "deposited", "reversed")
            val date = "${m.groupValues[8]}-${m.groupValues[7]}-${m.groupValues[6]}"
            return Parsed(if (incoming) amt else -amt, m.groupValues[4], cleanMerchant(m.groupValues[5]).ifBlank { "Payment" },
                if (incoming) "deposit" else "card", date, balance(t))
        }
        // Last resort: an alert we have not seen before. Only accept it if the direction is clear.
        val amt = ANY_AMT.find(t)?.let { num(it.groupValues[1]) } ?: return null
        val acc = ACCOUNT.find(t)?.groupValues?.get(1) ?: return null
        val date = ISO_DATE.find(t)?.groupValues?.get(1) ?: return null
        val low = t.lowercase()
        val out = listOf("paid from", "withdrawn", "debit order", "debited", "purchased", "transferred from", "paid to").any { it in low }
        val inc = listOf("paid into", "deposited", "received", "credited", "transferred into", "transferred to your").any { it in low }
        if (out == inc) return null
        val kind = when {
            "debit order" in low -> "debitorder"
            "withdraw" in low -> "cash"
            "electric" in low -> "electricity"
            "fee" in low -> "fee"
            else -> if (inc) "deposit" else "other"
        }
        return Parsed(if (inc) amt else -amt, acc, kind.replaceFirstChar { it.uppercase() }, kind, date, balance(t))
    }

    /** Picks a category: your own learned rules first, then setup rules, then built-in shop names. */
    fun categorize(p: Parsed): String {
        val m = p.merchant.uppercase()
        val tracked = Prefs.trackedAccounts().filter { it != p.account && it.isNotEmpty() }
        if (tracked.any { Importer.mentionsAccount(m, it) }) return "transfer"
        if (OWN.containsMatchIn(m)) return "transfer"
        when (p.kind) {
            "prepaid" -> return "airtime"
            "electricity" -> return "electricity"
            "water" -> return "water"
            "lottery" -> return "fun"
            "fee" -> return "bankfee"
        }
        if (Importer.feeName(m) != null || m.endsWith(" FEE") || m.contains(" FEE (")) return "bankfee"
        for ((pattern, cat) in Store.rules()) if (m.contains(pattern)) {
            // Money that comes back from a person or a shop is income or a refund, never "spending".
            if (p.amount > 0 && cat == "people") return "income"
            return cat
        }
        for ((re, cat) in Cats.defaultRules) if (re.containsMatchIn(m)) {
            if (cat == "income" && p.amount < 0) continue
            return cat
        }
        return if (p.amount > 0) "income" else "other"
    }
}
