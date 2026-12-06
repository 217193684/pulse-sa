package za.co.weekquest.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import za.co.weekquest.data.Goal
import za.co.weekquest.data.Labels
import za.co.weekquest.data.Repo
import za.co.weekquest.data.Settings
import za.co.weekquest.data.Weeks
import za.co.weekquest.data.minuteLabel
import za.co.weekquest.engine.Game
import za.co.weekquest.notify.Reminders
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val EMOJIS = listOf("🍞", "🎣", "🧱", "🗺️", "🍳", "📚", "🏃", "🎬", "🎨", "🌊", "⛰️", "🚲", "🎸", "🧪", "🌱", "📷", "🏕️", "🍰", "🧘", "🎮", "✈️", "🛠️", "🤝", "⭐")

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun EditGoalScreen(nav: NavHostController, id: Long, week: String) {
    val ctx = LocalContext.current
    val cats = rememberData { Repo.categories() }
    val existing = remember(id) { if (id > 0) Repo.goal(id) else null }
    val base = existing ?: Goal(weekStart = week, categoryId = cats.firstOrNull()?.id ?: 1, reminderMode = Settings.defaultReminderMode)

    var title by rememberSaveable { mutableStateOf(base.title) }
    var desc by rememberSaveable { mutableStateOf(base.description) }
    var catId by rememberSaveable { mutableStateOf(base.categoryId) }
    var difficulty by rememberSaveable { mutableIntStateOf(base.difficulty) }
    var priority by rememberSaveable { mutableIntStateOf(base.priority) }
    var slot by rememberSaveable { mutableIntStateOf(if (existing == null) defaultSlot(week) else base.slot) }
    var deadline by rememberSaveable { mutableStateOf(base.deadline) }
    var notes by rememberSaveable { mutableStateOf(base.notes) }
    var budget by rememberSaveable { mutableStateOf(base.budget?.let { "%.2f".format(it) } ?: "") }
    var location by rememberSaveable { mutableStateOf(base.location) }
    var emoji by rememberSaveable { mutableStateOf(base.coverEmoji) }
    var cover by rememberSaveable { mutableStateOf(base.coverUri) }
    var remMode by rememberSaveable { mutableIntStateOf(base.reminderMode) }
    var remDays by rememberSaveable { mutableIntStateOf(base.reminderDays) }
    var remMinute by rememberSaveable { mutableIntStateOf(base.reminderMinute) }
    var showDate by remember { mutableStateOf(false) }
    var showTime by remember { mutableStateOf(false) }
    var titleError by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val f = PhotoFiles.coverFile()
            if (PhotoFiles.copyIn(ctx, uri, f)) cover = f.path
        }
    }

    fun save() {
        if (title.isBlank()) { titleError = true; return }
        val g = base.copy(
            title = title.trim(), description = desc.trim(), categoryId = catId, difficulty = difficulty, priority = priority,
            slot = slot, deadline = deadline, notes = notes.trim(), budget = budget.replace(",", ".").toDoubleOrNull(),
            location = location.trim(), coverEmoji = emoji, coverUri = cover,
            reminderMode = remMode, reminderDays = remDays, reminderMinute = remMinute,
        )
        val newId = Repo.saveGoal(g)
        Repo.goal(newId)?.let { Reminders.scheduleGoal(ctx, it) }
        Game.checkAchievements(ctx)
        nav.popBackStack()
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Column(Modifier.weight(1f)) {
                Text(if (existing == null) "New goal" else "Edit goal", style = MaterialTheme.typography.titleLarge)
                Text(Weeks.friendly(base.weekStart) + " · " + Weeks.label(base.weekStart), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(onClick = { save() }, modifier = Modifier.padding(end = 8.dp)) { Text("Save") }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            OutlinedTextField(title, { title = it; titleError = false }, Modifier.fillMaxWidth(), label = { Text("What do you want to do?") },
                placeholder = { Text("Make homemade banana bread") }, isError = titleError,
                supportingText = { if (titleError) Text("Give your goal a name") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), singleLine = true)
            Gap(8)
            OutlinedTextField(desc, { desc = it }, Modifier.fillMaxWidth(), label = { Text("Description") }, minLines = 2,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))

            SectionTitle("Category") { TextButton(onClick = { nav.navigate("categories") }) { Text("Manage") } }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                cats.forEach { c ->
                    FilterChip(selected = catId == c.id, onClick = { catId = c.id }, label = { Text("${c.emoji} ${c.name}") })
                }
            }

            SectionTitle("Difficulty")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Labels.difficulty.forEachIndexed { i, l ->
                    FilterChip(selected = difficulty == i, onClick = { difficulty = i }, label = { Text("$l · ${Labels.difficultyXp[i]} XP") })
                }
            }

            SectionTitle("Type of goal")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Labels.slot.forEachIndexed { i, l -> FilterChip(selected = slot == i, onClick = { slot = i }, label = { Text(l + if (i == 2) " (+50 XP)" else "") }) }
            }

            SectionTitle("Priority")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Labels.priority.forEachIndexed { i, l -> FilterChip(selected = priority == i, onClick = { priority = i }, label = { Text(l) }) }
            }

            SectionTitle("Cover")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                EMOJIS.forEach { e ->
                    FilterChip(selected = emoji == e && cover == null, onClick = { emoji = e; cover = null }, label = { Text(e, fontSize = 20.sp) })
                }
            }
            Row {
                TextButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Text(if (cover == null) "Use a picture instead" else "✓ Picture chosen — change")
                }
                if (cover != null) TextButton(onClick = { cover = null }) { Text("Remove picture") }
            }

            SectionTitle("Deadline (optional)")
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { showDate = true }) {
                    Text(deadline?.let { LocalDate.ofEpochDay(it).format(DateTimeFormatter.ofPattern("EEE d MMM")) } ?: "Pick a day")
                }
                if (deadline != null) TextButton(onClick = { deadline = null }) { Text("Clear") }
            }

            SectionTitle("Extras (optional)")
            OutlinedTextField(location, { location = it }, Modifier.fillMaxWidth(), label = { Text("Location") },
                placeholder = { Text("Kalk Bay harbour") }, singleLine = true)
            Gap(8)
            OutlinedTextField(budget, { budget = it }, Modifier.fillMaxWidth(), label = { Text("Budget (R)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            Gap(8)
            OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), label = { Text("Personal notes") }, minLines = 2)

            SectionTitle("Reminders")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Labels.reminderModes.forEachIndexed { i, l -> FilterChip(selected = remMode == i, onClick = { remMode = i }, label = { Text(l) }) }
            }
            if (remMode == 3) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Labels.weekdaysShort.forEachIndexed { i, d ->
                    val on = remDays and (1 shl i) != 0
                    FilterChip(selected = on, onClick = { remDays = remDays xor (1 shl i) }, label = { Text(d) })
                }
            }
            if (remMode != 0) TextButton(onClick = { showTime = true }) { Text("At ${minuteLabel(remMinute)} — change time") }
            Text("Reminders stop by themselves once the goal is completed.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Gap(60)
        }
    }

    if (showDate) {
        val init = (deadline ?: Weeks.parse(base.weekStart).plusDays(6).toEpochDay()) * 86_400_000L
        val st = rememberDatePickerState(initialSelectedDateMillis = init)
        DatePickerDialog(
            onDismissRequest = { showDate = false },
            confirmButton = {
                TextButton(onClick = {
                    st.selectedDateMillis?.let { deadline = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay() }
                    showDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showDate = false }) { Text("Cancel") } },
        ) { DatePicker(st) }
    }

    if (showTime) {
        val st = rememberTimePickerState(remMinute / 60, remMinute % 60, true)
        AlertDialog(
            onDismissRequest = { showTime = false },
            confirmButton = { TextButton(onClick = { remMinute = st.hour * 60 + st.minute; showTime = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { showTime = false }) { Text("Cancel") } },
            text = { TimePicker(st) },
        )
    }
}

/** Suggests the next slot in the 3 essential / 1 additional / 1 bonus rhythm. */
private fun defaultSlot(week: String): Int {
    val gs = Repo.goalsForWeek(week)
    return when {
        gs.count { it.slot == 0 } < 3 -> 0
        gs.count { it.slot == 1 } < 1 -> 1
        else -> 2
    }
}
