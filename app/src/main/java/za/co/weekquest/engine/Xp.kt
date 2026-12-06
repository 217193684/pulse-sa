package za.co.weekquest.engine

import kotlin.math.pow
import kotlin.math.roundToInt

data class LevelInfo(
    val level: Int,
    val title: String,
    val xpIntoLevel: Int,
    val xpForNext: Int,
    val totalXp: Int,
) {
    val progress: Float get() = if (xpForNext == 0) 0f else xpIntoLevel.toFloat() / xpForNext
}

/** Unlimited levelling: each level needs a little more XP than the one before, for ever. */
object Xp {
    fun needForNext(level: Int): Int = (75.0 * level.toDouble().pow(1.05)).roundToInt()

    fun totalForLevel(level: Int): Long {
        var t = 0L
        for (l in 1 until level) t += needForNext(l)
        return t
    }

    fun info(totalXp: Int): LevelInfo {
        var level = 1
        var remaining = totalXp
        while (remaining >= needForNext(level)) {
            remaining -= needForNext(level)
            level++
        }
        return LevelInfo(level, title(level), remaining, needForNext(level), totalXp)
    }

    private val ranks = listOf(
        1 to "Beginner", 3 to "Wanderer", 5 to "Explorer", 10 to "Adventurer", 15 to "Pathfinder",
        20 to "Experienced", 30 to "Seasoned Voyager", 40 to "Trailblazer", 50 to "Master Explorer",
        75 to "Grand Voyager", 100 to "Legendary", 150 to "Mythic", 200 to "Eternal",
    )

    fun title(level: Int): String {
        if (level >= 250) return "Ascendant ${roman((level - 200) / 50)}"
        return ranks.last { level >= it.first }.second
    }

    /** The next few named ranks ahead of [level], for the "road ahead" display. */
    fun upcomingRanks(level: Int, count: Int = 3): List<Pair<Int, String>> {
        val out = mutableListOf<Pair<Int, String>>()
        ranks.filter { it.first > level }.forEach { out.add(it) }
        var l = maxOf(250, ((level / 50) + 1) * 50)
        while (out.size < count) { out.add(l to title(l)); l += 50 }
        return out.take(count)
    }

    fun roman(n: Int): String {
        val vals = listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC",
            50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")
        var x = n; val sb = StringBuilder()
        for ((v, s) in vals) while (x >= v) { sb.append(s); x -= v }
        return sb.toString()
    }

    const val BONUS_SLOT = 50
    const val NEW_EXPERIENCE = 50
    const val WEEK_COMPLETE = 150
    fun streakBonus(streak: Int) = (25 * streak).coerceAtMost(200)
}
