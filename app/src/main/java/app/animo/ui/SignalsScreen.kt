package app.animo.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.animo.data.Daily
import app.animo.data.Db
import app.animo.data.Time
import app.animo.logic.METRICS
import app.animo.logic.MetricDef
import app.animo.logic.Stats
import org.json.JSONObject
import java.time.LocalDate
import kotlin.math.abs

private fun List<Daily>.parsed(): Map<String, JSONObject> = associate { it.day to JSONObject(it.values) }

private fun JSONObject.num(k: String): Double? = if (has(k)) optDouble(k).takeUnless { it.isNaN() } else null

fun fmt(v: Double?, m: MetricDef): String {
    if (v == null) return "—"
    if (m.key == "bed_h" || m.key == "wake_h") {
        val h = ((v % 24) + 24) % 24
        return "%d:%02d".format(h.toInt(), ((h - h.toInt()) * 60).toInt())
    }
    val s = if (m.decimals == 0) "%,.0f".format(v) else "%,.${m.decimals}f".format(v)
    return if (m.unit.isEmpty()) s else if (m.unit == "$") "$$s" else "$s ${m.unit}"
}

/** Valores de la base: los 28 días anteriores a [day]. */
private fun base(data: Map<String, JSONObject>, key: String, day: LocalDate): List<Double> =
    (1..28).mapNotNull { data[day.minusDays(it.toLong()).toString()]?.num(key) }

@Composable
fun SignalsScreen(modifier: Modifier, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val rows by remember { Db.dao(ctx).dailyFlow() }.collectAsState(initial = emptyList())
    val data = remember(rows) { rows.parsed() }
    val yesterday = Time.today().minusDays(1)
    val today = Time.today()

    LazyColumn(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text("Señales", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp))
            val days = rows.size
            Text(
                if (days < 28) "Armando tu línea base: $days de 28 días. Hasta entonces, los desvíos no son confiables."
                else "Ayer comparado con tus 28 días anteriores. z = cuánto se aparta de lo habitual en vos.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        items(METRICS) { m ->
            val y = data[yesterday.toString()]?.num(m.key)
            val t = data[today.toString()]?.num(m.key)
            val b = base(data, m.key, yesterday)
            val med = Stats.median(b)
            val z = y?.let { Stats.robustZ(it, b) }
            Column(
                Modifier.fillMaxWidth().clickable { onOpen(m.key) }.padding(vertical = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m.label, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    if (z != null) Text(
                        "z %+.1f".format(z),
                        color = zColor(z),
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    "Ayer ${fmt(y, m)} · base ${fmt(med, m)} · hoy hasta ahora ${fmt(t, m)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            HorizontalDivider()
        }
    }
}

@Composable
fun zColor(z: Double): Color = when {
    abs(z) >= 2 -> Color(0xFFD32F2F)
    abs(z) >= 1 -> Color(0xFFF57C00)
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun ChartScreen(key: String, modifier: Modifier, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val m = METRICS.first { it.key == key }
    val rows by remember { Db.dao(ctx).dailyFlow() }.collectAsState(initial = emptyList())
    val data = remember(rows) { rows.parsed() }
    val today = Time.today()
    val days = (59 downTo 0).map { today.minusDays(it.toLong()) }
    val values = days.map { data[it.toString()]?.num(key) }
    val known = values.filterNotNull()
    val med = Stats.median(known.dropLast(1))
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant

    Column(modifier.fillMaxSize().padding(16.dp)) {
        TextButton(onClick = onBack) { Text("← Volver") }
        Text(m.label, style = MaterialTheme.typography.headlineSmall)
        Text("Últimos 60 días. Línea punteada: tu mediana.", style = MaterialTheme.typography.bodySmall)
        if (known.size < 2) {
            Text("Todavía no hay suficientes datos.", modifier = Modifier.padding(top = 24.dp))
            return@Column
        }
        val lo = minOf(known.min(), med ?: known.min())
        val hi = maxOf(known.max(), med ?: known.max())
        val span = (hi - lo).takeIf { it > 0 } ?: 1.0
        Canvas(Modifier.fillMaxWidth().height(240.dp).padding(vertical = 16.dp)) {
            fun x(i: Int) = size.width * i / (days.size - 1)
            fun y(v: Double) = (size.height * (1 - (v - lo) / span)).toFloat()
            med?.let {
                drawLine(grid, Offset(0f, y(it)), Offset(size.width, y(it)), strokeWidth = 3f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f)))
            }
            var prev: Offset? = null
            values.forEachIndexed { i, v ->
                if (v == null) { prev = null; return@forEachIndexed }
                val p = Offset(x(i), y(v))
                prev?.let { drawLine(line, it, p, strokeWidth = 4f) }
                drawCircle(line, radius = 5f, center = p)
                prev = p
            }
        }
        Row {
            Text("mín ${fmt(known.min(), m)}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Text("mediana ${fmt(med, m)}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Text("máx ${fmt(known.max(), m)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}
