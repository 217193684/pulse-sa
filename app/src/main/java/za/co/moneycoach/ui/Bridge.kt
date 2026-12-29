package za.co.moneycoach.ui

import android.webkit.JavascriptInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import za.co.moneycoach.ai.Claude
import za.co.moneycoach.ai.Ideas
import za.co.moneycoach.data.Card
import za.co.moneycoach.data.Cats
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import za.co.moneycoach.data.Txn
import za.co.moneycoach.engine.Holidays
import za.co.moneycoach.engine.Line
import za.co.moneycoach.engine.Month
import za.co.moneycoach.engine.MonthView
import za.co.moneycoach.moves.MoveWorker
import za.co.moneycoach.moves.Moves
import za.co.moneycoach.moves.Nearby
import za.co.moneycoach.sync.Jobs
import za.co.moneycoach.sync.MailSync
import java.time.LocalDate

/** Everything the web screens can read or do. Long jobs answer later through MC.cb(id, result). */
class Bridge(private val act: MainActivity) {
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun txnJson(t: Txn) = JSONObject().put("id", t.id).put("ts", t.ts).put("date", t.date).put("amount", t.amount)
        .put("account", t.account).put("merchant", t.merchant).put("kind", t.kind).put("balance", t.balance ?: JSONObject.NULL)
        .put("cat", t.category).put("source", t.source).put("raw", t.raw.take(300)).put("note", t.note)

    private fun cardJson(c: Card) = JSONObject().put("id", c.id).put("tab", c.tab).put("title", c.title).put("status", c.status)
        .put("day", c.day).put("created", c.createdAt).put("d", runCatching { JSONObject(c.json) }.getOrDefault(JSONObject()))

    private fun lines(l: List<Line>) = JSONArray().apply {
        l.forEach { put(JSONObject().put("key", it.key).put("label", it.label).put("emoji", it.emoji).put("budget", it.budget).put("spent", it.spent)) }
    }

    private fun monthJson(m: MonthView): JSONObject = JSONObject()
        .put("start", m.start.toString()).put("end", m.end.toString()).put("today", m.today.toString())
        .put("dayN", m.dayN).put("daysTotal", m.daysTotal).put("daysLeft", m.daysLeft)
        .put("salary", m.salary).put("landed", m.salaryLanded).put("full", m.full).put("salaryOn", m.salaryOn).put("waiting", m.waiting)
        .put("needs", lines(m.needs)).put("wants", lines(m.wants))
        .put("pots", JSONArray().apply {
            m.pots.forEach { put(JSONObject().put("key", it.key).put("label", it.label).put("emoji", it.emoji).put("plan", it.plan).put("used", it.used).put("saving", it.isSaving)) }
        })
        .put("needsBudget", m.needsBudget).put("needsSpent", m.needsSpent).put("wantsSpent", m.wantsSpent)
        .put("planned", m.plannedLeftover).put("leftover", m.leftoverNow).put("perDay", m.freePerDay)
        .put("balance", m.balance ?: JSONObject.NULL).put("balanceAccount", m.balanceAccount)
        .put("gaps", JSONArray().apply {
            m.gaps.take(12).forEach { put(JSONObject().put("account", it.account).put("from", it.afterTs).put("to", it.beforeTs).put("amount", it.amount)) }
        })
        .put("challenges", JSONArray().apply { m.challenges.forEach { put(JSONObject().put("title", it.title).put("text", it.text).put("level", it.level)) } })
        .put("txns", JSONArray().apply { m.txns.forEach { put(txnJson(it)) } })

    @JavascriptInterface
    fun data(): String = dataFor("", "")

