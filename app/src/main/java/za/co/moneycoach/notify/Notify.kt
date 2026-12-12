package za.co.moneycoach.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import org.json.JSONObject
import za.co.moneycoach.R
import za.co.moneycoach.data.Cats
import za.co.moneycoach.data.Kind
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import za.co.moneycoach.data.Txn
import za.co.moneycoach.engine.Month
import za.co.moneycoach.moves.Moves
import za.co.moneycoach.sync.Jobs
import za.co.moneycoach.ui.MainActivity
import java.time.LocalDate

object Notify {
    private const val SPEND = "spend"
    private const val NUDGE = "nudge"

    fun channels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(SPEND, "Spending challenges", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(NUDGE, "Daily ideas", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun r(x: Double) = "R" + String.format("%,.0f", x).replace(',', ' ')

    private fun post(ctx: Context, channel: String, id: Int, title: String, text: String, tab: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(
            ctx, id, Intent(ctx, MainActivity::class.java).putExtra("tab", tab).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).build()
        try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (e: SecurityException) { }
    }

    /** Called after a sync finds new transactions. Rule-based, no AI cost. */
    fun onNewTxns(ctx: Context, fresh: List<Txn>) {
        val v = Month.build()
        for (t in fresh) {
            val cat = Cats.get(t.category)
            if (t.category == "income" && t.amount >= Prefs.salary * 0.5 && Prefs.salary > 0) {
                post(ctx, SPEND, 1001, "💰 Salary landed: ${r(t.amount)}",
                    "Needs take ${r(v.needsBudget)}. ${r(v.plannedLeftover)} is yours to direct this month — trip, life, treats and gym pots are set.", "money")
                continue
            }
            if (cat.kind != Kind.WANT || t.amount >= 0) continue
            val pot = v.pots.firstOrNull { it.key == cat.pot }
            val text = if (pot != null && pot.plan > 0) {
                val left = pot.plan - pot.used
                if (left < 0) "${pot.label} pot is ${r(-left)} over. This one comes out of your trip money."
                else "${pot.label} pot: ${r(left)} left of ${r(pot.plan)} with ${v.daysLeft} days to salary."
            } else "Free money left this month: ${r(v.leftoverNow)}."
            post(ctx, SPEND, (t.ts % 100000).toInt(), "${cat.emoji} ${r(-t.amount)} at ${t.merchant}", text, "money")
        }
    }

    /** Once a day after work: today's plan item, or a nudge if life has been only home and work. */
    fun daily(ctx: Context) {
        val today = LocalDate.now().toString()
        if (Prefs.lastNudgeDay == today) return
        val item = Store.cards("week").firstOrNull { it.day == today && it.status == "new" }
        val mv = Moves.summary(7)
        when {
            item != null -> {
                val o = runCatching { JSONObject(item.json) }.getOrNull()
                val cost = o?.optDouble("cost", 0.0) ?: 0.0
                post(ctx, NUDGE, 2001, "${o?.optString("emoji") ?: "✨"} Today: ${item.title}",
                    (o?.optString("why") ?: "") + if (cost > 0) " (about ${r(cost)})" else " (free)", "week")
            }
            mv != null && mv.loopOnly && mv.points >= 20 ->
                post(ctx, NUDGE, 2002, "Same loop all week", "${mv.text} Open the Week tab for three places nearby, with petrol cost.", "week")
            else -> return
        }
        Prefs.lastNudgeDay = today
    }
}

class DailyWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Store.init(applicationContext); Prefs.init(applicationContext)
        Notify.daily(applicationContext)
        return Result.success()
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Store.init(context); Prefs.init(context)
        Jobs.scheduleAll(context)
        za.co.moneycoach.sync.LiveService.start(context)
    }
}
