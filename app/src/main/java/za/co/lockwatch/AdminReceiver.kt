package za.co.lockwatch

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.os.UserHandle

/** Android tells device admins about wrong pattern/PIN attempts. */
class AdminReceiver : DeviceAdminReceiver() {
    override fun onPasswordFailed(context: Context, intent: Intent, user: UserHandle) {
        Store.debug(context, "ADMIN wrong pattern/PIN attempt")
        WatchService.instance?.adminFailed()
    }

    override fun onPasswordSucceeded(context: Context, intent: Intent, user: UserHandle) {
        Store.debug(context, "ADMIN pattern/PIN succeeded after a wrong attempt")
        WatchService.instance?.adminSucceeded()
    }
}
