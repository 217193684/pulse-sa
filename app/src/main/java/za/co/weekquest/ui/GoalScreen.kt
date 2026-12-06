package za.co.weekquest.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import za.co.weekquest.data.Labels
import za.co.weekquest.data.Photo
import za.co.weekquest.data.Repo
import za.co.weekquest.data.Status
import za.co.weekquest.data.Weeks
import za.co.weekquest.data.toLocalDateTime
import za.co.weekquest.engine.Achievements
import za.co.weekquest.engine.CompletionResult
import za.co.weekquest.engine.Game
import za.co.weekquest.notify.Reminders
import java.io.File
import java.time.format.DateTimeFormatter

private val stamp = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm")

@Composable
fun GoalScreen(nav: NavHostController, id: Long) {
    val ctx = LocalContext.current
    val goal = rememberData(id) { Repo.goal(id) }
    val cats = rememberData { Repo.categoryMap() }
    val photos = rememberData(id) { Repo.photos(id) }
    val unlockedHere = rememberData(id) { Repo.unlocked().filter { it.value.second == id }.keys.mapNotNull { Achievements.byCode[it] } }

    // camera plumbing: the file path survives the trip to the camera app
    var pendingPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingKind by rememberSaveable { mutableStateOf("extra") }
    var pendingThenStart by rememberSaveable { mutableStateOf(false) }
    var showStart by rememberSaveable { mutableStateOf(false) }
    var showComplete by rememberSaveable { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var viewer by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<CompletionResult?>(null) }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val p = pendingPath
        if (ok && p != null && File(p).length() > 0) {
            Repo.addPhoto(id, pendingKind, p)
            Game.checkAchievements(ctx, id)
        } else p?.let { File(it).delete() }
        if (pendingThenStart) { Game.start(ctx, id); pendingThenStart = false }
        pendingPath = null
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val g = Repo.goal(id) ?: return@rememberLauncherForActivityResult
        if (uri != null) {
            val f = PhotoFiles.newFile(g, pendingKind)
            if (PhotoFiles.copyIn(ctx, uri, f)) { Repo.addPhoto(id, pendingKind, f.path); Game.checkAchievements(ctx, id) }
        }
        if (pendingThenStart) { Game.start(ctx, id); pendingThenStart = false }
    }

    fun shoot(kind: String, thenStart: Boolean = false) {
        val g = Repo.goal(id) ?: return
        val f = PhotoFiles.newFile(g, kind)
        pendingPath = f.path; pendingKind = kind; pendingThenStart = thenStart
        runCatching { camera.launch(PhotoFiles.uri(ctx, f)) }.onFailure {
            android.widget.Toast.makeText(ctx, "No camera app found", android.widget.Toast.LENGTH_SHORT).show()
            if (thenStart) Game.start(ctx, id)
        }
    }

    fun pick(kind: String, thenStart: Boolean = false) {
        pendingKind = kind; pendingThenStart = thenStart
        gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    if (goal == null) {
        EmptyState("🫥", "Goal not found", "It may have been deleted.")
        return
    }
    val cat = cats[goal.categoryId]
    val before = photos.lastOrNull { it.kind == "before" }
    val after = photos.lastOrNull { it.kind == "after" }
    val extras = photos.filter { it.kind == "extra" }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        // header
        Box(Modifier.fillMaxWidth().background((cat?.color?.asColor() ?: Wq.violet).copy(alpha = 0.22f)).padding(bottom = 18.dp)) {
            Column {
                Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    Box(Modifier.weight(1f))
                    IconButton(onClick = { nav.editGoal(id, goal.weekStart) }) { Icon(Icons.Filled.Edit, "Edit") }
                    Box {
                        TextButton(onClick = { menu = true }) { Text("More") }
                        DropdownMenu(menu, onDismissRequest = { menu = false }) {
                            if (!goal.isDone) {
                                DropdownMenuItem(text = { Text("Postpone to next week") }, onClick = {
                                    menu = false
                                    Repo.moveGoal(id, Weeks.next(maxOf(goal.weekStart, Weeks.current())))
                                    Repo.goal(id)?.let { Reminders.scheduleGoal(ctx, it) }
                                })
                                if (goal.weekStart != Weeks.current()) DropdownMenuItem(text = { Text("Move to this week") }, onClick = {
                                    menu = false; Repo.moveGoal(id, Weeks.current())
                                })
                                DropdownMenuItem(text = { Text(if (goal.reminderMode == 0) "Turn reminders on (daily)" else "Turn reminders off") }, onClick = {
                                    menu = false
                                    val g2 = goal.copy(reminderMode = if (goal.reminderMode == 0) 1 else 0)
                                    Repo.saveGoal(g2); Reminders.scheduleGoal(ctx, g2)
                                })
                            } else {
                                DropdownMenuItem(text = { Text("Reopen (keeps XP)") }, onClick = { menu = false; Game.reopen(id) })
                            }
                            DropdownMenuItem(text = { Text("Replace with a new goal") }, onClick = {
                                menu = false; nav.popBackStack(); nav.editGoal(0, goal.weekStart)
                                if (!goal.isDone && goal.startedAt == null) Repo.deleteGoal(id)
                            })
                            DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = { menu = false; showDelete = true })
                        }
                    }
                }
                Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    CoverBadge(goal, cat, 72.dp); RowGap(16)
                    Column {
                        Text((cat?.name ?: "Other").uppercase(), style = Eyebrow, color = cat?.color?.asColor() ?: Wq.violet)
                        Text(goal.title, style = MaterialTheme.typography.headlineSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                            when (goal.status) {
                                Status.PLANNED -> Pill("Planned", MaterialTheme.colorScheme.outline)
                                Status.IN_PROGRESS -> Pill("In progress", Wq.goldDeep)
                                Status.COMPLETED -> Pill("Completed", Wq.green)
                            }
                            Pill(Labels.difficulty[goal.difficulty.coerceIn(0, 3)] + " · " + Labels.difficultyXp[goal.difficulty.coerceIn(0, 3)] + " XP", Wq.violet)
                        }
                    }
                }
            }
        }

        Column(Modifier.padding(horizontal = 20.dp)) {
            Gap(16)
            // primary action
            when (goal.status) {
                Status.PLANNED -> BigAction("START TASK", Icons.Filled.PlayArrow, Wq.violet) { showStart = true }
                Status.IN_PROGRESS -> {
                    BigAction("COMPLETE TASK", Icons.Filled.Flag, Wq.green) { showComplete = true }
                    Gap(8)
                    Row(horizontalArrangement = SpacedRow) {
                        OutlinedButton(onClick = { shoot("extra") }, Modifier.weight(1f)) { Icon(Icons.Filled.CameraAlt, null); RowGap(6); Text("Add photo") }
                        OutlinedButton(onClick = { pick("extra") }, Modifier.weight(1f)) { Icon(Icons.Filled.PhotoLibrary, null); RowGap(6); Text("From gallery") }
                    }
                }
                Status.COMPLETED -> {
                    Card(colors = CardDefaults.cardColors(containerColor = Wq.green.copy(alpha = 0.14f)), shape = RoundedCornerShape(20.dp)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text("Completed ${goal.completedAt?.toLocalDateTime()?.format(stamp) ?: ""}", style = MaterialTheme.typography.titleSmall)
                            Text("+${goal.xpEarned} XP earned", color = Wq.goldDeep, style = MaterialTheme.typography.titleMedium)
                            if (goal.enjoyment > 0) Text("★".repeat(goal.enjoyment) + "☆".repeat(5 - goal.enjoyment), color = Wq.gold, fontSize = 20.sp)
                            if (goal.isNew) Text("🌱 Something completely new", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Gap(8)
                    OutlinedButton(onClick = { shoot("extra") }, Modifier.fillMaxWidth()) { Icon(Icons.Filled.CameraAlt, null); RowGap(6); Text("Add another memory photo") }
                }
            }

            // before / after
            if (before != null || after != null || goal.status != Status.PLANNED) {
                SectionTitle("Before & after")
                Row(horizontalArrangement = SpacedRow) {
                    PhotoBox(before?.path, "Start" + (goal.startedAt?.let { " · " + it.toLocalDateTime().format(DateTimeFormatter.ofPattern("d MMM HH:mm")) } ?: ""), Modifier.weight(1f)) {
                        before?.let { viewer = it.path }
                    }
                    PhotoBox(after?.path, "Finish" + (goal.completedAt?.let { " · " + it.toLocalDateTime().format(DateTimeFormatter.ofPattern("d MMM HH:mm")) } ?: ""), Modifier.weight(1f)) {
                        after?.let { viewer = it.path }
                    }
                }
                if (photos.isNotEmpty()) Row(Modifier.padding(top = 8.dp)) { SyncPill(photos.last().syncState) }
            }

            if (extras.isNotEmpty()) {
                SectionTitle("Along the way · ${extras.size}")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = SpacedRow) {
                    extras.forEach { p -> Thumb(p) { viewer = p.path } }
                }
            }

            if (goal.reflection.isNotBlank()) {
                SectionTitle("Reflection")
                Text("“${goal.reflection}”", style = MaterialTheme.typography.bodyLarge.copy(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic))
            }

            if (unlockedHere.isNotEmpty()) {
                SectionTitle("Achievements unlocked here")
                unlockedHere.forEach { Text("${it.emoji}  ${it.title}  +${it.xp} XP", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 2.dp)) }
            }

            SectionTitle("Details")
            Detail("Week", Weeks.label(goal.weekStart) + if (goal.originWeek != goal.weekStart) "  (first planned ${Weeks.label(goal.originWeek)})" else "")
            if (goal.description.isNotBlank()) Detail("Description", goal.description)
            goal.deadlineDate?.let { Detail("Deadline", it.format(DateTimeFormatter.ofPattern("EEEE d MMMM"))) }
            Detail("Priority", Labels.priority[goal.priority.coerceIn(0, 2)] + " · " + Labels.slot[goal.slot.coerceIn(0, 2)] + " goal")
            if (goal.location.isNotBlank()) Detail("Location", "📍 " + goal.location)
            goal.budget?.let { Detail("Budget", "R %,.2f".format(it)) }
            if (goal.notes.isNotBlank()) Detail("Notes", goal.notes)
            Detail("Reminders", if (goal.reminderMode == 0) "Off" else Labels.reminderModes[goal.reminderMode] + " at " + za.co.weekquest.data.minuteLabel(goal.reminderMinute))
            goal.startedAt?.let { Detail("Started", it.toLocalDateTime().format(stamp)) }
            Gap(40)
        }
    }

    if (showStart) AlertDialog(
        onDismissRequest = { showStart = false },
        title = { Text("Start “${goal.title}”") },
        text = { Text("Capture the beginning? A photo of your ingredients, your gear or the place makes a great before-and-after later.") },
        confirmButton = { Button(onClick = { showStart = false; shoot("before", thenStart = true) }) { Icon(Icons.Filled.CameraAlt, null); RowGap(6); Text("Take photo") } },
        dismissButton = {
            Row {
                TextButton(onClick = { showStart = false; pick("before", thenStart = true) }) { Text("Gallery") }
                TextButton(onClick = { showStart = false; Game.start(ctx, id) }) { Text("No photo") }
            }
        },
    )

    if (showComplete) CompleteDialog(
        afterPath = after?.path,
        onPhoto = { shoot("after") },
        onGallery = { pick("after") },
        onDismiss = { showComplete = false },
        onFinish = { refl, stars, isNew ->
            showComplete = false
            result = Game.complete(ctx, id, refl, stars, isNew)
            result?.let { r -> Sfx.play(if (r.leveledUp) "level" else if (r.newAchievements.isNotEmpty()) "achieve" else "done") }
        },
    )

    result?.let { CelebrationDialog(it) { result = null } }

    if (showDelete) AlertDialog(
        onDismissRequest = { showDelete = false },
        title = { Text("Delete this goal?") },
        text = { Text("Its photos are deleted too. Any XP it earned stays with you.") },
        confirmButton = { TextButton(onClick = { showDelete = false; Reminders.cancelGoal(ctx, id); Repo.deleteGoal(id); nav.popBackStack() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Keep") } },
    )

    viewer?.let { path ->
        Dialog(onDismissRequest = { viewer = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black).clickable { viewer = null }, contentAlignment = Alignment.Center) {
                AsyncImage(File(path), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun BigAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color, onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = Modifier.fillMaxWidth().height(58.dp), shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
    ) { Icon(icon, null); RowGap(8); Text(label, style = MaterialTheme.typography.titleMedium) }
}

@Composable
private fun Thumb(p: Photo, onClick: () -> Unit) {
    Column {
        AsyncImage(File(p.path), null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(110.dp).clip(RoundedCornerShape(14.dp)).clickable { onClick() })
        Text(p.takenAt.toLocalDateTime().format(DateTimeFormatter.ofPattern("d MMM HH:mm")), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun CompleteDialog(
    afterPath: String?,
    onPhoto: () -> Unit,
    onGallery: () -> Unit,
    onDismiss: () -> Unit,
    onFinish: (String, Int, Boolean) -> Unit,
) {
    var refl by rememberSaveable { mutableStateOf("") }
    var stars by rememberSaveable { mutableIntStateOf(0) }
    var isNew by rememberSaveable { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Card(Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(28.dp)) {
            Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState())) {
                Text("You did it! 🎉", style = MaterialTheme.typography.headlineSmall)
                Text("Capture how it turned out.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Gap()
                if (afterPath != null) {
                    AsyncImage(File(afterPath), null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(16.dp)))
                    Gap(6)
                }
                Row(horizontalArrangement = SpacedRow) {
                    OutlinedButton(onClick = onPhoto, Modifier.weight(1f)) { Icon(Icons.Filled.CameraAlt, null); RowGap(6); Text(if (afterPath == null) "Photo" else "Retake") }
                    OutlinedButton(onClick = onGallery, Modifier.weight(1f)) { Icon(Icons.Filled.PhotoLibrary, null); RowGap(6); Text("Gallery") }
                }
                Gap()
                OutlinedTextField(refl, { refl = it }, Modifier.fillMaxWidth(), label = { Text("Reflection (optional)") },
                    placeholder = { Text("What was it like? What will you remember?") }, minLines = 3)
                Gap()
                Text("How enjoyable was it?", style = MaterialTheme.typography.titleSmall)
                Row {
                    (1..5).forEach { n ->
                        IconButton(onClick = { stars = n }) {
                            Icon(if (n <= stars) Icons.Filled.Star else Icons.Outlined.StarOutline, "$n stars", tint = Wq.gold, modifier = Modifier.size(32.dp))
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { isNew = !isNew }) {
                    Checkbox(isNew, { isNew = it })
                    Text("This was something completely new for me (+50 XP)")
                }
                Gap()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Not yet") }
                    RowGap(8)
                    Button(onClick = { onFinish(refl, stars, isNew) }, colors = ButtonDefaults.buttonColors(containerColor = Wq.green)) {
                        Text("Complete & claim XP")
                    }
                }
            }
        }
    }
}
