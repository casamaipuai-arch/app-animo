package app.animo.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId

object Prefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    fun reminderHour(ctx: Context): Int = p(ctx).getInt("reminder_hour", 9)
    fun setReminderHour(ctx: Context, h: Int) = p(ctx).edit().putInt("reminder_hour", h.coerceIn(0, 23)).apply()

    /** Primer día con registro de reproducción de audio (desde que el listener la empezó a mirar). */
    fun playSince(ctx: Context): String? = p(ctx).getString("play_since", null)
    fun markPlaySince(ctx: Context) {
        if (playSince(ctx) == null) p(ctx).edit().putString("play_since", Time.today().toString()).apply()
    }

    /** Wifi de casa (nombres de red). Conectado a uno = estás en casa. */
    fun homeWifis(ctx: Context): Set<String> = p(ctx).getStringSet("home_wifis", emptySet())!!.toSet()
    fun setHomeWifis(ctx: Context, s: Set<String>) = p(ctx).edit().putStringSet("home_wifis", s).apply()

    /** Escucha de sonido ambiente activada. */
    fun soundOn(ctx: Context): Boolean = p(ctx).getBoolean("sound_on", false)
    fun setSoundOn(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("sound_on", on).apply()

    /** Preguntas "¿qué estabas haciendo?" hechas hoy (máximo 3 por día). */
    fun asksToday(ctx: Context): Int =
        if (p(ctx).getString("ask_day", null) == Time.today().toString()) p(ctx).getInt("ask_n", 0) else 0
    fun countAsk(ctx: Context) = p(ctx).edit()
        .putString("ask_day", Time.today().toString()).putInt("ask_n", asksToday(ctx) + 1).apply()

    /** Casa marcada a mano (o null si todavía no se marcó). */
    fun home(ctx: Context): Pair<Double, Double>? =
        places(ctx).firstOrNull { it.id == Place.HOME }?.coords()

    fun place(ctx: Context, id: String): Place? = places(ctx).firstOrNull { it.id == id }

    /** Lugares guardados. Casa y Trabajo siempre están (marcados o no); después los que agregues. */
    fun places(ctx: Context): List<Place> {
        val sp = p(ctx)
        val raw = sp.getString("places", null)
        val list = if (raw == null) {
            // Migración desde la versión que solo guardaba la casa.
            val lat = sp.getString("home_lat", null)?.toDoubleOrNull()
            val lon = sp.getString("home_lon", null)?.toDoubleOrNull()
            listOf(
                Place(Place.HOME, "Casa", lat, lon, null),
                Place(Place.WORK, "Trabajo", null, null, null),
            ).also { save(ctx, it) }
        } else {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { Place.fromJson(arr.getJSONObject(it)) }
        }
        return list
    }

    fun setPlace(ctx: Context, id: String, lat: Double, lon: Double) =
        save(ctx, places(ctx).map {
            if (it.id == id) it.copy(lat = lat, lon = lon, markedAt = System.currentTimeMillis()) else it
        })

    fun addPlace(ctx: Context, name: String) =
        save(ctx, places(ctx) + Place("p" + System.currentTimeMillis(), name, null, null, null))

    fun removePlace(ctx: Context, id: String) {
        if (id == Place.HOME || id == Place.WORK) return
        save(ctx, places(ctx).filter { it.id != id })
    }

    private fun save(ctx: Context, list: List<Place>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        p(ctx).edit().putString("places", arr.toString()).apply()
    }
}

data class Place(val id: String, val name: String, val lat: Double?, val lon: Double?, val markedAt: Long?) {
    fun coords(): Pair<Double, Double>? = if (lat != null && lon != null) lat to lon else null

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).apply {
        if (lat != null && lon != null) { put("lat", lat); put("lon", lon) }
        if (markedAt != null) put("at", markedAt)
    }

    companion object {
        const val HOME = "home"
        const val WORK = "work"
        fun fromJson(o: JSONObject) = Place(
            o.getString("id"), o.getString("name"),
            if (o.has("lat")) o.getDouble("lat") else null,
            if (o.has("lon")) o.getDouble("lon") else null,
            if (o.has("at")) o.getLong("at") else null,
        )
    }
}

object Time {
    val zone: ZoneId get() = ZoneId.systemDefault()
    fun today(): LocalDate = LocalDate.now(zone)
    fun start(d: LocalDate): Long = d.atStartOfDay(zone).toInstant().toEpochMilli()
    const val HOUR = 3_600_000L
    const val MIN = 60_000L
}

fun sha(s: String): String =
    MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }.take(24)
