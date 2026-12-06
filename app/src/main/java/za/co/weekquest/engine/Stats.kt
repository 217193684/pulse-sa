package za.co.weekquest.engine

import za.co.weekquest.data.Category
import za.co.weekquest.data.Goal
import za.co.weekquest.data.JournalEntry
import za.co.weekquest.data.Photo
import za.co.weekquest.data.Repo
import za.co.weekquest.data.Status
import za.co.weekquest.data.Weeks
import za.co.weekquest.data.XpEntry
import za.co.weekquest.data.toLocalDate
import za.co.weekquest.data.toLocalDateTime
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** One snapshot of everything, computed only from stored data. Pure: no Android calls. */
class Stats(
    val goals: List<Goal>,
    val photos: List<Photo>,
    val journal: List<JournalEntry>,
    val ledger: List<XpEntry>,
    val unlocked: Map<String, Pair<Long, Long?>>,
    val categories: Map<Long, Category>,
    val today: LocalDate = LocalDate.now(),
) {
    companion object {
        fun load(): Stats = Stats(
            Repo.allGoals(), Repo.allPhotos(), Repo.journal(), Repo.xpLedger(), Repo.unlocked(), Repo.categoryMap(),
        )
    }

    val completed = goals.filter { it.status == Status.COMPLETED && it.completedAt != null }
    val completedCount = completed.size
    val inProgress = goals.count { it.status == Status.IN_PROGRESS }
    val xpTotal = ledger.sumOf { it.amount }
    val level = Xp.info(xpTotal)

    fun catKey(g: Goal): String = categories[g.categoryId]?.key ?: "custom:${g.categoryId}"
    val completedByCategory: Map<String, Int> = completed.groupingBy { catKey(it) }.eachCount()
    val distinctCategories = completedByCategory.size

    private val photoGoalIds = photos.map { it.goalId }.toSet()
    val photosCount = photos.size
    val activitiesWithPhotos = completed.count { it.id in photoGoalIds }
    val distinctLocations = completed.map { it.location.trim().lowercase() }.filter { it.isNotEmpty() }.toSet().size
    val newExperiences = completed.count { it.isNew }
    val bonusCompleted = completed.count { it.slot == 2 }
    val mysteryCompleted = completed.count { it.source == "mystery" }
    val fiveStars = completed.count { it.enjoyment == 5 }
    val longReflections = completed.count { it.reflection.trim().length >= 100 }
    val journalCount = journal.size
    val comebacks = completed.count { it.postponedCount >= 2 }

    private fun minutesTaken(g: Goal): Long? = g.startedAt?.let { s -> g.completedAt?.let { (it - s) / 60000 } }
    val speedRuns = completed.count { (minutesTaken(it) ?: Long.MAX_VALUE) in 0..30 }
    val slowBurns = completed.count { (minutesTaken(it) ?: 0) >= 14L * 24 * 60 }

    val lateNight = completed.count { val h = it.completedAt!!.toLocalDateTime().hour; h >= 22 || h < 4 }
    val earlyBird = completed.count { val h = it.completedAt!!.toLocalDateTime().hour; h in 4..6 }
    val weekend = completed.count {
        val d = it.completedAt!!.toLocalDate().dayOfWeek; d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY
    }
    val maxPerDay = completed.groupingBy { it.completedAt!!.toLocalDate() }.eachCount().values.maxOrNull() ?: 0

    val weeksPlanned = goals.map { it.weekStart }.toSet()
    val sundayPlannedWeeks = goals.filter { it.createdAt.toLocalDate().dayOfWeek == DayOfWeek.SUNDAY }
        .map { it.weekStart }.toSet().size

    /** Weeks where every goal in the plan was completed. */
    val fullWeeks: List<String> = goals.groupBy { it.weekStart }
        .filter { (_, gs) -> gs.isNotEmpty() && gs.all { it.isDone } }.keys.sorted()
    val biggestFullWeek = goals.groupBy { it.weekStart }
        .filter { (_, gs) -> gs.all { it.isDone } }.values.maxOfOrNull { it.size } ?: 0

    val weeksWithCompletion: Set<String> = completed.map { Weeks.keyOf(it.completedAt!!.toLocalDate()) }.toSet()

    val currentStreak: Int = run {
        var w = Weeks.keyOf(today)
        if (w !in weeksWithCompletion) w = Weeks.prev(w)
        var n = 0
        while (w in weeksWithCompletion) { n++; w = Weeks.prev(w) }
        n
    }

    val longestStreak: Int = run {
        var best = 0; var run = 0; var prev: String? = null
        for (w in weeksWithCompletion.sorted()) {
            run = if (prev != null && Weeks.next(prev) == w) run + 1 else 1
            best = maxOf(best, run); prev = w
        }
        best
    }

    val daysSinceFirst: Long = goals.minOfOrNull { it.createdAt }?.let {
        ChronoUnit.DAYS.between(it.toLocalDate(), today)
    } ?: 0

    fun titleCount(categoryKey: String?, vararg words: String): Int = completed.count { g ->
        (categoryKey == null || catKey(g) == categoryKey) &&
            words.any { w -> g.title.contains(w, ignoreCase = true) || g.description.contains(w, ignoreCase = true) }
    }

    fun cat(key: String) = completedByCategory[key] ?: 0

    // ----- period helpers for the dashboard and charts -----
    fun createdIn(from: LocalDate, to: LocalDate) = goals.filter {
        val d = Weeks.parse(it.weekStart); !d.isBefore(from) && !d.isAfter(to)
    }

    fun completedIn(from: LocalDate, to: LocalDate) = completed.filter {
        val d = it.completedAt!!.toLocalDate(); !d.isBefore(from) && !d.isAfter(to)
    }

    fun mostActiveWeekday(): DayOfWeek? =
        completed.groupingBy { it.completedAt!!.toLocalDate().dayOfWeek }.eachCount().maxByOrNull { it.value }?.key

    fun averageHoursToComplete(): Double? {
        val xs = completed.mapNotNull { minutesTaken(it) }.filter { it >= 0 }
        return if (xs.isEmpty()) null else xs.average() / 60.0
    }

    fun mostPostponedCategory(): String? = goals.filter { it.postponedCount > 0 }
        .groupBy { it.categoryId }.mapValues { (_, v) -> v.sumOf { it.postponedCount } }
        .maxByOrNull { it.value }?.key?.let { categories[it]?.name }

    fun favouriteCategory(): Category? = completed.groupingBy { it.categoryId }.eachCount()
        .maxByOrNull { it.value }?.key?.let { categories[it] }
}
