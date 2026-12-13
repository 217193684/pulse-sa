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

    private fun post(ctx: Context, channel: String, id: Int, title: String, text: String, tab: String, better: Better? = null) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(
            ctx, id, Intent(ctx, MainActivity::class.java).putExtra("tab", tab).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true)
        if (better != null) {
            // The picture of what it could have been, right on the lock screen, and one tap to save it to your list.
            Treats.photo(better)?.let { bmp ->
                b.setLargeIcon(bmp).setStyle(NotificationCompat.BigPictureStyle().bigPicture(bmp).bigLargeIcon(null as android.graphics.Bitmap?).setSummaryText(text))
            }
            val save = PendingIntent.getBroadcast(ctx, id, Intent(ctx, SaveIdeaReceiver::class.java).putExtra("name", better.name)
                .putExtra("p", better.price).putExtra("line", better.line).putExtra("q", better.q).putExtra("ev", better.event).putExtra("nid", id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            b.addAction(0, "⭐ Save it to my list", save)
        }
        val n = b.build()
        try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (e: SecurityException) { }
    }

    private fun ordinal(d: Int) = "$d" + if (d in 11..13) "th" else when (d % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }

    /** "Add R50 and that was a comedy show" — from Go Somewhere's priced Life list. */
    fun couldHaveBeen(spent: Double): Pair<String, Better?> {
        if (spent < 60) return "" to null
        val (b, up) = Treats.pick(spent) ?: return "" to null
        val what = if (b.event) "${b.name} 🎟" else b.name
        return (if (up) "\nAdd ${r(b.price - spent)} and that's $what (${r(b.price)}) instead." else "\nThat money was $what (${r(b.price)}).") to b
    }

    /** Called after a sync finds new transactions. Rule-based, no AI cost. */
    fun onNewTxns(ctx: Context, fresh: List<Txn>) {
        val v = Month.build()
        // Only fresh spends (last 2 days), at most 5 — a catch-up sync shouldn't fire a pile of notifications.
        val recent = fresh.filter { it.ts > System.currentTimeMillis() - 2 * 86_400_000L }.sortedByDescending { it.ts }.take(5)
        for (t in recent) {
            val cat = Cats.get(t.category)
            if (t.category == "income" && t.amount >= Prefs.salary * 0.5 && Prefs.salary > 0) {
                val bp = za.co.moneycoach.engine.Bills.plan()
                val debit = bp.bills.filter { !it.manual && !it.paidThisCycle && !it.nextDue.isAfter(LocalDate.now().plusDays(10)) }
                val keep = debit.sumOf { it.amount }
                post(ctx, SPEND, 1001, "💰 Salary landed: ${r(t.amount)}",
                    (if (keep > 0) "Before you move money to savings: leave ${r(keep + 50)} in this account for ${debit.size} debit orders in the next 10 days (" +
                        debit.joinToString(", ") { "${it.name} ${ordinal(it.nextDue.dayOfMonth)}" } + "). " else "") +
                        "${r(v.plannedLeftover)} is yours to direct this month.", "money")
                continue
            }
            if (cat.kind != Kind.WANT || t.amount >= 0) continue
            val pot = v.pots.firstOrNull { it.key == cat.pot }
            val text = if (pot != null && pot.plan > 0) {
                val left = pot.plan - pot.used
                if (left < 0) "${pot.label} pot is ${r(-left)} over. This one comes out of your trip money."
                else "${pot.label} pot: ${r(left)} left of ${r(pot.plan)} with ${v.daysLeft} days to salary."
            } else "Free money left this month: ${r(v.leftoverNow)}."
            val (swap, better) = couldHaveBeen(-t.amount)
            post(ctx, SPEND, 10_000 + (t.ts % 80_000).toInt(), "${cat.emoji} ${r(-t.amount)} at ${t.merchant}", text + swap, "money", better)
        }
    }

    /** Morning and evening: warn about bills that will bounce unless money is moved to the main account. */
    fun bills(ctx: Context) {
        val p = za.co.moneycoach.engine.Bills.plan()
        val today = LocalDate.now()
        val bal = p.mainBalance ?: return
        var running = 0.0
        val salaryLanded = !today.isBefore(p.salaryDate) || Store.txnsBetween(System.currentTimeMillis() - 3 * 86_400_000L, System.currentTimeMillis() + 86_400_000L)
            .any { it.category == "income" && it.amount >= Prefs.salary * 0.5 && Prefs.salary > 0 }
        for (b in p.bills.filter { !it.paidThisCycle && !it.nextDue.isAfter(today.plusDays(2)) && !it.nextDue.isBefore(today.minusDays(1)) &&
            (salaryLanded || it.nextDue.isBefore(p.salaryDate)) }.sortedBy { it.nextDue }) {
            running += b.amount
            if (b.amount > 0 && running <= bal) continue
            val slot = today.toString() + (if (java.time.LocalTime.now().hour < 12) "am" else "pm")
            val seenKey = "bill-${b.key}-$slot"
            if (Prefs.billAlarmsSent.split(';').contains(seenKey)) continue
            Prefs.billAlarmsSent = (Prefs.billAlarmsSent.split(';').filter { it.isNotBlank() }.takeLast(40) + seenKey).joinToString(";")
            val whenTxt = when (b.nextDue.toEpochDay() - today.toEpochDay()) { 0L -> "today"; 1L -> "tomorrow"; -1L -> "since yesterday"; else -> "on ${b.nextDue.dayOfMonth}" }
            val need = (running - bal).coerceAtLeast(0.0)
            val names = Prefs.accountNames
            val main = names[p.mainAccount] ?: "your main account"
            val text = if (b.amount > 0) "$main has ${r(bal)}. Move at least ${r(need)} there now so it doesn't decline (a declined debit costs you R8.50–R130)."
                else "This one has failed ${b.failures} times — check or cancel it in the bank app, or leave money for it."
            post(ctx, SPEND, 3000 + (b.key.hashCode() and 0xfff), "⏰ ${b.name} ${if (b.amount > 0) r(b.amount) + " " else ""}goes off $whenTxt", text, "money")
        }
    }

    fun postJourney(ctx: Context, id: Int, title: String, text: String, better: Better?) = post(ctx, NUDGE, id, title, text, "money", better)

    /** Sunday evening: this week's leak, in things it could have been. Once a week. */
    fun sundayRecap(ctx: Context) {
        val today = LocalDate.now()
        if (today.dayOfWeek != java.time.DayOfWeek.SUNDAY || Prefs.raw("recap_day") == today.toString()) return
        val leak = Treats.leakCats()
        val week = Store.txnsBetween(System.currentTimeMillis() - 7 * 86_400_000L, System.currentTimeMillis() + 60_000L)
            .filter { it.amount < 0 && it.category in leak }
        Prefs.putRaw("recap_day", today.toString())
        val total = week.sumOf { -it.amount }
        if (total < 50) {
            post(ctx, NUDGE, 2100, "🏆 Clean week", "Under R50 outside your goal this week. That's how the trip money grows.", "money"); return
        }
        val top = week.groupBy { it.category }.mapValues { e -> e.value.sumOf { -it.amount } }.entries.sortedByDescending { it.value }.take(2)
            .joinToString(" and ") { "${r(it.value)} on ${Cats.get(it.key).label.lowercase()}" }
        val things = Treats.bundle(total, 3)
        val swap = if (things.isNotEmpty()) " That was " + things.joinToString(" + ") { it.name } + "." else ""
        post(ctx, NUDGE, 2100, "🧾 This week: ${r(total)} outside your goal", "$top.$swap Next week, swap one of them for something on your list.", "money", things.firstOrNull())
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

class BillWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Store.init(applicationContext); Prefs.init(applicationContext)
        runCatching { Notify.bills(applicationContext) }
        return Result.success()
    }
}

class DailyWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Store.init(applicationContext); Prefs.init(applicationContext)
        Notify.daily(applicationContext)
        runCatching { Notify.sundayRecap(applicationContext) }
        runCatching { Journey.check(applicationContext) }
        // Once a day: look for live events coming up (only with a Claude key, inside your monthly cap).
        if (za.co.moneycoach.ai.Claude.ready() && Prefs.raw("events_day") != java.time.LocalDate.now().toString())
            runCatching { za.co.moneycoach.ai.Ideas.events() }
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
