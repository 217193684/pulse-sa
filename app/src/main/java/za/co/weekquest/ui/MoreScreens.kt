package za.co.weekquest.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import za.co.weekquest.data.Backup
import za.co.weekquest.data.JournalEntry
import za.co.weekquest.data.Repo
import za.co.weekquest.data.Settings
import za.co.weekquest.data.minuteLabel
import za.co.weekquest.data.toLocalDateTime
import za.co.weekquest.engine.Game
import za.co.weekquest.notify.Reminders
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
private fun ScreenHeader(nav: NavHostController?, eyebrow: String, title: String) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (nav != null) IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        Column(Modifier.padding(start = if (nav == null) 0.dp else 4.dp)) {
            Text(eyebrow, style = Eyebrow, color = MaterialTheme.colorScheme.secondary)
            Text(title, style = MaterialTheme.typography.headlineMedium)
        }
    }
}

@Composable
private fun NavRow(emoji: String, title: String, sub: String, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).clickable { onClick() }, shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(emoji, fontSize = 24.sp); RowGap(14)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PlannedRow(emoji: String, title: String, phase: String, sub: String) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 5.dp), shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(emoji, fontSize = 24.sp); RowGap(14)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Pill(phase, MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
fun MoreScreen(nav: NavHostController) {
    val journalCount = rememberData { Repo.journal().size }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Gap(8)
        ScreenHeader(null, "WEEKQUEST", "More")
        NavRow("📔", "Journal", "$journalCount entr${if (journalCount == 1) "y" else "ies"} · thoughts not tied to a goal") { nav.navigate("journal") }
        NavRow("🏷️", "Categories", "Add your own categories") { nav.navigate("categories") }
        NavRow("⚙️", "Settings", "Reminders, theme, sounds, app lock, backup") { nav.navigate("settings") }

        SectionTitle("Coming next")
        PlannedRow("📜", "Year in Review", "Phase 2", "Your 2026, 2027… report with charts, photos and reflections, exported as PDF")
        PlannedRow("☁️", "OneDrive photo sync", "Phase 2", "Automatic uploads into WeekQuest/Year/Month/Week folders")
        PlannedRow("🗺️", "Life Map", "Phase 3", "Every place you've completed a goal, pinned on a map")
        PlannedRow("🎖️", "Profile decorations", "Phase 3", "Frames and badges unlocked by levels")
        Gap(16)
        Text("Make life interesting, one week at a time.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterHorizontally))
        Gap(24)
    }
}

// ---------------- Settings ----------------

@SuppressLint("BatteryLife")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    Settings.version.collectAsState().value
    var timeFor by remember { mutableStateOf<String?>(null) }
    var confirmRestore by remember { mutableStateOf<Uri?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) runCatching { Backup.export(ctx, uri) }
            .onSuccess { Toast.makeText(ctx, "Backup saved ($it files)", Toast.LENGTH_LONG).show() }
            .onFailure { Toast.makeText(ctx, "Backup failed: ${it.message}", Toast.LENGTH_LONG).show() }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> confirmRestore = uri }

    fun resched() = Reminders.rescheduleAll(ctx)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        ScreenHeader(nav, "SETTINGS", "Make it yours")

        SectionTitle("Appearance")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("System", "Light", "Dark").forEachIndexed { i, l -> FilterChip(Settings.theme == i, { Settings.theme = i }, label = { Text(l) }) }
        }
        Toggle("Sound effects", "Little sounds when you complete goals and level up", Settings.soundsOn) { Settings.soundsOn = it }

        SectionTitle("Notifications")
        Toggle("All notifications", "Master switch", Settings.notificationsOn) { Settings.notificationsOn = it; resched() }
        Toggle("Sunday planning reminder", "Every Sunday at ${minuteLabel(Settings.sundayMinute)}", Settings.sundayOn,
            onRowClick = { timeFor = "sunday" }) { Settings.sundayOn = it; resched() }
        Toggle("Follow-up if not planned", "Same day at ${minuteLabel(Settings.followUpMinute)}, only if no goals yet", Settings.followUpOn,
            onRowClick = { timeFor = "followup" }) { Settings.followUpOn = it }
        Toggle("Goal reminders", "Uses each goal's own schedule", Settings.taskRemindersOn) { Settings.taskRemindersOn = it; resched() }
        Toggle("Celebrations", "Level-ups, achievements, “one more to go”", Settings.celebrationsOn) { Settings.celebrationsOn = it }
        Text("Default for new goals", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Off", "Daily", "Every 2 days").forEachIndexed { i, l -> FilterChip(Settings.defaultReminderMode == i, { Settings.defaultReminderMode = i }, label = { Text(l) }) }
        }
        TextButton(onClick = {
            val pm = ctx.getSystemService(PowerManager::class.java)
            if (pm.isIgnoringBatteryOptimizations(ctx.packageName)) Toast.makeText(ctx, "Already allowed to run in the background ✓", Toast.LENGTH_SHORT).show()
            else runCatching {
                ctx.startActivity(Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
            }
        }) { Text("Make reminders reliable on Samsung (allow background)") }

        SectionTitle("Privacy")
        Toggle("App lock", "Fingerprint or screen lock to open WeekQuest", Settings.appLock) { Settings.appLock = it }

        SectionTitle("Backup & restore")
        Text("Saves your database and every photo in one .zip. Keep it on Google Drive or OneDrive.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row {
            TextButton(onClick = { exportLauncher.launch("WeekQuest-backup-${LocalDate.now()}.zip") }) { Text("Create backup") }
            TextButton(onClick = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("Restore from backup") }
        }

        SectionTitle("OneDrive")
        Text("Phase 2. Photos are stored privately on this phone and included in backups until then.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Gap(40)
    }

    timeFor?.let { which ->
        val start = if (which == "sunday") Settings.sundayMinute else Settings.followUpMinute
        val st = rememberTimePickerState(start / 60, start % 60, true)
        AlertDialog(
            onDismissRequest = { timeFor = null },
            confirmButton = {
                TextButton(onClick = {
                    val m = st.hour * 60 + st.minute
                    if (which == "sunday") Settings.sundayMinute = m else Settings.followUpMinute = m
                    timeFor = null; resched()
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { timeFor = null }) { Text("Cancel") } },
            text = { TimePicker(st) },
        )
    }

    confirmRestore?.let { uri ->
        AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text("Restore this backup?") },
            text = { Text("Everything currently in WeekQuest will be replaced by the backup. Make a backup first if you're unsure.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = null
                    runCatching { Backup.restore(ctx, uri) }
                        .onSuccess { Reminders.rescheduleAll(ctx); Toast.makeText(ctx, "Restored ✓", Toast.LENGTH_LONG).show() }
                        .onFailure { Repo.reopen(); Toast.makeText(ctx, "Restore failed: ${it.message}", Toast.LENGTH_LONG).show() }
                }) { Text("Replace my data") }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Toggle(title: String, sub: String, value: Boolean, onRowClick: (() -> Unit)? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onRowClick?.invoke() ?: onChange(!value) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(sub + if (onRowClick != null) " · tap to change time" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(value, onChange)
    }
}

// ---------------- Journal ----------------

@Composable
fun JournalScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val entries = rememberData { Repo.journal() }
    var editing by remember { mutableStateOf<JournalEntry?>(null) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            ScreenHeader(nav, "JOURNAL", "Notes to future you")
            if (entries.isEmpty()) EmptyState("📔", "A blank page", "Write anything — a thought, a highlight, a plan. Not everything has to be a goal.")
            entries.forEach { e ->
                Card(
                    Modifier.fillMaxWidth().padding(vertical = 5.dp).clickable { editing = e }, shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(e.at.toLocalDateTime().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy")) + (moods.getOrNull(e.mood)?.let { "  $it" } ?: ""),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (e.title.isNotBlank()) Text(e.title, style = MaterialTheme.typography.titleMedium)
                        Text(e.body, style = MaterialTheme.typography.bodyMedium, maxLines = 5)
                    }
                }
            }
            Gap(90)
        }
        FloatingActionButton(onClick = { editing = JournalEntry(0, System.currentTimeMillis(), "", "", 0) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) { Icon(Icons.Filled.Add, "New entry") }
    }

    editing?.let { e ->
        var title by remember(e.id) { mutableStateOf(e.title) }
        var body by remember(e.id) { mutableStateOf(e.body) }
        var mood by remember(e.id) { mutableIntStateOf(e.mood) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (e.id == 0L) "New entry" else "Edit entry") },
            text = {
                Column {
                    OutlinedTextField(title, { title = it }, label = { Text("Title (optional)") }, singleLine = true)
                    Gap(8)
                    OutlinedTextField(body, { body = it }, label = { Text("Write freely") }, minLines = 5)
                    Gap(8)
                    Row { moods.forEachIndexed { i, m -> if (i > 0) TextButton(onClick = { mood = if (mood == i) 0 else i }) { Text(if (mood == i) "[$m]" else m, fontSize = 20.sp) } } }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (body.isNotBlank() || title.isNotBlank()) {
                        Repo.saveJournal(e.copy(title = title.trim(), body = body.trim(), mood = mood))
                        Game.checkAchievements(ctx)
                    }
                    editing = null
                }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    if (e.id != 0L) IconButton(onClick = { Repo.deleteJournal(e.id); editing = null }) { Icon(Icons.Filled.Delete, "Delete") }
                    TextButton(onClick = { editing = null }) { Text("Cancel") }
                }
            },
        )
    }
}

