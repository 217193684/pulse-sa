package za.co.weekquest.engine

import za.co.weekquest.data.Goal
import za.co.weekquest.data.Repo
import za.co.weekquest.data.Weeks
import za.co.weekquest.data.toLocalDate
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

data class Mystery(val title: String, val description: String, val categoryKey: String, val emoji: String)

object Fun {
    val mysteries = listOf(
        Mystery("Try a recipe you've never made", "Pick a dish from a cuisine you rarely eat and cook it from scratch.", "cooking", "🍜"),
        Mystery("Visit somewhere you've never been", "A beach, a trail, a museum, a suburb — anywhere new to you.", "adventure", "🗺️"),
        Mystery("Learn a new skill in one afternoon", "Knots, juggling, a card trick, basic sign language… pick one and get it working.", "learning", "🎯"),
        Mystery("Spend an afternoon outdoors", "No phone scrolling. Just be outside for a few hours.", "adventure", "🌳"),
        Mystery("Watch the sunrise", "Get up early and catch the first light somewhere with a view.", "adventure", "🌅"),
        Mystery("Cook something for someone", "Make a meal or treat and give it to a friend or family member.", "social", "🥧"),
        Mystery("Take a photo walk", "Walk for an hour and photograph ten things you normally ignore.", "hobbies", "📷"),
        Mystery("Read a whole short book", "Novella, biography, graphic novel — finish it this week.", "learning", "📖"),
        Mystery("Build something with your hands", "A shelf, a model, a LEGO set, a birdhouse.", "building", "🔨"),
        Mystery("Climb a hill or mountain", "Table Mountain, Lion's Head, or any peak near you.", "health", "⛰️"),
        Mystery("Try a sport you've never played", "Bowling, padel, surfing, archery — book one session.", "health", "🏄"),
        Mystery("Go to a live event", "A match, a gig, a market, a comedy night.", "entertainment", "🎟️"),
        Mystery("Make a short video of your week", "Film tiny clips each day and stitch them together.", "tech", "🎬"),
        Mystery("Catch a fish (or at least try)", "Find a legal spot, bring bait, and give it a few hours.", "hobbies", "🎣"),
        Mystery("Have a no-screens evening", "Phone in a drawer from 6pm. See what you do instead.", "personal", "🕯️"),
        Mystery("Ride a route you've never taken", "Take a train, bus or drive somewhere just to see it.", "adventure", "🚆"),
        Mystery("Bake bread from scratch", "Flour, water, yeast, patience.", "cooking", "🍞"),
        Mystery("Reconnect with an old friend", "Call or meet someone you haven't spoken to in a long time.", "social", "📞"),
        Mystery("Learn 20 words in a new language", "isiXhosa, Afrikaans, Portuguese — your pick.", "learning", "🗣️"),
        Mystery("Visit a market and buy something local", "Explore a weekend market and try something new.", "adventure", "🧺"),
    )

    /** Mystery Challenges appear in roughly two weeks out of three, never more than once a week. */
    fun mysteryFor(week: String): Pair<Int, Mystery>? {
        val h = abs(week.hashCode())
        if (h % 3 == 0) return null
        val state = Repo.meta("mystery:$week")
        if (state == "dismissed" || state == "accepted") return null
        val idx = h % mysteries.size
        return idx to mysteries[idx]
    }

    fun acceptMystery(week: String, idx: Int): Long {
        val m = mysteries[idx]
        val cat = Repo.categories().firstOrNull { it.key == m.categoryKey } ?: Repo.categories().first()
        val id = Repo.saveGoal(
            Goal(weekStart = week, title = m.title, description = m.description, categoryId = cat.id,
                slot = 2, difficulty = 1, coverEmoji = m.emoji, source = "mystery")
        )
        Repo.setMeta("mystery:$week", "accepted")
        return id
    }

    fun dismissMystery(week: String) = Repo.setMeta("mystery:$week", "dismissed")

    /** Something accomplished a while ago, ideally on this day in a previous month or year. */
    fun memoryLane(today: LocalDate = LocalDate.now()): Pair<Goal, String>? {
        val old = Repo.completedGoals().filter {
            ChronoUnit.DAYS.between(it.completedAt!!.toLocalDate(), today) >= 28
        }
        if (old.isEmpty()) return null
        old.firstOrNull { val d = it.completedAt!!.toLocalDate(); d.dayOfMonth == today.dayOfMonth && d.month == today.month }?.let {
            val years = today.year - it.completedAt!!.toLocalDate().year
            return it to (if (years == 1) "On this day last year" else "On this day $years years ago")
        }
        old.firstOrNull { it.completedAt!!.toLocalDate().dayOfMonth == today.dayOfMonth }?.let {
            val m = ChronoUnit.MONTHS.between(it.completedAt!!.toLocalDate(), today)
            return it to (if (m == 1L) "One month ago today" else "$m months ago today")
        }
        val pick = old[abs(today.toEpochDay().toInt()) % old.size]
        val days = ChronoUnit.DAYS.between(pick.completedAt!!.toLocalDate(), today)
        val label = when {
            days >= 365 -> "${days / 365} year${if (days >= 730) "s" else ""} ago"
            days >= 60 -> "${days / 30} months ago"
            else -> "${days / 7} weeks ago"
        }
        return pick to "A memory from $label"
    }

    fun weekProgressText(week: String): String {
        val gs = Repo.goalsForWeek(week)
        if (gs.isEmpty()) return "No goals yet"
        return "${gs.count { it.isDone }} of ${gs.size} done"
    }

    @Suppress("unused")
    private fun touch() = Weeks.current()
}
