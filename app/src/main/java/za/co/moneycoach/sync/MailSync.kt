package za.co.moneycoach.sync

import android.content.Context
import android.text.Html
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import za.co.moneycoach.ai.Claude
import za.co.moneycoach.ai.Sorter
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import za.co.moneycoach.data.Txn
import za.co.moneycoach.notify.Notify
import za.co.moneycoach.parse.AlertParser
import za.co.moneycoach.parse.Parsed
import za.co.moneycoach.ui.Bus
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Properties
import javax.mail.Folder
import javax.mail.Message
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session
import javax.mail.search.AndTerm
import javax.mail.search.BodyTerm
import javax.mail.search.NotTerm
import javax.mail.search.ComparisonTerm
import javax.mail.search.FromStringTerm
import javax.mail.search.ReceivedDateTerm

/**
 * Reads Standard Bank alert emails from Gmail over IMAP with a Gmail app password.
 * Only emails from standardbank are searched; nothing else in the mailbox is read.
 */
object MailSync {
    private val lock = Mutex()

    data class Result(val ok: Boolean, val added: Int, val message: String)

    suspend fun run(ctx: Context, daysBack: Int? = null): Result = lock.withLock {
        withContext(Dispatchers.IO) {
            val r = try { sync(ctx, daysBack) } catch (e: Exception) {
                val msg = when {
                    e.javaClass.simpleName.contains("Authentication") -> {
                        val g = e.message ?: ""
                        "LOGIN: " + when {
                            g.contains("Application-specific password required", true) ->
                                "Gmail wants an app password, not your normal Gmail password. Tap 'Sign in & make app password'."
                            g.contains("Invalid credentials", true) ->
                                "Gmail says the app password is wrong. Make a new one and paste it (16 letters, spaces don't matter)."
                            g.contains("Web login required", true) || g.contains("Please log in via your web browser", true) ->
                                "Google blocked the sign-in as unusual. Open Gmail in your browser once, approve it, then try again."
                            else -> "Gmail refused the login ($g)."
                        }
                    }
                    (e.message ?: "").contains("connect to host", true) || e is java.net.UnknownHostException || e.cause is java.net.UnknownHostException ->
                        "No connection to Gmail right now (no internet or the phone was asleep). It tries again by itself."
                    else -> "Sync failed: ${e.message ?: e.javaClass.simpleName}"
                }
                Result(false, 0, msg)
            }
            Prefs.lastSyncMsg = r.message
            if (r.ok) Prefs.lastSync = System.currentTimeMillis()
            Bus.bump()
            r
        }
    }

    private suspend fun sync(ctx: Context, daysBack: Int?): Result {
        if (Prefs.gmail.isBlank() || Prefs.gmailPass.isBlank()) return Result(false, 0, "Add your Gmail address and app password in Settings.")
        val props = Properties().apply {
            put("mail.store.protocol", "imaps")
            put("mail.imaps.host", "imap.gmail.com")
            put("mail.imaps.port", "993")
            put("mail.imaps.ssl.enable", "true")
            put("mail.imaps.connectiontimeout", "20000")
            put("mail.imaps.timeout", "30000")
        }
        val session = Session.getInstance(props)
        val store = session.getStore("imaps")
        store.connect("imap.gmail.com", Prefs.gmail, Prefs.gmailPass)
        try {
            val folder: Folder = listOf("[Gmail]/All Mail", "[Google Mail]/All Mail", "INBOX")
                .map { store.getFolder(it) }.firstOrNull { runCatching { it.exists() }.getOrDefault(false) }
                ?: store.getFolder("INBOX")
            folder.open(Folder.READ_ONLY)
            try {
                val retryFrom = Store.oldestUnread()
                val sinceMs0 = when {
                    daysBack != null -> System.currentTimeMillis() - daysBack * 86_400_000L
                    Prefs.lastSync > 0 -> Prefs.lastSync - 3 * 86_400_000L
                    else -> System.currentTimeMillis() - 35 * 86_400_000L
                }
                val sinceMs = if (retryFrom != null) minOf(sinceMs0, retryFrom - 86_400_000L) else sinceMs0
                val term = AndTerm(FromStringTerm("standardbank"), ReceivedDateTerm(ComparisonTerm.GE, Date(sinceMs)))
                val msgs = folder.search(term)
                var added = 0
                var unreadable = 0
                val fresh = ArrayList<Txn>()
                for (m in msgs.sortedBy { it.receivedDate?.time ?: 0L }) {
                    val key = m.getHeader("Message-ID")?.firstOrNull() ?: "${m.receivedDate?.time}-${m.subject}"
                    if (Store.seen(key)) continue
                    val ts = m.receivedDate?.time ?: System.currentTimeMillis()
                    val subject = m.subject ?: ""
                    val text = AlertParser.clean(textOf(m))
                    var p: Parsed? = AlertParser.parse(text)
                    var source = "email"
                    val looksLikeAlert = subject.contains("MyUpdates", true) || text.contains("Standard Bank account ending", true)
                    if (p == null && looksLikeAlert && Claude.ready()) {
                        p = runCatching { Claude.parseAlert(ctx, text) }.getOrNull()
                        if (p != null) source = "ai"
                    }
                    if (p == null) {
                        Store.markSeen(key, ts, "$subject — $text", parsed = !looksLikeAlert)
                        if (looksLikeAlert) unreadable++
                        continue
                    }
                    val t = toTxn(p, ts, key, text, source)
                    val day = 86_400_000L
                    // Already in from the statement you imported? Don't count it twice.
                    val w0 = ts - 2 * day; val w1 = ts + 2 * day
                    if (Store.countSimilar(t.amount, t.account, w0, w1, "'import'") > Store.countSimilar(t.amount, t.account, w0, w1, "'email','ai'")) {
                        Store.markSeen(key, ts, text, parsed = true); continue
                    }
                    if (Store.insertTxn(t)) { added++; fresh += t }
                    Store.markSeen(key, ts, text, parsed = true)
                }
                // Mixed shops (Checkers, Takealot, garages...): look for a receipt email and let AI pick the bucket.
                val saved = fresh.mapNotNull { Store.txnByKey(it.key) }
                val unsure = saved.filter { Sorter.needsSorting(it) }
                if (unsure.isNotEmpty() && Claude.ready() && Prefs.aiSortOn) {
                    val receipts = HashMap<Long, String>()
                    for (t in unsure.take(6)) {
                        val word = t.merchant.split(' ', '*', '-').firstOrNull { w -> w.length >= 4 && w.all { it.isLetter() } } ?: continue
                        val since = Date(t.ts - 86_400_000L)
                        val found = runCatching {
                            folder.search(AndTerm(arrayOf(BodyTerm(word), ReceivedDateTerm(ComparisonTerm.GE, since), NotTerm(FromStringTerm("standardbank")))))
                        }.getOrNull() ?: continue
                        found.maxByOrNull { it.receivedDate?.time ?: 0L }?.let { r ->
                            receipts[t.id] = (r.subject ?: "") + " — " + AlertParser.clean(textOf(r)).take(1500)
                        }
                    }
                    runCatching { Sorter.sort(unsure, receipts) }
                }
                val after = fresh.mapNotNull { Store.txnByKey(it.key) }
                if (after.isNotEmpty() && daysBack == null && Prefs.lastSync > 0) { Notify.onNewTxns(ctx, after); runCatching { Notify.bills(ctx) } }
                val extra = if (unreadable > 0) " · $unreadable alert(s) I couldn't read — see Money tab" else ""
                val fromEmail = Store.countBySource("email") + Store.countBySource("ai")
                return Result(true, added, "Synced ${java.text.SimpleDateFormat("d MMM HH:mm").format(Date())} · $added new · $fromEmail transactions read from email so far$extra")
            } finally { runCatching { folder.close(false) } }
        } finally { runCatching { store.close() } }
    }

