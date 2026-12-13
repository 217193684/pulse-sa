package za.co.moneycoach.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import za.co.moneycoach.moves.MoveWorker
import za.co.moneycoach.notify.DailyWorker
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Store.init(applicationContext); Prefs.init(applicationContext)
        if (!Prefs.isSetup) return Result.success()
        val r = MailSync.run(applicationContext)
        return if (r.ok || runAttemptCount > 2) Result.success() else Result.retry()
    }
}

object Jobs {
    private val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun scheduleAll(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        wm.enqueueUniquePeriodicWork(
            "mail-sync", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(net).build(),
        )
        // Daily nudge around 17:15, after work.
        val now = LocalDateTime.now()
        var at = now.withHour(17).withMinute(15).withSecond(0)
        if (!at.isAfter(now)) at = at.plusDays(1)
        // Fixed times: set once (KEEP), so opening the app doesn't keep pushing them back.
        wm.cancelUniqueWork("daily"); wm.cancelUniqueWork("bills")
        wm.enqueueUniquePeriodicWork(
            "daily-1715", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DailyWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(Duration.between(now, at).toMinutes(), TimeUnit.MINUTES).build(),
        )
        // Bill alarms at about 07:30 and 18:30.
        val b = listOf(now.withHour(7).withMinute(30).withSecond(0), now.withHour(18).withMinute(30).withSecond(0),
            now.plusDays(1).withHour(7).withMinute(30).withSecond(0)).first { it.isAfter(now) }
        wm.enqueueUniquePeriodicWork(
            "bills-0730", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<za.co.moneycoach.notify.BillWorker>(12, TimeUnit.HOURS)
                .setInitialDelay(Duration.between(now, b).toMinutes(), TimeUnit.MINUTES).build(),
        )
        scheduleMoves(ctx)
    }

    fun scheduleMoves(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        if (Prefs.movesOn) {
            wm.enqueueUniquePeriodicWork(
                "moves", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<MoveWorker>(15, TimeUnit.MINUTES).build(),
            )
        } else wm.cancelUniqueWork("moves")
    }

    /** Fetch right now (used when the Gmail notification for a bank email appears). */
    fun syncNow(ctx: Context) {
        WorkManager.getInstance(ctx).enqueueUniqueWork(
            "mail-now", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(net).build(),
        )
    }
}
