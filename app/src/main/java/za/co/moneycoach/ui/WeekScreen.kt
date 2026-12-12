@file:OptIn(ExperimentalMaterial3Api::class)

package za.co.moneycoach.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import za.co.moneycoach.ai.Claude
import za.co.moneycoach.ai.Ideas
import za.co.moneycoach.data.Card
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import za.co.moneycoach.engine.Month
import za.co.moneycoach.moves.MoveSummary
import za.co.moneycoach.moves.Moves
import za.co.moneycoach.moves.Nearby
import za.co.moneycoach.moves.Place
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.max

private val dDay = DateTimeFormatter.ofPattern("EEE d MMM")

@Composable
fun WeekScreen(modifier: Modifier = Modifier, openSettings: () -> Unit) {
    val ctx = LocalContext.current
    val tick by Bus.tick.collectAsState()
    var plan by remember { mutableStateOf<List<Card>>(emptyList()) }
    var moves by remember { mutableStateOf<MoveSummary?>(null) }
    var near by remember { mutableStateOf<List<Place>>(emptyList()) }
    var potLeft by remember { mutableStateOf(0.0) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val today = LocalDate.now().toString()

    LaunchedEffect(tick) {
        withContext(Dispatchers.IO) {
            var p = Store.cards("week").filter { it.day >= today }.sortedBy { it.day }
            if (p.isEmpty()) { Ideas.fallbackWeek(); p = Store.cards("week").filter { it.day >= today }.sortedBy { it.day } }
            val mv = Moves.summary(7); val n = Nearby.cached()
            val m = Month.build(); val left = m.pots.filter { !it.isSaving }.sumOf { max(0.0, it.plan - it.used) }
            withContext(Dispatchers.Main) { plan = p; moves = mv; near = n; potLeft = left }
        }
    }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        item {
            Section("Your routine")
            val mv = moves
            Panel(color = if (mv?.loopOnly == true) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f) else MaterialTheme.colorScheme.surfaceContainer) {
                if (mv == null) {
                    Text("Movement tracking is off", fontWeight = FontWeight.Bold)
                    Note("Turn it on and the app notices when life is only home → work → home, then suggests places nearby with the petrol cost. Points stay on your phone.")
                    TextButton(onClick = openSettings) { Text("Turn on in Settings") }
                } else {
                    Text(if (mv.loopOnly && mv.points >= 20) "Same loop, buddy" else "This week", fontWeight = FontWeight.Bold)
                    Note(mv.text, MaterialTheme.colorScheme.onSurface)
                    if (mv.loopOnly && mv.points >= 20) Note("Pick one stop from the plan below — even a free one breaks the loop.")
                }
            }
        }
        item {
            Section("Next 7 days")
            Note("Spending pots left this month: ${rands(potLeft)}. One idea a day — swap or skip anything.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(enabled = !busy, onClick = {
                    busy = true; msg = ""
                    scope.launch {
                        msg = try { Ideas.week(); "New week planned." } catch (e: Exception) { e.message ?: "Failed" }
                        busy = false; Bus.bump()
                    }
                }) { Text(if (busy) "Planning…" else "Plan my week (AI)") }
                OutlinedButton(onClick = { scope.launch { withContext(Dispatchers.IO) { Ideas.fallbackWeek() }; Bus.bump() } }) { Text("Quick plan (free)") }
            }
            Note(Claude.status())
            if (msg.isNotBlank()) Note(msg)
        }
        items(plan, key = { it.id }) { c -> DayRow(c) }
        item {
            Section("Places near home")
            val o = Moves.origin()
            if (o == null) Note("I need your home location first: turn on movement in Settings, or tap 'Set home to here'.")
            else {
                Note("Real places from OpenStreetMap. Petrol is for the round trip at ${rands(Prefs.petrolPrice, true)}/L and ${Prefs.litresPer100} L/100 km.")
                OutlinedButton(onClick = {
                    scope.launch {
                        msg = try { "${Nearby.refresh()} places found." } catch (e: Exception) { e.message ?: "Failed" }
                        Bus.bump()
                    }
                }) { Text(if (near.isEmpty()) "Find places near me" else "Refresh places") }
            }
        }
        if (near.isNotEmpty()) {
            val buckets = listOf(
                "Under R30 petrol" to near.filter { it.petrol < 30 },
                "R30 – R100 petrol" to near.filter { it.petrol in 30.0..100.0 },
                "Day trips (over R100)" to near.filter { it.petrol > 100 },
            )
            for ((title, list) in buckets) if (list.isNotEmpty()) item {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 10.dp))
                Panel {
                    for (p in list.shuffled().take(4).sortedBy { it.km }) {
                        Row(Modifier.fillMaxWidth().clickable {
                            val uri = Uri.parse("geo:${p.lat},${p.lng}?q=${p.lat},${p.lng}(${Uri.encode(p.name)})")
                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(p.emoji, Modifier.padding(end = 10.dp), style = MaterialTheme.typography.titleLarge)
                            Column(Modifier.weight(1f)) {
                                Text(p.name, fontWeight = FontWeight.Medium)
                                Note("${p.type} · ${"%.0f".format(p.km)} km")
                            }
                            Text(rands(p.petrol), color = Mc.gold, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
        item { VSpace(40) }
    }
}

@Composable
private fun DayRow(c: Card) {
    val o = runCatching { JSONObject(c.json) }.getOrNull() ?: JSONObject()
    val day = runCatching { LocalDate.parse(c.day) }.getOrNull()
    val isToday = day == LocalDate.now()
    val done = c.status == "done"; val skipped = c.status == "declined"
    Panel(color = if (isToday) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text((if (isToday) "TODAY · " else "") + (day?.format(dDay) ?: c.day), Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            val cost = o.optDouble("cost", 0.0)
            Text(if (cost > 0) rands(cost) else "Free", color = Mc.gold)
        }
        Text("${o.optString("emoji", "✨")}  ${c.title}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            textDecoration = if (done || skipped) TextDecoration.LineThrough else TextDecoration.None)
        val where = o.optString("where"); val why = o.optString("why")
        if (where.isNotBlank()) Note("📍 $where")
        if (why.isNotBlank()) Note(why)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!done) TextButton(onClick = { Store.setCardStatus(c.id, "done"); Bus.bump() }) { Text("Did it ✓") }
            TextButton(onClick = { Ideas.swapDay(c); Bus.bump() }) { Text("Swap") }
            if (!skipped && !done) TextButton(onClick = { Store.setCardStatus(c.id, "declined"); Bus.bump() }) { Text("Skip") }
        }
    }
}
