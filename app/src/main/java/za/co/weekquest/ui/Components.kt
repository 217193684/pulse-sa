package za.co.weekquest.ui

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import za.co.weekquest.data.Category
import za.co.weekquest.data.Goal
import za.co.weekquest.data.Labels
import za.co.weekquest.data.Repo
import za.co.weekquest.data.Settings
import za.co.weekquest.data.Status
import za.co.weekquest.data.Weeks
import za.co.weekquest.engine.LevelInfo
import za.co.weekquest.engine.Stats
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Re-reads stored data whenever anything changes. */
@Composable
fun rememberStats(): Stats {
    val v by Repo.changes.collectAsState()
    return remember(v) { Stats.load() }
}

@Composable
fun <T> rememberData(vararg keys: Any?, load: () -> T): T {
    val v by Repo.changes.collectAsState()
    return remember(v, *keys) { load() }
}

fun Long.asColor() = Color(this.toInt())

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(), style = Eyebrow, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
fun XpBar(progress: Float, modifier: Modifier = Modifier, height: Dp = 12.dp) {
    val p by animateFloatAsState(progress.coerceIn(0f, 1f), tween(900), label = "xp")
    Box(
        modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Box(
            Modifier.fillMaxWidth(p).height(height).clip(RoundedCornerShape(50))
                .background(Brush.horizontalGradient(listOf(Wq.goldDeep, Wq.gold, Color(0xFFFFE08A))))
        )
    }
}

@Composable
fun LevelCard(level: LevelInfo, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    Card(
        modifier.fillMaxWidth().let { if (onClick != null) it.clickable { onClick() } else it },
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
    ) {
        Box(
            Modifier.fillMaxWidth().background(
                Brush.linearGradient(listOf(Color(0xFF3B2F95), Color(0xFF6A4FD8), Color(0xFF9A5ED8)))
            ).padding(20.dp)
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(64.dp).clip(CircleShape).background(Color(0x33FFFFFF))
                            .border(2.dp, Wq.gold, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("LVL", fontSize = 10.sp, color = Wq.gold, fontWeight = FontWeight.Bold)
                            Text("${level.level}", fontSize = 24.sp, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(level.title, style = MaterialTheme.typography.headlineSmall, color = Color.White)
                        Text("%,d XP in total".format(level.totalXp), color = Color(0xCCFFFFFF), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Spacer(Modifier.height(16.dp))
                XpBar(level.progress)
                Spacer(Modifier.height(6.dp))
                Row {
                    Text("%,d / %,d XP".format(level.xpIntoLevel, level.xpForNext), color = Color(0xCCFFFFFF), fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Text("${level.xpForNext - level.xpIntoLevel} XP to Level ${level.level + 1}", color = Wq.gold, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun StatTile(label: String, value: String, emoji: String, modifier: Modifier = Modifier, accent: Color = MaterialTheme.colorScheme.primary) {
    Card(modifier, shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(14.dp)) {
            Text(emoji, fontSize = 20.sp)
            Spacer(Modifier.height(6.dp))
            Text(value, style = MaterialTheme.typography.titleLarge, color = accent, maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
    }
}

@Composable
fun CoverBadge(goal: Goal, cat: Category?, size: Dp = 52.dp) {
    val color = cat?.color?.asColor() ?: MaterialTheme.colorScheme.primary
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size / 3.2f)).background(color.copy(alpha = 0.22f)),
        contentAlignment = Alignment.Center,
    ) {
        if (goal.coverUri != null) {
            AsyncImage(model = File(goal.coverUri), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Text(goal.coverEmoji.ifBlank { cat?.emoji ?: "⭐" }, fontSize = (size.value * 0.48f).sp)
        }
    }
}

@Composable
fun StatusIcon(s: Status, modifier: Modifier = Modifier) {
    when (s) {
        Status.COMPLETED -> Icon(Icons.Filled.CheckCircle, "Completed", tint = Wq.green, modifier = modifier)
        Status.IN_PROGRESS -> Icon(Icons.Filled.PlayCircle, "In progress", tint = Wq.gold, modifier = modifier)
        Status.PLANNED -> Icon(Icons.Outlined.Circle, "Planned", tint = MaterialTheme.colorScheme.outline, modifier = modifier)
    }
}

private val dm = DateTimeFormatter.ofPattern("EEE d MMM")

@Composable
fun GoalCard(goal: Goal, cat: Category?, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    val done = goal.status == Status.COMPLETED
    Card(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).clickable { onClick() },
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (done) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainer
        ),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverBadge(goal, cat)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    goal.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                val bits = buildList {
                    add(cat?.name?.substringBefore(" &") ?: "Other")
                    add(Labels.difficulty[goal.difficulty.coerceIn(0, 3)])
                    goal.deadlineDate?.let { add("by " + it.format(dm)) }
                    if (goal.source == "mystery") add("🎲 Mystery")
                    if (goal.postponedCount > 0) add("↪ moved ${goal.postponedCount}×")
                }
                Text(bits.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (done) Text("+${goal.xpEarned} XP", style = MaterialTheme.typography.labelMedium, color = Wq.goldDeep)
            }
            Spacer(Modifier.width(8.dp))
            if (trailing != null) trailing() else StatusIcon(goal.status)
        }
    }
}

@Composable
fun PhotoBox(path: String?, label: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .let { if (onClick != null) it.clickable { onClick() } else it },
            contentAlignment = Alignment.Center,
        ) {
            if (path != null) AsyncImage(File(path), label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Text("No photo", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Text(label.uppercase(), style = Eyebrow, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, start = 4.dp))
    }
}

@Composable
fun EmptyState(emoji: String, title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(emoji, fontSize = 44.sp)
        Spacer(Modifier.height(8.dp))
        Text(title, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(4.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(text, color = color, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun SyncPill(state: String) {
    when (state) {
        "uploaded" -> Pill("On OneDrive", Wq.sky)
        "pending" -> Pill("Waiting to upload", Wq.gold)
        else -> Pill("Stored on phone", Wq.green)
    }
}

@Composable
fun Gap(h: Int = 12) = Spacer(Modifier.height(h.dp))

@Composable
fun RowGap(w: Int = 10) = Spacer(Modifier.width(w.dp))

val SpacedRow = Arrangement.spacedBy(10.dp)

// ---------- photos ----------
object PhotoFiles {
    fun newFile(goal: Goal, kind: String): File {
        val y = Weeks.parse(goal.weekStart).year
        val dir = File(Repo.photosDir(), "$y/${goal.weekStart}").apply { mkdirs() }
        return File(dir, "g${goal.id}_${kind}_${System.currentTimeMillis()}.jpg")
    }

    fun coverFile(): File = File(Repo.photosDir(), "covers").apply { mkdirs() }.let { File(it, "cover_${System.currentTimeMillis()}.jpg") }

    fun uri(ctx: Context, f: File): Uri = FileProvider.getUriForFile(ctx, "za.co.weekquest.files", f)

    fun copyIn(ctx: Context, from: Uri, to: File): Boolean = runCatching {
        ctx.contentResolver.openInputStream(from)!!.use { i -> to.outputStream().use { i.copyTo(it) } }
        true
    }.getOrDefault(false)
}

object Sfx {
    fun play(kind: String) {
        if (!Settings.soundsOn) return
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)
            val tone = when (kind) {
                "level" -> ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD
                "achieve" -> ToneGenerator.TONE_PROP_ACK
                else -> ToneGenerator.TONE_PROP_BEEP
            }
            tg.startTone(tone, 400)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ tg.release() }, 800)
        }
    }
}

fun today(): LocalDate = LocalDate.now()
