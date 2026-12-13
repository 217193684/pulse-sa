package za.co.moneycoach.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.parse.Parsed
import java.util.concurrent.TimeUnit

class CapReached(msg: String) : Exception(msg)

/**
 * Calls the Claude API directly. Every call is priced from the token counts the API returns
 * and added to this month's spend; once the cap is reached the app falls back to its own rules.
 */
object Claude {
    const val HAIKU = "claude-haiku-5-5"
    const val SONNET = "claude-sonnet-5-5"

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(240, TimeUnit.SECONDS).build()

    fun ready() = Prefs.claudeKey.isNotBlank() && Prefs.aiSpentZar() < Prefs.aiCapZar

    fun status(): String {
        if (Prefs.claudeKey.isBlank()) return "No Claude key yet — ideas use the app's built-in rules."
        return "AI this month: R%.2f of R%.0f cap".format(Prefs.aiSpentZar(), Prefs.aiCapZar)
    }

    suspend fun ask(model: String, system: String, user: String, maxTokens: Int = 8000, webSearches: Int = 0): String {
        // Newer models think before they answer, and that thinking uses up max_tokens. Keep thinking low and leave plenty of room.
        val room = maxOf(maxTokens, 8000)
        val first = runCatching { call(model, system, user, room, lowEffort = true, webSearches) }
        first.exceptionOrNull()?.let { e -> if (e.message?.contains("400") == true && e.message!!.contains("output_config|effort".toRegex())) return call(model, system, user, room, lowEffort = false, webSearches) else throw e }
        val txt = first.getOrThrow()
        if (txt.isNotBlank()) return txt
        // Nothing but thinking came back: one more try with double the room.
        val again = call(model, system, user, room * 2, lowEffort = true, webSearches)
        if (again.isBlank()) throw Exception("Claude ran out of room before answering. Try again in a minute.")
        return again
    }

    private suspend fun call(model: String, system: String, user: String, maxTokens: Int, lowEffort: Boolean, webSearches: Int = 0): String = withContext(Dispatchers.IO) {
        if (Prefs.claudeKey.isBlank()) throw CapReached("Add your Claude API key in Settings first.")
        if (Prefs.aiSpentZar() >= Prefs.aiCapZar) throw CapReached("This month's AI cap of R%.0f is reached. Raise it in Settings or wait for next month.".format(Prefs.aiCapZar))
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", maxTokens)
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user)))
        if (lowEffort) body.put("output_config", JSONObject().put("effort", "low"))
        // Live web search (concerts, events): a cent a search, capped per call.
        if (webSearches > 0) body.put("tools", JSONArray().put(JSONObject().put("type", "web_search_20250305").put("name", "web_search")
            .put("max_uses", webSearches).put("user_location", JSONObject().put("type", "approximate").put("city", "Cape Town")
                .put("region", "Western Cape").put("country", "ZA").put("timezone", "Africa/Johannesburg"))))
        val req = Request.Builder().url("https://api.anthropic.com/v1/messages")
            .header("x-api-key", Prefs.claudeKey)
            .header("anthropic-version", "2023-06-01")
            .header("content-type", "application/json")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            val txt = resp.body?.string() ?: ""
            if (!resp.isSuccessful) {
                val msg = runCatching { JSONObject(txt).getJSONObject("error").getString("message") }.getOrDefault(txt.take(200))
                throw Exception("Claude API ${resp.code}: $msg")
            }
            val o = JSONObject(txt)
            o.optJSONObject("usage")?.let { u ->
                val inT = u.optDouble("input_tokens", 0.0) + u.optDouble("cache_creation_input_tokens", 0.0) + u.optDouble("cache_read_input_tokens", 0.0)
                val outT = u.optDouble("output_tokens", 0.0)
                val (pi, po) = if (model.contains("haiku")) Prefs.haikuIn to Prefs.haikuOut else Prefs.sonnetIn to Prefs.sonnetOut
                val searches = u.optJSONObject("server_tool_use")?.optDouble("web_search_requests", 0.0) ?: 0.0
                Prefs.addAiSpend(((inT * pi + outT * po) / 1_000_000.0 + searches * 0.01) * Prefs.zarPerUsd)
            }
            val content = o.getJSONArray("content")
            val sb = StringBuilder()
            for (i in 0 until content.length()) {
                val c = content.getJSONObject(i)
                if (c.optString("type") == "text") sb.append(c.optString("text"))
            }
            sb.toString()
        }
    }

    /** Pulls the first JSON array or object out of a reply. */
    fun jsonArray(text: String): JSONArray {
        val s = text.indexOf('['); val e = text.lastIndexOf(']')
        if (s >= 0 && e > s) runCatching { return JSONArray(text.substring(s, e + 1)) }
        // Answer cut off part-way: keep every idea that came through whole.
        if (s >= 0) {
            var end = text.lastIndexOf('}')
            while (end > s) {
                runCatching { return JSONArray(text.substring(s, end + 1) + "]") }
                end = text.lastIndexOf('}', end - 1)
            }
        }
        val o = jsonObject(text)
        return o.optJSONArray("items") ?: JSONArray().put(o)
    }

    fun jsonObject(text: String): JSONObject {
        val s = text.indexOf('{'); val e = text.lastIndexOf('}')
        if (s < 0 || e <= s) throw Exception("Claude's answer came back in a shape the app couldn't read. Tap again for a fresh batch.")
        return JSONObject(text.substring(s, e + 1))
    }

    /** Fallback reader for a bank alert format the app's patterns don't know yet. Uses Haiku: a fraction of a cent. */
    suspend fun parseAlert(@Suppress("UNUSED_PARAMETER") ctx: Context, text: String): Parsed? {
        val reply = ask(
            HAIKU,
            "You extract one bank transaction from a Standard Bank alert. Reply with JSON only.",
            """Alert: ${text.take(1200)}

Return {"amount": number (positive), "direction": "in" or "out", "account": last 4 digits, "merchant": short name,
"kind": one of card, prepaid, electricity, transfer, deposit, debitorder, cash, fee, other,
"date": "yyyy-MM-dd", "balance": number or null}. If this is not a transaction, return {"none": true}.""",
            300,
        )
        val o = jsonObject(reply)
        if (o.optBoolean("none", false)) return null
        val amt = o.optDouble("amount", Double.NaN)
        if (amt.isNaN()) return null
        val out = o.optString("direction", "out") != "in"
        return Parsed(
            amount = if (out) -amt else amt,
            account = o.optString("account", ""),
            merchant = o.optString("merchant", "Unknown"),
            kind = o.optString("kind", "other"),
            date = o.optString("date", ""),
            balance = if (o.isNull("balance")) null else o.optDouble("balance"),
        )
    }
}
