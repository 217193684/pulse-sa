package za.co.moneycoach.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.moves.MoveWorker
import za.co.moneycoach.parse.Importer
import za.co.moneycoach.sync.Jobs

/** The whole app is one web screen (Go Somewhere design) talking to the phone through Bridge. */
class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private var ready = false
    private var csvCb: String? = null
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val csvPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cb = csvCb ?: return@registerForActivityResult
        if (uri == null) { callback(cb, JSONObject().put("ok", false).put("msg", "No file chosen").toString()); return@registerForActivityResult }
        io.launch {
            val res = try {
                val type = contentResolver.getType(uri) ?: ""
                val acc = Prefs.trackedAccounts().firstOrNull() ?: ""
                val isPdf = type.contains("pdf") || uri.toString().lowercase().endsWith(".pdf") ||
                    contentResolver.openInputStream(uri)?.use { s -> ByteArray(5).also { s.read(it) }.decodeToString() == "%PDF-" } == true
                val (added, total) = if (isPdf) {
                    val text = contentResolver.openInputStream(uri)?.use { za.co.moneycoach.parse.PdfImport.text(this@MainActivity, it) } ?: ""
                    Importer.importRows(za.co.moneycoach.parse.PdfImport.rows(text, acc))
                } else {
                    val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                    Importer.import(text, acc)
                }
                JSONObject().put("ok", true).put("msg", "Imported $added of $total rows" + if (added < total) " (the rest were already in)" else "")
            } catch (e: Exception) {
                JSONObject().put("ok", false).put("msg", "Couldn't read that file: ${e.message}")
            }
            callback(cb, res.toString())
        }
    }

    private val locPerm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.any { it }) {
            Prefs.movesOn = true
            Jobs.scheduleMoves(this)
            if (Build.VERSION.SDK_INT >= 29 && !MoveWorker.hasBackground(this)) bgPerm.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
        refresh()
    }
    private val bgPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) openAppSettings()
        refresh()
    }
    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#0F4D3B")) }
        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#0F4D3B"))
        root.addView(web, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(root)

        WebView.setWebContentsDebuggingEnabled(true)
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION") databaseEnabled = true
            mediaPlaybackRequiresUserGesture = true
            textZoom = 100
        }
        val loader = WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (u.host == "appassets.androidplatform.net") return false
                // Any outside link — also from inside the Go Somewhere tab — opens in Maps/the browser, never inside the app.
                openExternal(u.toString()); return true
            }

            override fun onPageFinished(view: WebView, url: String) { ready = true }
        }
        web.webChromeClient = android.webkit.WebChromeClient()   // lets confirm()/alert() show
        web.addJavascriptInterface(Bridge(this), "MCN")
        val tab = intent?.getStringExtra("tab") ?: "money"
        web.loadUrl("https://appassets.androidplatform.net/assets/web/index.html#$tab")

        Bus.listener = { refresh() }
        za.co.moneycoach.sync.LiveService.start(this)
        // Spend alerts, bill countdowns and "could have been" nudges all need this — ask once on first open.
        if (Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED && !getSharedPreferences("mc", MODE_PRIVATE).getBoolean("asked_notif", false)) {
            getSharedPreferences("mc", MODE_PRIVATE).edit().putBoolean("asked_notif", true).apply()
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                web.evaluateJavascript("window.MC && MC.back ? MC.back() : false") { r ->
                    if (r != "true") { isEnabled = false; onBackPressedDispatcher.onBackPressed(); isEnabled = true }
                }
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("tab")?.let { js("MC.go(${JSONObject.quote(it)})") }
    }

    override fun onResume() {
        super.onResume()
        // Fresh data whenever you open the app, if the last check is older than 2 minutes.
        if (Prefs.isSetup && System.currentTimeMillis() - Prefs.lastSync > 2 * 60_000L) Jobs.syncNow(this)
        refresh()
    }

    override fun onDestroy() {
        if (Bus.listener != null) Bus.listener = null
        super.onDestroy()
    }

    fun setLive(on: Boolean) = runOnUiThread {
        if (on) {
            if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
            za.co.moneycoach.sync.LiveService.start(this)
        } else za.co.moneycoach.sync.LiveService.stop(this)
    }

    fun refresh() { if (ready) js("window.MC && MC.refresh && MC.refresh()") }

    fun js(code: String) = runOnUiThread { if (::web.isInitialized) web.evaluateJavascript(code, null) }

    fun callback(id: String, json: String) = js("MC.cb(${JSONObject.quote(id)}, $json)")

    fun openExternal(url: String) = runOnUiThread {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun pickCsv(cb: String) = runOnUiThread {
        csvCb = cb
        csvPicker.launch(arrayOf("application/pdf", "text/*", "text/csv", "text/comma-separated-values", "application/csv", "application/vnd.ms-excel", "*/*"))
    }

    private fun openAppSettings() {
        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
    }

    fun askPermission(kind: String) = runOnUiThread {
        when (kind) {
            "location" -> locPerm.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            "background" -> if (Build.VERSION.SDK_INT >= 29) bgPerm.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            "notifications" -> if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
            "battery" -> runCatching {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
            "appsettings" -> openAppSettings()
        }
    }
}