    /** Same as data(), for any date range (yyyy-MM-dd, end exclusive). Blank = the current salary month. */
    @JavascriptInterface
    fun dataFor(from: String, to: String): String = try {
        val range = if (from.isNotBlank() && to.isNotBlank()) LocalDate.parse(from) to LocalDate.parse(to) else null
        val m = Month.build(LocalDate.now(), range)
        val o = JSONObject()
        o.put("setup", Prefs.isSetup)
        o.put("prefs", JSONObject()
            .put("salary", Prefs.salary).put("salaryDay", Prefs.salaryDay).put("accounts", Prefs.accounts)
            .put("savingsAccount", Prefs.savingsAccount).put("budgets", JSONObject(Prefs.budgets)).put("pots", JSONObject(Prefs.potPlan))
            .put("potSaved", JSONObject(Prefs.potSaved)).put("tripGoal", Prefs.tripGoal).put("bufferGoal", Prefs.bufferGoal)
            .put("about", Prefs.about).put("homeArea", Prefs.homeArea).put("leaveDays", Prefs.leaveDays)
            .put("movesOn", Prefs.movesOn).put("petrolPrice", Prefs.petrolPrice).put("l100", Prefs.litresPer100)
            .put("aiCap", Prefs.aiCapZar).put("zarUsd", Prefs.zarPerUsd).put("gmail", Prefs.gmail)
            .put("hasPass", Prefs.gmailPass.isNotBlank()).put("hasKey", Prefs.claudeKey.isNotBlank())
            .put("goal", Prefs.goal).put("eventsDay", Prefs.raw("events_day")).put("homeLat", Prefs.homeLat).put("homeLng", Prefs.homeLng))
        o.put("ai", JSONObject().put("status", Claude.status()).put("spent", Prefs.aiSpentZar()).put("cap", Prefs.aiCapZar).put("ready", Claude.ready()))
        o.put("sync", JSONObject().put("msg", Prefs.lastSyncMsg).put("last", Prefs.lastSync))
        o.put("month", monthJson(m))
        o.put("history", JSONArray().apply {
            Month.history().forEach { h ->
                put(JSONObject().put("start", h.start.toString()).put("end", h.end.toString()).put("income", h.income)
                    .put("needs", h.needs).put("wants", h.wants).put("byCat", JSONObject(h.byCat)).put("count", h.count).put("complete", h.complete))
            }
        })
        o.put("cats", JSONArray().apply {
            Cats.all.forEach { put(JSONObject().put("key", it.key).put("label", it.label).put("emoji", it.emoji).put("kind", it.kind.name).put("pot", it.pot)) }
        })
        o.put("cards", JSONObject().apply {
            listOf("life", "pitch", "week", "coach", "price", "events").forEach { t -> put(t, JSONArray().apply { Store.cards(t).forEach { put(cardJson(it)) } }) }
        })
        o.put("weekends", JSONArray().apply {
            Holidays.longWeekends(LocalDate.now(), 10).forEach {
                put(JSONObject().put("start", it.start.toString()).put("end", it.end.toString()).put("days", it.days).put("leave", it.leaveNeeded).put("label", it.label))
            }
        })
        val mv = Moves.summary(7)
        o.put("moves", if (mv == null) JSONObject.NULL else JSONObject().put("text", mv.text).put("loop", mv.loopOnly).put("others", mv.otherPlaces).put("points", mv.points))
        o.put("points", JSONArray().apply {
            val pts = Store.points(System.currentTimeMillis() - 7 * 86_400_000L)
            val step = maxOf(1, pts.size / 400)
            pts.filterIndexed { i, _ -> i % step == 0 }.forEach { put(JSONArray().put(it.lat).put(it.lng).put(it.ts)) }
        })
        o.put("nearby", JSONArray().apply {
            Nearby.cached().forEach { put(JSONObject().put("name", it.name).put("type", it.type).put("emoji", it.emoji).put("lat", it.lat).put("lng", it.lng).put("km", it.km).put("petrol", it.petrol)) }
        })
        o.put("unread", JSONArray().apply { Store.unread().forEach { put(JSONObject().put("key", it.key).put("ts", it.ts).put("text", it.text)) } })
        o.put("recent", JSONArray().apply {
            Store.txnsBetween(System.currentTimeMillis() - 63L * 86_400_000L, System.currentTimeMillis() + 86_400_000L)
                .filter { it.amount < 0 }.forEach { put(JSONArray().put(it.ts).put(it.amount).put(it.category)) }
        })
        o.put("live", JSONObject().put("on", Prefs.liveOn).put("status", Prefs.liveStatus).put("aiSort", Prefs.aiSortOn))
        o.put("accounts", accountsJson())
        o.put("bills", runCatching {
            val bp = za.co.moneycoach.engine.Bills.plan()
            JSONObject().put("mainAccount", bp.mainAccount).put("mainBalance", bp.mainBalance ?: JSONObject.NULL)
                .put("dueSoon", bp.dueSoon).put("shortfall", bp.shortfall).put("moveBy", bp.moveBy?.toString() ?: "")
                .put("salaryDate", bp.salaryDate.toString()).put("keep", bp.keepOnSalaryDay)
                .put("bounceTotal", bp.bounceTotal).put("bounceCount", bp.bounceCount).put("bounceSince", bp.bounceSince)
                .put("bounceByMonth", JSONObject(bp.bounceByMonth as Map<*, *>))
                .put("list", JSONArray().apply {
                    bp.bills.forEach { b ->
                        put(JSONObject().put("key", b.key).put("name", b.name).put("cat", b.category).put("amount", b.amount).put("day", b.day)
                            .put("manual", b.manual).put("lastPaid", b.lastPaid?.toString() ?: "").put("due", b.nextDue.toString())
                            .put("paid", b.paidThisCycle).put("paidAmount", b.paidAmount).put("failFee", b.failFee).put("bounced", b.bounced?.toString() ?: "").put("failures", b.failures).put("retries", b.retries))
                    }
                })
        }.getOrDefault(JSONObject().put("list", JSONArray())))
        o.put("hasTxns", Store.hasTxns())
        o.put("emailCount", Store.countBySource("email") + Store.countBySource("ai"))
        o.put("importCount", Store.countBySource("import"))
        o.put("range", if (range == null) JSONObject.NULL else JSONObject().put("from", from).put("to", to))
        o.put("firstDate", Store.allTxns().firstOrNull()?.date ?: "")
        o.put("bgLocation", MoveWorker.hasBackground(act))
        o.put("battery", act.getSystemService(android.os.PowerManager::class.java)?.isIgnoringBatteryOptimizations(act.packageName) == true)
        o.toString()
    } catch (e: Throwable) {
        JSONObject().put("error", "Couldn't load your numbers (${e.javaClass.simpleName}: ${e.message}). Pull down or reopen the app.").toString()
    }

