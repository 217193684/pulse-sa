package za.co.lockwatch

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Every unlock is one "session" saved as JSON in the app's private storage. Nothing leaves the phone. */
object Store {
    private const val FILE = "sessions.json"
    private const val MAX = 400
    private var seq = 0

    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("lw", Context.MODE_PRIVATE)

    fun newSession(now: Long, verdict: String): JSONObject {
        seq = (seq + 1) % 100
        return JSONObject()
            .put("id", now * 100 + seq)
            .put("unlockAt", now)
            .put("lockAt", 0L)
            .put("verdict", verdict)
            .put("evidence", JSONArray())
            .put("failed", 0)
            .put("delay", -1L)
            .put("apps", JSONArray())
            .put("screens", JSONArray())
            .put("photos", JSONArray())
            .put("notified", false)
            .put("reviewed", false)
    }

    @Synchronized
    fun load(c: Context): JSONArray {
        val f = File(c.filesDir, FILE)
        if (!f.exists()) return JSONArray()
        return try { JSONArray(f.readText()) } catch (e: Exception) { JSONArray() }
    }

    @Synchronized
    fun save(c: Context, arr: JSONArray) {
        var a = arr
        if (a.length() > MAX) {
            val trimmed = JSONArray()
            for (i in a.length() - MAX until a.length()) trimmed.put(a.get(i))
            a = trimmed
        }
        val tmp = File(c.filesDir, "$FILE.tmp")
        tmp.writeText(a.toString())
        tmp.renameTo(File(c.filesDir, FILE))
    }

    @Synchronized
    fun upsert(c: Context, s: JSONObject) {
        val arr = load(c)
        val id = s.getLong("id")
        for (i in 0 until arr.length()) {
            if (arr.getJSONObject(i).optLong("id") == id) {
                arr.put(i, s); save(c, arr); return
            }
        }
        arr.put(s); save(c, arr)
    }

    @Synchronized
    fun delete(c: Context, id: Long) {
        val arr = load(c)
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val s = arr.getJSONObject(i)
            if (s.optLong("id") == id) deletePhotos(s) else out.put(s)
        }
        save(c, out)
    }

    @Synchronized
    fun clear(c: Context) {
        val arr = load(c)
        for (i in 0 until arr.length()) deletePhotos(arr.getJSONObject(i))
        save(c, JSONArray())
    }

    private fun deletePhotos(s: JSONObject) {
        val p = s.optJSONArray("photos") ?: return
        for (i in 0 until p.length()) try { File(p.getString(i)).delete() } catch (_: Exception) {}
    }

    /** Newest first. */
    fun all(c: Context): List<JSONObject> {
        val arr = load(c)
        val out = ArrayList<JSONObject>(arr.length())
        for (i in arr.length() - 1 downTo 0) out.add(arr.getJSONObject(i))
        return out
    }

    @Synchronized
    fun attachToLatest(c: Context, path: String) {
        val arr = load(c)
        if (arr.length() == 0) return
        val s = arr.getJSONObject(arr.length() - 1)
        s.getJSONArray("photos").put(path)
        save(c, arr)
    }

    /** Saves a "LockWatch was switched off" record. */
    fun tamper(c: Context, what: String) {
        val now = System.currentTimeMillis()
        val s = newSession(now, "TAMPER").put("lockAt", now)
        s.getJSONArray("evidence").put(what)
        upsert(c, s)
        debug(c, "TAMPER $what")
    }

    // ---- debug log (lock-screen events only) ----
    private val clock = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US)

    @Synchronized
    fun debug(c: Context, line: String) {
        try {
            val f = File(c.filesDir, "debug.log")
            f.appendText("${clock.format(Date())} $line\n")
            if (f.length() > 200_000) {
                val t = f.readText()
                f.writeText(t.substring(t.length - 120_000))
            }
        } catch (_: Exception) {}
    }

    @Synchronized
    fun debugTail(c: Context, chars: Int): String {
        val f = File(c.filesDir, "debug.log")
        if (!f.exists()) return "(empty)"
        val t = f.readText()
        return if (t.length > chars) t.substring(t.length - chars) else t
    }

    @Synchronized
    fun clearDebug(c: Context) { File(c.filesDir, "debug.log").delete() }
}

object Fmt {
    private val hm = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val day = SimpleDateFormat("EEE d MMM · HH:mm", Locale.getDefault())
    private val hms = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun time(ms: Long): String = hm.format(Date(ms))
    fun dayTime(ms: Long): String = day.format(Date(ms))
    fun clock(ms: Long): String = hms.format(Date(ms))

    fun dur(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return when {
            s < 60 -> "${s}s"
            s < 3600 -> "${s / 60}m ${s % 60}s"
            else -> "${s / 3600}h ${(s % 3600) / 60}m"
        }
    }

    fun apps(arr: JSONArray?, max: Int = 6): String {
        if (arr == null || arr.length() == 0) return ""
        val parts = ArrayList<String>()
        for (i in 0 until minOf(arr.length(), max)) {
            val a = arr.getJSONObject(i)
            parts.add("${a.optString("label")} ${dur(a.optLong("ms"))}")
        }
        return parts.joinToString(" → ") + if (arr.length() > max) " → …" else ""
    }

    fun label(v: String): String = when (v) {
        "PATTERN" -> "🔴 Unlocked with pattern / PIN"
        "POSSIBLE" -> "🟠 Possibly not you"
        "FAILED" -> "⛔ Failed unlock attempts"
        "REBOOT" -> "🔄 Phone restarted"
        "TAMPER" -> "🛠️ LockWatch was switched off"
        else -> "🟢 You (fingerprint)"
    }

    fun color(v: String): Int = when (v) {
        "PATTERN" -> 0xFFE5484D.toInt()
        "POSSIBLE" -> 0xFFF5A524.toInt()
        "FAILED" -> 0xFFE5484D.toInt()
        "REBOOT" -> 0xFF8B93A7.toInt()
        "TAMPER" -> 0xFFF5A524.toInt()
        else -> 0xFF3DDC97.toInt()
    }

    fun flagged(v: String): Boolean = v == "PATTERN" || v == "POSSIBLE" || v == "FAILED" || v == "TAMPER"

    /** Records that are a single moment, not an unlocked period. */
    fun moment(v: String): Boolean = v == "FAILED" || v == "REBOOT" || v == "TAMPER"
}
