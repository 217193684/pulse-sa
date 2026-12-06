package za.co.weekquest.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun ChartCard(title: String, subtitle: String? = null, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun rememberGrow(key: Any?): Float {
    val a = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { a.animateTo(1f, tween(700)) }
    return a.value
}

/** Bars with an optional faint "planned" bar behind. Tap a bar to see its value. */
@Composable
fun BarChart(
    values: List<Float>,
    labels: List<String>,
    color: Color = MaterialTheme.colorScheme.primary,
    behind: List<Float>? = null,
    describe: (Int) -> String = { "${labels[it]}: ${values[it].toInt()}" },
    height: Int = 150,
) {
    var sel by remember(values) { mutableIntStateOf(-1) }
    val grow = rememberGrow(values)
    val max = (listOfNotNull(values.maxOrNull(), behind?.maxOrNull()).maxOrNull() ?: 0f).coerceAtLeast(1f)
    val faint = MaterialTheme.colorScheme.surfaceVariant
    val hi = MaterialTheme.colorScheme.secondary
    Text(
        if (sel in values.indices) describe(sel) else "Tap a bar for details",
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(6.dp))
    Canvas(
        Modifier.fillMaxWidth().height(height.dp).pointerInput(values) {
            detectTapGestures { o ->
                if (values.isEmpty()) return@detectTapGestures
                val i = (o.x / (size.width.toFloat() / values.size)).toInt().coerceIn(0, values.size - 1)
                sel = if (sel == i) -1 else i
            }
        }
    ) {
        if (values.isEmpty()) return@Canvas
        val slot = size.width / values.size
        val bw = (slot * 0.62f).coerceAtMost(46.dp.toPx())
        values.forEachIndexed { i, v ->
            val x = i * slot + (slot - bw) / 2
            behind?.getOrNull(i)?.let { b ->
                val h = size.height * (b / max)
                drawRoundRect(faint, Offset(x, size.height - h), Size(bw, h), CornerRadius(8f, 8f))
            }
            val h = size.height * (v / max) * grow
            if (h > 0f) drawRoundRect(if (i == sel) hi else color, Offset(x, size.height - h), Size(bw, h), CornerRadius(8f, 8f))
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        labels.forEachIndexed { i, l ->
            Text(
                if (labels.size > 8 && i % 2 == 1) "" else l, modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            )
        }
    }
}

@Composable
fun LineChart(values: List<Float>, labels: List<String>, color: Color = Wq.gold, describe: (Int) -> String = { "${labels[it]}: ${values[it].toInt()}" }) {
    var sel by remember(values) { mutableIntStateOf(values.lastIndex) }
    val grow = rememberGrow(values)
    val grid = MaterialTheme.colorScheme.outlineVariant
    Text(if (sel in values.indices) describe(sel) else "", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(6.dp))
    Canvas(
        Modifier.fillMaxWidth().height(150.dp).pointerInput(values) {
            detectTapGestures { o ->
                if (values.size < 2) return@detectTapGestures
                sel = ((o.x / size.width) * (values.size - 1) + 0.5f).toInt().coerceIn(0, values.lastIndex)
            }
        }
    ) {
        for (k in 0..3) {
            val y = size.height * k / 3f
            drawLine(grid, Offset(0f, y), Offset(size.width, y), 1f)
        }
        if (values.size < 2) return@Canvas
        val max = values.max().coerceAtLeast(1f)
        val pts = values.mapIndexed { i, v -> Offset(size.width * i / (values.size - 1), size.height - size.height * (v / max) * grow) }
        val line = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
        val area = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), Color.Transparent)))
        drawPath(line, color, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
        if (sel in pts.indices) {
            drawCircle(color, 6.dp.toPx(), pts[sel])
            drawCircle(Color.White, 3.dp.toPx(), pts[sel])
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(labels.firstOrNull() ?: "", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(labels.lastOrNull() ?: "", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun Donut(slices: List<Triple<String, Float, Color>>, centre: String, caption: String) {
    val grow = rememberGrow(slices)
    val track = MaterialTheme.colorScheme.surfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(130.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(130.dp)) {
                val stroke = 18.dp.toPx()
                val inset = stroke / 2
                val arcSize = Size(size.width - stroke, size.height - stroke)
                drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
                val total = slices.sumOf { it.second.toDouble() }.toFloat()
                if (total <= 0f) return@Canvas
                var start = -90f
                slices.forEach { (_, v, c) ->
                    val sweep = 360f * (v / total) * grow
                    drawArc(c, start, sweep, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Butt))
                    start += sweep
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(centre, style = MaterialTheme.typography.headlineSmall)
                Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(18.dp))
        Column {
            slices.forEach { (l, v, c) ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                    Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(c))
                    Spacer(Modifier.width(8.dp))
                    Text("$l  ${v.toInt()}", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
fun HBars(rows: List<Triple<String, Int, Color>>) {
    val max = (rows.maxOfOrNull { it.second } ?: 0).coerceAtLeast(1)
    val grow = rememberGrow(rows)
    rows.forEach { (label, v, c) ->
        Column(Modifier.padding(vertical = 5.dp)) {
            Row {
                Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1)
                Text("$v", style = MaterialTheme.typography.labelLarge, color = c)
            }
            Spacer(Modifier.height(4.dp))
            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                Box(Modifier.fillMaxWidth(grow * v / max).height(8.dp).clip(RoundedCornerShape(50)).background(c))
            }
        }
    }
}

/** GitHub-style consistency grid: one column per week, one row per weekday. */
@Composable
fun HeatGrid(counts: List<List<Int>>, color: Color = Wq.green) {
    val empty = MaterialTheme.colorScheme.surfaceVariant
    val max = (counts.flatten().maxOrNull() ?: 0).coerceAtLeast(1)
    Canvas(Modifier.fillMaxWidth().height(110.dp)) {
        if (counts.isEmpty()) return@Canvas
        val cols = counts.size
        val cell = minOf(size.width / cols, size.height / 7f)
        val gap = cell * 0.18f
        counts.forEachIndexed { x, week ->
            week.forEachIndexed { y, n ->
                val c = if (n == 0) empty else color.copy(alpha = 0.35f + 0.65f * n / max)
                drawRoundRect(c, Offset(x * cell, y * cell), Size(cell - gap, cell - gap), CornerRadius(4f, 4f))
            }
        }
    }
}