    /**
     * Balance of each of your accounts: the newest balance the bank told us (alert or statement) or that you typed in,
     * plus every transfer seen since then from your other accounts.
     */
    private fun accountsJson(): JSONArray {
        val all = Store.allTxns()
        val names = Prefs.accountNames; val anchors = Prefs.anchors
        val out = JSONArray()
        for (acc in Prefs.trackedAccounts()) {
            val own = Month.lastBalance(acc, all)
            val anchor = anchors[acc]?.split("|")?.let { p -> p.getOrNull(0)?.toDoubleOrNull()?.let { b -> b to (p.getOrNull(1)?.toLongOrNull() ?: 0L) } }
            val base: Pair<Double, Long>? = listOfNotNull(own, anchor).maxByOrNull { it.second }
            val moved = all.filter { it.account != acc && it.merchant.contains("…$acc") && (base == null || it.ts > base.second) }.sumOf { -it.amount }
            val bal = base?.let { it.first + moved }
            out.put(JSONObject().put("acc", acc).put("name", names[acc] ?: "…$acc")
                .put("balance", bal ?: JSONObject.NULL).put("asOf", base?.second ?: 0L)
                .put("source", when { base == null -> "unknown"; own != null && base.second == own.second -> "bank"; else -> "you" })
                .put("moved", moved))
        }
        return out
    }

    @JavascriptInterface fun setAnchor(acc: String, balance: Double): String = try { anchor(acc, balance) } catch (e: Exception) { "Couldn't save that: ${e.message}" }

    private fun anchor(acc: String, balance: Double): String {
        var msg = "Saved"
        if (acc in Prefs.externalAccounts) {
            // What should be there = last balance + what you moved in since. Anything less was spent at that bank.
            val a = accountsJson()
            val now = (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.getString("acc") == acc }
            val expected = now?.optDouble("balance", Double.NaN) ?: Double.NaN
            if (!expected.isNaN() && now?.optString("source") != "unknown" && expected - balance >= 1.0) {
                val spent = Math.round((expected - balance) * 100) / 100.0
                val ts = System.currentTimeMillis()
                val name = Prefs.accountNames[acc] ?: "other bank"
                Store.insertTxn(Txn(ts = ts, date = LocalDate.now().toString(), amount = -spent, account = acc,
                    merchant = "Spent from $name since last update", kind = "other", balance = null, category = "other",
                    source = "recon", key = "recon-$acc-$ts", note = "Worked out from your $name balance — tap to say what it was"))
                msg = "R%.2f left $name since last time — it's in the Unclear bucket to sort".format(spent)
            }
        }
        Prefs.anchors = Prefs.anchors + (acc to "$balance|${System.currentTimeMillis()}")
        return msg
    }

