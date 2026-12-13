package za.co.moneycoach

import android.app.Application
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import za.co.moneycoach.notify.Notify
import za.co.moneycoach.sync.Jobs

class MoneyCoachApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Prefs.init(this)
        Notify.channels(this)
        Jobs.scheduleAll(this)
        if (Prefs.resortVersion < za.co.moneycoach.engine.Resort.VERSION) {
            Thread { runCatching { za.co.moneycoach.engine.Resort.run() }; Prefs.resortVersion = za.co.moneycoach.engine.Resort.VERSION }.start()
        }
    }
}
