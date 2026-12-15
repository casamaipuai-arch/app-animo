package app.animo.logic

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import app.animo.data.AppDao
import app.animo.data.CustomSignal
import app.animo.data.CustomSignals
import app.animo.data.SoundSample
import app.animo.data.Daily
import app.animo.data.Db
import app.animo.data.Item
import app.animo.data.LocSample
import app.animo.data.Prefs
import app.animo.data.Time
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Convierte datos crudos en métricas diarias. Todo es aritmética explícita:
 * cada número se puede rastrear hasta su fórmula en este archivo.
 */
object Aggregator {

    suspend fun computeRecent(ctx: Context, days: Int) {
        val today = Time.today()
        for (i in days - 1 downTo 0) compute(ctx, today.minusDays(i.toLong()))
    }

    suspend fun compute(ctx: Context, d: LocalDate) {
        val dao = Db.dao(ctx)
        val v = mutableMapOf<String, Double?>()
        v += steps(dao, d)
        val custom = CustomSignals.all(ctx)
        v += usage(ctx, d, custom)
        v += location(ctx, dao, d, custom)
        v += notifications(dao, d)
        v += logs(dao, d)
        v += customOther(ctx, dao, d, custom)
        v += sound(dao, d)

        // Se combinan con lo ya guardado: si un dato crudo ya se borró, se conserva el valor viejo.
        val json = dao.daily(d.toString())?.let { JSONObject(it.values) } ?: JSONObject()
        v.forEach { (k, x) -> if (x != null && !x.isNaN()) json.put(k, x) }
        dao.upsertDaily(Daily(d.toString(), json.toString()))
    }

    suspend fun prune(ctx: Context) {
        val t = System.currentTimeMillis() - 14 * 24 * Time.HOUR
        val dao = Db.dao(ctx)
        dao.pruneSteps(t)
        dao.pruneLocs(t)
        dao.pruneNotifs(t)
        dao.prunePlays(t)
    }

    // ---------- Pasos ----------

    private suspend fun steps(dao: AppDao, d: LocalDate): Map<String, Double?> {
        val a = Time.start(d)
        val b = Time.start(d.plusDays(1))
        val list = dao.steps(a, b)
        val prev = dao.stepBefore(a)
        if (list.isEmpty()) {
            // Sin lecturas: 0 pasos solo si el servicio siguió vivo después (hay lecturas posteriores).
            return if (prev != null && dao.stepsAfter(b) > 0) mapOf("steps" to 0.0, "sedentary_min" to 720.0) else emptyMap()
        }
        val buckets = DoubleArray(48)
        var last = prev?.total
        var total = 0.0
        for (s in list) {
            val delta = when {
                last == null -> 0.0
                s.total >= last -> (s.total - last).toDouble()
                else -> s.total.toDouble() // el contador se reinició (reinicio del teléfono)
            }
            total += delta
            buckets[((s.ts - a) / (30 * Time.MIN)).toInt().coerceIn(0, 47)] += delta
            last = s.total
        }
        // Bloques de 30 min entre 9 y 21 con menos de 20 pasos.
        val nowIdx = if (d == Time.today()) ((System.currentTimeMillis() - a) / (30 * Time.MIN)).toInt() else 48
        val quiet = (18 until min(42, nowIdx)).count { buckets[it] < 20 } * 30.0
        return mapOf("steps" to total, "sedentary_min" to quiet)
    }

    // ---------- Uso del teléfono y sueño ----------

    fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }

    private fun usage(ctx: Context, d: LocalDate, custom: List<CustomSignal>): Map<String, Double?> {
        if (!hasUsageAccess(ctx)) return emptyMap()
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val a = Time.start(d)
        val b = Time.start(d.plusDays(1))
        val from = a - 6 * Time.HOUR
        val now = System.currentTimeMillis()
        val to = min(b, now)
        if (to <= a) return emptyMap()

        val ev = usm.queryEvents(from, to)
        val e = UsageEvents.Event()
        val screen = mutableListOf<LongArray>()
        var screenOn: Long? = null
        var unlocks = 0
        val fgStart = mutableMapOf<String, Long>()
        val fgTotal = mutableMapOf<String, Long>()
        val opens = mutableMapOf<String, Int>()
        var lastResumed: String? = null
        var sawAny = false

        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            sawAny = true
            val ts = e.timeStamp
            when (e.eventType) {
                UsageEvents.Event.SCREEN_INTERACTIVE -> if (screenOn == null) screenOn = ts
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                    screenOn?.let { screen += longArrayOf(it, ts) }
                    screenOn = null
                    lastResumed = null
                }
                UsageEvents.Event.KEYGUARD_HIDDEN -> if (ts >= a) unlocks++
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    fgStart[e.packageName] = ts
                    // Una "apertura" es entrar a la app viniendo de otra o con la pantalla recién prendida.
                    if (ts >= a && e.packageName != lastResumed) opens[e.packageName] = (opens[e.packageName] ?: 0) + 1
                    lastResumed = e.packageName
                }
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> {
                    val s = fgStart.remove(e.packageName)
                    if (s != null) {
                        val dur = overlap(s, ts, a, b)
                        if (dur > 0) fgTotal[e.packageName] = (fgTotal[e.packageName] ?: 0L) + dur
                    }
                }
            }
        }
        if (!sawAny) return emptyMap()
        screenOn?.let { screen += longArrayOf(it, to) }

        val out = mutableMapOf<String, Double?>()
        out["unlocks"] = unlocks.toDouble()
        out["screen_min"] = screen.sumOf { overlap(it[0], it[1], a, b) } / Time.MIN.toDouble()
        out["night_screen_min"] =
            (screen.sumOf { overlap(it[0], it[1], a - Time.HOUR, a + 5 * Time.HOUR) }) / Time.MIN.toDouble()

        val pm = ctx.packageManager
        var passive = 0L
        var gambling = 0L
        var whatsapp = 0L
        for ((pkg, ms) in fgTotal) {
            when (classify(pm, pkg)) {
                Cat.PASSIVE -> passive += ms
                Cat.GAMBLING -> gambling += ms
                Cat.WHATSAPP -> whatsapp += ms
                Cat.OTHER -> {}
            }
        }
        out["passive_min"] = passive / Time.MIN.toDouble()
        out["gambling_min"] = gambling / Time.MIN.toDouble()
        out["whatsapp_min"] = whatsapp / Time.MIN.toDouble()
        for (c in custom) when (c.type) {
            CustomSignal.APP_TIME -> out[c.key] = (fgTotal[c.target] ?: 0L) / Time.MIN.toDouble()
            CustomSignal.APP_OPENS -> out[c.key] = (opens[c.target] ?: 0).toDouble()
        }

        // Sueño de la noche que termina el día d: el tramo más largo con la pantalla apagada
        // entre las 18 del día anterior y las 14 del día d. Solo se calcula cuando ya pasaron las 14.
        val wStart = a - 6 * Time.HOUR
        val wEnd = a + 14 * Time.HOUR
        if (now >= wEnd) {
            val on = screen.filter { it[1] > wStart && it[0] < wEnd }.sortedBy { it[0] }
            var cursor = wStart
            var best = 0L
            var bestStart = 0L
            for (iv in on) {
                val gap = iv[0] - cursor
                if (gap > best) { best = gap; bestStart = cursor }
                cursor = max(cursor, iv[1])
            }
            if (wEnd - cursor > best) { best = wEnd - cursor; bestStart = cursor }
            if (best >= 2 * Time.HOUR) {
                out["sleep_h"] = best / Time.HOUR.toDouble()
                out["bed_h"] = (bestStart - a) / Time.HOUR.toDouble() + 24 // 25,5 = 1:30 de la madrugada
                out["wake_h"] = (bestStart + best - a) / Time.HOUR.toDouble()
            }
        }
        return out
    }

    private enum class Cat { PASSIVE, GAMBLING, WHATSAPP, OTHER }

    private val PASSIVE_PKGS = setOf(
        "com.google.android.youtube", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
        "com.instagram.android", "com.facebook.katana", "com.facebook.lite", "com.twitter.android",
        "com.reddit.frontpage", "com.netflix.mediaclient", "tv.twitch.android.app",
        "com.disney.disneyplus", "com.amazon.avod.thirdpartyclient", "com.hbo.hbonow",
        "com.wbd.stream", "com.pinterest", "com.snapchat.android", "com.kick.mobile",
    )
    private val GAMBLING_RE = Regex("(?i)(bet|casino|poker|bingo|apuesta|slots?\\b|codere|bplay|jugadeportiva|tragamonedas)")

    private fun classify(pm: PackageManager, pkg: String): Cat {
        if (pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b") return Cat.WHATSAPP
        if (pkg in PASSIVE_PKGS) return Cat.PASSIVE
        val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
        val label = info?.let { pm.getApplicationLabel(it).toString() }.orEmpty()
        if (GAMBLING_RE.containsMatchIn(pkg) || GAMBLING_RE.containsMatchIn(label)) return Cat.GAMBLING
        if (info != null && (info.category == ApplicationInfo.CATEGORY_VIDEO || info.category == ApplicationInfo.CATEGORY_SOCIAL))
            return Cat.PASSIVE
        return Cat.OTHER
    }

    // ---------- Ubicación ----------

    private suspend fun location(ctx: Context, dao: AppDao, d: LocalDate, custom: List<CustomSignal>): Map<String, Double?> {
        val a = Time.start(d)
        val b = Time.start(d.plusDays(1))
        val pts = dao.locs(a, b).filter { it.acc < 200 }
        if (pts.isEmpty()) return emptyMap()

        var km = 0.0
        var last: LocSample? = null
        for (p in pts) {
            val l = last
            if (l == null) { last = p; continue }
            val dist = haversineKm(l.lat, l.lon, p.lat, p.lon)
            if (dist * 1000 > max(50.0, (l.acc + p.acc).toDouble())) { km += dist; last = p }
        }
        val cLat = pts.sumOf { it.lat } / pts.size
        val cLon = pts.sumOf { it.lon } / pts.size
        val radius = sqrt(pts.sumOf { haversineKm(it.lat, it.lon, cLat, cLon).pow(2) } / pts.size)

        val out = mutableMapOf<String, Double?>("km" to km, "radius_km" to radius)
        val home = Prefs.home(ctx) ?: autoHome(dao, d)
        if (home != null) {
            var away = 0L
            var nightOut = 0L
            for (i in 0 until pts.size - 1) {
                val p = pts[i]
                val q = pts[i + 1]
                val gap = min(q.ts - p.ts, 30 * Time.MIN)
                val isAway = haversineKm(p.lat, p.lon, home.first, home.second) > 0.2 &&
                    haversineKm(q.lat, q.lon, home.first, home.second) > 0.2
                if (!isAway) continue
                away += gap
                val h = Instant.ofEpochMilli(p.ts).atZone(Time.zone).hour
                if (h >= 23 || h < 5) nightOut += gap
            }
            out["away_h"] = away / Time.HOUR.toDouble()
            out["night_out_min"] = nightOut / Time.MIN.toDouble()
        }
        Prefs.place(ctx, app.animo.data.Place.WORK)?.coords()?.let { out["work_h"] = hoursAt(pts, it) }
        for (c in custom.filter { it.type == CustomSignal.PLACE }) {
            val pl = Prefs.place(ctx, c.target)?.coords() ?: continue
            out[c.key] = hoursAt(pts, pl)
        }
        return out
    }

    /** Horas con dos puntos seguidos a menos de 200 m del lugar (huecos de más de 30 min cuentan 30). */
    private fun hoursAt(pts: List<LocSample>, pl: Pair<Double, Double>): Double {
        var at = 0L
        for (i in 0 until pts.size - 1) {
            val p = pts[i]
            val q = pts[i + 1]
            if (haversineKm(p.lat, p.lon, pl.first, pl.second) <= 0.2 &&
                haversineKm(q.lat, q.lon, pl.first, pl.second) <= 0.2) at += min(q.ts - p.ts, 30 * Time.MIN)
        }
        return at / Time.HOUR.toDouble()
    }

    // ---------- Señales personalizadas (audio, notificaciones, contador) ----------

    private suspend fun customOther(ctx: Context, dao: AppDao, d: LocalDate, custom: List<CustomSignal>): Map<String, Double?> {
        val day = d.toString()
        val a = Time.start(d)
        val b = Time.start(d.plusDays(1))
        val end = min(b, System.currentTimeMillis())
        val out = mutableMapOf<String, Double?>()
        val playSince = Prefs.playSince(ctx)
        val plays = dao.plays(a, b)
        val notifs = dao.notifs(a, b)
        val logs = dao.logs(day).associateBy { it.itemId }
        for (c in custom) when (c.type) {
            CustomSignal.AUDIO -> if (playSince != null && day >= playSince) {
                // Tramos superpuestos de la misma app se unen para no contar dos veces.
                val iv = plays.filter { it.pkg == c.target }.map { max(it.start, a) to min(it.end, end) }
                    .filter { it.second > it.first }.sortedBy { it.first }
                var total = 0L
                var curS = -1L
                var curE = -1L
                for ((s0, e0) in iv) {
                    if (s0 > curE) { if (curE > curS) total += curE - curS; curS = s0; curE = e0 }
                    else curE = max(curE, e0)
                }
                if (curE > curS) total += curE - curS
                out[c.key] = total / Time.MIN.toDouble()
            }
            CustomSignal.NOTIFS -> if (day >= c.since) out[c.key] = notifs.count { it.kind == c.key }.toDouble()
            CustomSignal.COUNTER -> if (day >= c.since) out[c.key] = c.target.toLongOrNull()?.let { logs[it] }?.amount ?: 0.0
        }
        return out
    }

    // ---------- Sonido ambiente ----------

    /**
     * De las escuchas del día (solo se hacen en casa, quieto, de 10 a 23):
     * - still_home_h: horas quieto en casa en horario activo (cada chequeo representa 15 min).
     * - voices_pct: % de escuchas con voces que no parecen TV ni música.
     * - idle_alone_h: horas quieto en casa sin voces alrededor ("tiempo muerto solo").
     */
    private suspend fun sound(dao: AppDao, d: LocalDate): Map<String, Double?> {
        val s = dao.sounds(Time.start(d), Time.start(d.plusDays(1)))
        if (s.isEmpty()) return emptyMap()
        val heard = s.filter { it.db > -900 } // -999 = no se pudo escuchar (llamada, micrófono ocupado)
        val out = mutableMapOf<String, Double?>("still_home_h" to s.size * 0.25)
        if (heard.isNotEmpty()) {
            val voices = heard.count { hasVoices(it) }
            out["voices_pct"] = 100.0 * voices / heard.size
            out["idle_alone_h"] = (heard.size - voices) * 0.25
        }
        return out
    }

    fun hasVoices(s: SoundSample): Boolean = s.speech >= 0.2 && s.tv < 0.2 && s.music < 0.3

    /** Casa automática: mediana de las ubicaciones entre las 2 y las 5 de la mañana de las últimas 2 semanas. */
    private suspend fun autoHome(dao: AppDao, d: LocalDate): Pair<Double, Double>? {
        val pts = dao.locs(Time.start(d.minusDays(14)), Time.start(d.plusDays(1))).filter {
            val h = Instant.ofEpochMilli(it.ts).atZone(Time.zone).hour
            h in 2..4 && it.acc < 200
        }
        if (pts.size < 5) return null
        return Stats.median(pts.map { it.lat })!! to Stats.median(pts.map { it.lon })!!
    }

    // ---------- Notificaciones ----------

    private suspend fun notifications(dao: AppDao, d: LocalDate): Map<String, Double?> {
        val ev = dao.notifs(Time.start(d), Time.start(d.plusDays(1)))
        val wa = ev.filter { it.kind == "wa" }
        val mp = ev.filter { it.kind == "mp" }
        return mapOf(
            "wa_in" to wa.size.toDouble(),
            "wa_senders" to wa.mapNotNull { it.sender }.distinct().size.toDouble(),
            "purchases" to mp.size.toDouble(),
            "purchase_amount" to mp.sumOf { it.amount ?: 0.0 },
        )
    }

    // ---------- Registro manual ----------

    private suspend fun logs(dao: AppDao, d: LocalDate): Map<String, Double?> {
        val day = d.toString()
        val items = dao.allItems().filter { it.createdDay <= day }
        val logs = dao.logs(day).associateBy { it.itemId }
        val dayLog = dao.dayLog(day)
        val out = mutableMapOf<String, Double?>()
        val meds = items.filter { it.kind == Item.MED && it.active }
        if (meds.isNotEmpty() && d < Time.today()) {
            // Diarias con al menos una toma registrada. Sin toques = no tomada.
            out["meds_pct"] = 100.0 * meds.count { (logs[it.id]?.amount ?: 0.0) > 0 } / meds.size
        }
        val supps = items.filter { it.kind == Item.SUPP }
        if (supps.isNotEmpty()) out["stim_units"] = supps.sumOf { logs[it.id]?.amount ?: 0.0 }
        items.forEach { out["item_${it.id}"] = logs[it.id]?.amount ?: 0.0 }
        return out
    }

    // ---------- Utilidades ----------

    private fun overlap(s: Long, e: Long, a: Long, b: Long): Long = max(0L, min(e, b) - max(s, a))

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(h))
    }
}
