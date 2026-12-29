package za.co.moneycoach.parse

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.InputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Reads the 6-month statement PDF you download from the Standard Bank app. */
object PdfImport {
    private val JUNK = listOf(
        "From: \\d{2} [A-Z][a-z]{2} \\d{2}.*?(?=\\d{2} [A-Z][a-z]{2} \\d{2} )",
        "The Standard Bank of South Africa Limited.*?NCRCP\\d+\\)\\.?", "We subscribe to the Code.*?Banking Services",
        "Pg \\d+ of \\d+", "Transaction details", "Available Balance: R-?[\\d,.]+", "Date Description Payments Deposits Balance",
        "Customer Care: [\\d ]+", "Website: \\S+", "\\d+ month statement",
    ).map { Regex(it, RegexOption.DOT_MATCHES_ALL) }
    private val REC = Regex(
        "(\\d{2} [A-Z][a-z]{2} \\d{2})\\s+(.*?)\\s+(-?[\\d,]*\\d\\.\\d{2})\\s+(-?[\\d,]*\\d\\.\\d{2})(?=\\s+\\d{2} [A-Z][a-z]{2} \\d{2}\\s|\\s*$|\\s+[A-Za-z])",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val OPEN = Regex("OPENING BALANCE\\s+(-?[\\d,]*\\d\\.\\d{2})")
    private val SHOP_DATE = Regex("(\\d{2})-(\\d{2})-(\\d{4})")
    private val CARD_DATE = Regex("\\d{4}\\*\\d{4} (\\d{2}) (JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)")
    private val FMT = DateTimeFormatter.ofPattern("dd MMM yy", Locale.ENGLISH)
    private val ACC = Regex("Account number:\\s*([\\d ]{6,})")

    fun text(ctx: Context, input: InputStream): String {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        return PDDocument.load(input).use { doc -> PDFTextStripper().getText(doc) }
    }

    private fun num(s: String) = s.replace(",", "").toDouble()

    fun rows(raw: String, fallbackAccount: String): List<Importer.Row> {
        var t = raw.replace(' ', ' ')
        val acc = ACC.find(t)?.groupValues?.get(1)?.replace(" ", "")?.takeLast(4) ?: fallbackAccount
        val ob = OPEN.find(t) ?: throw Exception("This doesn't look like a Standard Bank statement (no opening balance found).")
        var prev = num(ob.groupValues[1])
        t = t.substring(ob.range.last + 1)
        for (j in JUNK) t = j.replace(t, " ")
        val out = ArrayList<Importer.Row>()
        for (m in REC.findAll(t)) {
            val posted = runCatching { LocalDate.parse(m.groupValues[1], FMT) }.getOrNull() ?: continue
            val desc = m.groupValues[2].replace(Regex("\\s+"), " ").trim()
            var amt = num(m.groupValues[3]); val bal = num(m.groupValues[4])
            // The running balance is the truth: if a column was misread, the difference fixes the amount.
            if (kotlin.math.abs(Math.round((bal - prev) * 100) / 100.0 - amt) > 0.01) amt = Math.round((bal - prev) * 100) / 100.0
            prev = bal
            // Card spends carry the real shop date (e.g. "ZAF 12-12-2026"); the statement date is when it cleared.
            val shopDate = (SHOP_DATE.find(desc)?.let { d ->
                runCatching { LocalDate.of(d.groupValues[3].toInt(), d.groupValues[2].toInt(), d.groupValues[1].toInt()) }.getOrNull()
            } ?: CARD_DATE.find(desc.uppercase())?.let { d ->
                // "5222*2101 25 JUN CHEQUE CARD PURCHASE"
                runCatching { LocalDate.parse("${d.groupValues[1]} ${d.groupValues[2].lowercase().replaceFirstChar { it.uppercase() }} ${posted.year % 100}", FMT) }.getOrNull()
                    ?.let { if (it.isAfter(posted)) it.minusYears(1) else it }
            })?.takeIf { !it.isAfter(posted) && it.isAfter(posted.minusDays(16)) }
            out += Importer.Row(shopDate ?: posted, desc, amt, bal, acc)
        }
        if (out.isEmpty()) throw Exception("I couldn't find any transactions in that PDF.")
        return out
    }
}
