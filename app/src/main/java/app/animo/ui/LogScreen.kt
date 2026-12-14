package app.animo.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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

/** Registro del día: los mismos contadores que las notificaciones, más sustancias. Se guarda al tocar. */
@Composable
fun LogScreen(modifier: Modifier) {
    val ctx = LocalContext.current
    val dao = remember { Db.dao(ctx) }
    val scope = rememberCoroutineScope()
    val items by remember { dao.itemsFlow() }.collectAsState(initial = emptyList())
    var offset by remember { mutableLongStateOf(0L) }
    val day = Time.today().minusDays(offset)
    val logs by remember(day) { dao.logsFlow(day.toString()) }.collectAsState(initial = emptyList())
    val amounts = logs.associate { it.itemId to it.amount }

    fun set(item: Item, value: Double) {
        scope.launch(Dispatchers.IO) {
            dao.upsertLog(ItemLog(day.toString(), item.id, value))
            if (item.kind == Item.SUB) {
                val dl = dao.dayLog(day.toString())
                dao.upsertDayLog(DayLog(day.toString(), dl?.medsAt, System.currentTimeMillis()))
            }
            Reminders.ensure(ctx)
            Aggregator.compute(ctx, day)
        }
    }

    val active = items.filter { it.active && it.createdDay <= day.toString() }

    Column(modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("Registro del día", style = MaterialTheme.typography.headlineSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { if (offset < 7) offset++ }) { Text("←") }
            Text(if (offset == 0L) "Hoy, $day" else day.toString())
            TextButton(onClick = { if (offset > 0) offset-- }) { Text("→") }
        }
        if (active.isEmpty()) {
            Text("No hay ítems activos. Agregalos en Ajustes.")
            return@Column
        }
        listOf(Item.MED to "Diarias", Item.SUPP to "Suplementos", Item.SUB to "Sustancias (unidades)").forEach { (kind, title) ->
            val group = active.filter { it.kind == kind }
            if (group.isEmpty()) return@forEach
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            group.forEach { item ->
                val v = amounts[item.id] ?: 0.0
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("${item.glyph}  ${item.name}", modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { set(item, (v - 1).coerceAtLeast(0.0)) }) { Text("−") }
                    val max = if (item.kind == Item.SUB) "" else " / ${item.maxPerDay}"
                    Text("%.0f$max".format(v), modifier = Modifier.padding(horizontal = 12.dp))
                    OutlinedButton(onClick = {
                        val next = if (item.kind != Item.SUB && v + 1 > item.maxPerDay) 0.0 else v + 1
                        set(item, next)
                    }) { Text("+") }
                }
            }
        }
        Text(
            "En la notificación, cada toque suma 1; al pasar del máximo vuelve a 0. Las diarias sin tocar cuentan como no tomadas.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 16.dp),
        )
    }
}