    @JavascriptInterface fun setGoal(json: String): String = try { Prefs.applyGoal(json) } catch (e: Exception) { "Couldn't save: ${e.message}" }

    @JavascriptInterface fun setAccountName(acc: String, name: String) {
        runCatching {
        Prefs.accountNames = Prefs.accountNames + (acc to name.trim())
        }
    }

    @JavascriptInterface fun setCategory(id: Long, merchant: String, cat: String, always: Boolean) {
        runCatching {
        Store.setCategoryNote(id, cat, "You: sorted by hand")
        if (cat == "transfer" && merchant.isNotBlank() && !merchant.startsWith("To my") && !merchant.startsWith("From my")) {
            // "KHUMALO" is you: remember that exact payee name (not every name containing it) as your own account.
            val acc = Prefs.externalAccounts.firstOrNull() ?: "other"
            Prefs.accountAliases = Prefs.accountAliases + (merchant.trim().uppercase() to acc)
            za.co.moneycoach.engine.Resort.run()
        } else if (always) { Store.putRule(merchant, cat); Store.recategorizeMerchant(merchant, cat) }
        }
    }

    /** "This one is my salary": the month starts on the day this money landed. */
    @JavascriptInterface fun markSalary(id: Long): String = try {
        val t = Store.allTxns().first { it.id == id }
        Store.setCategoryNote(id, "income", Month.SALARY_NOTE)
        Prefs.salary = Math.round(t.amount).toDouble()
        "Got it. Your month starts on ${t.date}."
    } catch (e: Exception) { "Couldn't save that: ${e.message}" }

    @JavascriptInterface fun addCash(amount: Double, what: String, cat: String) {
        runCatching {
        val now = System.currentTimeMillis()
        Store.insertTxn(Txn(ts = now, date = LocalDate.now().toString(), amount = -kotlin.math.abs(amount), account = "",
            merchant = what.ifBlank { "Cash" }, kind = "cash", balance = null, category = cat, source = "manual", key = "manual-$now"))
        }
    }

    @JavascriptInterface fun deleteTxn(id: Long) { runCatching { Store.deleteTxn(id) } }
    @JavascriptInterface fun card(id: Long, status: String) { runCatching { Store.setCardStatus(id, status) } }
    @JavascriptInterface fun swapDay(id: Long) { runCatching { Store.cards("week").firstOrNull { it.id == id }?.let { Ideas.swapDay(it) } } }
    @JavascriptInterface fun dismissUnread(key: String) { runCatching { Store.dismissUnread(key) } }
    @JavascriptInterface fun setSaved(key: String, value: Double) { runCatching { Prefs.potSaved = Prefs.potSaved + (key to value) } }
    @JavascriptInterface fun applySetup(text: String): String =
        try { Prefs.applySetup(text) } catch (e: Exception) { "ERROR: " + (e.message ?: "not a setup block") }

    /** Saves settings fields sent as {"salary":..., "budgets":{...}, ...}. Secrets go through setSecret. */
    @JavascriptInterface fun savePrefs(json: String) {
        runCatching {
        val o = JSONObject(json)
        fun d(k: String): Double? = if (o.has(k)) o.optDouble(k, Double.NaN).takeIf { !it.isNaN() } else null
        d("salary")?.let { Prefs.salary = it }
        if (o.has("salaryDay")) Prefs.salaryDay = o.optInt("salaryDay", Prefs.salaryDay)
        if (o.has("accounts")) Prefs.accounts = o.optString("accounts")
        if (o.has("savingsAccount")) Prefs.savingsAccount = o.optString("savingsAccount")
        o.optJSONObject("budgets")?.let { b -> Prefs.budgets = Prefs.budgets + b.keys().asSequence().associateWith { b.optDouble(it, 0.0) } }
        o.optJSONObject("pots")?.let { b -> Prefs.potPlan = Prefs.potPlan + b.keys().asSequence().associateWith { b.optDouble(it, 0.0) } }
        d("tripGoal")?.let { Prefs.tripGoal = it }
        d("bufferGoal")?.let { Prefs.bufferGoal = it }
        if (o.has("about")) Prefs.about = o.optString("about")
        if (o.has("homeArea")) Prefs.homeArea = o.optString("homeArea")
        d("leaveDays")?.let { Prefs.leaveDays = it }
        d("petrolPrice")?.let { Prefs.petrolPrice = it }
        d("l100")?.let { Prefs.litresPer100 = it }
        d("aiCap")?.let { Prefs.aiCapZar = it }
        d("zarUsd")?.let { Prefs.zarPerUsd = it }
        if (o.has("gmail")) Prefs.gmail = o.optString("gmail")
        }
    }

