package za.co.moneycoach.moves

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import za.co.moneycoach.data.Prefs
import java.util.concurrent.TimeUnit

data class Place(val name: String, val type: String, val emoji: String, val lat: Double, val lng: Double, val km: Double, val petrol: Double)

/** Real places near home from OpenStreetMap (free), with the petrol cost of a round trip. */
object Nearby {
    private val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()

    fun cached(): List<Place> = try {
        val arr = JSONArray(Prefs.nearbyCache.ifBlank { "[]" })
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Place(o.getString("n"), o.getString("t"), o.getString("e"), o.getDouble("la"), o.getDouble("lo"), o.getDouble("km"), petrolFor(o.getDouble("km")))
        }
    } catch (e: Exception) { emptyList() }

    fun petrolFor(kmOneWay: Double) = kmOneWay * 2 * Prefs.litresPer100 / 100.0 * Prefs.petrolPrice

    private fun classify(tags: JSONObject): Pair<String, String>? {
        val leisure = tags.optString("leisure"); val natural = tags.optString("natural"); val tourism = tags.optString("tourism")
        val amenity = tags.optString("amenity"); val sport = tags.optString("sport")
        return when {
            natural == "beach" -> "beach" to "🏖️"
            leisure == "fishing" || tags.optString("fishing").isNotEmpty() -> "fishing spot" to "🎣"
            leisure == "nature_reserve" -> "nature reserve" to "🌿"
            natural == "peak" -> "hike / peak" to "⛰️"
            tourism == "viewpoint" -> "viewpoint" to "🌄"
            tourism == "museum" -> "museum" to "🏛️"
            tourism == "picnic_site" -> "picnic spot" to "🧺"
            tourism == "attraction" -> "attraction" to "📸"
            amenity == "cinema" -> "cinema" to "🎬"
            sport.contains("martial") || sport == "boxing" -> "martial arts gym" to "🥊"
            leisure == "park" -> "park" to "🌳"
            else -> null
        }
    }

    suspend fun refresh(radiusKm: Int = 35): Int = withContext(Dispatchers.IO) {
        val (lat, lng) = Moves.origin() ?: throw Exception("Turn on movement or set your home location in Settings first.")
        val rad = radiusKm * 1000
        val q = """[out:json][timeout:40];
(
 nwr["natural"="beach"]["name"](around:$rad,$lat,$lng);
 nwr["leisure"~"^(nature_reserve|fishing)$"]["name"](around:$rad,$lat,$lng);
 node["natural"="peak"]["name"](around:$rad,$lat,$lng);
 node["tourism"~"^(viewpoint|museum|picnic_site|attraction)$"]["name"](around:$rad,$lat,$lng);
 nwr["amenity"="cinema"]["name"](around:$rad,$lat,$lng);
 nwr["sport"~"martial|boxing"]["name"](around:${minOf(rad, 15000)},$lat,$lng);
 way["leisure"="park"]["name"](around:${minOf(rad, 8000)},$lat,$lng);
);
out center 400;"""
        val req = Request.Builder().url("https://overpass-api.de/api/interpreter")
            .header("User-Agent", "MoneyCoach-personal-app/1.0")
            .post(FormBody.Builder().add("data", q).build()).build()
        val body = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("Map data server busy (${resp.code}). Try again in a minute.")
            resp.body?.string() ?: ""
        }
        val els = JSONObject(body).getJSONArray("elements")
        val out = ArrayList<Place>()
        for (i in 0 until els.length()) {
            val e = els.getJSONObject(i)
            val tags = e.optJSONObject("tags") ?: continue
            val name = tags.optString("name"); if (name.isBlank()) continue
            val (type, emoji) = classify(tags) ?: continue
            val plat = if (e.has("lat")) e.getDouble("lat") else e.optJSONObject("center")?.optDouble("lat") ?: continue
            val plng = if (e.has("lon")) e.getDouble("lon") else e.optJSONObject("center")?.optDouble("lon") ?: continue
            val km = Moves.km(lat, lng, plat, plng) * 1.3 // roads aren't straight
            out += Place(name, type, emoji, plat, plng, km, petrolFor(km))
        }
        val picked = out.sortedBy { it.km }.distinctBy { it.name.lowercase() }
            // keep variety: at most 8 of each type
            .groupBy { it.type }.flatMap { it.value.take(8) }.sortedBy { it.km }.take(80)
        val arr = JSONArray()
        picked.forEach { p ->
            arr.put(JSONObject().put("n", p.name).put("t", p.type).put("e", p.emoji).put("la", p.lat).put("lo", p.lng).put("km", p.km))
        }
        Prefs.nearbyCache = arr.toString(); Prefs.nearbyAt = System.currentTimeMillis()
        picked.size
    }
}
