package za.co.moneycoach.sync

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * When Gmail (or the Standard Bank app) shows a notification about a bank alert,
 * fetch the email straight away instead of waiting for the 15-minute sync.
 * Notification text is not stored; it only triggers a sync.
 */
class BankNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        val isMail = pkg == "com.google.android.gm" || pkg.contains("mail", true)
        val isBank = pkg.startsWith("com.sbg") || pkg.contains("standardbank", true)
        if (!isMail && !isBank) return
        val ex = sbn.notification.extras
        val text = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT)
            .joinToString(" ") { ex.getCharSequence(it)?.toString() ?: "" }
        if (isBank || text.contains("Standard Bank", true) || text.contains("MyUpdates", true)) {
            Jobs.syncNow(applicationContext)
        }
    }
}
