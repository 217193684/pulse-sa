package za.co.weekquest.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import za.co.weekquest.data.Labels
import za.co.weekquest.data.Repo
import za.co.weekquest.data.Weeks
import za.co.weekquest.data.toLocalDate
import za.co.weekquest.engine.Achievements
import za.co.weekquest.engine.Fun
import za.co.weekquest.notify.Reminders
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter

@Composable
fun WeekScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    var week by rememberSaveable { mutableStringState(Weeks.current()) }
    val stats = rememberStats()
    val cats = rememberData { Repo.categoryMap() }
    val goals = rememberData(week) { Repo.goalsForWeek(week) }
    val carried = rememberData(week) { if (week == Weeks.current()) Repo.unfinishedBefore(week) else emptyList() }
    val mystery = rememberData(week) { if (week == Weeks.current()) Fun.mysteryFor(week) else null }
    val memory = rememberData { Fun.memoryLane() }
    val isCurrent = week == Weeks.current()
    val done = goals.count { it.isDone }
    val pct = if (goals.isEmpty()) 0f else done.toFloat() / goals.size

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 96.dp)) {
            item { Column { Header(week, onPrev = { week = Weeks.prev(week) }, onNext = { week = Weeks.next(week) }, onToday = { week = Weeks.current() }) } }

            if (isCurrent && today().dayOfWeek == DayOfWeek.SUNDAY && goals.isEmpty()) item { Column {
                Banner("☀️", "It's planning day", "What would make this week interesting? Add a few small goals — three essentials, one extra, one bonus works well.") {
                    nav.editGoal(0, week)
                }
            } }

            item { Column { Gap(4); LevelCard(stats.level) { nav.navigate("trophies") } } }

            item { Column {
                SectionTitle(if (isCurrent) "This week's quest" else Weeks.friendly(week)) {
                    if (goals.isNotEmpty()) Text("$done / ${goals.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                }
                if (goals.isNotEmpty()) WeekRing(pct, done, goals.size)
            } }

            if (goals.isEmpty()) item { Column {
                EmptyState("🗓️", "Nothing planned yet", "Tap “Add goal” to start this week's quest. Small and fun beats big and stressful.")
            } }

            (0..2).forEach { slot ->
                val inSlot = goals.filter { it.slot == slot }
                if (inSlot.isNotEmpty()) {
                    item { Column { Text(Labels.slot[slot], style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)) } }
                    items(inSlot, key = { "g${it.id}" }) { g -> GoalCard(g, cats[g.categoryId], onClick = { nav.openGoal(g.id) }) }
                }
            }

            if (carried.isNotEmpty()) {
                item { Column {
                    SectionTitle("Carried over · ${carried.size}") {
                        TextButton(onClick = {
                            carried.forEach { Repo.moveGoal(it.id, week) }
                            carried.forEach { g -> Repo.goal(g.id)?.let { Reminders.scheduleGoal(ctx, it) } }
                        }) { Text("Bring all in") }
                    }
                    Text("Unfinished goals from earlier weeks. They wait here until you're ready — nothing is ever deleted.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } }
                items(carried, key = { "c${it.id}" }) { g ->
                    GoalCard(g, cats[g.categoryId], onClick = { nav.openGoal(g.id) }) {
                        TextButton(onClick = { Repo.moveGoal(g.id, week) }) { Text("This week") }
                    }
                }
            }

            if (mystery != null) item { Column {
                val (idx, m) = mystery
                SectionTitle("Mystery challenge")
                Card(shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(m.emoji, fontSize = 30.sp); RowGap()
                            Column(Modifier.weight(1f)) {
                                Text("🎲 Optional", style = Eyebrow, color = MaterialTheme.colorScheme.onSecondaryContainer)
                                Text(m.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                        }
                        Gap(6)
                        Text(m.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        Gap(10)
                        Row {
                            FilledTonalButton(onClick = { val id = Fun.acceptMystery(week, idx); nav.openGoal(id) }) { Text("Accept as bonus goal") }
                            RowGap()
                            TextButton(onClick = { Fun.dismissMystery(week) }) { Text("Not this week") }
                        }
                    }
                }
            } }

            item { Column {
                SectionTitle("At a glance")
                Row(horizontalArrangement = SpacedRow) {
                    StatTile("Completed", "${stats.completedCount}", "✅", Modifier.weight(1f), Wq.green)
                    StatTile("In progress", "${stats.inProgress}", "⏳", Modifier.weight(1f), Wq.gold)
                    StatTile("Left this week", "${Repo.goalsForWeek(Weeks.current()).count { !it.isDone }}", "🎯", Modifier.weight(1f))
                }
                Gap(10)
                Row(horizontalArrangement = SpacedRow) {
                    StatTile("Week streak", "${stats.currentStreak}", "🔥", Modifier.weight(1f), Wq.coral)
                    StatTile("Best streak", "${stats.longestStreak}", "🏅", Modifier.weight(1f), Wq.coral)
                    StatTile("Photos", "${stats.photosCount}", "📸", Modifier.weight(1f), Wq.sky)
                }
                Gap(10)
                val yr = today().year
                val yearGoals = stats.goals.filter { Weeks.parse(it.weekStart).year == yr }
                Row(horizontalArrangement = SpacedRow) {
                    StatTile("Categories explored", "${stats.distinctCategories}", "🧭", Modifier.weight(1f))
                    StatTile("Achievements", "${stats.unlocked.size}/${Achievements.all.size}", "🏆", Modifier.weight(1f), Wq.gold)
                    StatTile("$yr progress", "${yearGoals.count { it.isDone }}/${yearGoals.size}", "📅", Modifier.weight(1f), Wq.green)
                }
            } }

            if (memory != null) item { Column {
                val (g, label) = memory
                SectionTitle("Memory lane")
                Card(
                    Modifier.fillMaxWidth().clickable { nav.openGoal(g.id) }, shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        CoverBadge(g, cats[g.categoryId], 56.dp); RowGap(14)
                        Column {
                            Text(label, style = Eyebrow, color = MaterialTheme.colorScheme.secondary)
                            Text(g.title, style = MaterialTheme.typography.titleMedium)
                            Text("Completed " + g.completedAt!!.toLocalDate().format(DateTimeFormatter.ofPattern("d MMMM yyyy")),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } }
        }

        ExtendedFloatingActionButton(
            onClick = { nav.editGoal(0, week) },
            icon = { Icon(Icons.Filled.Add, null) },
            text = { Text("Add goal") },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }
}

@Composable
private fun Header(week: String, onPrev: () -> Unit, onNext: () -> Unit, onToday: () -> Unit) {
    val h = LocalTime.now().hour
    val greet = when (h) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; else -> "Good evening" }
    Column(Modifier.padding(top = 16.dp, bottom = 8.dp)) {
        Text(greet.uppercase(), style = Eyebrow, color = MaterialTheme.colorScheme.secondary)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(Weeks.friendly(week), style = MaterialTheme.typography.headlineMedium)
                Text(Weeks.label(week), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onPrev) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous week") }
            if (week != Weeks.current()) TextButton(onClick = onToday) { Text("Now") }
            IconButton(onClick = onNext) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next week") }
        }
    }
}

@Composable
private fun Banner(emoji: String, title: String, body: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(Color(0xFFFFB547), Color(0xFFFF7A6B))))
            .clickable { onClick() }.padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(emoji, fontSize = 34.sp); RowGap(14)
            Column {
                Text(title, style = MaterialTheme.typography.titleLarge, color = Color(0xFF2B1400))
                Text(body, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF3D2200))
            }
        }
    }
}

@Composable
private fun WeekRing(pct: Float, done: Int, total: Int) {
    Card(shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(progress = { pct }, modifier = Modifier.size(58.dp), strokeWidth = 7.dp,
                    color = Wq.green, trackColor = MaterialTheme.colorScheme.surfaceVariant)
                Text("${(pct * 100).toInt()}%", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            Spacer(Modifier.width(14.dp))
            Column {
                val msg = when {
                    done == total -> "Week complete! Every goal done. 🎉"
                    total - done == 1 -> "One more goal to complete this week's challenge."
                    done == 0 -> "Fresh week, fresh adventures."
                    else -> "${total - done} to go. No pressure — enjoy them."
                }
                Text(msg, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(2.dp))
                Text("Finish them all for +150 XP", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

fun mutableStringState(v: String) = androidx.compose.runtime.mutableStateOf(v)
