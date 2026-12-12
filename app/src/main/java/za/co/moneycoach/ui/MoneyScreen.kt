@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package za.co.moneycoach.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import za.co.moneycoach.ai.Claude
import za.co.moneycoach.ai.Ideas
import za.co.moneycoach.data.Card
import za.co.moneycoach.data.Cats
import za.co.moneycoach.data.Kind
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import za.co.moneycoach.data.Txn
import za.co.moneycoach.data.Unread
import za.co.moneycoach.engine.Month
import za.co.moneycoach.engine.MonthView
import java.text.SimpleDateFormat
import java.time.format.DateTimeFormatter
import java.util.Date

private val dShort = DateTimeFormatter.ofPattern("d MMM")
private val tFmt = SimpleDateFormat("d MMM HH:mm")

@Composable
fun MoneyScreen(modifier: Modifier = Modifier) {
    val tick by Bus.tick.collectAsState()
    var v by remember { mutableStateOf<MonthView?>(null) }
    var coach by remember { mutableStateOf<List<Card>>(emptyList()) }
    var unread by remember { mutableStateOf<List<Unread>>(emptyList()) }
    var edit by remember { mutableStateOf<Txn?>(null) }
    var adding by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var showAll by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(tick) {
        withContext(Dispatchers.IO) {
            val m = Month.build(); val c = Store.cards("coach").filter { it.status == "new" }; val u = Store.unread()
            withContext(Dispatchers.Main) { v = m; coach = c; unread = u }
        }
    }

    val m = v
    if (m == null) {
        androidx.compose.foundation.layout.Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val progress = m.dayN.toDouble() / maxOf(1, m.daysTotal)

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        item {
            Panel(color = MaterialTheme.colorScheme.primaryContainer) {
                Text("Day ${m.dayN} of ${m.daysTotal} · salary month ${m.start.format(dShort)} – ${m.end.minusDays(1).format(dShort)}",
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                VSpace(6)
                Text(rands(m.leftoverNow), style = MaterialTheme.typography.headlineLarge,
                    color = if (m.leftoverNow < 0) Mc.red else MaterialTheme.colorScheme.onPrimaryContainer)
                Text("free after needs, of ${rands(m.plannedLeftover)} this month", color = MaterialTheme.colorScheme.onPrimaryContainer)
                VSpace(10)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Stat("Safe per day", rands(m.freePerDay), color = Mc.gold)
                    Stat("Bank balance", m.balance?.let { rands(it, true) } ?: "—")
                    Stat("Days to salary", "${m.daysLeft}")
                }
                if (m.balance != null) Note("Balance from the last alert on account …${m.balanceAccount}")
                if (m.salary <= 0) Note("Set your salary and budgets in Settings to see the leftover.", Mc.amber)
            }
        }
        if (m.balanceSeries.size >= 2) item {
            Section("Watching it run downhill")
            Panel { BalanceChart(m) }
        }
        item {
            Section("Coach says")
            for (c in m.challenges) Panel(color = when (c.level) {
                2 -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                1 -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
                else -> MaterialTheme.colorScheme.surfaceContainer
            }) {
                Text(c.title, fontWeight = FontWeight.Bold)
                Note(c.text, MaterialTheme.colorScheme.onSurface)
            }
            for (c in coach) {
                val o = runCatching { JSONObject(c.json) }.getOrNull()
                Panel(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Text("🤖 " + c.title, fontWeight = FontWeight.Bold)
                    Note(o?.optString("text") ?: "", MaterialTheme.colorScheme.onSurface)
                    TextButton(onClick = { Store.setCardStatus(c.id, "done"); Bus.bump() }) { Text("Got it") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(enabled = !busy, onClick = {
                    busy = true; err = ""
                    scope.launch {
                        try { Ideas.coach() } catch (e: Exception) { err = e.message ?: "Failed" }
                        busy = false; Bus.bump()
                    }
                }) { Text(if (busy) "Thinking…" else "Challenge my spending (AI)") }
            }
            Note(Claude.status())
            if (err.isNotBlank()) Note(err, Mc.red)
        }
        item {
            Section("Pots from your leftover")
            Panel {
                for (p in m.pots.filter { it.plan > 0 || it.used > 0 }) {
                    if (p.isSaving) BudgetRow(p.emoji, p.label + " (save)", p.used, p.plan, 1.0)
                    else BudgetRow(p.emoji, p.label, p.used, p.plan, progress)
                }
                if (m.pots.all { it.plan <= 0 }) Note("No pots set yet. Add them in Settings or with the setup paste.")
            }
        }
        item {
            Section("Needs · ${rands(m.needsSpent)} of ${rands(m.needsBudget)}")
            Panel { for (l in m.needs) BudgetRow(l.emoji, l.label, l.spent, l.budget, progress) }
        }
        if (m.wants.isNotEmpty()) item {
            Section("Everything else · ${rands(m.wantsSpent)}")
            Panel { for (l in m.wants.sortedByDescending { it.spent }) BudgetRow(l.emoji, l.label, l.spent, l.budget, progress) }
        }
        if (m.gaps.isNotEmpty()) item {
            Section("Possibly missing")
            Panel {
                Note("The balances in two alerts in a row don't add up, so something moved without an email (often a bank fee or debit order).")
                for (g in m.gaps.take(8)) Text("…${g.account}  ${tFmt.format(Date(g.afterTs))} → ${tFmt.format(Date(g.beforeTs))}:  ${rands(g.amount, true)}",
                    style = MaterialTheme.typography.bodyMedium, color = if (g.amount < 0) Mc.amber else Mc.green)
            }
        }
        if (unread.isNotEmpty()) item {
            Section("Bank emails I couldn't read")
            for (u in unread.take(5)) Panel {
                Text(tFmt.format(Date(u.ts)), style = MaterialTheme.typography.labelMedium)
                Text(u.text.take(400), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { Store.dismissUnread(u.key); Bus.bump() }) { Text("Dismiss") }
            }
            Note("Add a Claude key in Settings and new formats get read automatically.")
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Section("This month · ${m.txns.size} transactions", Modifier.weight(1f))
                TextButton(onClick = { adding = true }) { Text("+ Cash") }
            }
            if (m.txns.isEmpty()) Note("No transactions yet. Tap the sync button at the top once your Gmail is connected.")
        }
        items(if (showAll) m.txns else m.txns.take(40), key = { it.id }) { t -> TxnRow(t) { edit = t } }
        if (!showAll && m.txns.size > 40) item { TextButton(onClick = { showAll = true }) { Text("Show all ${m.txns.size}") } }
        item { VSpace(40) }
    }

    edit?.let { t -> CategoryDialog(t) { edit = null } }
    if (adding) AddCashDialog { adding = false }
}

@Composable
private fun BalanceChart(m: MonthView) {
    val pts = m.balanceSeries
    val startTs = Month.startTs(m.start).toFloat(); val endTs = Month.startTs(m.end).toFloat()
    val maxB = maxOf(pts.maxOf { it.second }, m.salary).toFloat(); val minB = minOf(0.0, pts.minOf { it.second }).toFloat()
    val lineColor = Mc.gold; val idealColor = MaterialTheme.colorScheme.outline; val zeroColor = Mc.red
    Canvas(Modifier.fillMaxWidth().height(150.dp)) {
        fun x(ts: Float) = (ts - startTs) / (endTs - startTs) * size.width
        fun y(b: Float) = size.height - (b - minB) / (maxB - minB).coerceAtLeast(1f) * size.height
        // ideal straight line from salary to zero
        drawLine(idealColor, Offset(0f, y(maxB)), Offset(size.width, y(0f)), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f)))
        drawLine(zeroColor.copy(alpha = 0.4f), Offset(0f, y(0f)), Offset(size.width, y(0f)), 1.5f)
        val path = Path()
        pts.forEachIndexed { i, p ->
            val px = x(p.first.toFloat()); val py = y(p.second.toFloat())
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        drawPath(path, lineColor, style = Stroke(width = 5f))
        pts.lastOrNull()?.let { drawCircle(lineColor, 8f, Offset(x(it.first.toFloat()), y(it.second.toFloat()))) }
    }
    Note("Gold: your balance from each alert. Dashed: an even run-down from salary to zero. Above the dashes is good.")
}

