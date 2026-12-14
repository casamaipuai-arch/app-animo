package app.animo.logic

import kotlin.math.abs

data class MetricDef(
    val key: String,
    val label: String,
    val unit: String,
    val decimals: Int = 0,
)

/** Métricas de la fase 1, en el orden en que se muestran. */
val METRICS = listOf(
    MetricDef("sleep_h", "Sueño estimado", "h", 1),
    MetricDef("bed_h", "Hora de dormir", "h", 1),
    MetricDef("wake_h", "Hora de levantarse", "h", 1),
    MetricDef("steps", "Pasos", ""),
    MetricDef("sedentary_min", "Quietud de día (9 a 21)", "min"),
    MetricDef("unlocks", "Desbloqueos", ""),
    MetricDef("screen_min", "Pantalla encendida", "min"),
    MetricDef("night_screen_min", "Pantalla de noche (23 a 5)", "min"),
    MetricDef("passive_min", "Consumo pasivo (video, redes)", "min"),
    MetricDef("whatsapp_min", "Tiempo en WhatsApp", "min"),
    MetricDef("gambling_min", "Apps de apuestas", "min"),
    MetricDef("km", "Distancia recorrida", "km", 1),
    MetricDef("radius_km", "Radio de movimiento", "km", 1),
    MetricDef("away_h", "Horas fuera de casa", "h", 1),
    MetricDef("work_h", "Horas en el trabajo", "h", 1),
    MetricDef("still_home_h", "Quieto en casa (10 a 23)", "h", 2),
    MetricDef("idle_alone_h", "Tiempo muerto solo", "h", 2),
    MetricDef("voices_pct", "Voces alrededor (en casa)", "%"),
    MetricDef("night_out_min", "Fuera de casa de noche", "min"),
    MetricDef("wa_in", "Mensajes recibidos (WhatsApp)", ""),
    MetricDef("wa_senders", "Personas que te escribieron", ""),
    MetricDef("purchases", "Compras (MercadoPago)", ""),
    MetricDef("purchase_amount", "Monto gastado", "$"),
    MetricDef("meds_pct", "Diarias tomadas", "%"),
    MetricDef("stim_units", "Estimulantes (cafeína, metilfenidato, armodafinilo)", ""),
)

object Stats {
    fun median(v: List<Double>): Double? {
        if (v.isEmpty()) return null
        val s = v.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
    }

    /** z robusto: (x − mediana) / (1,4826 · MAD), recortado a ±4. */
    fun robustZ(x: Double, base: List<Double>): Double? {
        if (base.size < 7) return null
        val med = median(base) ?: return null
        val mad = median(base.map { abs(it - med) }) ?: return null
        val scale = 1.4826 * mad
        if (scale < 1e-9) return if (x == med) 0.0 else null
        return ((x - med) / scale).coerceIn(-4.0, 4.0)
    }
}
