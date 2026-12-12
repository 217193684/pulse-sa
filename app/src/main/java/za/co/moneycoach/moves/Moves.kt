package za.co.moneycoach.moves

import za.co.moneycoach.data.Point
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import java.time.Instant
import java.time.ZoneId
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class MoveSummary(val text: String, val loopOnly: Boolean, val otherPlaces: Int, val points: Int, val days: Int)

/** Finds where you spend time from the logged points. Everything stays on the phone. */
object Moves {
    fun km(aLat: Double, aLng: Double, bLat: Double, bLng: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(bLat - aLat); val dLng = Math.toRadians(bLng - aLng)
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(Math.toRadians(aLat)) * cos(Math.toRadians(bLat)) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * r * atan2(sqrt(h), sqrt(1 - h))
    }

    private class Cluster(var lat: Double, var lng: Double) {
        val pts = ArrayList<Point>()
        fun add(p: Point) {
            pts += p
            lat += (p.lat - lat) / pts.size; lng += (p.lng - lng) / pts.size
        }
    }

    private fun clusters(points: List<Point>): List<Cluster> {
        val cs = ArrayList<Cluster>()
        for (p in points) {
            val c = cs.firstOrNull { km(it.lat, it.lng, p.lat, p.lng) < 0.3 }
            if (c != null) c.add(p) else cs += Cluster(p.lat, p.lng).also { it.add(p) }
        }
        return cs
    }

    private fun hour(ts: Long) = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).hour
    private fun weekday(ts: Long) = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).dayOfWeek.value <= 5

    fun summary(days: Int): MoveSummary? {
        if (!Prefs.movesOn) return null
        val pts = Store.points(System.currentTimeMillis() - days * 86_400_000L)
        if (pts.size < 20) return MoveSummary("Still learning your routine (${pts.size} location points so far).", false, 0, pts.size, days)
        val cs = clusters(pts)
        val home = cs.maxByOrNull { c -> c.pts.count { val h = hour(it.ts); h >= 21 || h < 6 } }
        val work = cs.filter { it !== home }.maxByOrNull { c -> c.pts.count { weekday(it.ts) && hour(it.ts) in 8..16 } }
            ?.takeIf { c -> c.pts.count { weekday(it.ts) && hour(it.ts) in 8..16 } >= 6 }
        if (home != null && Prefs.homeLat == 0.0) { Prefs.homeLat = home.lat; Prefs.homeLng = home.lng }
        // A place counts as visited if you were there for two readings in a row (about 15+ minutes).
        val others = cs.filter { it !== home && it !== work && stayed(it.pts) }
        val loopOnly = others.isEmpty()
        val text = if (loopOnly) "Only home${if (work != null) " and work" else ""} in the last $days days — no other stops."
        else "Home${if (work != null) ", work" else ""} and ${others.size} other place${if (others.size == 1) "" else "s"} in the last $days days."
        return MoveSummary(text, loopOnly, others.size, pts.size, days)
    }

    private fun stayed(pts: List<Point>): Boolean {
        val s = pts.sortedBy { it.ts }
        for (i in 1 until s.size) if (s[i].ts - s[i - 1].ts in 10 * 60_000L..60 * 60_000L) return true
        return false
    }

    fun origin(): Pair<Double, Double>? = when {
        Prefs.homeLat != 0.0 -> Prefs.homeLat to Prefs.homeLng
        else -> Store.lastPoint()?.let { it.lat to it.lng }
    }
}
