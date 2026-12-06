package za.co.weekquest.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import za.co.weekquest.data.Repo
import za.co.weekquest.data.Weeks
import za.co.weekquest.data.toLocalDate
import za.co.weekquest.engine.Achievements
import java.time.format.DateTimeFormatter

@Composable
fun ScrapbookScreen(nav: NavHostController) {
    val done = rememberData { Repo.completedGoals() }
    val cats = rememberData { Repo.categoryMap() }
    val photos = rememberData { Repo.allPhotos().groupBy { it.goalId } }
    val unlocked = rememberData { Repo.unlocked() }
    val years = done.map { it.completedAt!!.toLocalDate().year }.distinct().sortedDescending()
    var year by rememberSaveable { mutableIntStateOf(0) } // 0 = all
    val shown = done.filter { year == 0 || it.completedAt!!.toLocalDate().year == year }
    val byWeek = shown.groupBy { Weeks.keyOf(it.completedAt!!.toLocalDate()) }.toSortedMap(compareByDescending<String> { it })

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Column(Modifier.padding(top = 16.dp)) {
                Text("SCRAPBOOK", style = Eyebrow, color = MaterialTheme.colorScheme.secondary)
                Text("What you actually did", style = MaterialTheme.typography.headlineMedium)
                Text("${shown.size} experiences · ${shown.sumOf { photos[it.id]?.size ?: 0 }} photos",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (years.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(year == 0, { year = 0 }, label = { Text("All") })
                    years.forEach { y -> FilterChip(year == y, { year = y }, label = { Text("$y") }) }
                }
            }
        }
        if (shown.isEmpty()) item {
            EmptyState("📖", "Your scrapbook is waiting", "Every goal you complete lands here with its photos and reflection — a record of a life actively lived.")
        }
        byWeek.forEach { (week, goals) ->
            item(key = "w$week") {
                Column {
                    SectionTitle("${Weeks.friendly(week)} · ${Weeks.label(week)}") {
                        Text("+${goals.sumOf { it.xpEarned }} XP", style = MaterialTheme.typography.labelLarge, color = Wq.goldDeep)
                    }
                }
            }
            items(goals, key = { "s${it.id}" }) { g ->
                val ps = photos[g.id].orEmpty()
                val before = ps.lastOrNull { it.kind == "before" }
                val after = ps.lastOrNull { it.kind == "after" }
                val achieved = unlocked.filter { it.value.second == g.id }.keys.mapNotNull { Achievements.byCode[it] }
                val cat = cats[g.categoryId]
                Card(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp).clickable { nav.openGoal(g.id) },
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CoverBadge(g, cat, 44.dp); RowGap()
                            Column(Modifier.weight(1f)) {
                                Text(g.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    (cat?.name ?: "Other") + " · " + g.completedAt!!.toLocalDate().format(DateTimeFormatter.ofPattern("EEE d MMM yyyy")),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text("+${g.xpEarned}", style = MaterialTheme.typography.titleMedium, color = Wq.goldDeep)
                        }
                        if (before != null || after != null) {
                            Gap(10)
                            Row(horizontalArrangement = SpacedRow) {
                                PhotoBox(before?.path, "Before", Modifier.weight(1f))
                                PhotoBox(after?.path, "After", Modifier.weight(1f))
                            }
                        }
                        if (g.reflection.isNotBlank()) {
                            Gap(8)
                            Text("“${g.reflection}”", style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic), maxLines = 4)
                        }
                        val tags = buildList {
                            if (g.enjoyment > 0) add("★".repeat(g.enjoyment))
                            if (g.isNew) add("🌱 New")
                            if (g.location.isNotBlank()) add("📍 ${g.location}")
                            achieved.forEach { add("${it.emoji} ${it.title}") }
                        }
                        if (tags.isNotEmpty()) {
                            Gap(8)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                tags.forEach { Pill(it, MaterialTheme.colorScheme.primary) }
                            }
                        }
                    }
                }
            }
        }
        item { Gap(24) }
    }
}
