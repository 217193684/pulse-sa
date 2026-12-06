package za.co.weekquest.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.flow.MutableStateFlow
import za.co.weekquest.WeekQuestApp
import za.co.weekquest.data.Settings
import za.co.weekquest.data.Weeks
import za.co.weekquest.notify.Reminders

class MainActivity : FragmentActivity() {

    private var unlocked by mutableStateOf(false)
    private var backgroundedAt = 0L
    private val pendingGoal = MutableStateFlow<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WeekQuestApp.ensureInit(this)
        enableEdgeToEdge()
        unlocked = !Settings.appLock || savedInstanceState?.getBoolean("unlocked") == true
        readIntent(intent)
        setContent {
            Settings.version.collectAsState().value // recompose on settings change
            WeekQuestTheme(Settings.theme) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (!unlocked) LockScreen { authenticate() }
                    else {
                        NotificationPermission()
                        AppNav(pendingGoal)
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("unlocked", unlocked)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readIntent(intent)
    }

    private fun readIntent(i: Intent?) {
        val id = i?.getLongExtra("goalId", 0L) ?: 0L
        if (id > 0) pendingGoal.value = id
    }

    override fun onStop() {
        super.onStop()
        backgroundedAt = SystemClock.elapsedRealtime()
    }

    override fun onStart() {
        super.onStart()
        // Lock again after two minutes away (long enough for a camera trip).
        if (Settings.appLock && backgroundedAt > 0 && SystemClock.elapsedRealtime() - backgroundedAt > 120_000) unlocked = false
        Reminders.scheduleSunday(this)
    }

    override fun onResume() {
        super.onResume()
        if (!unlocked) authenticate()
    }

    private var prompting = false
    private fun authenticate() {
        if (prompting) return
        val auth = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (BiometricManager.from(this).canAuthenticate(auth) != BiometricManager.BIOMETRIC_SUCCESS) {
            unlocked = true; return // no lock set up on the phone: never lock the user out
        }
        prompting = true
        val prompt = BiometricPrompt(this, androidx.core.content.ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { prompting = false; unlocked = true }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { prompting = false }
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder().setTitle("Unlock WeekQuest").setSubtitle("Your memories are private")
                .setAllowedAuthenticators(auth).build()
        )
    }
}

@Composable
private fun LockScreen(onUnlock: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("🔐", fontSize = 56.sp)
        Gap(12)
        Text("WeekQuest is locked", style = MaterialTheme.typography.headlineSmall)
        Gap(20)
        Button(onClick = onUnlock) { Text("Unlock") }
    }
}

@Composable
private fun NotificationPermission() {
    if (Build.VERSION.SDK_INT < 33) return
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("week", "Week", Icons.Filled.Home),
    Tab("scrapbook", "Scrapbook", Icons.Filled.AutoStories),
    Tab("stats", "Stats", Icons.Filled.BarChart),
    Tab("trophies", "Trophies", Icons.Filled.EmojiEvents),
    Tab("more", "More", Icons.Filled.MoreHoriz),
)

fun NavHostController.openGoal(id: Long) = navigate("goal/$id")
fun NavHostController.editGoal(id: Long, week: String = Weeks.current()) = navigate("edit/$id/$week")

@Composable
private fun AppNav(pendingGoal: MutableStateFlow<Long?>) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val pg by pendingGoal.collectAsState()
    LaunchedEffect(pg) { pg?.let { nav.openGoal(it); pendingGoal.value = null } }

    Scaffold(
        bottomBar = {
            if (tabs.any { it.route == route }) NavigationBar {
                tabs.forEach { t ->
                    NavigationBarItem(
                        selected = route == t.route,
                        onClick = {
                            nav.navigate(t.route) {
                                popUpTo("week") { saveState = true }
                                launchSingleTop = true; restoreState = true
                            }
                        },
                        icon = { Icon(t.icon, t.label) },
                        label = { Text(t.label) },
                    )
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad)) {
            NavHost(nav, startDestination = "week") {
                composable("week") { WeekScreen(nav) }
                composable("scrapbook") { ScrapbookScreen(nav) }
                composable("stats") { StatsScreen() }
                composable("trophies") { TrophyScreen() }
                composable("more") { MoreScreen(nav) }
                composable("goal/{id}", listOf(navArgument("id") { type = NavType.LongType })) {
                    GoalScreen(nav, it.arguments?.getLong("id") ?: 0)
                }
                composable("edit/{id}/{week}", listOf(navArgument("id") { type = NavType.LongType }, navArgument("week") { type = NavType.StringType })) {
                    EditGoalScreen(nav, it.arguments?.getLong("id") ?: 0, it.arguments?.getString("week") ?: Weeks.current())
                }
                composable("journal") { JournalScreen(nav) }
                composable("settings") { SettingsScreen(nav) }
                composable("categories") { CategoriesScreen(nav) }
            }
        }
    }
}
