@file:OptIn(ExperimentalMaterial3Api::class)

package za.co.moneycoach.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.sync.Jobs
import za.co.moneycoach.sync.MailSync

class MainActivity : ComponentActivity() {
    private val tab = mutableStateOf("money")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        intent?.getStringExtra("tab")?.let { tab.value = it }
        setContent { McTheme { AppShell(tab) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("tab")?.let { tab.value = it }
    }

    override fun onResume() {
        super.onResume()
        // Fresh data whenever you open the app, if the last check is older than 2 minutes.
        if (Prefs.isSetup && System.currentTimeMillis() - Prefs.lastSync > 2 * 60_000L) Jobs.syncNow(this)
        Bus.bump()
    }
}

private data class Tab(val key: String, val label: String, val icon: ImageVector)
private val tabs = listOf(
    Tab("money", "Money", Icons.Filled.AccountBalanceWallet),
    Tab("life", "Life", Icons.Filled.Flight),
    Tab("pitch", "Pitches", Icons.Filled.Lightbulb),
    Tab("week", "Week", Icons.Filled.CalendarMonth),
)

@Composable
private fun AppShell(tab: MutableState<String>) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var settings by remember { mutableStateOf(!Prefs.isSetup) }
    var syncing by remember { mutableStateOf(false) }
    @Suppress("UNUSED_VARIABLE") val tick by Bus.tick.collectAsState() // re-check setup state after paste / sync

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    BackHandler(enabled = settings && Prefs.isSetup) { settings = false }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            TopAppBar(
                title = { Text(if (settings) "Settings" else tabs.first { it.key == tab.value }.label, style = MaterialTheme.typography.headlineSmall) },
                navigationIcon = {
                    if (settings && Prefs.isSetup) IconButton(onClick = { settings = false }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
                actions = {
                    if (!settings) {
                        IconButton(enabled = !syncing, onClick = {
                            syncing = true
                            scope.launch {
                                val r = MailSync.run(ctx)
                                syncing = false
                                snack.showSnackbar(r.message)
                            }
                        }) {
                            if (syncing) CircularProgressIndicator(Modifier.padding(10.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Filled.Refresh, "Sync bank emails")
                        }
                        IconButton(onClick = { settings = true }) { Icon(Icons.Filled.Settings, "Settings") }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            if (!settings) NavigationBar {
                for (t in tabs) NavigationBarItem(
                    selected = tab.value == t.key, onClick = { tab.value = t.key },
                    icon = { Icon(t.icon, t.label) }, label = { Text(t.label) },
                )
            }
        },
    ) { pad ->
        val m = Modifier.padding(pad)
        if (settings) SettingsScreen(m)
        else when (tab.value) {
            "life" -> LifeScreen(m)
            "pitch" -> PitchScreen(m)
            "week" -> WeekScreen(m) { settings = true }
            else -> MoneyScreen(m)
        }
    }
}
