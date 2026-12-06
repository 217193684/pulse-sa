package za.co.weekquest.notify

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import za.co.weekquest.R
import za.co.weekquest.WeekQuestApp
import za.co.weekquest.data.Goal
import za.co.weekquest.data.Repo
import za.co.weekquest.data.Settings
import za.co.weekquest.data.Status
import za.co.weekquest.data.Weeks
import za.co.weekquest.ui.MainActivity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

object Notifier {
    const val CH_PLAN = "planning"
    const val CH_TASK = "tasks"
    const val CH_WIN = "celebrations"

    fun createChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_PLAN, "Sunday planning", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_TASK, "Goal reminders", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_WIN, "Celebrations", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun open(ctx: Context, goalId: Long?, req: Int): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (goalId != null) putExtra("goalId", goalId) else putExtra("plan", true)
        }
        return PendingIntent.getActivity(ctx, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun post(ctx: Context, channel: String, id: Int, title: String, text: String, goalId: Long? = null) {
        if (!Settings.notificationsOn) return
        val nm = NotificationManagerCompat.from(ctx)
        if (!nm.areNotificationsEnabled()) return
        val n = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat)
            .setColor(0xFFFFC247.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open(ctx, goalId, id))
            .build()
        try { nm.notify(id, n) } catch (_: SecurityException) { }
    }

    fun celebrate(ctx: Context, title: String, text: String) {
        if (!Settings.celebrationsOn) return
        post(ctx, CH_WIN, (System.currentTimeMillis() % 100000).toInt() + 200000, title, text)
    }
}

/** Schedules every alarm. Alarms survive the app being closed; [BootReceiver] rebuilds them after a restart. */
object Reminders {
    private const val ACTION = "za.co.weekquest.REMIND"
    private const val REQ_SUNDAY = -1
    private const val REQ_FOLLOW = -2

    private fun pi(ctx: Context, kind: String, goalId: Long, req: Int, create: Boolean = true): PendingIntent? {
        val i = Intent(ctx, ReminderReceiver::class.java).setAction(ACTION).putExtra("kind", kind).putExtra("goalId", goalId)
        val flags = PendingIntent.FLAG_IMMUTABLE or (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
        return PendingIntent.getBroadcast(ctx, req, i, flags)
    }

    private fun at(ctx: Context, time: LocalDateTime, p: PendingIntent) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val ms = time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        try {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, p)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, p)
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, p)
        }
    }

    private fun cancel(ctx: Context, kind: String, goalId: Long, req: Int) {
        pi(ctx, kind, goalId, req, create = false)?.let { ctx.getSystemService(AlarmManager::class.java).cancel(it); it.cancel() }
    }

    fun rescheduleAll(ctx: Context) {
        scheduleSunday(ctx)
        Repo.openGoals().forEach { scheduleGoal(ctx, it) }
    }

    fun scheduleSunday(ctx: Context, now: LocalDateTime = LocalDateTime.now()) {
        cancel(ctx, "sunday", 0, REQ_SUNDAY)
        if (!Settings.sundayOn) return
        val t = LocalTime.of(Settings.sundayMinute / 60, Settings.sundayMinute % 60)
        var d = now.toLocalDate().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)).atTime(t)
        if (!d.isAfter(now)) d = d.plusWeeks(1)
        at(ctx, d, pi(ctx, "sunday", 0, REQ_SUNDAY)!!)
    }

    fun scheduleFollowUp(ctx: Context, now: LocalDateTime = LocalDateTime.now()) {
        if (!Settings.followUpOn) return
        val t = now.toLocalDate().atTime(Settings.followUpMinute / 60, Settings.followUpMinute % 60)
        if (t.isAfter(now)) at(ctx, t, pi(ctx, "followup", 0, REQ_FOLLOW)!!)
    }

    fun cancelGoal(ctx: Context, goalId: Long) = cancel(ctx, "goal", goalId, goalId.toInt())

    /** Next time this goal's reminder should fire, or null if it has none. */
    fun nextFor(g: Goal, now: LocalDateTime = LocalDateTime.now()): LocalDateTime? {
        if (g.status == Status.COMPLETED || g.reminderMode == 0) return null
        val time = LocalTime.of(g.reminderMinute / 60, g.reminderMinute % 60)
        val startDay = maxOf(Weeks.parse(g.weekStart), now.toLocalDate().minusDays(1))
        for (i in 0..14) {
            val day: LocalDate = startDay.plusDays(i.toLong())
            val dt = day.atTime(time)
            if (!dt.isAfter(now)) continue
            val ok = when (g.reminderMode) {
                1 -> true
                2 -> (day.toEpochDay() - Weeks.parse(g.weekStart).toEpochDay()) % 2 == 0L
                3 -> g.reminderDays and (1 shl (day.dayOfWeek.value - 1)) != 0
                else -> false
            }
            if (ok) return dt
        }
        return null
    }

    fun scheduleGoal(ctx: Context, g: Goal) {
        cancelGoal(ctx, g.id)
        if (!Settings.taskRemindersOn) return
        val next = nextFor(g) ?: return
        at(ctx, next, pi(ctx, "goal", g.id, g.id.toInt())!!)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        WeekQuestApp.ensureInit(ctx)
        val week = Weeks.current()
        when (intent.getStringExtra("kind")) {
            "sunday" -> {
                if (Repo.goalsForWeek(week).isEmpty()) {
                    Notifier.post(ctx, Notifier.CH_PLAN, 1, "It's planning day ☀️",
                        "What will make this week interesting? Set your goals for the week ahead.")
                    Reminders.scheduleFollowUp(ctx)
                }
                Reminders.scheduleSunday(ctx, LocalDateTime.now().plusMinutes(1))
            }
            "followup" -> if (Repo.goalsForWeek(week).isEmpty()) {
                Notifier.post(ctx, Notifier.CH_PLAN, 1, "Your week is still a blank page",
                    "Even one small goal counts. Banana bread? A new walk? Take two minutes to plan.")
            }
            "goal" -> {
                val g = Repo.goal(intent.getLongExtra("goalId", 0)) ?: return
                if (g.status == Status.COMPLETED || g.reminderMode == 0) return
                val text = when (g.status) {
                    Status.IN_PROGRESS -> "You've started this — ready to finish and capture the moment?"
                    else -> g.deadlineDate?.let { "Planned for ${it.dayOfWeek.name.lowercase().replaceFirstChar { c -> c.uppercase() }}. Your adventure is waiting!" }
                        ?: "Your adventure is waiting!"
                }
                Notifier.post(ctx, Notifier.CH_TASK, 1000 + g.id.toInt(), "${g.coverEmoji.ifBlank { "⭐" }} ${g.title}", text, g.id)
                Reminders.scheduleGoal(ctx, g)
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        WeekQuestApp.ensureInit(ctx)
        Reminders.rescheduleAll(ctx)
    }
}
