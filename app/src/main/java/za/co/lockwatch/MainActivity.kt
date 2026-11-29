package za.co.lockwatch

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

class MainActivity : Activity() {

    companion object {
        /** Unlocked with a fingerprint until this time. */
        private var unlockedUntil = 0L
        private var lastAutoPrompt = 0L
    }

    private val BG = 0xFF0B111C.toInt()
    private val CARD = 0xFF151E2E.toInt()
    private val TEXT = 0xFFE8ECF4.toInt()
    private val MUTED = 0xFF8B93A7.toInt()
    private val ACCENT = 0xFF3DDC97.toInt()
    private val WARN = 0xFFF5A524.toInt()

    private lateinit var root: LinearLayout
    private var onlySuspicious = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        val sv = ScrollView(this)
        sv.fitsSystemWindows = true
        sv.setBackgroundColor(BG)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(40))
        }
        sv.addView(root)
        setContentView(sv)
        Notifier.ensureChannel(this)
    }

    override fun onResume() {
        super.onResume()
        if (needsFingerprint()) showLocked() else render()
    }

    override fun onStop() {
        super.onStop()
        // Short trips to Settings during setup are fine; otherwise lock again.
        unlockedUntil = minOf(unlockedUntil, System.currentTimeMillis() + 60_000)
    }

    // ===================== fingerprint lock =====================

    private fun fingerprintReady(): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val bm = getSystemService(BiometricManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= 30) {
            bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
        }
    }

    private fun needsFingerprint(): Boolean =
        System.currentTimeMillis() > unlockedUntil && fingerprintReady()

    private fun showLocked() {
        root.removeAllViews()
        root.addView(text("LockWatch", 28f, TEXT, bold = true))
        root.addView(text("🔒 Locked", 22f, ACCENT, bold = true).also { it.setPadding(0, dp(40), 0, dp(6)) })
        root.addView(text("Only your fingerprint opens LockWatch. The pattern and PIN can't, so nobody else can see or delete what was recorded.", 14f, MUTED))
        root.addView(button("Unlock with fingerprint") { askFingerprint() })
        val now = System.currentTimeMillis()
        if (now - lastAutoPrompt > 4000) { lastAutoPrompt = now; askFingerprint() }
    }

    private fun askFingerprint() {
        if (Build.VERSION.SDK_INT < 29) { render(); return }
        val b = BiometricPrompt.Builder(this)
            .setTitle("Open LockWatch")
            .setSubtitle("Fingerprint only")
            .setNegativeButton("Cancel", mainExecutor) { _, _ -> }
        if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        try {
            b.build().authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    unlockedUntil = System.currentTimeMillis() + 5 * 60_000
                    render()
                }
            })
        } catch (e: Exception) {
            Store.debug(this, "fingerprint prompt failed: ${e.message}")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (!needsFingerprint()) render()
    }

    // ===================== screen =====================

    private fun render() {
        root.removeAllViews()
        root.addView(text("LockWatch", 28f, TEXT, bold = true))
        root.addView(text("Flags any unlock that used your pattern or PIN instead of your fingerprint.", 14f, MUTED).also {
            it.setPadding(0, dp(2), 0, dp(14))
        })
        renderSetup()
        renderSessions()
        renderFooter()
    }

    private fun renderSetup() {
        val a11y = WatchService.instance != null ||
            (Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
                .contains("$packageName/")
        val usage = WatchService.usageAllowed(this)
        val notif = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val camera = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val dpm = getSystemService(DevicePolicyManager::class.java)
        val adminCn = ComponentName(this, AdminReceiver::class.java)
        val admin = dpm?.isAdminActive(adminCn) == true
        val battery = getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true

        val allOn = a11y && usage && notif && camera && admin && battery
        val card = card()
        if (allOn) {
            card.addView(text("✅ Protection is ON", 17f, ACCENT, bold = true))
            card.addView(text("Watching the lock screen. Use your fingerprint as normal.", 13f, MUTED))
            root.addView(card)
            return
        }
        card.addView(text("Set up (once)", 17f, TEXT, bold = true))
        card.addView(text("Turn on each item below. Only the first one is required.", 13f, MUTED).also {
            it.setPadding(0, 0, 0, dp(6))
        })

        step(card, a11y, "1. Lock-screen watcher (required)",
            "Settings → Accessibility → Installed apps → LockWatch → On.\n" +
                "If it's greyed out: Settings → Apps → LockWatch → ⋮ (top right) → Allow restricted settings, then try again.",
            "Open Accessibility") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        step(card, usage, "2. App history",
            "Shows which apps were opened after a pattern unlock. Find LockWatch and allow it.",
            "Open Usage access") {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        step(card, notif, "3. Alerts", "So you get warned on your next fingerprint unlock.", "Allow alerts") {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        step(card, camera, "4. Intruder photo",
            "Takes a front-camera photo after a pattern unlock or a wrong attempt. (Android shows a green camera dot for a moment.)",
            "Allow camera") {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 2)
        }
        step(card, admin, "5. Wrong-attempt alerts",
            "Lets Android tell LockWatch about wrong pattern/PIN tries. (To uninstall LockWatch later, switch this off first.)",
            "Turn on") {
            startActivity(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminCn)
                putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Notice wrong pattern/PIN attempts on your phone.")
            })
        }
        step(card, battery, "6. Keep running",
            "Stops Samsung from putting LockWatch to sleep. Choose Allow.",
            "Allow") {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
        root.addView(card)
    }

    private fun step(parent: LinearLayout, done: Boolean, title: String, desc: String, action: String, onClick: () -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(4))
        }
        box.addView(text((if (done) "✅ " else "⚠️ ") + title, 15f, if (done) ACCENT else WARN, bold = true))
        if (!done) {
            box.addView(text(desc, 13f, MUTED))
            box.addView(button(action, onClick))
        }
        parent.addView(box)
    }

    private fun renderSessions() {
        val all = Store.all(this)
        val unread = all.count { Fmt.flagged(it.optString("verdict")) && !it.optBoolean("reviewed") }

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(18), 0, dp(6))
        }
        head.addView(text(if (onlySuspicious) "Suspicious unlocks" else "All unlocks", 18f, TEXT, bold = true).also {
            it.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(button(if (onlySuspicious) "Show all" else "Suspicious only") {
            onlySuspicious = !onlySuspicious; render()
        })
        root.addView(head)

        if (unread > 0) {
            root.addView(text("$unread to check — tap one to see what happened.", 13f, WARN).also {
                it.setPadding(0, 0, 0, dp(6))
            })
        }

        val list = if (onlySuspicious) all.filter { Fmt.flagged(it.optString("verdict")) } else all
        if (list.isEmpty()) {
            val c = card()
            c.addView(text(if (onlySuspicious) "Nothing suspicious so far 👍" else "No unlocks recorded yet.", 15f, TEXT))
            c.addView(text("Lock your phone and unlock it to test. Tap \"How to test\" below.", 13f, MUTED))
            root.addView(c)
            return
        }
        for (s in list.take(120)) root.addView(sessionCard(s))
    }

    private fun sessionCard(s: JSONObject): View {
        val v = s.optString("verdict")
        val reviewed = s.optBoolean("reviewed")
        val c = card()
        val start = s.optLong("unlockAt")
        val end = s.optLong("lockAt")

        c.addView(text(Fmt.label(v) + if (reviewed) "  · marked as you" else "", 15f,
            if (reviewed) MUTED else Fmt.color(v), bold = true))

        val whenTxt = when {
            Fmt.moment(v) -> Fmt.dayTime(start)
            end > 0 -> "${Fmt.dayTime(start)} → ${Fmt.time(end)}  (${Fmt.dur(end - start)})"
            else -> "${Fmt.dayTime(start)} → still unlocked"
        }
        c.addView(text(whenTxt, 13f, TEXT))

        val apps = Fmt.apps(s.optJSONArray("apps"))
        if (apps.isNotBlank()) c.addView(text("Apps: $apps", 13f, MUTED))
        val ev = s.optJSONArray("evidence")
        if (ev != null && ev.length() > 0 && v != "YOU") c.addView(text("Why: " + ev.optString(0), 12f, MUTED))
        val screens = s.optJSONArray("screens")?.length() ?: 0
        if (screens > 0) c.addView(text("$screens screens recorded — tap for the full list", 12f, MUTED))

        val photos = s.optJSONArray("photos")
        if (photos != null && photos.length() > 0) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0) }
            for (i in 0 until minOf(photos.length(), 4)) {
                val bm = loadImage(photos.getString(i), dp(80)) ?: continue
                row.addView(ImageView(this).apply {
                    setImageBitmap(bm)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = LinearLayout.LayoutParams(dp(72), dp(96)).apply { marginEnd = dp(6) }
                })
            }
            c.addView(row)
        }
        c.setOnClickListener { showDetails(s) }
        return c
    }

    private fun showDetails(s: JSONObject) {
        val v = s.optString("verdict")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val start = s.optLong("unlockAt")
        val end = s.optLong("lockAt")
        box.addView(text(Fmt.dayTime(start) + if (end > 0 && !Fmt.moment(v)) " → ${Fmt.time(end)}" else "", 14f, TEXT, bold = true))
        val delay = s.optLong("delay", -1)
        if (delay >= 0 && !Fmt.moment(v)) box.addView(text("Unlocked ${Fmt.dur(delay)} after the screen turned on", 12f, MUTED))

        val photos = s.optJSONArray("photos")
        if (photos != null) for (i in 0 until photos.length()) {
            val bm = loadImage(photos.getString(i), dp(300)) ?: continue
            box.addView(ImageView(this).apply {
                setImageBitmap(bm)
                adjustViewBounds = true
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(8) }
            })
        }

        val ev = s.optJSONArray("evidence")
        if (ev != null && ev.length() > 0) {
            box.addView(section("Why it was flagged"))
            for (i in 0 until ev.length()) box.addView(text("• " + ev.getString(i), 13f, TEXT))
        }

        val apps = s.optJSONArray("apps")
        if (apps != null && apps.length() > 0) {
            box.addView(section("Apps opened"))
            for (i in 0 until apps.length()) {
                val a = apps.getJSONObject(i)
                box.addView(text("• ${a.optString("label")} — ${Fmt.dur(a.optLong("ms"))}", 13f, TEXT))
            }
        }

        val screens = s.optJSONArray("screens")
        if (screens != null && screens.length() > 0) {
            box.addView(section("Screen by screen"))
            for (i in 0 until screens.length()) {
                val x = screens.getJSONObject(i)
                val title = x.optString("title").ifBlank { x.optString("cls") }
                box.addView(text("${Fmt.clock(x.optLong("t"))}  ${x.optString("app")} — $title", 12f, TEXT))
            }
        }

        val sv = ScrollView(this)
        sv.addView(box)
        val d = AlertDialog.Builder(this)
            .setTitle(Fmt.label(v))
            .setView(sv)
            .setNegativeButton("Close", null)
            .setNeutralButton("Delete") { _, _ -> Store.delete(this, s.getLong("id")); render() }
        if (Fmt.flagged(v) && !s.optBoolean("reviewed")) {
            d.setPositiveButton("That was me") { _, _ ->
                s.put("reviewed", true); s.put("notified", true); Store.upsert(this, s); render()
            }
        }
        d.show()
    }

    private fun renderFooter() {
        root.addView(section("More"))
        root.addView(button("How to test") {
            AlertDialog.Builder(this)
                .setTitle("How to test")
                .setMessage(
                    "1. Lock the phone, wait 10 seconds, unlock with your FINGERPRINT.\n" +
                        "   → Should show 🟢 You (tap \"Show all\").\n\n" +
                        "2. Lock it again, swipe up and unlock with your PATTERN. Open WhatsApp for a few seconds, then lock.\n" +
                        "   → Should show 🔴 with the apps you opened.\n\n" +
                        "3. Unlock with your fingerprint → you should get an alert.\n\n" +
                        "4. Draw a WRONG pattern once → should show ⛔ with a photo.\n\n" +
                        "If the pattern unlock shows 🟢 or 🟠, open \"Lock-screen debug log\", tap Copy and send it to Claude so the detection can be tuned for your S22+."
                )
                .setPositiveButton("OK", null)
                .show()
        })
        root.addView(button("Lock-screen debug log") { showDebug() })
        root.addView(button("Clear history") {
            AlertDialog.Builder(this)
                .setMessage("Delete all recorded unlocks and photos?")
                .setPositiveButton("Delete") { _, _ -> Store.clear(this); render() }
                .setNegativeButton("Cancel", null)
                .show()
        })
        root.addView(text("Everything stays on this phone. Nothing is uploaded.", 12f, MUTED).also {
            it.setPadding(0, dp(12), 0, 0)
        })
    }

    private fun showDebug() {
        val log = Store.debugTail(this, 30_000)
        val tv = text(log, 10f, TEXT).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        val sv = ScrollView(this)
        sv.addView(tv)
        sv.post { sv.fullScroll(View.FOCUS_DOWN) }
        AlertDialog.Builder(this)
            .setTitle("Lock-screen debug log")
            .setView(sv)
            .setPositiveButton("Copy") { _, _ ->
                getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("LockWatch log", log))
                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Clear") { _, _ -> Store.clearDebug(this) }
            .setNegativeButton("Close", null)
            .show()
    }

    // ===================== helpers =====================

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(0f, 1.15f)
        }

    private fun section(s: String): TextView = text(s, 15f, TEXT, bold = true).also {
        it.setPadding(0, dp(14), 0, dp(4))
    }

    private fun button(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { onClick() }
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(CARD)
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) }
    }

    private fun loadImage(path: String, target: Int): Bitmap? {
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, o)
            if (o.outWidth <= 0) return null
            var sample = 1
            while (o.outWidth / (sample * 2) >= target && o.outHeight / (sample * 2) >= target) sample *= 2
            val bm = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val deg = when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
            if (deg == 0) bm else Bitmap.createBitmap(bm, 0, 0, bm.width, bm.height, Matrix().apply { postRotate(deg.toFloat()) }, true)
        } catch (e: Exception) {
            null
        }
    }
}
