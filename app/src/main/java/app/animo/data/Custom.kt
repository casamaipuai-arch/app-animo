package app.animo.data

import android.content.Context
import app.animo.logic.METRICS
import app.animo.logic.MetricDef
import org.json.JSONArray
import org.json.JSONObject

/**
 * Señal creada por el usuario. Se guarda como una métrica más ("c_<id>") en el JSON diario,
 * así entra en Señales, gráficos, exportación y puntaje igual que las fijas.
 */
data class CustomSignal(
    val id: String,
    val name: String,
    val type: String,
    /** Paquete de la app, id del lugar o id del ítem contador, según [type]. */
    val target: String,
    /** Nombre visible de la app o del lugar. */
    val targetLabel: String,
    /** Solo para NOTIFS: contar únicamente las que contengan esta palabra. */
    val word: String? = null,
    /** Día de creación: las señales que solo se pueden registrar hacia adelante arrancan acá. */
    val since: String,
) {
    val key: String get() = "c_$id"

    fun metric(): MetricDef = when (type) {
        APP_TIME, AUDIO -> MetricDef(key, name, "min")
        PLACE -> MetricDef(key, name, "h", 1)
        else -> MetricDef(key, name, "")
    }

    fun describe(): String = when (type) {
        APP_TIME -> "Tiempo con $targetLabel abierta"
        APP_OPENS -> "Veces que abrís $targetLabel"
        AUDIO -> "Tiempo reproduciendo audio en $targetLabel"
        NOTIFS -> "Notificaciones de $targetLabel" + (word?.let { " que dicen \"$it\"" } ?: "")
        PLACE -> "Tiempo en $targetLabel"
        COUNTER -> "Contador manual (en Hábitos)"
        else -> type
    }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("type", type)
        .put("target", target).put("label", targetLabel).put("since", since).apply { word?.let { put("word", it) } }

    companion object {
        const val APP_TIME = "app_time"
        const val APP_OPENS = "app_opens"
        const val AUDIO = "audio"
        const val NOTIFS = "notifs"
        const val PLACE = "place"
        const val COUNTER = "counter"

        val TYPES = listOf(
            AUDIO to "Reproduciendo audio de una app (música, podcasts; cuenta con la pantalla apagada)",
            APP_TIME to "Tiempo con una app abierta",
            APP_OPENS to "Veces que abrís una app",
            NOTIFS to "Notificaciones que te llegan de una app",
            PLACE to "Tiempo en un lugar",
            COUNTER to "Contador manual (botón en la notificación de Hábitos)",
        )

        fun fromJson(o: JSONObject) = CustomSignal(
            o.getString("id"), o.getString("name"), o.getString("type"),
            o.getString("target"), o.optString("label", o.getString("target")),
            if (o.has("word")) o.getString("word") else null,
            o.optString("since", "2000-01-01"),
        )
    }
}

object CustomSignals {
    private fun p(ctx: Context) = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    fun all(ctx: Context): List<CustomSignal> {
        val raw = p(ctx).getString("custom_signals", null) ?: return emptyList()
        val arr = JSONArray(raw)
        return (0 until arr.length()).map { CustomSignal.fromJson(arr.getJSONObject(it)) }
    }

    fun add(ctx: Context, s: CustomSignal) = save(ctx, all(ctx) + s)

    fun remove(ctx: Context, id: String) = save(ctx, all(ctx).filter { it.id != id })

    private fun save(ctx: Context, list: List<CustomSignal>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        p(ctx).edit().putString("custom_signals", arr.toString()).commit()
    }

    /** Paquetes que tienen alguna señal de notificaciones (para que el listener los registre). */
    fun notifPackages(ctx: Context): Set<String> =
        all(ctx).filter { it.type == CustomSignal.NOTIFS }.map { it.target }.toSet()
}

/** Todas las métricas: las fijas y después las creadas por el usuario. */
fun allMetrics(ctx: Context): List<MetricDef> = METRICS + CustomSignals.all(ctx).map { it.metric() }