    fun toTxn(p: Parsed, ts: Long, key: String, raw: String, source: String): Txn {
        val date = p.date.ifBlank { Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).toLocalDate().toString() }
        val tr = Prefs.trackedAccounts()
        if (p.account.length == 4 && p.account !in tr) Prefs.accounts = (tr + p.account).joinToString(",")
        val own = za.co.moneycoach.parse.Importer.ownAccount(p.merchant.uppercase(), p.account)
        return Txn(ts = ts, date = date, amount = p.amount, account = p.account,
            merchant = if (own != null) za.co.moneycoach.parse.Importer.ownLabel(own, p.amount) else p.merchant, kind = p.kind,
            balance = p.balance, category = if (own != null) "transfer" else AlertParser.categorize(p), source = source, raw = raw.take(1500), key = key)
    }

    /** Reads a part as text whatever the library hands back (String or raw stream). */
    private fun partText(p: Part): String {
        val c = runCatching { p.content }.getOrNull()
        if (c is String) return c
        val charset = Regex("charset=\"?([\\w-]+)", RegexOption.IGNORE_CASE).find(p.contentType ?: "")?.groupValues?.get(1) ?: "UTF-8"
        val bytes = (c as? java.io.InputStream)?.use { it.readBytes() } ?: runCatching { p.inputStream.use { it.readBytes() } }.getOrNull() ?: return ""
        return runCatching { String(bytes, charset(charset)) }.getOrElse { String(bytes) }
    }

    private fun html(s: String) = Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString()

    fun textOf(p: Part): String {
        return try {
            when {
                p.isMimeType("text/plain") -> partText(p)
                p.isMimeType("text/html") -> html(partText(p))
                p.isMimeType("multipart/*") -> {
                    val mp = p.content as? Multipart ?: return ""
                    var plain = ""; var htmlText = ""
                    for (i in 0 until mp.count) {
                        val bp = mp.getBodyPart(i)
                        when {
                            bp.isMimeType("text/plain") -> if (plain.isBlank()) plain = partText(bp)
                            bp.isMimeType("text/html") -> if (htmlText.isBlank()) htmlText = html(partText(bp))
                            bp.isMimeType("multipart/*") -> { val inner = textOf(bp); if (inner.isNotBlank() && htmlText.isBlank()) htmlText = inner }
                        }
                    }
                    // Prefer whichever actually contains the alert sentence.
                    listOf(plain, htmlText).firstOrNull { it.contains("Standard Bank account", true) || it.contains("Acc.", true) } ?: plain.ifBlank { htmlText }
                }
                else -> ""
            }
        } catch (e: Exception) { "" }
    }

    @Suppress("unused")
    private fun Message.safeSubject() = runCatching { subject }.getOrNull() ?: ""
}
