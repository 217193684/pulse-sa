package za.co.moneycoach.ai

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.moves.Moves
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** 7-day weather for home (Open-Meteo: free, no key) and the season, so ideas fit the day and keep you well. */
object Weather {
    data class Day(val date: String, val max: Double, val min: Double, val rain: Int, val wind: Double, val code: Int) {
        val label get() = when {
            code >= 95 -> "thunderstorms"; rain >= 60 || code in 61..82 -> "rainy"; max >= 32 -> "scorching hot"
            max >= 27 -> "hot"; max <= 14 -> "cold"; wind >= 40 -> "very windy"; code <= 1 -> "sunny"; else -> "mild, some cloud"
        }
        val emoji get() = when {
            code >= 95 -> "⛈️"; rain >= 60 || code in 61..82 -> "🌧️"; max >= 30 -> "🔥"; max <= 14 -> "🥶"; wind >= 40 -> "💨"; code <= 1 -> "☀️"; else -> "⛅"
        }
    }

    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    private const val KEY = "weather_cache"

    /** Southern hemisphere seasons. */
    fun season(d: LocalDate = LocalDate.now()) = when (d.monthValue) {
        12, 1, 2 -> "summer (long days, hot and windy in Cape Town — sun is strong, drink water)"
        3, 4, 5 -> "autumn (cooling down, shorter days)"
        6, 7, 8 -> "winter (cold, wet Cape Town winter — dark by 18:00)"
        else -> "spring (warming up, wildflowers on the West Coast)"
    }

    fun days(): List<Day> {
        val (lat, lng) = Moves.origin() ?: (-33.90 to 18.59)   // Parow area if home isn't set yet
        val cached = runCatching { JSONObject(Prefs.raw(KEY)) }.getOrNull()
        val fresh = cached != null && System.currentTimeMillis() - cached.optLong("at") < 3 * 3_600_000L
        val o = if (fresh) cached!! else runCatching {
            val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lng&timezone=auto&forecast_days=7" +
                "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max,wind_speed_10m_max,weather_code"
            http.newCall(Request.Builder().url(url).build()).execute().use { r -> JSONObject(r.body!!.string()) }
                .put("at", System.currentTimeMillis()).also { Prefs.putRaw(KEY, it.toString()) }
        }.getOrNull() ?: cached ?: return emptyList()
        val d = o.optJSONObject("daily") ?: return emptyList()
        val t = d.getJSONArray("time")
        return (0 until t.length()).map { i ->
            Day(t.getString(i), d.getJSONArray("temperature_2m_max").optDouble(i), d.getJSONArray("temperature_2m_min").optDouble(i),
                d.getJSONArray("precipitation_probability_max").optInt(i), d.getJSONArray("wind_speed_10m_max").optDouble(i),
                d.getJSONArray("weather_code").optInt(i))
        }
    }

    fun forPrompt(): String {
        val ds = days()
        val sb = StringBuilder("Season: ${season()}.\n")
        if (ds.isNotEmpty()) sb.append("Weather next 7 days: " + ds.joinToString("; ") {
            "${it.date} ${it.label}, ${it.min.toInt()}–${it.max.toInt()}°C, rain ${it.rain}%, wind ${it.wind.toInt()} km/h" } + "\n")
        sb.append("Fit every idea to the weather and season and look after my wellbeing: on scorching days go early morning or after 17:00, " +
            "shade, water, sunscreen, swimming/beach/indoor cool spots; on cold or rainy days indoor, warm and cosy things; strong wind = no beach or hiking ridges.\n")
        return sb.toString()
    }
}
