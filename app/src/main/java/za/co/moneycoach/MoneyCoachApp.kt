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
        if (Prefs.resortVersion < za.co.moneycoach.engine.Resort.VERSION || Prefs.salary <= 0) {
            Thread {
                runCatching {
                    // Your main account = the one your statement is for.
                    Store.allTxns().filter { it.source == "import" && it.account.length == 4 }.groupingBy { it.account }.eachCount()
                        .maxByOrNull { it.value }?.key?.let { za.co.moneycoach.parse.Importer.trackMain(it) }
                }
                runCatching { za.co.moneycoach.engine.Resort.run() }
                if (Store.hasTxns()) runCatching { za.co.moneycoach.engine.AutoSetup.run(false) }
                Prefs.resortVersion = za.co.moneycoach.engine.Resort.VERSION
                za.co.moneycoach.ui.Bus.bump()
            }.start()
        }
    }
}
