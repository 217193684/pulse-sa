@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package za.co.moneycoach.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import za.co.moneycoach.engine.Holidays
import za.co.moneycoach.engine.LongWeekend
import za.co.moneycoach.engine.Month
import za.co.moneycoach.engine.MonthView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.math.max

const val GO_SOMEWHERE_URL = "https://claude.ai/artifact/N4NrQrvQviYbv3pCpkhcM9"
private val dLong = DateTimeFormatter.ofPattern("EEE d MMM")
private val dMonth = DateTimeFormatter.ofPattern("MMMM yyyy")

/** Approve / later / decline, plus every field the idea came with. */
@Composable
fun IdeaCard(c: Card, fields: List<Pair<String, String>>, money: List<Pair<String, String>> = emptyList()) {
    val o = runCatching { JSONObject(c.json) }.getOrNull() ?: JSONObject()
    Panel(color = when (c.status) {
        "approved" -> MaterialTheme.colorScheme.primaryContainer
        "declined" -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> MaterialTheme.colorScheme.surfaceContainer
    }) {
        Text("${o.optString("emoji", "✨")}  ${c.title}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (money.isNotEmpty()) {
            VSpace(6)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                for ((label, key) in money) {
                    val n = o.optDouble(key, Double.NaN)
                    if (!n.isNaN()) Stat(label, if (key.startsWith("months")) "%.0f".format(n) else rands(n), color = Mc.gold)
                }
            }
        }
        for ((label, key) in fields) {
            val s = o.optString(key)
            if (s.isNotBlank() && s != "null") {
                VSpace(6)
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(s, style = MaterialTheme.typography.bodyMedium)
            }
        }
        VSpace(6)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (c.status != "approved") Button(onClick = { Store.setCardStatus(c.id, "approved"); Bus.bump() }) { Text("Approve") }
            if (c.status == "new") OutlinedButton(onClick = { Store.setCardStatus(c.id, "later"); Bus.bump() }) { Text("Later") }
            if (c.status != "declined") TextButton(onClick = { Store.setCardStatus(c.id, "declined"); Bus.bump() }) { Text("Decline") }
            if (c.status == "approved") TextButton(onClick = { Store.setCardStatus(c.id, "done"); Bus.bump() }) { Text("Done it ✓") }
        }
    }
}

@Composable
private fun StatusChips(status: String, counts: Map<String, Int>, onPick: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((k, label) in listOf("new" to "New", "approved" to "Approved", "later" to "Later", "declined" to "Declined", "done" to "Done")) {
            FilterChip(selected = status == k, onClick = { onPick(k) }, label = { Text("$label ${counts[k] ?: 0}") })
        }
    }
}

@Composable
private fun AskButton(label: String, onAsk: suspend () -> Int) {
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    FilledTonalButton(enabled = !busy, onClick = {
        busy = true; msg = ""
        scope.launch {
            msg = try { val n = onAsk(); "$n new — decline freely, the next batch learns from it." } catch (e: Exception) { e.message ?: "Failed" }
            busy = false; Bus.bump()
        }
    }) { Text(if (busy) "Thinking…" else label) }
    Note(Claude.status())
    if (msg.isNotBlank()) Note(msg)
}

// ======================= LIFE =======================

