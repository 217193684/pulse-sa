package za.co.moneycoach.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Plain settings plus an encrypted store for the Gmail app password and the Claude key. */
object Prefs {
    private lateinit var p: SharedPreferences
    private lateinit var s: SharedPreferences

    fun init(ctx: Context) {
        if (::p.isInitialized) return
        p = ctx.getSharedPreferences("mc", Context.MODE_PRIVATE)
        s = try {
            val key = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
            EncryptedSharedPreferences.create(
                "mc_secret", key, ctx,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        } catch (e: Exception) {
            ctx.getSharedPreferences("mc_secret_fallback", Context.MODE_PRIVATE)
        }
    }

    private fun str(k: String, d: String = "") = p.getString(k, d) ?: d
    fun raw(k: String) = str(k, "")
    fun putRaw(k: String, v: String) = putStr(k, v)
    private fun putStr(k: String, v: String) = p.edit().putString(k, v).apply()
    private fun dbl(k: String, d: Double) = p.getString(k, null)?.toDoubleOrNull() ?: d
    private fun putDbl(k: String, v: Double) = p.edit().putString(k, v.toString()).apply()

    // ---- secrets ----
    var gmail: String get() = s.getString("gmail", "") ?: ""; set(v) { s.edit().putString("gmail", v.trim()).apply() }
    var gmailPass: String get() = s.getString("gmail_pass", "") ?: ""; set(v) { s.edit().putString("gmail_pass", v.replace(" ", "")).apply() }
    var claudeKey: String get() = s.getString("claude_key", "") ?: ""; set(v) { s.edit().putString("claude_key", v.trim()).apply() }

    // ---- money ----
    var salary: Double get() = dbl("salary", 0.0); set(v) = putDbl("salary", v)
    var salaryDay: Int get() = p.getInt("salary_day", 25); set(v) { p.edit().putInt("salary_day", v.coerceIn(1, 28)).apply() }
    var accounts: String get() = str("accounts", ""); set(v) = putStr("accounts", v.replace(" ", ""))
    var savingsAccount: String get() = str("savings_account", ""); set(v) = putStr("savings_account", v.trim())

    /** Monthly budget per category key (needs and wants). */
    var budgets: Map<String, Double>
        get() = readMap(str("budgets", "{}"))
        set(v) = putStr("budgets", JSONObject(v).toString())

    /** Monthly amount put into each pot, from the leftover. */
    var potPlan: Map<String, Double>
        get() = readMap(str("pots", "{}"))
        set(v) = putStr("pots", JSONObject(v).toString())

    /** What is already saved in each saving pot (trip, buffer). */
    var potSaved: Map<String, Double>
        get() = readMap(str("pot_saved", "{}"))
        set(v) = putStr("pot_saved", JSONObject(v).toString())

    var tripGoal: Double get() = dbl("trip_goal", 30000.0); set(v) = putDbl("trip_goal", v)
    var bufferGoal: Double get() = dbl("buffer_goal", 10000.0); set(v) = putDbl("buffer_goal", v)

    // ---- about you ----
    var about: String get() = str("about", ""); set(v) = putStr("about", v)
    var homeArea: String get() = str("home_area", ""); set(v) = putStr("home_area", v)
    var leaveDays: Double get() = dbl("leave_days", 0.0); set(v) = putDbl("leave_days", v)

    // ---- movement ----
    var movesOn: Boolean get() = p.getBoolean("moves_on", false); set(v) { p.edit().putBoolean("moves_on", v).apply() }
    var homeLat: Double get() = dbl("home_lat", 0.0); set(v) = putDbl("home_lat", v)
    var homeLng: Double get() = dbl("home_lng", 0.0); set(v) = putDbl("home_lng", v)
    var petrolPrice: Double get() = dbl("petrol_price", 22.0); set(v) = putDbl("petrol_price", v)
    var litresPer100: Double get() = dbl("l100", 7.5); set(v) = putDbl("l100", v)
    var nearbyCache: String get() = str("nearby_cache", ""); set(v) = putStr("nearby_cache", v)
    var nearbyAt: Long get() = p.getLong("nearby_at", 0); set(v) { p.edit().putLong("nearby_at", v).apply() }

    // ---- AI cost cap ----
    var aiCapZar: Double get() = dbl("ai_cap", 80.0); set(v) = putDbl("ai_cap", v)
    var zarPerUsd: Double get() = dbl("zar_usd", 18.5); set(v) = putDbl("zar_usd", v)
    /** USD per million tokens: input / output, per model family. Editable in case prices change. */
    var haikuIn: Double get() = dbl("p_hi", 0.10); set(v) = putDbl("p_hi", v)
    var haikuOut: Double get() = dbl("p_ho", 0.50); set(v) = putDbl("p_ho", v)
    var sonnetIn: Double get() = dbl("p_si", 2.0); set(v) = putDbl("p_si", v)
    var sonnetOut: Double get() = dbl("p_so", 10.0); set(v) = putDbl("p_so", v)
    fun aiSpentZar(month: String = LocalDate.now().toString().take(7)): Double = dbl("ai_$month", 0.0)
    fun addAiSpend(zar: Double) {
        val m = LocalDate.now().toString().take(7)
        putDbl("ai_$m", aiSpentZar(m) + zar)
    }

    /** Names you know your accounts by, e.g. {"6560":"ACHIEVAACC","5410":"PureSave"}. */
    var accountNames: Map<String, String>
        get() = try { val o = JSONObject(str("acc_names", "{}")); o.keys().asSequence().associateWith { o.getString(it) } } catch (e: Exception) { emptyMap() }
        set(v) = putStr("acc_names", JSONObject(v).toString())
    /** A balance you typed in for an account: "amount|timestamp". */
    var anchors: Map<String, String>
        get() = try { val o = JSONObject(str("anchors", "{}")); o.keys().asSequence().associateWith { o.getString(it) } } catch (e: Exception) { emptyMap() }
        set(v) = putStr("anchors", JSONObject(v).toString())
    /** Names a payment shows that really mean "my own account", e.g. {"S KHUMALO":"7558"} for your Capitec. */
    var accountAliases: Map<String, String>
        get() = try { val o = JSONObject(str("acc_alias", "{}")); o.keys().asSequence().associateWith { o.getString(it) } } catch (e: Exception) { emptyMap() }
        set(v) = putStr("acc_alias", JSONObject(v).toString())
    /** Accounts at other banks (no alerts): spending there shows up when you update the balance. */
    var externalAccounts: Set<String>
        get() = str("ext_acc", "").split(',').filter { it.isNotBlank() }.toSet()
        set(v) = putStr("ext_acc", v.joinToString(","))
    /** Your goal budget: [{"key","label","emoji","cats":[...],"amount"}]. Anything not in it is leak. */
    var goal: String get() = str("goal", ""); set(v) = putStr("goal", v)

    /** Saves the goal and lines the rest of the app up with it (budgets per category, trip pot = what's left). */
    fun applyGoal(json: String): String {
        val a = JSONArray(json)
        val b = HashMap<String, Double>()
        Cats.all.forEach { b[it.key] = 0.0 }
        var total = 0.0
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i); val cats = o.getJSONArray("cats"); val amt = o.optDouble("amount", 0.0)
            total += amt
            if (cats.length() > 0) b[cats.getString(0)] = (b[cats.getString(0)] ?: 0.0) + amt
        }
        goal = a.toString(); budgets = b
        val left = (salary - total).coerceAtLeast(0.0)
        potPlan = mapOf("trip" to left, "buffer" to 0.0, "life" to 0.0, "treats" to 0.0, "gym" to 0.0)
        return "Goal saved: R%,.0f a month, R%,.0f left for trip & life".format(total, left).replace(',', ' ')
    }
    var lifeList: String get() = str("life_list", "[]"); set(v) = putStr("life_list", v)
    var resortVersion: Int get() = p.getInt("resort_v", 0); set(v) { p.edit().putInt("resort_v", v).apply() }

    // ---- live mode (Gmail push) ----
    var liveOn: Boolean get() = p.getBoolean("live_on", false); set(v) { p.edit().putBoolean("live_on", v).apply() }
    var liveStatus: String get() = str("live_status", ""); set(v) = putStr("live_status", v)
    var aiSortOn: Boolean get() = p.getBoolean("ai_sort", true); set(v) { p.edit().putBoolean("ai_sort", v).apply() }

    // ---- sync state ----
    var lastSync: Long get() = p.getLong("last_sync", 0); set(v) { p.edit().putLong("last_sync", v).apply() }
    var lastSyncMsg: String get() = str("last_sync_msg", "Not synced yet"); set(v) = putStr("last_sync_msg", v)
    var billAlarmsSent: String get() = str("bill_sent", ""); set(v) = putStr("bill_sent", v)
    var lastNudgeDay: String get() = str("last_nudge", ""); set(v) = putStr("last_nudge", v)

    val isSetup get() = gmail.isNotBlank() && gmailPass.isNotBlank() && salary > 0

    fun trackedAccounts(): List<String> = accounts.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun readMap(json: String): Map<String, Double> = try {
        val o = JSONObject(json)
        o.keys().asSequence().associateWith { o.optDouble(it, 0.0) }
    } catch (e: Exception) { emptyMap() }

    /**
     * Applies a setup block like:
     * {"salary":19591,"salary_day":24,"accounts":"6560,5410","savings_account":"5410",
     *  "budgets":{"rent":5500,...},"pots":{"trip":2500,...},"rules":[["FLAT 4","rent"]],
     *  "about":"...","home_area":"Parow, Cape Town","leave_days":15,"petrol_price":22,"l100":7.5}
     */
    fun applySetup(text: String): String {
        val o = JSONObject(text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim())
        val done = ArrayList<String>()
        if (o.has("salary")) { salary = o.getDouble("salary"); done += "salary" }
        if (o.has("salary_day")) { salaryDay = o.getInt("salary_day"); done += "salary day" }
        if (o.has("accounts")) { accounts = o.getString("accounts"); done += "accounts" }
        if (o.has("savings_account")) { savingsAccount = o.getString("savings_account"); done += "savings account" }
        o.optJSONObject("account_aliases")?.let { n -> accountAliases = accountAliases + n.keys().asSequence().associate { it.uppercase() to n.getString(it) }; done += "own-account names" }
        o.optJSONArray("external_accounts")?.let { a -> externalAccounts = externalAccounts + (0 until a.length()).map { a.getString(it) }; done += "other-bank accounts" }
        o.optJSONArray("remove_rules")?.let { a -> for (i in 0 until a.length()) Store.removeRule(a.getString(i)); done += "removed ${a.length()} rules" }
        o.optJSONObject("account_names")?.let { n -> accountNames = accountNames + n.keys().asSequence().associateWith { n.getString(it) }; done += "account names" }
        o.optJSONArray("goal")?.let { applyGoal(it.toString()); done += "goal budget" }
        o.optJSONObject("budgets")?.let { b -> budgets = budgets + readMap(b.toString()); done += "budgets" }
        o.optJSONObject("pots")?.let { b -> potPlan = readMap(b.toString()); done += "pots" }
        o.optJSONObject("pot_saved")?.let { b -> potSaved = potSaved + readMap(b.toString()); done += "saved amounts" }
        if (o.has("trip_goal")) tripGoal = o.getDouble("trip_goal")
        if (o.has("buffer_goal")) bufferGoal = o.getDouble("buffer_goal")
        if (o.has("about")) { about = o.getString("about"); done += "about you" }
        if (o.has("home_area")) homeArea = o.getString("home_area")
        if (o.has("leave_days")) leaveDays = o.getDouble("leave_days")
        if (o.has("petrol_price")) petrolPrice = o.getDouble("petrol_price")
        if (o.has("l100")) litresPer100 = o.getDouble("l100")
        if (o.has("ai_cap")) aiCapZar = o.getDouble("ai_cap")
        o.optJSONArray("rules")?.let { arr: JSONArray ->
            for (i in 0 until arr.length()) {
                val pair = arr.getJSONArray(i)
                Store.putRule(pair.getString(0), pair.getString(1))
            }
            done += "${arr.length()} shop rules"
        }
        val moved = za.co.moneycoach.engine.Resort.run()
        return "Applied: " + done.joinToString(", ") + if (moved > 0) " · re-sorted $moved past spends" else ""
    }
}
