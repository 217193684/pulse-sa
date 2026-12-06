package za.co.weekquest

import android.app.Application
import android.content.Context
import za.co.weekquest.data.Repo
import za.co.weekquest.data.Settings
import za.co.weekquest.notify.Notifier
import za.co.weekquest.notify.Reminders

class WeekQuestApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ensureInit(this)
        Reminders.rescheduleAll(this)
    }

    companion object {
        @Volatile private var ready = false
        fun ensureInit(ctx: Context) {
            if (ready) return
            synchronized(this) {
                if (ready) return
                Settings.init(ctx.applicationContext)
                Repo.init(ctx.applicationContext)
                Notifier.createChannels(ctx.applicationContext)
                ready = true
            }
        }
    }
}