@Composable
fun LifeScreen(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val tick by Bus.tick.collectAsState()
    var v by remember { mutableStateOf<MonthView?>(null) }
    var cards by remember { mutableStateOf<List<Card>>(emptyList()) }
    var weekends by remember { mutableStateOf<List<LongWeekend>>(emptyList()) }
    var status by remember { mutableStateOf("new") }
    var editPot by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tick) {
        withContext(Dispatchers.IO) {
            val m = Month.build(); val c = Store.cards("life"); val w = Holidays.longWeekends(LocalDate.now(), 8)
            withContext(Dispatchers.Main) { v = m; cards = c; weekends = w }
        }
    }
    val plan = Prefs.potPlan; val saved = Prefs.potSaved
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        item {
            Section("Saving towards")
            for ((key, goal) in listOf("trip" to Prefs.tripGoal, "buffer" to Prefs.bufferGoal)) {
                val have = saved[key] ?: 0.0; val per = plan[key] ?: 0.0
                val months = if (per > 0) ceil(max(0.0, goal - have) / per).toInt() else -1
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (key == "trip") "✈️ Trip fund" else "🛟 Safety buffer", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        TextButton(onClick = { editPot = key }) { Text("Update") }
                    }
                    Text("${rands(have)} of ${rands(goal)}", style = MaterialTheme.typography.titleLarge)
                    VSpace(4)
                    Bar((have / goal).toFloat(), if (key == "trip") Mc.gold else Mc.sky)
                    VSpace(4)
                    Note(when {
                        have >= goal -> "Done. Time to book."
                        months < 0 -> "No monthly amount set for this pot."
                        else -> "${rands(per)} a month gets you there around ${LocalDate.now().plusMonths(months.toLong()).format(dMonth)}."
                    })
                }
            }
            OutlinedButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GO_SOMEWHERE_URL))) }, modifier = Modifier.fillMaxWidth()) {
                Text("🌏 Open Go Somewhere R30k")
            }
        }
        item {
            Section("Long weekends coming")
            Panel {
                if (weekends.isEmpty()) Note("No holidays loaded past this point.")
                for (w in weekends) {
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text("${w.start.format(dLong)} – ${w.end.format(dLong)}", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        Text("${w.days} days" + if (w.leaveNeeded > 0) " · ${w.leaveNeeded} leave" else "",
                            color = if (w.leaveNeeded > 0) Mc.gold else Mc.green)
                    }
                    Note(w.label)
                }
            }
        }
        item {
            Section("Ideas for your leftover")
            v?.let { Note("You have about ${rands(it.plannedLeftover)} a month after needs. Ideas are ranked against that.") }
            AskButton("Give me 6 ideas (AI)") { Ideas.lifeIdeas() }
            VSpace(6)
            StatusChips(status, cards.groupingBy { it.status }.eachCount()) { status = it }
        }
        items(cards.filter { it.status == status }, key = { it.id }) { c ->
            IdeaCard(c,
                fields = listOf("When" to "when", "Why" to "why", "How to afford it" to "how_to_afford", "First step" to "first_step"),
                money = listOf("Cost" to "cost", "Months saving" to "months_to_save"))
        }
        item { VSpace(40) }
    }
    editPot?.let { key ->
        var value by remember(key) { mutableStateOf((saved[key] ?: 0.0).toInt().toString()) }
        AlertDialog(
            onDismissRequest = { editPot = null },
            title = { Text(if (key == "trip") "Trip fund saved so far" else "Buffer saved so far") },
            text = { Field("Amount in the savings account (R)", value, { value = it }, number = true) },
            confirmButton = {
                Button(onClick = {
                    value.replace(",", ".").toDoubleOrNull()?.let { Prefs.potSaved = Prefs.potSaved + (key to it) }
                    editPot = null; Bus.bump()
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editPot = null }) { Text("Cancel") } },
        )
    }
}

// ======================= PITCHES =======================

@Composable
fun PitchScreen(modifier: Modifier = Modifier) {
    val tick by Bus.tick.collectAsState()
    var v by remember { mutableStateOf<MonthView?>(null) }
    var cards by remember { mutableStateOf<List<Card>>(emptyList()) }
    var status by remember { mutableStateOf("new") }
    LaunchedEffect(tick) {
        withContext(Dispatchers.IO) {
            val m = Month.build(); val c = Store.cards("pitch")
            withContext(Dispatchers.Main) { v = m; cards = c }
        }
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        item {
            Section("Money-making pitches")
            Panel(color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)) {
                Text("Your investor budget", style = MaterialTheme.typography.labelLarge)
                Text("${rands(v?.plannedLeftover ?: 0.0)} / month", style = MaterialTheme.typography.headlineMedium, color = Mc.gold)
                Note("Each pitch says how many months of saving the whole leftover it needs. Most won't land — that's the point.",
                    MaterialTheme.colorScheme.onSurface)
            }
            AskButton("Pitch me 3 ideas (AI)") { Ideas.pitches() }
            VSpace(6)
            StatusChips(status, cards.groupingBy { it.status }.eachCount()) { status = it }
        }
        items(cards.filter { it.status == status }, key = { it.id }) { c ->
            IdeaCard(c,
                fields = listOf("The idea" to "idea", "Why you" to "why_you", "30-day test" to "test_30_days",
                    "Returns" to "return_period", "Risk" to "risk", "First step" to "first_step"),
                money = listOf("Start cost" to "start_cost", "Months saving" to "months_to_save",
                    "Low" to "return_low", "Likely" to "return_likely", "High" to "return_high"))
        }
        item { VSpace(40) }
    }
}
