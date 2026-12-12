package za.co.moneycoach.moves

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import za.co.moneycoach.data.Point
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import kotlin.coroutines.resume

/** Logs one location point every ~15 minutes when movement tracking is on. */
class MoveWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Store.init(applicationContext); Prefs.init(applicationContext)
        if (!Prefs.movesOn || !hasPermission(applicationContext)) return Result.success()
        val lm = applicationContext.getSystemService(LocationManager::class.java) ?: return Result.success()
        val loc = current(lm) ?: lastKnown(lm)
        if (loc != null && System.currentTimeMillis() - loc.time < 30 * 60_000L) {
            Store.addPoint(Point(System.currentTimeMillis(), loc.latitude, loc.longitude))
        }
        return Result.success()
    }

    private fun provider(lm: LocationManager): String {
        val all = lm.allProviders
        return when {
            Build.VERSION.SDK_INT >= 31 && all.contains(LocationManager.FUSED_PROVIDER) -> LocationManager.FUSED_PROVIDER
            all.contains(LocationManager.NETWORK_PROVIDER) && lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> LocationManager.GPS_PROVIDER
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun current(lm: LocationManager): Location? {
        if (Build.VERSION.SDK_INT < 30) return null
        return withTimeoutOrNull(25_000L) {
            suspendCancellableCoroutine { cont ->
                val cs = CancellationSignal()
                cont.invokeOnCancellation { cs.cancel() }
                try {
                    lm.getCurrentLocation(provider(lm), cs, applicationContext.mainExecutor) { loc ->
                        if (cont.isActive) cont.resume(loc)
                    }
                } catch (e: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(lm: LocationManager): Location? =
        lm.allProviders.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }

    companion object {
        fun hasPermission(ctx: Context) =
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        fun hasBackground(ctx: Context) = Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
}
