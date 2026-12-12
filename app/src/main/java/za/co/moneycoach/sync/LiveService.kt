package za.co.moneycoach.sync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.sun.mail.imap.IMAPFolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import za.co.moneycoach.R
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import za.co.moneycoach.ui.Bus
import za.co.moneycoach.ui.MainActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Properties
import javax.mail.Folder
import javax.mail.Session
import javax.mail.event.MessageCountAdapter
import javax.mail.event.MessageCountEvent

/**
 * Live mode: keeps one quiet connection open to Gmail (IMAP IDLE). Gmail pushes a signal the moment
 * a new email lands; if it's from Standard Bank the app reads it straight away. Seconds, not minutes.
 */
class LiveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    @Volatile private var folder: IMAPFolder? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Store.init(this); Prefs.init(this)
        if (!Prefs.liveOn || !Prefs.isSetup) { stopSelf(); return START_NOT_STICKY }
        startForegroundNow("Watching for bank emails")
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_STICKY
    }

    private fun startForegroundNow(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, "Live bank watch", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 7, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CH).setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Money Coach is live").setContentText(text).setOngoing(true).setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN).setContentIntent(open).build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, 41, n, type)
    }

    private fun status(s: String) {
        Prefs.liveStatus = s + " · " + SimpleDateFormat("HH:mm").format(Date())
        Bus.bump()
    }

    private suspend fun run() {
        var backoff = 5_000L
        while (scope.isActive && Prefs.liveOn) {
            try {
                MailSync.run(this) // catch anything missed while offline
                val props = Properties().apply {
                    put("mail.store.protocol", "imaps"); put("mail.imaps.host", "imap.gmail.com"); put("mail.imaps.port", "993")
                    put("mail.imaps.ssl.enable", "true"); put("mail.imaps.connectiontimeout", "20000")
                }
                val store = Session.getInstance(props).getStore("imaps")
                store.connect("imap.gmail.com", Prefs.gmail, Prefs.gmailPass)
                val f = store.getFolder("INBOX") as IMAPFolder
                f.open(Folder.READ_ONLY)
                folder = f
                f.addMessageCountListener(object : MessageCountAdapter() {
                    override fun messagesAdded(e: MessageCountEvent) {
                        val fromBank = e.messages.any { m ->
                            runCatching { m.from?.any { it.toString().contains("standardbank", true) } == true }.getOrDefault(true)
                        }
                        if (fromBank) scope.launch { MailSync.run(this@LiveService) }
                    }
                })
                status("Live")
                backoff = 5_000L
                val started = System.currentTimeMillis()
                // Gmail drops idle connections after ~29 minutes; renew every 20.
                while (scope.isActive && Prefs.liveOn && f.isOpen && System.currentTimeMillis() - started < 20 * 60_000L) {
                    val renew = scope.launch { delay(9 * 60_000L); runCatching { f.doCommand { p -> p.simpleCommand("NOOP", null); null } } }
                    f.idle(true)
                    renew.cancel()
                }
                runCatching { f.close(false) }; runCatching { store.close() }
            } catch (e: Exception) {
                status("Reconnecting (${e.javaClass.simpleName})")
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(5 * 60_000L)
            }
        }
        stopSelf()
    }

    override fun onDestroy() {
        runCatching { folder?.close(false) }
        scope.cancel()
        Prefs.liveStatus = "Off"
        super.onDestroy()
    }

    companion object {
        private const val CH = "live"
        fun start(ctx: Context) {
            if (!Prefs.liveOn) return
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, LiveService::class.java)) }
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, LiveService::class.java)) }
    }
}
