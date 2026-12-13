package za.co.moneycoach.parse

import za.co.moneycoach.data.Store
import za.co.moneycoach.data.Txn
import java.time.LocalDate
import java.time.ZoneId

/**
 * Imports a bank history CSV: date,description,amount,balance[,account]
 * (dates yyyy-MM-dd or dd/MM/yyyy). Re-importing the same file adds nothing twice.
 */
object Importer {
    private fun splitCsv(line: String): List<String> {
        val out = ArrayList<String>(); val sb = StringBuilder(); var q = false
        for (ch in line) when {
            ch == '"' -> q = !q
            ch == ',' && !q -> { out += sb.toString(); sb.clear() }
            else -> sb.append(ch)
        }
        out += sb.toString()
        return out.map { it.trim() }
    }

    private fun date(s: String): LocalDate? = runCatching { LocalDate.parse(s) }.getOrNull()
        ?: Regex("(\\d{1,2})/(\\d{1,2})/(\\d{4})").find(s)?.let { m ->
            runCatching { LocalDate.of(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt()) }.getOrNull()
        }

    fun import(text: String, defaultAccount: String = ""): Pair<Int, Int> = importRows(parseCsv(text, defaultAccount))

    fun parseCsv(text: String, defaultAccount: String): List<Row> {
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyList()
        val body = if (lines[0].lowercase().contains("date")) lines.drop(1) else lines
        val rows = body.mapNotNull { l ->
            val c = splitCsv(l)
            if (c.size < 3) return@mapNotNull null
            val d = date(c[0]) ?: return@mapNotNull null
            val amt = c[2].replace(" ", "").replace(",", "").toDoubleOrNull() ?: return@mapNotNull null
            val bal = c.getOrNull(3)?.replace(" ", "")?.replace(",", "")?.toDoubleOrNull()
            val acc = c.getOrNull(4)?.takeIf { it.isNotBlank() } ?: defaultAccount
            Row(d, c[1], amt, bal, acc)
        }
        return rows
    }

    /** The statement's own account is your main account: make sure it's tracked, and first in the list. */
    fun trackMain(acc: String) {
        if (acc.length != 4) return
        val t = za.co.moneycoach.data.Prefs.trackedAccounts()
        if (t.firstOrNull() != acc) za.co.moneycoach.data.Prefs.accounts = (listOf(acc) + t.filter { it != acc }).joinToString(",")
    }

