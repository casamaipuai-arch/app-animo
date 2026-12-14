package app.animo.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.animo.collect.Reminders
import app.animo.data.DayLog
import app.animo.data.Db
import app.animo.data.Item
import app.animo.data.ItemLog
import app.animo.data.Time
import app.animo.logic.Aggregator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LogScreen(modifier: Modifier) {
    val ctx = LocalContext.current
    val dao = remember { Db.dao(ctx) }
    val scope = rememberCoroutineScope()
    val items by remember { dao.itemsFlow() }.collectAsState(initial = emptyList())
    var offset by remember { mutableStateOf(0L) }
    val day = Time.today().minusDays(offset)
    val amounts = remember { mutableStateMapOf<Long, Double>() }
    var dayLog by remember { mutableStateOf<DayLog?>(null) }
    var saved by remember { mutableStateOf(false) }

    LaunchedEffect(day) {
        val (logs, dl) = withContext(Dispatchers.IO) { dao.logs(day.toString()) to dao.dayLog(day.toString()) }
        amounts.clear()
        logs.forEach { amounts[it.itemId] = it.amount }
        dayLog = dl
        saved = false
    }

    val active = items.filter { it.active && it.createdDay <= day.toString() }
    val meds = active.filter { it.kind == Item.MED }
    val subs = active.filter { it.kind == Item.SUB }

    Column(modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("Registro del día", style = MaterialTheme.typography.headlineSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { if (offset < 7) offset++ }) { Text("←") }
            Text(if (offset == 0L) "Hoy, $day" else day.toString())
            TextButton(onClick = { if (offset > 0) offset-- }) { Text("→") }
        }
        if (active.isEmpty()) {
            Text("Todavía no cargaste medicamentos ni sustancias. Agregalos en Ajustes.")
            return@Column
        }
        if (meds.isNotEmpty()) {
            Text("Medicación y suplementos", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            meds.forEach { m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = (amounts[m.id] ?: 0.0) > 0,
                        onCheckedChange = { amounts[m.id] = if (it) 1.0 else 0.0; saved = false },
                    )
                    Text(m.name)
                }
            }
        }
        if (subs.isNotEmpty()) {
            Text("Sustancias (unidades)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            subs.forEach { s ->
                val v = amounts[s.id] ?: 0.0
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(s.name, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { amounts[s.id] = (v - 1).coerceAtLeast(0.0); saved = false }) { Text("−") }
                    Text("%.0f".format(v), modifier = Modifier.padding(horizontal = 12.dp))
                    OutlinedButton(onClick = { amounts[s.id] = v + 1; saved = false }) { Text("+") }
                }
            }
        }
        Button(
            modifier = Modifier.padding(top = 16.dp).fillMaxWidth(),
            onClick = {
                scope.launch(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    active.forEach { dao.upsertLog(ItemLog(day.toString(), it.id, amounts[it.id] ?: 0.0)) }
                    val dl = DayLog(
                        day.toString(),
                        medsAt = if (meds.isNotEmpty()) now else dayLog?.medsAt,
                        subsAt = if (subs.isNotEmpty()) now else dayLog?.subsAt,
                    )
                    dao.upsertDayLog(dl)
                    Reminders.ensure(ctx)
                    Aggregator.compute(ctx, day)
                    withContext(Dispatchers.Main) { dayLog = dl; saved = true }
                }
            },
        ) { Text("Guardar registro") }
        val status = when {
            saved -> "Guardado."
            dayLog?.medsAt != null || dayLog?.subsAt != null -> "Este día ya tiene registro. Podés corregirlo y volver a guardar."
            else -> "Sin registro. Si no guardás, la medicación de este día cuenta como no tomada."
        }
        Text(status, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
    }
}
