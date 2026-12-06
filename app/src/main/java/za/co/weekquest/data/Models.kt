package za.co.weekquest.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

enum class Status { PLANNED, IN_PROGRESS, COMPLETED }

data class Category(
    val id: Long,
    val key: String?,
    val name: String,
    val emoji: String,
    val color: Long,
    val builtin: Boolean,
)

data class Goal(
    val id: Long = 0,
    val weekStart: String,
    val originWeek: String = weekStart,
    val title: String = "",
    val description: String = "",
    val categoryId: Long = 0,
    val deadline: Long? = null,          // epoch day
    val difficulty: Int = 1,             // 0 easy, 1 normal, 2 challenging, 3 major
    val priority: Int = 1,               // 0 low, 1 medium, 2 high
    val slot: Int = 0,                   // 0 essential, 1 additional, 2 bonus
    val notes: String = "",
    val budget: Double? = null,
    val location: String = "",
    val coverEmoji: String = "",
    val coverUri: String? = null,
    val status: Status = Status.PLANNED,
    val createdAt: Long = System.currentTimeMillis(),
    val startedAt: Long? = null,
    val completedAt: Long? = null,
    val reflection: String = "",
    val enjoyment: Int = 0,
    val isNew: Boolean = false,
    val postponedCount: Int = 0,
    val source: String = "user",
    val xpEarned: Int = 0,
    val reminderMode: Int = 0,           // 0 off, 1 daily, 2 every 2 days, 3 custom weekdays
    val reminderDays: Int = 0,           // bitmask, bit 0 = Monday ... bit 6 = Sunday
    val reminderMinute: Int = 18 * 60,
) {
    val deadlineDate: LocalDate? get() = deadline?.let { LocalDate.ofEpochDay(it) }
    val isDone get() = status == Status.COMPLETED
}

data class Photo(
    val id: Long,
    val goalId: Long,
    val kind: String,        // before | after | extra
    val path: String,
    val takenAt: Long,
    val syncState: String,   // local | pending | uploaded
)

data class XpEntry(val at: Long, val amount: Int, val reason: String, val goalId: Long?)

data class JournalEntry(val id: Long, val at: Long, val title: String, val body: String, val mood: Int)

object Labels {
    val difficulty = listOf("Easy", "Normal", "Challenging", "Major")
    val difficultyXp = listOf(50, 100, 200, 500)
    val priority = listOf("Low", "Medium", "High")
    val slot = listOf("Essential", "Additional", "Bonus")
    val reminderModes = listOf("Off", "Daily", "Every 2 days", "Chosen days")
    val weekdaysShort = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
}

fun Long.toLocalDateTime(): LocalDateTime =
    LocalDateTime.ofInstant(Instant.ofEpochMilli(this), ZoneId.systemDefault())

fun Long.toLocalDate(): LocalDate = toLocalDateTime().toLocalDate()
