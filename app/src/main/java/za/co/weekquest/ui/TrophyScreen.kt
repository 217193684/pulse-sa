package za.co.weekquest.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import za.co.weekquest.data.toLocalDate
import za.co.weekquest.engine.Achievement
import za.co.weekquest.engine.Achievements
import za.co.weekquest.engine.Xp
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrophyScreen() {
    val s = rememberStats()
    var open by remember { mutableStateOf<Achievement?>(null) }
    val hiddenLeft = Achievements.all.count { it.secret && it.code !in s.unlocked }
    val width = LocalConfiguration.current.screenWidthDp
    val tile = ((width - 32 - 3 * 10) / 4).dp

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Column(Modifier.padding(top = 16.dp)) {
            Text("COLLECTION ROOM", style = Eyebrow, color = MaterialTheme.colorScheme.secondary)
            Text("Trophies & milestones", style = MaterialTheme.typography.headlineMedium)
            Text("${s.unlocked.size} of ${Achievements.all.size} unlocked · $hiddenLeft secret${if (hiddenLeft == 1) "" else "s"} still hidden",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Gap()
        LevelCard(s.level)
        SectionTitle("The road ahead")
        Row(horizontalArrangement = SpacedRow) {
            Xp.upcomingRanks(s.level.level).forEach { (lvl, name) ->
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp),
                ) {
                    Text("Level $lvl", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(name, style = MaterialTheme.typography.titleSmall)
                    Text("%,d XP".format(Xp.totalForLevel(lvl)), style = MaterialTheme.typography.labelSmall, color = Wq.goldDeep)
                }
            }
        }

        Achievements.groups.forEach { group ->
            val list = Achievements.all.filter { it.group == group }
            SectionTitle(group) {
                Text("${list.count { it.code in s.unlocked }}/${list.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
            }
            // a "shelf"
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                    .background(Brush.verticalGradient(listOf(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.surfaceContainerHighest)))
                    .padding(10.dp)
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp), maxItemsInEachRow = 4) {
                    list.forEach { a -> Badge(a, a.code in s.unlocked, Modifier.width(tile - 3.dp)) { open = a } }
                }
                Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(6.dp).clip(RoundedCornerShape(50)).background(Color(0x55A0784A)))
            }
        }
        Gap(30)
    }

    open?.let { a ->
        val got = s.unlocked[a.code]
        val (cur, target) = a.progress(s)
        val hidden = a.secret && got == null
        AlertDialog(
            onDismissRequest = { open = null },
            confirmButton = { TextButton(onClick = { open = null }) { Text("Close") } },
            title = { Text(if (hidden) "??? Secret achievement" else "${a.emoji}  ${a.title}") },
            text = {
                Column {
                    Text(if (hidden) "Keep living — this one unlocks when you least expect it." else a.description)
                    Gap(8)
                    if (got != null) Text("Unlocked ${got.first.toLocalDate().format(DateTimeFormatter.ofPattern("d MMMM yyyy"))} · +${a.xp} XP", color = Wq.goldDeep)
                    else if (!hidden) {
                        Text("Progress: ${cur.coerceAtMost(target)} / $target · worth ${a.xp} XP", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Gap(6); XpBar(cur.toFloat() / target, height = 8.dp)
                    }
                }
            },
        )
    }
}

@Composable
private fun Badge(a: Achievement, unlocked: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val hidden = a.secret && !unlocked
    Column(modifier.clickable { onClick() }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp))
                .background(
                    if (unlocked) Brush.linearGradient(listOf(Color(0xFFFFE08A), Wq.gold, Wq.goldDeep))
                    else Brush.linearGradient(listOf(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.surfaceVariant))
                )
                .border(if (unlocked) 2.dp else 1.dp, if (unlocked) Color.White.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (hidden) "?" else a.emoji, fontSize = 28.sp, modifier = Modifier.alpha(if (unlocked) 1f else 0.35f))
        }
        Text(
            if (hidden) "Secret" else a.title, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2,
            color = if (unlocked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
