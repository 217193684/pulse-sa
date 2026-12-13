package za.co.moneycoach.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.app.NotificationManagerCompat
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import za.co.moneycoach.data.Card
import za.co.moneycoach.data.Cats
import za.co.moneycoach.data.Kind
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import java.net.URLEncoder
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** One thing your money could have been: from your Go Somewhere list, your approved ideas, or a real event coming up. */
data class Better(val name: String, val price: Double, val line: String, val img: String, val event: Boolean, val q: String)

object Treats {
    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()

    fun list(): List<Better> = runCatching {
        val a = JSONArray(Prefs.lifeList)
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            Better(it.getString("name"), it.getDouble("p"), it.optString("line"), it.optString("img"), it.optBoolean("ev"), it.optString("q", it.getString("name")))
        }.filter { it.price > 0 }
    }.getOrDefault(emptyList())

    /** The best swap for a spend: a real event first, then the closest thing just above the amount, else one just below. */
    fun pick(spent: Double, avoid: Set<String> = emptySet()): Pair<Better, Boolean>? {
        val items = list().filter { it.name !in avoid }
        val up = items.filter { it.price >= spent && it.price <= spent + 250 }
        (up.filter { it.event }.minByOrNull { it.price - spent } ?: up.minByOrNull { it.price - spent })?.let { return it to true }
        return items.filter { it.price <= spent && it.price >= spent * 0.6 }.maxByOrNull { it.price }?.let { it to false }
    }

    /** What a pile of leak money could have bought, as a few different things (biggest first). */
    fun bundle(total: Double, max: Int = 4): List<Better> {
        var left = total
        val out = ArrayList<Better>()
        for (b in list().sortedByDescending { it.price }) {
            if (out.size >= max) break
            if (b.price <= left && out.none { it.name == b.name }) { out += b; left -= b.price }
        }
        return out
    }

    /** A real photo for the notification: the one the app already found, else Wikipedia's picture of the place. */
    fun photo(b: Better): Bitmap? = runCatching {
        var url = b.img
        if (url.isBlank()) {
            val q = URLEncoder.encode(b.q, "UTF-8")
            val api = "https://en.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=$q&gsrlimit=1&prop=pageimages&piprop=thumbnail&pithumbsize=720&format=json"
            val j = http.newCall(Request.Builder().url(api).header("User-Agent", "MoneyCoach/1.0").build()).execute().use { JSONObject(it.body!!.string()) }
            val pages = j.optJSONObject("query")?.optJSONObject("pages") ?: return null
            url = pages.keys().asSequence().mapNotNull { pages.getJSONObject(it).optJSONObject("thumbnail")?.optString("source") }.firstOrNull() ?: return null
        }
        http.newCall(Request.Builder().url(url).header("User-Agent", "MoneyCoach/1.0").build()).execute().use { r ->
            r.body?.byteStream()?.use { BitmapFactory.decodeStream(it) }
        }
    }.getOrNull()

    /** Categories that count as leak: not in your goal budget (or "wants" before a goal is set). */
    fun leakCats(): Set<String> {
        val inGoal = runCatching {
            val a = JSONArray(Prefs.goal)
            (0 until a.length()).flatMap { i -> a.getJSONObject(i).getJSONArray("cats").let { c -> (0 until c.length()).map { c.getString(it) } } }.toSet()
        }.getOrDefault(emptySet())
        return Cats.all.filter { it.kind == Kind.NEED || it.kind == Kind.WANT }.map { it.key }
            .filter { if (inGoal.isEmpty()) Cats.get(it).kind == Kind.WANT else it !in inGoal }.toSet()
    }
}

/** "Save it" on a notification: puts that idea on your list (approved). */
class SaveIdeaReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        Store.init(ctx); Prefs.init(ctx)
        val name = i.getStringExtra("name") ?: return
        val o = JSONObject().put("emoji", if (i.getBooleanExtra("ev", false)) "🎟" else "📍").put("cost", i.getDoubleExtra("p", 0.0))
            .put("why", i.getStringExtra("line") ?: "").put("photo", i.getStringExtra("q") ?: name).put("type", "this-week")
        Store.addCard(Card(tab = "life", title = name, json = o.toString(), status = "approved", day = LocalDate.now().toString()))
        NotificationManagerCompat.from(ctx).cancel(i.getIntExtra("nid", 0))
        za.co.moneycoach.ui.Bus.bump()
    }
}
