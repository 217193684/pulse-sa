package za.co.weekquest.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** User preferences. Small, so SharedPreferences is the right home. */
object Settings {
    private lateinit var p: SharedPreferences
    private val _v = MutableStateFlow(0)
    val version: StateFlow<Int> = _v

    fun init(ctx: Context) { p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    private fun edit(f: SharedPreferences.Editor.() -> Unit) { p.edit().apply(f).apply(); _v.value++ }

    /** 0 system, 1 light, 2 dark */
    var theme: Int get() = p.getInt("theme", 0); set(v) = edit { putInt("theme", v) }
    var notificationsOn: Boolean get() = p.getBoolean("notif", true); set(v) = edit { putBoolean("notif", v) }
    var sundayOn: Boolean get() = p.getBoolean("sunday", true); set(v) = edit { putBoolean("sunday", v) }
    var sundayMinute: Int get() = p.getInt("sunday_min", 9 * 60); set(v) = edit { putInt("sunday_min", v) }
    var followUpOn: Boolean get() = p.getBoolean("followup", true); set(v) = edit { putBoolean("followup", v) }
    var followUpMinute: Int get() = p.getInt("followup_min", 18 * 60); set(v) = edit { putInt("followup_min", v) }
    var taskRemindersOn: Boolean get() = p.getBoolean("tasks", true); set(v) = edit { putBoolean("tasks", v) }
    var celebrationsOn: Boolean get() = p.getBoolean("celebrate", true); set(v) = edit { putBoolean("celebrate", v) }
    var soundsOn: Boolean get() = p.getBoolean("sounds", true); set(v) = edit { putBoolean("sounds", v) }
    var appLock: Boolean get() = p.getBoolean("lock", false); set(v) = edit { putBoolean("lock", v) }
    var defaultReminderMode: Int get() = p.getInt("def_rem", 1); set(v) = edit { putInt("def_rem", v) }
    var onboarded: Boolean get() = p.getBoolean("onboarded", false); set(v) = edit { putBoolean("onboarded", v) }
}

fun minuteLabel(m: Int): String = "%02d:%02d".format(m / 60, m % 60)