@Composable
private fun TxnRow(t: Txn, onClick: () -> Unit) {
    val c = Cats.get(t.category)
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(c.emoji, Modifier.padding(end = 10.dp), style = MaterialTheme.typography.titleLarge)
        Column(Modifier.weight(1f)) {
            Text(t.merchant, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Text("${tFmt.format(Date(t.ts))} · ${c.label}" + if (t.account.isNotBlank()) " · …${t.account}" else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(rands(t.amount, true), color = if (t.amount > 0) Mc.green else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
fun CategoryPicker(selected: String, onPick: (String) -> Unit) {
    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
        for (group in listOf(Kind.NEED to "Needs", Kind.WANT to "Wants", Kind.INCOME to "Money in", Kind.MOVE to "Moves between accounts")) {
            Text(group.second, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (c in Cats.all.filter { it.kind == group.first }) {
                    FilterChip(selected = c.key == selected, onClick = { onPick(c.key) }, label = { Text("${c.emoji} ${c.label}") })
                }
            }
        }
    }
}

@Composable
private fun CategoryDialog(t: Txn, onDone: () -> Unit) {
    var cat by remember { mutableStateOf(t.category) }
    var always by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("${rands(t.amount, true)} · ${t.merchant}") },
        text = {
            Column {
                if (t.raw.isNotBlank()) Text(t.raw.take(220), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                CategoryPicker(cat) { cat = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(always, { always = it }); Text("Always use this for \"${t.merchant}\"")
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                Store.setCategory(t.id, cat)
                if (always) { Store.putRule(t.merchant, cat); Store.recategorizeMerchant(t.merchant, cat) }
                Bus.bump(); onDone()
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (t.source == "manual") TextButton(onClick = { Store.deleteTxn(t.id); Bus.bump(); onDone() }) { Text("Delete", color = Mc.red) }
                TextButton(onClick = onDone) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun AddCashDialog(onDone: () -> Unit) {
    var amount by remember { mutableStateOf("") }
    var what by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf("other") }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Add a cash spend") },
        text = {
            Column {
                Note("Cash doesn't send a bank alert, so add it here.")
                Field("Amount (R)", "", { amount = it }, number = true)
                Field("What was it?", "", { what = it })
                CategoryPicker(cat) { cat = it }
            }
        },
        confirmButton = {
            Button(onClick = {
                val a = amount.replace(",", ".").toDoubleOrNull()
                if (a != null && a > 0) {
                    val now = System.currentTimeMillis()
                    Store.insertTxn(Txn(ts = now, date = java.time.LocalDate.now().toString(), amount = -a, account = "", merchant = what.ifBlank { "Cash" },
                        kind = "cash", balance = null, category = cat, source = "manual", key = "manual-$now"))
                    Bus.bump()
                }
                onDone()
            }) { Text("Add") }
        },
        dismissButton = { OutlinedButton(onClick = onDone) { Text("Cancel") } },
    )
}