    @JavascriptInterface fun setSecret(name: String, value: String) {
        runCatching {
        when (name) {
            "gmailPass" -> Prefs.gmailPass = value
            "claudeKey" -> Prefs.claudeKey = value
        }
        }
    }

    @JavascriptInterface fun setHome(): Boolean {
        val p = runCatching { Store.lastPoint() }.getOrNull() ?: return false
        Prefs.homeLat = p.lat; Prefs.homeLng = p.lng
        return true
    }
    @JavascriptInterface fun setHomeAt(lat: Double, lng: Double) { runCatching { Prefs.homeLat = lat; Prefs.homeLng = lng } }
    @JavascriptInterface fun open(url: String) { runCatching { act.openExternal(url) } }
    @JavascriptInterface fun map(lat: Double, lng: Double, name: String) {
        act.openExternal("geo:$lat,$lng?q=$lat,$lng(${android.net.Uri.encode(name)})")
    }
    @JavascriptInterface fun permission(kind: String) { runCatching { act.askPermission(kind) } }
    @JavascriptInterface fun importCsv(cb: String) { runCatching { act.pickCsv(cb) } }
    /** Go Somewhere's priced Life list, so notifications can say what a spend could have been. */
    @JavascriptInterface fun setLifeList(json: String) { runCatching { Prefs.lifeList = json } }

    @JavascriptInterface fun setLive(on: Boolean) { runCatching { Prefs.liveOn = on; act.setLive(on) } }
    @JavascriptInterface fun setAiSort(on: Boolean) { runCatching { Prefs.aiSortOn = on } }
    @JavascriptInterface fun movesOff() { runCatching { Prefs.movesOn = false; Jobs.scheduleMoves(act) } }

    /** Long jobs: sync, coach, life, pitch, week, quickweek, nearby. */
    @JavascriptInterface fun run(job: String, cb: String, extra: String) {
        io.launch(kotlinx.coroutines.CoroutineExceptionHandler { _, e -> act.callback(cb, JSONObject().put("ok", false).put("msg", e.message ?: "Something went wrong").toString()) }) {
            val res = JSONObject()
            try {
                val msg = when (job) {
                    "sync" -> MailSync.run(act, if (!Store.hasTxns() || extra == "full") 35 else null).message
                    "coach" -> "${Ideas.coach()} challenges"
                    "life" -> "${Ideas.lifeIdeas(extra)} new ideas"
                    "pitch" -> "${Ideas.pitches()} new pitches"
                    "price" -> "${Ideas.byPrice(extra.substringBefore('|').toIntOrNull() ?: 0, extra.substringAfter('|', ""))} ideas"
                    "events" -> "${Ideas.events()} events found"
                    "week" -> { if (Ideas.week(extra) > 0) "New week planned" else { Ideas.fallbackWeek(); "Quick week planned" } }
                    "quickweek" -> { Ideas.fallbackWeek(); "Quick week planned" }
                    "nearby" -> "${Nearby.refresh()} places found"
                    "autosetup" -> za.co.moneycoach.engine.AutoSetup.run(extra == "force")
                    "aisort" -> "${za.co.moneycoach.ai.Sorter.sortMonth()} spends sorted"
                    else -> "Unknown job"
                }
                res.put("ok", true).put("msg", msg)
            } catch (e: Throwable) {
                res.put("ok", false).put("msg", e.message ?: e.javaClass.simpleName)
            }
            act.callback(cb, res.toString())
        }
    }
}
