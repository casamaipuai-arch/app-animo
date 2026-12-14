package app.animo.data

import android.content.Context
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId

object Prefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    fun reminderHour(ctx: Context): Int = p(ctx).getInt("reminder_hour", 9)
    fun setReminderHour(ctx: Context, h: Int) = p(ctx).edit().putInt("reminder_hour", h.coerceIn(0, 23)).apply()

    fun home(ctx: Context): Pair<Double, Double>? {
        val lat = p(ctx).getString("home_lat", null)?.toDoubleOrNull() ?: return null
        val lon = p(ctx).getString("home_lon", null)?.toDoubleOrNull() ?: return null
        return lat to lon
    }

    fun setHome(ctx: Context, lat: Double, lon: Double) =
        p(ctx).edit().putString("home_lat", lat.toString()).putString("home_lon", lon.toString()).apply()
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
