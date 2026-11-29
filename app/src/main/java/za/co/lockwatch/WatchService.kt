package za.co.lockwatch

import android.accessibilityservice.AccessibilityService
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject

/**
 * Watches the lock screen. Each unlock is classified:
 *  - YOU      : no sign of the pattern/PIN being used (fingerprint)
 *  - PATTERN  : the pattern/PIN was drawn or typed and the phone unlocked
 *  - POSSIBLE : the pattern screen was open for a while before the unlock
 *  - FAILED   : wrong pattern/PIN attempts
 * After a PATTERN/POSSIBLE unlock it records every screen/app opened until the phone locks again.
 */
class WatchService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: WatchService? = null

        private val ENTRY = Regex(
            "pattern (started|completed|cleared|entered|detected|drawn)|" +
                "(cell|dot|point)\\s*\\d*\\s*(added|selected|connected)"
        )
        private val BOUNCER = Regex(
            "draw (your |an |the )?(unlock )?pattern|enter (your )?(pin|password)|confirm (your )?pattern"
        )
        private val WRONG = Regex("(wrong|incorrect) (pattern|pin|password)|try again in \\d")
        private val DIGIT = Regex("^\\d(\\s.*)?$")

        fun usageAllowed(c: Context): Boolean {
            val ops = c.getSystemService(AppOpsManager::class.java) ?: return false
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
            } else {
                @Suppress("DEPRECATION")
                ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
            }
            return mode == AppOpsManager.MODE_ALLOWED
        }
    }

    private var km: KeyguardManager? = null
    private var pm: PowerManager? = null
    private val main = Handler(Looper.getMainLooper())

    // ---- evidence gathered during one locked period ----
    private var screenOnAt = 0L
    private var bouncerSeenAt = 0L
    private var bouncerHow = ""
    private var lastScan = 0L
    private val entryEv = ArrayList<String>()
    private val wrongEv = ArrayList<String>()
    private var lastEntryAt = 0L
    private var lastWrongAt = 0L
    private var patternChanges = 0
    private var pinClicks = 0
    private var adminFails = 0
    private var textFails = 0
    private var credentialOk = false
    private var lastPhotoAt = 0L
    private val pendingPhotos = ArrayList<String>()
    private var lastLogLine = ""

    // ---- the current unlocked session ----
    private var current: JSONObject? = null
    private var lastRecord: JSONObject? = null
    private var lastFailedRecord: JSONObject? = null
    private var heavy = false
    private var lastScreenKey = ""
    private var unsaved = 0

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_ON -> onScreenOn()
                Intent.ACTION_SCREEN_OFF -> onScreenOff()
                Intent.ACTION_USER_PRESENT -> onUnlocked()
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        km = getSystemService(KeyguardManager::class.java)
        pm = getSystemService(PowerManager::class.java)
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
        else registerReceiver(receiver, f)
        Notifier.ensureChannel(this)

        // Note restarts: after a restart Android forces the pattern once, which can't be checked.
        val boot = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)
        val p = Store.prefs(this)
        val last = p.getInt("boot", -1)
        if (last != -1 && boot != -1 && boot != last) {
            val now = System.currentTimeMillis()
            val s = Store.newSession(now, "REBOOT").put("lockAt", now)
            s.getJSONArray("evidence").put(
                "The phone was restarted. After a restart Android always asks for the pattern once, so that unlock can't be checked."
            )
            Store.upsert(this, s)
        }
        p.edit().putInt("boot", boot).apply()
        Store.debug(this, "watcher started")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown(); return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown(); super.onDestroy()
    }

    private fun shutdown() {
        if (instance == null) return
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
        try { Store.tamper(this, "The lock-screen watcher was switched off in Settings") } catch (_: Exception) {}
        try { closeSession() } catch (_: Exception) {}
        instance = null
    }

    override fun onInterrupt() {}

    // ================= screen events =================

    private fun onScreenOn() {
        val now = System.currentTimeMillis()
        screenOnAt = now
        val locked = km?.isKeyguardLocked ?: true
        // Screen came back on before the phone actually locked: continue the same session.
        if (current == null && !locked) {
            val last = lastRecord
            if (last != null && last.optString("verdict") != "FAILED" && last.optString("verdict") != "REBOOT" &&
                now - last.optLong("lockAt") < 10 * 60_000L
            ) {
                last.put("lockAt", 0L)
                current = last
                heavy = Fmt.flagged(last.optString("verdict"))
            }
        }
    }

    private fun onScreenOff() {
        val now = System.currentTimeMillis()
        if (current != null) {
            closeSession()
        } else if (adminFails > 0 || textFails > 0) {
            // Someone tried and gave up.
            saveFailedRecord(now)
        }
        resetCycle()
    }

    private fun onUnlocked() {
        val now = System.currentTimeMillis()
        if (current != null) closeSession()

        val usedCredential = credentialOk ||
            (lastEntryAt > 0 && lastEntryAt > lastWrongAt + 300) ||
            pinClicks >= 3
        val failedCount = maxOf(adminFails, textFails)

        // Wrong attempts followed by a fingerprint unlock: log the attempts separately.
        if (failedCount > 0 && !usedCredential) saveFailedRecord(now - 1)

        val ev = ArrayList<String>()
        var verdict = "YOU"
        if (usedCredential) {
            verdict = "PATTERN"
            if (credentialOk) ev.add("Android confirmed the pattern/PIN was used after a wrong attempt")
            ev.addAll(entryEv)
            if (pinClicks >= 3) ev.add("PIN keys were pressed on the lock screen ($pinClicks)")
            ev.addAll(wrongEv)
        } else if (failedCount == 0 && patternChanges >= 4) {
            verdict = "POSSIBLE"
            ev.add("The pattern grid reacted to touches ($patternChanges times)")
        } else if (failedCount == 0 && bouncerSeenAt > 0 && now - bouncerSeenAt >= 1500) {
            verdict = "POSSIBLE"
            ev.add("The pattern screen was open for ${Fmt.dur(now - bouncerSeenAt)} before unlocking")
        }

        val s = Store.newSession(now, verdict)
        s.put("delay", if (screenOnAt > 0) now - screenOnAt else -1L)
        if (verdict == "PATTERN") s.put("failed", failedCount)
        val evArr = s.getJSONArray("evidence")
        for (e in ev) evArr.put(e)
        if (verdict != "YOU") for (p in pendingPhotos) s.getJSONArray("photos").put(p)
        pendingPhotos.clear()

        current = s
        lastRecord = s
        heavy = verdict != "YOU"
        lastScreenKey = ""
        unsaved = 0
        Store.upsert(this, s)

        Store.debug(
            this,
            "UNLOCK verdict=$verdict entry=${entryEv.size} wrong=$failedCount patternChanges=$patternChanges " +
                "pin=$pinClicks bouncer=${if (bouncerSeenAt > 0) Fmt.dur(now - bouncerSeenAt) + " via " + bouncerHow else "no"} " +
                "screenOn→unlock=${if (screenOnAt > 0) Fmt.dur(now - screenOnAt) else "?"}"
        )

        if (verdict != "YOU") {
            // Give them a second to look at the screen, then take the photo.
            main.postDelayed({ takePhoto(force = true) }, 1500)
        }
        if (verdict == "YOU") main.postDelayed({ alertPending() }, 1000)
        resetCycle()
    }

    private fun resetCycle() {
        bouncerSeenAt = 0L; bouncerHow = ""
        entryEv.clear(); wrongEv.clear()
        lastEntryAt = 0L; lastWrongAt = 0L
        patternChanges = 0; pinClicks = 0
        adminFails = 0; textFails = 0
        credentialOk = false
    }

    private fun saveFailedRecord(at: Long) {
        val s = Store.newSession(at, "FAILED").put("lockAt", at)
        val count = maxOf(adminFails, textFails, 1)
        s.put("failed", count)
        val ev = s.getJSONArray("evidence")
        ev.put("$count wrong pattern/PIN attempt${if (count > 1) "s" else ""}")
        for (w in wrongEv) ev.put(w)
        for (p in pendingPhotos) s.getJSONArray("photos").put(p)
        pendingPhotos.clear()
        Store.upsert(this, s)
        lastFailedRecord = s
        Store.debug(this, "FAILED record saved ($count)")
    }

    private fun closeSession() {
        val s = current ?: return
        val end = System.currentTimeMillis()
        s.put("lockAt", end)
        s.put("apps", appsBetween(s.getLong("unlockAt"), end))
        Store.upsert(this, s)
        lastRecord = s
        current = null
        heavy = false
        lastScreenKey = ""
    }

    // ================= accessibility events =================

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null) return
        val pkg = e.packageName?.toString() ?: ""
        val locked = km?.isKeyguardLocked ?: false
        try {
            if (locked) inspectLockScreen(e, pkg)
            else if (heavy && current != null && e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
                recordScreen(e, pkg)
        } catch (ex: Exception) {
            Store.debug(this, "error: ${ex.message}")
        }
    }

    private fun inspectLockScreen(e: AccessibilityEvent, pkg: String) {
        val now = System.currentTimeMillis()
        val t = e.eventType
        val cls = (e.className ?: "").toString()
        val lcls = cls.lowercase()
        val text = if (e.isPassword) "" else
            (e.text.joinToString(" ") + " " + (e.contentDescription ?: "")).trim()
        val low = text.lowercase()

        val line = "${AccessibilityEvent.eventTypeToString(t)} ${pkg.substringAfterLast('.')} " +
            "${cls.substringAfterLast('.')} \"${text.take(70)}\""
        if (line != lastLogLine) { lastLogLine = line; Store.debug(this, line) }

        if (ENTRY.containsMatchIn(low)) entry(now, "Lock screen said \"${text.take(50)}\"")
        if (WRONG.containsMatchIn(low)) wrong(now, "Lock screen showed \"${text.take(50)}\"", admin = false)

        if (lcls.contains("patternview")) {
            bouncer(now, "class $cls")
            if (t == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
                t == AccessibilityEvent.TYPE_VIEW_SELECTED ||
                t == AccessibilityEvent.TYPE_VIEW_HOVER_ENTER
            ) patternChanges++
        }
        if (lcls.contains("pinview") || lcls.contains("passwordview") || BOUNCER.containsMatchIn(low)) {
            bouncer(now, "text/class")
        }
        if (t == AccessibilityEvent.TYPE_VIEW_CLICKED && pkg.contains("systemui") && DIGIT.matches(text)) {
            pinClicks++
            if (pinClicks >= 3) entry(now, "PIN keys pressed on the lock screen")
        }
        if ((t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || t == AccessibilityEvent.TYPE_WINDOWS_CHANGED) &&
            now - lastScan > 400
        ) {
            lastScan = now
            scanWindows(now)
        }
    }

    private fun scanWindows(now: Long) {
        try {
            for (w in windows) {
                val root = w.root ?: continue
                val hit = findBouncer(root, 0)
                if (hit != null) { bouncer(now, hit); return }
            }
        } catch (_: Exception) {}
    }

    private fun findBouncer(n: AccessibilityNodeInfo, depth: Int): String? {
        if (depth > 30) return null
        val id = (n.viewIdResourceName ?: "").lowercase()
        val c = (n.className ?: "").toString().lowercase()
        if (n.isVisibleToUser && (
                c.contains("patternview") || id.contains("pattern") ||
                    c.contains("pinview") || id.contains("pinentry") || id.contains("pin_view") ||
                    id.contains("passwordentry")
                )
        ) return "node ${n.viewIdResourceName ?: n.className}"
        for (i in 0 until n.childCount) {
            val ch = n.getChild(i) ?: continue
            val r = findBouncer(ch, depth + 1)
            if (r != null) return r
        }
        return null
    }

    private fun bouncer(now: Long, how: String) {
        if (bouncerSeenAt == 0L) {
            bouncerSeenAt = now
            bouncerHow = how
            Store.debug(this, "pattern/PIN screen visible ($how)")
        }
    }

    private fun entry(now: Long, msg: String) {
        lastEntryAt = now
        if (!entryEv.contains(msg) && entryEv.size < 6) entryEv.add(msg)
    }

    private fun wrong(now: Long, msg: String, admin: Boolean) {
        if (!admin && now - lastWrongAt > 1500) textFails++
        lastWrongAt = now
        pinClicks = 0
        if (!wrongEv.contains(msg) && wrongEv.size < 8) wrongEv.add(msg)
        takePhoto(force = false)
    }

    fun adminFailed() {
        adminFails++
        wrong(System.currentTimeMillis(), "Wrong pattern/PIN entered (attempt $adminFails)", admin = true)
    }

    fun adminSucceeded() {
        credentialOk = true
        lastEntryAt = System.currentTimeMillis()
    }

    // ================= heavy recording =================

    private fun recordScreen(e: AccessibilityEvent, pkg: String) {
        val s = current ?: return
        if (e.isPassword) return
        var title = e.text.joinToString(" ").trim().take(80)
        if (pkg == packageName) {
            val cls = (e.className ?: "").toString()
            if (cls.contains("PhotoActivity") || !cls.contains("MainActivity")) return
            title = "⚠️ Opened LockWatch"
            val ev = s.getJSONArray("evidence")
            var has = false
            for (i in 0 until ev.length()) if (ev.optString(i).startsWith("They opened LockWatch")) has = true
            if (!has) ev.put("They opened LockWatch (it stays locked without your fingerprint)")
        }
        if (pkg == "com.android.systemui" && title.isBlank()) return
        val key = "$pkg|$title"
        if (key == lastScreenKey) return
        lastScreenKey = key
        val screens = s.getJSONArray("screens")
        if (screens.length() >= 400) return
        screens.put(
            JSONObject()
                .put("t", System.currentTimeMillis())
                .put("pkg", pkg)
                .put("app", appLabel(pkg))
                .put("title", title)
                .put("cls", (e.className ?: "").toString().substringAfterLast('.'))
        )
        if (++unsaved >= 5) { unsaved = 0; Store.upsert(this, s) }
    }

    // ================= photos =================

    private fun takePhoto(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastPhotoAt < 20_000) return
        lastPhotoAt = now
        main.postDelayed({ PhotoActivity.launch(this) }, if (force) 0 else 300)
    }

    /** Called by PhotoActivity on the main thread once a photo is saved. */
    fun onPhoto(path: String) {
        val now = System.currentTimeMillis()
        val locked = km?.isKeyguardLocked ?: false
        val interactive = pm?.isInteractive ?: true
        val c = current
        val failedRec = lastFailedRecord
        when {
            c != null && !locked -> {
                c.getJSONArray("photos").put(path); Store.upsert(this, c)
            }
            failedRec != null && !interactive && now - failedRec.optLong("lockAt") < 30_000 -> {
                failedRec.getJSONArray("photos").put(path); Store.upsert(this, failedRec)
            }
            else -> pendingPhotos.add(path)
        }
        Store.debug(this, "photo saved")
    }

    // ================= alerts =================

    private fun alertPending() {
        val all = Store.load(this)
        val hits = ArrayList<JSONObject>()
        for (i in 0 until all.length()) {
            val s = all.getJSONObject(i)
            if (Fmt.flagged(s.optString("verdict")) && !s.optBoolean("notified") &&
                !s.optBoolean("reviewed") && s.optLong("lockAt") > 0
            ) hits.add(s)
        }
        if (hits.isEmpty()) return
        for (s in hits) s.put("notified", true)
        Store.save(this, all)

        val title = when {
            hits.any { it.optString("verdict") == "PATTERN" } -> "⚠️ Someone unlocked your phone with the pattern"
            hits.any { it.optString("verdict") == "FAILED" } -> "⚠️ Someone tried to unlock your phone"
            hits.any { it.optString("verdict") == "TAMPER" } -> "⚠️ LockWatch was switched off"
            else -> "Check: an unlock that may not have been you"
        }
        val lines = hits.takeLast(4).reversed().map { s ->
            val v = s.optString("verdict")
            val what = when (v) {
                "FAILED" -> "${s.optInt("failed")} wrong attempt(s)"
                "TAMPER" -> s.optJSONArray("evidence")?.optString(0) ?: "switched off"
                else -> Fmt.apps(s.optJSONArray("apps"), 3).ifBlank { "no apps opened" } +
                    " (${Fmt.dur(s.optLong("lockAt") - s.optLong("unlockAt"))})"
            }
            "${Fmt.time(s.optLong("unlockAt"))} · $what"
        }
        Notifier.alert(this, title, lines.joinToString("\n") + "\nTap to see details.")
    }

    // ================= usage history =================

    private fun appsBetween(start: Long, end: Long): JSONArray {
        val out = JSONArray()
        if (!usageAllowed(this)) return out
        val usm = getSystemService(UsageStatsManager::class.java) ?: return out
        val totals = LinkedHashMap<String, Long>()
        try {
            val events = usm.queryEvents(start - 1500, end + 500)
            val e = UsageEvents.Event()
            var curPkg: String? = null
            var curStart = 0L
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                when (e.eventType) {
                    1 -> { // resumed / moved to foreground
                        val cp = curPkg
                        if (cp != null) totals[cp] = (totals[cp] ?: 0L) + (e.timeStamp - curStart).coerceAtLeast(0)
                        curPkg = e.packageName
                        curStart = maxOf(e.timeStamp, start)
                        if (!totals.containsKey(e.packageName)) totals[e.packageName] = 0L
                    }
                    2 -> { // paused / moved to background
                        val cp = curPkg
                        if (cp != null && e.packageName == cp) {
                            totals[cp] = (totals[cp] ?: 0L) + (e.timeStamp - curStart).coerceAtLeast(0)
                            curPkg = null
                        }
                    }
                }
            }
            val cp = curPkg
            if (cp != null) totals[cp] = (totals[cp] ?: 0L) + (end - curStart).coerceAtLeast(0)
        } catch (ex: Exception) {
            Store.debug(this, "usage error: ${ex.message}")
        }
        for ((p, ms) in totals) {
            if (p == packageName) continue
            out.put(JSONObject().put("pkg", p).put("label", appLabel(p)).put("ms", ms))
        }
        return out
    }

    private val labels = HashMap<String, String>()

    private fun appLabel(pkg: String): String = labels.getOrPut(pkg) {
        try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg.substringAfterLast('.')
        }
    }
}
