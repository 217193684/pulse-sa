@file:OptIn(ExperimentalMaterial3Api::class)

package za.co.moneycoach.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.launch
import za.co.moneycoach.data.Cats
import za.co.moneycoach.data.Prefs
import za.co.moneycoach.data.Store
import za.co.moneycoach.moves.MoveWorker
import za.co.moneycoach.sync.Jobs
import za.co.moneycoach.sync.MailSync

private fun d(s: String) = s.replace(",", ".").replace(" ", "").toDoubleOrNull()
private fun fmt(x: Double) = if (x == 0.0) "" else if (x % 1.0 == 0.0) x.toLong().toString() else x.toString()

@Composable
fun SettingsScreen(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tick by Bus.tick.collectAsState()
    var syncMsg by remember { mutableStateOf(Prefs.lastSyncMsg) }
    var syncing by remember { mutableStateOf(false) }
    var pasteMsg by remember { mutableStateOf("") }
    var paste by remember { mutableStateOf("") }
    var listenerOn by remember { mutableStateOf(false) }
    var movesOn by remember { mutableStateOf(Prefs.movesOn) }
    var version by remember { mutableStateOf(0) } // forces fields to re-read after a paste
    var batteryOk by remember { mutableStateOf(false) }

    LaunchedEffect(tick) {
        listenerOn = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
        batteryOk = ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true
        syncMsg = Prefs.lastSyncMsg
    }

    val bgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) runCatching {
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
        }
        Bus.bump()
    }
    val fgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.any { it }) {
            Prefs.movesOn = true; movesOn = true; Jobs.scheduleMoves(ctx)
            if (Build.VERSION.SDK_INT >= 29 && !MoveWorker.hasBackground(ctx)) bgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
        Bus.bump()
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (!Prefs.isSetup) Panel(color = MaterialTheme.colorScheme.primaryContainer) {
            Text("Welcome, let's connect your money", style = MaterialTheme.typography.titleLarge)
            Note("1. Paste the setup block Claude gave you (budgets, pots, rules).\n2. Connect Gmail so bank alerts flow in.\n3. Optional: Claude key for ideas, movement for nudges.",
                MaterialTheme.colorScheme.onPrimaryContainer)
        }

        Section("1 · Setup paste")
        Panel {
            Note("Paste the block from your chat with Claude. It fills salary, budgets, pots, shop rules and more. You can paste again any time to change things.")
            Field("Setup block", "", { paste = it }, lines = 4)
            Button(onClick = {
                pasteMsg = try { Prefs.applySetup(paste) } catch (e: Exception) { "That didn't read as a setup block: ${e.message}" }
                version++; Bus.bump()
            }) { Text("Apply") }
            if (pasteMsg.isNotBlank()) Note(pasteMsg, if (pasteMsg.startsWith("Applied")) Mc.green else Mc.red)
        }

        Section("2 · Bank alerts from Gmail")
        Panel {
            Note("Uses a Gmail app password (not your normal password) and only searches emails from Standard Bank. " +
                "Make one at myaccount.google.com/apppasswords — it needs 2-Step Verification on.")
            Field("Gmail address", Prefs.gmail, { Prefs.gmail = it })
            Field("16-letter app password", Prefs.gmailPass, { Prefs.gmailPass = it }, secret = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !syncing, onClick = {
                    syncing = true
                    scope.launch {
                        val first = !Store.hasTxns()
                        val r = MailSync.run(ctx, if (first) 35 else 7)
                        syncMsg = r.message; syncing = false
                    }
                }) { Text(if (syncing) "Checking…" else "Connect & sync") }
            }
            Note(syncMsg, if (syncMsg.startsWith("Synced")) Mc.green else MaterialTheme.colorScheme.onSurfaceVariant)
            VSpace(8)
            Text(if (listenerOn) "⚡ Instant alerts: on" else "⚡ Instant alerts: off", fontWeight = FontWeight.Bold)
            Note("Without this the app checks every 15 minutes. With it, the app fetches the email the moment Gmail shows the bank notification.")
            if (!listenerOn) OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
                Text("Allow notification access")
            }
            VSpace(6)
            if (!batteryOk) {
                Note("Samsung may pause background syncing. Let it run:")
                OutlinedButton(onClick = {
                    runCatching {
                        ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
                    }
                }) { Text("Allow background running") }
            } else Note("✓ Background running allowed")
        }

        Section("3 · Claude (ideas, pitches, coach)")
        Panel {
            Note("Your own API key from console.anthropic.com. It's billed per use, separate from your Claude subscription, and the app stops at your monthly cap.")
            Field("Claude API key", Prefs.claudeKey, { Prefs.claudeKey = it }, secret = true)
            Field("Monthly AI cap (R)", fmt(Prefs.aiCapZar), { s -> d(s)?.let { Prefs.aiCapZar = it } }, number = true)
            Note("Spent this month: R%.2f".format(Prefs.aiSpentZar()))
            Field("Rands per US dollar", fmt(Prefs.zarPerUsd), { s -> d(s)?.let { Prefs.zarPerUsd = it } }, number = true)
        }

        Section("4 · Salary & budget")
        key(version) {
            Panel {
                Field("Salary after tax (R)", fmt(Prefs.salary), { s -> d(s)?.let { Prefs.salary = it } }, number = true)
                Field("Usual salary day", Prefs.salaryDay.toString(), { s -> s.toIntOrNull()?.let { Prefs.salaryDay = it } }, number = true)
                Field("Your account numbers, last 4 (comma separated)", Prefs.accounts, { Prefs.accounts = it })
                Field("Savings account, last 4", Prefs.savingsAccount, { Prefs.savingsAccount = it })
                Text("Needs (monthly)", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                for (c in Cats.needs) BudgetField(c.key, "${c.emoji} ${c.label}")
                Text("Wants caps (optional)", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                for (c in Cats.wants) BudgetField(c.key, "${c.emoji} ${c.label}")
                Text("Pots from the leftover (monthly)", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                for (p in Cats.pots) {
                    Field("${p.emoji} ${p.label}", fmt(Prefs.potPlan[p.key] ?: 0.0), { s ->
                        Prefs.potPlan = Prefs.potPlan + (p.key to (d(s) ?: 0.0))
                    }, number = true)
                }
                Field("Trip goal (R)", fmt(Prefs.tripGoal), { s -> d(s)?.let { Prefs.tripGoal = it } }, number = true)
                Field("Buffer goal (R)", fmt(Prefs.bufferGoal), { s -> d(s)?.let { Prefs.bufferGoal = it } }, number = true)
                Field("Leave days available", fmt(Prefs.leaveDays), { s -> d(s)?.let { Prefs.leaveDays = it } }, number = true)
            }

            Section("5 · About you (helps the ideas)")
            Panel {
                Field("About me", Prefs.about, { Prefs.about = it }, lines = 3)
                Field("Where you live", Prefs.homeArea, { Prefs.homeArea = it })
            }
        }

        Section("6 · Movement & nearby places")
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Notice when life is only home and work", fontWeight = FontWeight.Bold)
                    Note("Logs a location point every ~15 min. Points stay on this phone; Claude only sees a one-line summary.")
                }
                Switch(checked = movesOn, onCheckedChange = { on ->
                    if (on) fgLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    else { Prefs.movesOn = false; movesOn = false; Jobs.scheduleMoves(ctx); Bus.bump() }
                })
            }
            if (movesOn && !MoveWorker.hasBackground(ctx)) {
                Note("Set Location to \"Allow all the time\" so it works with the app closed.", Mc.amber)
                OutlinedButton(onClick = {
                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
                }) { Text("Open app permissions") }
            }
            FilledTonalButton(onClick = {
                scope.launch {
                    val p = Store.lastPoint()
                    if (p != null) { Prefs.homeLat = p.lat; Prefs.homeLng = p.lng; pasteMsg = "Home set." }
                    else pasteMsg = "No location yet — turn movement on and wait 15 minutes, or open Maps once."
                    Bus.bump()
                }
            }) { Text("Set home to my last location") }
            if (Prefs.homeLat != 0.0) Note("Home: %.4f, %.4f".format(Prefs.homeLat, Prefs.homeLng))
            Field("Petrol price (R per litre)", fmt(Prefs.petrolPrice), { s -> d(s)?.let { Prefs.petrolPrice = it } }, number = true)
            Field("Car uses (litres per 100 km)", fmt(Prefs.litresPer100), { s -> d(s)?.let { Prefs.litresPer100 = it } }, number = true)
        }
        VSpace(60)
    }
}

@Composable
private fun BudgetField(cat: String, label: String) {
    Field(label, fmt(Prefs.budgets[cat] ?: 0.0), { s -> Prefs.budgets = Prefs.budgets + (cat to (d(s) ?: 0.0)) }, number = true)
}
