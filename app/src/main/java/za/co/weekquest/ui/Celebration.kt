package za.co.weekquest.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import za.co.weekquest.engine.CompletionResult
import kotlin.random.Random

private data class Bit(val x: Float, val speed: Float, val drift: Float, val size: Float, val spin: Float, val color: Color)

@Composable
fun Confetti(modifier: Modifier = Modifier, count: Int = 90) {
    val colors = listOf(Wq.gold, Wq.violet, Wq.green, Wq.coral, Wq.sky, Color.White)
    val bits = remember { List(count) { Bit(Random.nextFloat(), 0.5f + Random.nextFloat(), Random.nextFloat() - 0.5f, 6f + Random.nextFloat() * 10f, Random.nextFloat() * 720f, colors.random()) } }
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) { t.animateTo(1f, tween(2600, easing = LinearEasing)) }
    Canvas(modifier) {
        val p = t.value
        bits.forEach { b ->
            val y = -40f + (size.height + 80f) * (p * b.speed).coerceAtMost(1.2f)
            val x = size.width * b.x + b.drift * 120f * p
            rotate(b.spin * p, Offset(x, y)) {
                drawRect(b.color.copy(alpha = (1.4f - p).coerceIn(0f, 1f)), Offset(x, y), Size(b.size, b.size * 0.5f))
            }
        }
    }
}

@Composable
fun CelebrationDialog(r: CompletionResult, onClose: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val pop = remember { Animatable(0.6f) }
    val counter = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        launch { pop.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy)) }
        counter.animateTo(r.xpGained.toFloat(), tween(1200))
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Card(Modifier.fillMaxWidth().padding(24.dp).scale(pop.value), shape = RoundedCornerShape(30.dp)) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (r.leveledUp) "⬆️" else if (r.weekComplete) "🏆" else "✨", fontSize = 52.sp)
                    Text(
                        when {
                            r.leveledUp -> "Level ${r.levelAfter.level}!"
                            r.weekComplete -> "Week complete!"
                            else -> "Goal complete!"
                        },
                        style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center,
                    )
                    if (r.leveledUp) Text("You are now ${r.levelAfter.title}", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.titleMedium)
                    Text("+${counter.value.toInt()} XP", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Wq.gold, modifier = Modifier.padding(vertical = 8.dp))
                    r.xpLines.forEach { (label, xp) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Text("+$xp", color = Wq.goldDeep, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    if (r.newAchievements.isNotEmpty()) {
                        Gap(12)
                        Text("NEW ACHIEVEMENTS", style = Eyebrow, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        r.newAchievements.forEach {
                            Text("${it.emoji}  ${it.title}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
                            Text(it.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                        }
                    }
                    if (!r.weekComplete && r.remainingThisWeek > 0) {
                        Gap(8)
                        Text(
                            if (r.remainingThisWeek == 1) "One more goal to complete this week's challenge." else "${r.remainingThisWeek} goals left this week.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Gap(16)
                    Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Add it to the scrapbook") }
                }
            }
            Confetti(Modifier.fillMaxSize())
        }
    }
}