private val moods = listOf("", "😞", "😐", "🙂", "😄", "🤩")

// ---------------- Categories ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoriesScreen(nav: NavHostController) {
    val cats = rememberData { Repo.categories() }
    var adding by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        ScreenHeader(nav, "CATEGORIES", "What you spend life on")
        cats.forEach { c ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(c.emoji, fontSize = 22.sp); RowGap(12)
                Text(c.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                if (!c.builtin) IconButton(onClick = { Repo.deleteCategory(c.id) }) { Icon(Icons.Filled.Delete, "Delete") }
            }
        }
        TextButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, null); RowGap(6); Text("Add a category") }
        Text("Deleting your own category moves its goals to “Other”. Built-in categories can't be deleted.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Gap(30)
    }
    if (adding) {
        var name by remember { mutableStateOf("") }
        var emoji by remember { mutableStateOf("⭐") }
        val picks = listOf("⭐", "🎮", "🌍", "🎵", "🐾", "🚗", "💼", "🏡", "🧩", "📷", "🛶", "🧘")
        val colors = listOf(0xFF8B7CF6, 0xFF2BB673, 0xFFF29E38, 0xFF4C8DF6, 0xFFE5484D, 0xFF19B5C8)
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("New category") },
            text = {
                Column {
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                    Gap(8)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        picks.forEach { p -> FilterChip(emoji == p, { emoji = p }, label = { Text(p) }) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank()) Repo.addCategory(name, emoji, colors[(cats.size) % colors.size])
                    adding = false
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } },
        )
    }
}
