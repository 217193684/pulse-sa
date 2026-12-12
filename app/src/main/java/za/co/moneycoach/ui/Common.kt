package za.co.moneycoach.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlin.math.abs

fun rands(x: Double, cents: Boolean = false): String {
    val s = if (cents) String.format("%,.2f", abs(x)) else String.format("%,.0f", abs(x))
    return (if (x < 0) "-R" else "R") + s.replace(',', ' ')
}

@Composable
fun Section(title: String, modifier: Modifier = Modifier) {
    Text(title.uppercase(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold, modifier = modifier.padding(top = 18.dp, bottom = 6.dp))
}

@Composable
fun Panel(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainer, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = modifier.fillMaxWidth().padding(vertical = 4.dp), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = color)) {
        Column(Modifier.padding(14.dp), content = content)
    }
}

@Composable
fun Bar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Box(modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant)) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(8.dp)
            .clip(RoundedCornerShape(4.dp)).background(color))
    }
}

/** One budget line: label, spent / budget, bar coloured by how it's going. */
@Composable
fun BudgetRow(emoji: String, label: String, spent: Double, budget: Double, progress: Double) {
    val frac = if (budget > 0) (spent / budget).toFloat() else if (spent > 0) 1f else 0f
    val color = when {
        budget <= 0 && spent > 0 -> Mc.amber
        spent > budget * 1.02 -> Mc.red
        spent > budget * (progress + 0.2) -> Mc.amber
        else -> Mc.green
    }
    Column(Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$emoji  $label", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(rands(spent) + if (budget > 0) " / ${rands(budget)}" else "", style = MaterialTheme.typography.bodyMedium,
                color = if (color == Mc.red) Mc.red else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        Bar(frac, color)
    }
}

@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleLarge, color = color, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Note(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
}

@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier,
          number: Boolean = false, secret: Boolean = false, lines: Int = 1) {
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        value = text, onValueChange = { text = it; onChange(it) }, label = { Text(label) },
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        singleLine = lines == 1, minLines = lines,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = when {
            number -> KeyboardType.Decimal; secret -> KeyboardType.Password; else -> KeyboardType.Text
        }),
    )
}

@Composable
fun VSpace(h: Int = 8) = Spacer(Modifier.height(h.dp))

@Composable
fun Wide(content: @Composable () -> Unit) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Suppress("unused")
@Composable
fun HGap(w: Int = 8) = Spacer(Modifier.width(w.dp))
