package za.co.weekquest.engine

import android.content.Context
import za.co.weekquest.data.Goal
import za.co.weekquest.data.Labels
import za.co.weekquest.data.Repo
import za.co.weekquest.data.Status
import za.co.weekquest.notify.Notifier
import za.co.weekquest.notify.Reminders

data class CompletionResult(
    val goal: Goal,
    val xpLines: List<Pair<String, Int>>,
    val levelBefore: LevelInfo,
    val levelAfter: LevelInfo,
    val newAchievements: List<Achievement>,
    val weekComplete: Boolean,
    val remainingThisWeek: Int,
) {
    val xpGained get() = levelAfter.totalXp - levelBefore.totalXp
    val leveledUp get() = levelAfter.level > levelBefore.level
}

/** The rules of the game: starting, completing, awarding XP and unlocking achievements. */
object Game {

    fun start(ctx: Context, id: Long) {
        val g = Repo.goal(id) ?: return
        if (g.status == Status.PLANNED) Repo.saveGoal(g.copy(status = Status.IN_PROGRESS, startedAt = System.currentTimeMillis()))
        checkAchievements(ctx, id)
    }

    fun reopen(id: Long) {
        val g = Repo.goal(id) ?: return
        // XP already earned is kept and will not be paid twice.
        Repo.saveGoal(g.copy(status = Status.IN_PROGRESS, completedAt = null))
    }

    fun complete(ctx: Context, id: Long, reflection: String, enjoyment: Int, isNew: Boolean): CompletionResult? {
        val g = Repo.goal(id) ?: return null
        val before = Xp.info(Repo.xpTotal())
        val lines = mutableListOf<Pair<String, Int>>()
        val db = Repo.db
        var done: Goal
        var weekComplete = false
        db.beginTransaction()
        try {
            var earned = g.xpEarned
            if (earned == 0) {
                val base = Labels.difficultyXp[g.difficulty.coerceIn(0, 3)]
                lines += "${Labels.difficulty[g.difficulty.coerceIn(0, 3)]} task" to base
                if (g.slot == 2) lines += "Bonus goal" to Xp.BONUS_SLOT
                if (isNew) lines += "Something completely new" to Xp.NEW_EXPERIENCE
                lines.forEach { (r, a) -> Repo.addXp(a, "${g.title}: $r", g.id, g.weekStart) }
                earned = lines.sumOf { it.second }
            }
            done = g.copy(
                status = Status.COMPLETED, completedAt = System.currentTimeMillis(), reflection = reflection.trim(),
                enjoyment = enjoyment, isNew = isNew, xpEarned = earned,
            )
            Repo.saveGoal(done)

            val week = Repo.goalsForWeek(g.weekStart)
            if (week.isNotEmpty() && week.all { it.isDone } && !Repo.weekBonusAwarded(g.weekStart)) {
                weekComplete = true
                Repo.markWeekBonus(g.weekStart)
                Repo.addXp(Xp.WEEK_COMPLETE, "Weekly plan completed", null, g.weekStart)
                lines += "Whole week completed!" to Xp.WEEK_COMPLETE
                val streak = Stats.load().currentStreak
                if (streak >= 2) {
                    val b = Xp.streakBonus(streak)
                    Repo.addXp(b, "$streak-week streak", null, g.weekStart)
                    lines += "$streak-week streak" to b
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        val unlocked = checkAchievements(ctx, id, notify = false)
        unlocked.forEach { lines += "🏆 ${it.title}" to it.xp }
        val after = Xp.info(Repo.xpTotal())
        val remaining = Repo.goalsForWeek(g.weekStart).count { !it.isDone }

        Reminders.cancelGoal(ctx, id)
        if (after.level > before.level) Notifier.celebrate(ctx, "You've reached Level ${after.level}!", "You are now ${after.title}. Keep living it up.")
        if (remaining == 1 && g.weekStart == za.co.weekquest.data.Weeks.current())
            Notifier.celebrate(ctx, "One more goal to go", "Finish one more to complete this week's challenge.")
        Repo.bump()
        return CompletionResult(done, lines, before, after, unlocked, weekComplete, remaining)
    }

    /** Tests every locked achievement against real data. Loops because achievement XP can unlock level achievements. */
    fun checkAchievements(ctx: Context, goalId: Long? = null, notify: Boolean = true): List<Achievement> {
        val got = mutableListOf<Achievement>()
        repeat(6) {
            val s = Stats.load()
            val fresh = Achievements.all.filter { it.code !in s.unlocked && it.isMet(s) }
            if (fresh.isEmpty()) return@repeat
            fresh.forEach {
                Repo.unlock(it.code, goalId)
                Repo.addXp(it.xp, "Achievement: ${it.title}", goalId, null)
            }
            got += fresh
        }
        if (got.isNotEmpty()) {
            Repo.bump()
            if (notify) got.forEach { Notifier.celebrate(ctx, "Achievement unlocked: ${it.title}", "${it.emoji} ${it.description} +${it.xp} XP") }
        }
        return got
    }
}
