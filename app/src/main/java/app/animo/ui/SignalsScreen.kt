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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.animo.data.Daily
import app.animo.data.Db
import app.animo.data.Time
import app.animo.data.CustomSignals
import app.animo.data.allMetrics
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
fun SignalsScreen(modifier: Modifier, onOpen: (String) -> Unit, onCreate: () -> Unit) {
    val ctx = LocalContext.current
    val metrics = remember { allMetrics(ctx) }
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
        items(metrics, key = { it.key }) { m ->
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
        item {
            OutlinedButton(onClick = onCreate, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                Text("+ Crear señal")
            }
        }
    }
}

@Composable
fun zColor(z: Double): Color = when {
    abs(z) >= 2 -> Color(0xFFD32F2F)
    abs(z) >= 1 -> Color(0xFFF57C00)
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

private enum class Range(val label: String, val days: Int) {
    YEAR("Anual", 365), D120("120 días", 120), D30("30 días", 30), WEEK("Semana", 7)
}

private val DOW = listOf("L", "M", "X", "J", "V", "S", "D")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChartScreen(key: String, modifier: Modifier, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val m = remember(key) { allMetrics(ctx).firstOrNull { it.key == key } ?: MetricDef(key, key, "") }
    val custom = remember(key) { CustomSignals.all(ctx).firstOrNull { it.key == key } }
    var confirmDelete by remember { mutableStateOf(false) }
    val rows by remember { Db.dao(ctx).dailyFlow() }.collectAsState(initial = emptyList())
    val data = remember(rows) { rows.parsed() }
    var range by rememberSaveable { mutableStateOf(Range.D30) }
    val today = Time.today()
    val days = (range.days - 1 downTo 0).map { today.minusDays(it.toLong()) }
    val daily = days.map { data[it.toString()]?.num(key) }
    // Anual: promedio por semana, para que se vea la tendencia y no el ruido de cada día.
    val values: List<Double?> = if (range == Range.YEAR)
        daily.chunked(7).map { w -> w.filterNotNull().takeIf { it.isNotEmpty() }?.average() }
    else daily
    val known = values.filterNotNull()
    val med = Stats.median(daily.dropLast(1).filterNotNull())
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelSmall

    Column(modifier.fillMaxSize().padding(16.dp)) {
        TextButton(onClick = onBack) { Text("← Volver") }
        Text(m.label, style = MaterialTheme.typography.headlineSmall)
        if (custom != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(custom.describe(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            if (confirmDelete) TextButton(onClick = { CustomSignals.remove(ctx, custom.id); onBack() }) {
                Text("Sí, borrar", color = MaterialTheme.colorScheme.error)
            } else TextButton(onClick = { confirmDelete = true }) { Text("Borrar señal") }
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Range.entries.forEachIndexed { i, r ->
                SegmentedButton(
                    selected = range == r,
                    onClick = { range = r },
                    shape = SegmentedButtonDefaults.itemShape(i, Range.entries.size),
                    icon = {},
                ) { Text(r.label, maxLines = 1, style = MaterialTheme.typography.labelMedium) }
            }
        }
        Text(
            when (range) {
                Range.YEAR -> "Último año, promedio por semana."
                Range.WEEK -> "Últimos 7 días."
                else -> "Últimos ${range.days} días."
            } + " Línea punteada: tu mediana.",
            style = MaterialTheme.typography.bodySmall,
        )
        if (known.isEmpty() || (range != Range.WEEK && known.size < 2)) {
            Text("Todavía no hay suficientes datos para este rango.", modifier = Modifier.padding(top = 24.dp))
            return@Column
        }

        if (range == Range.WEEK) {
            val top = maxOf(known.max(), med ?: 0.0)
            val bottom = minOf(0.0, known.min())
            val span = (top - bottom).takeIf { it > 0 } ?: 1.0
            Canvas(Modifier.fillMaxWidth().height(260.dp).padding(vertical = 16.dp)) {
                val labelH = 18.dp.toPx()
                val chartH = size.height - 2 * labelH
                val slot = size.width / 7
                val barW = slot * 0.6f
                fun y(v: Double) = (labelH + chartH * (1 - (v - bottom) / span)).toFloat()
                med?.let {
                    drawLine(grid, Offset(0f, y(it)), Offset(size.width, y(it)), strokeWidth = 3f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f)))
                }
                days.forEachIndexed { i, d ->
                    val cx = slot * i + slot / 2
                    val v = values[i]
                    if (v != null) {
                        val y0 = y(maxOf(0.0, bottom))
                        val y1 = y(v)
                        drawRoundRect(
                            line, topLeft = Offset(cx - barW / 2, minOf(y0, y1)),
                            size = Size(barW, abs(y0 - y1).coerceAtLeast(2f)),
                            cornerRadius = CornerRadius(6f, 6f),
                        )
                        val t = measurer.measure(fmtShort(v, m), small.copy(color = labelColor))
                        drawText(t, topLeft = Offset(cx - t.size.width / 2, minOf(y0, y1) - t.size.height))
                    }
                    val dl = measurer.measure(DOW[d.dayOfWeek.value - 1], small.copy(color = labelColor))
                    drawText(dl, topLeft = Offset(cx - dl.size.width / 2, size.height - dl.size.height))
                }
            }
        } else {
            val lo = minOf(known.min(), med ?: known.min())
            val hi = maxOf(known.max(), med ?: known.max())
            val span = (hi - lo).takeIf { it > 0 } ?: 1.0
            val dots = range == Range.D30
            Canvas(Modifier.fillMaxWidth().height(240.dp).padding(vertical = 16.dp)) {
                fun x(i: Int) = size.width * i / (values.size - 1).coerceAtLeast(1)
                fun y(v: Double) = (size.height * (1 - (v - lo) / span)).toFloat()
                med?.let {
                    drawLine(grid, Offset(0f, y(it)), Offset(size.width, y(it)), strokeWidth = 3f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f)))
                }
                // Tramos continuos (sin días faltantes), cada uno como curva suave.
                val segments = mutableListOf<MutableList<Offset>>()
                var cur: MutableList<Offset>? = null
                values.forEachIndexed { i, v ->
                    if (v == null) { cur = null; return@forEachIndexed }
                    val c = cur ?: mutableListOf<Offset>().also { cur = it; segments += it }
                    c += Offset(x(i), y(v))
                }
                for (pts in segments) {
                    drawPath(smoothPath(pts, size.height), line, style = Stroke(width = if (dots) 4f else 3.5f, cap = StrokeCap.Round))
                    if (dots || pts.size == 1) pts.forEach { drawCircle(line, radius = 5f, center = it) }
                }
            }
        }
        Row {
            Text("mín ${fmt(known.min(), m)}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Text("mediana ${fmt(med, m)}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Text("máx ${fmt(known.max(), m)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun fmtShort(v: Double, m: MetricDef): String {
    if (m.key == "bed_h" || m.key == "wake_h") return fmt(v, m)
    return if (m.decimals == 0 || abs(v) >= 100) "%,.0f".format(v) else "%,.${m.decimals}f".format(v)
}

/** Curva Catmull-Rom (suavizada a la mitad) que pasa por todos los puntos. */
private fun smoothPath(p: List<Offset>, maxY: Float): Path {
    val path = Path()
    if (p.isEmpty()) return path
    path.moveTo(p[0].x, p[0].y)
    val k = 0.14f // 1/6 sería Catmull-Rom completo; un poco menos para que la curva no exagere los picos
    for (i in 0 until p.size - 1) {
        val p0 = p[maxOf(i - 1, 0)]
        val p1 = p[i]
        val p2 = p[i + 1]
        val p3 = p[minOf(i + 2, p.size - 1)]
        val c1 = Offset(p1.x + (p2.x - p0.x) * k, (p1.y + (p2.y - p0.y) * k).coerceIn(0f, maxY))
        val c2 = Offset(p2.x - (p3.x - p1.x) * k, (p2.y - (p3.y - p1.y) * k).coerceIn(0f, maxY))
        path.cubicTo(c1.x, c1.y, c2.x, c2.y, p2.x, p2.y)
    }
    return path
}