    fun importRows(rows: List<Row>): Pair<Int, Int> {
        var added = 0
        rows.groupingBy { it.account }.eachCount().maxByOrNull { it.value }?.key?.let { trackMain(it) }
        rows.forEachIndexed { i, r ->
            val desc = r.desc.uppercase()
            val next = rows.getOrNull(i + 1)?.desc?.uppercase() ?: ""
            // Prepaid purchases show as "VAS000..." and the fee on the next line says what they were.
            val kind = when {
                desc.startsWith("FEE") || desc.contains("FEE-") || desc.contains("FEE:") -> "fee"
                desc.contains("ELECTRICITY PURCHASE") -> "electricity"
                desc.contains("PREPAID MOBILE PURCHASE") -> "prepaid"
                desc.contains("WATER PURCHASE") -> "water"
                desc.contains("LOTTERY PURCHASE") -> "lottery"
                desc.startsWith("VAS") && (next.contains("ELECTRICITY") ) -> "electricity"
                desc.startsWith("VAS") && next.contains("WATER") -> "water"
                desc.startsWith("VAS") && next.contains("LOTTERY") -> "lottery"
                desc.startsWith("VAS") -> "prepaid"
                desc.startsWith("FEE") -> "fee"
                r.amount > 0 -> "deposit"
                else -> "card"
            }
            val own = ownAccount(desc, r.account)
            val merchant = if (own != null) ownLabel(own, r.amount) else feeName(r.desc) ?: when (kind) {
                "electricity" -> "Prepaid electricity"
                "water" -> "Prepaid water"
                "lottery" -> "Lottery"
                "prepaid" -> "Airtime / data"
                else -> AlertParser.cleanMerchant(TYPES.fold(r.desc) { acc, ty -> acc.replace(ty, " ", ignoreCase = true) }.replace(Regex("\\s+"), " ").trim()).ifBlank { r.desc }
            }
            // Rows the bank posts a day or two ahead (pending card spends) are dated today at the latest.
            val date = if (r.date.isAfter(LocalDate.now())) LocalDate.now() else r.date
            val p = Parsed(r.amount, r.account, merchant, kind, date.toString(), r.balance)
            // Spread same-day rows a minute apart so the order on the statement is kept.
            val ts = date.atTime(8, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() + i * 60_000L % 86_000_000L
            val key = "stmt-${r.date}-${"%.2f".format(r.amount)}-${r.balance?.let { "%.2f".format(it) } ?: i.toString()}"
            val t = Txn(ts = ts, date = date.toString(), amount = r.amount, account = r.account, merchant = merchant, kind = kind,
                balance = r.balance, category = AlertParser.categorize(p), source = "import", raw = r.desc, key = key)
            val day = 86_400_000L
            // Already in from an email? Pair them one-to-one, so a second real spend of the same amount still counts.
            val w0 = ts - 2 * day; val w1 = ts + 2 * day
            if (Store.countSimilar(t.amount, t.account, w0, w1, "'email','ai'") > Store.countSimilar(t.amount, t.account, w0, w1, "'import'")) return@forEachIndexed
            // Same statement row imported before (from the PDF or the CSV): same amount and same running balance.
            if (r.balance != null && Store.hasImportRow(t.amount, r.balance, t.account)) return@forEachIndexed
            if (Store.insertTxn(t)) added++
        }
        za.co.moneycoach.engine.Resort.run()
        runCatching { za.co.moneycoach.engine.AutoSetup.run(false) }
        return added to rows.size
    }

    /** "*****4505410 ... IB TRANSFER" -> "5410". Learns your other accounts as it sees them. */
    fun ownAccount(descUpper: String, account: String): String? {
        if (Regex("(^|[^A-Z])FEE|DECLINED|UNPAID|HONOURING").containsMatchIn(descUpper)) return null  // a bank fee, not a transfer
        val tracked = za.co.moneycoach.data.Prefs.trackedAccounts()
        tracked.firstOrNull { it != account && it.isNotEmpty() && mentionsAccount(descUpper, it) }?.let { return it }
        val rules = za.co.moneycoach.data.Store.rules()
        // The payee name at the start of the line, e.g. "KHUMALO IMMEDIATE PAYMENT" — never a name somewhere else in the text.
        val payee = descUpper.replace(Regex("^[\\d\\s.:-]+"), "").trim()
        for ((alias, acc) in za.co.moneycoach.data.Prefs.accountAliases.entries.sortedByDescending { it.key.length }) {
            if (payee != alias && !payee.startsWith("$alias ")) continue
            // A longer name rule (e.g. a person who shares the surname) wins over the alias.
            if (rules.any { it.first.length > alias.length && descUpper.contains(it.first) }) continue
            return acc
        }
        if (!descUpper.contains("IB TRANSFER") && !descUpper.contains("INTER-ACCOUNT")) return null
        val masked = Regex("\\*{3,}(\\d{4,})").find(descUpper)?.groupValues?.get(1)?.takeLast(4) ?: return ""
        if (masked !in tracked) za.co.moneycoach.data.Prefs.accounts = (tracked + masked).joinToString(",")
        return masked
    }

    /** "FEE: ELECTRICITY PURCHASE" -> "Fee: electricity purchase"; "#INTERNATIONAL5222…" -> "International card fee". */
    fun feeName(desc: String): String? {
        val u = desc.uppercase().trim()
        return when {
            u.startsWith("#INTERNATIONAL") || u.startsWith("INTERNATIONAL") -> "International card fee"
            u.contains("FIXED MONTHLY FEE") -> "Monthly account fee"
            u.contains("DECLINED") -> "Declined card fee"
            u.contains("HONOURING") -> "Honouring fee (debit order)"
            u.startsWith("FEE") -> "Fee: " + u.removePrefix("FEE").trimStart(':', ' ', '-').lowercase().ifBlank { "bank" }
            else -> null
        }
    }

    /** "…5410", "*****4505410" or "ending in 5410" — not just any number that happens to contain 5410. */
    fun mentionsAccount(text: String, acc: String) = Regex("(\\*\\d*$acc|…$acc|ENDING IN $acc|ACC\\.? ?$acc)(?!\\d)", RegexOption.IGNORE_CASE).containsMatchIn(text)

    fun ownLabel(own: String, amount: Double) =
        (if (amount > 0) "From my account" else "To my account") + if (own.isEmpty()) "" else " …$own"

    data class Row(val date: LocalDate, val desc: String, val amount: Double, val balance: Double?, val account: String)

    /** Transaction-type words Standard Bank adds after the shop name. Kept in raw, dropped from the shop name. */
    val TYPES = listOf("IB TRANSFER FROM", "IB TRANSFER TO", "IMMEDIATE PAYMENT", "OUTSTANDING CARD AUTHORISATION", "PREPAID MOBILE PURCHASE",
        "ELECTRICITY PURCHASE", "WATER PURCHASE", "LOTTERY PURCHASE", "CREDIT TRANSFER", "DEBIT ORDER", "CARD PURCHASE", "POS PURCHASE",
        "ATM CASH", "CASH WITHDRAWAL", "IB PAYMENT TO", "INTERNET BANKING PAYMENT")
}
