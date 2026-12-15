package app.animo.collect

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.wifi.WifiManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.animo.App
import app.animo.R
import app.animo.data.Db
import app.animo.data.Prefs
import app.animo.data.SoundSample
import app.animo.data.Time
import app.animo.logic.Aggregator
import com.google.mediapipe.tasks.audio.audioclassifier.AudioClassifier
import com.google.mediapipe.tasks.audio.core.RunningMode
import com.google.mediapipe.tasks.components.containers.AudioData
import com.google.mediapipe.tasks.core.BaseOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Escucha de 30 s, solo si se cumple todo: está activada, son entre las 10 y las 23,
 * estás en casa (wifi de casa o GPS a menos de 200 m) y quieto (sin pasos en los últimos 15 min).
 * El audio se procesa en memoria con un clasificador que corre en el teléfono (YAMNet)
 * y se descarta: solo se guarda qué fracción fue voz, música, TV o silencio.
 */
object SoundCheck {
    private const val RATE = 16_000
    private const val SECONDS = 30

    data class Why(val ok: Boolean, val reason: String)

    fun micGranted(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Nombre del wifi conectado, sin comillas, o null. Android lo da solo con permiso de ubicación. */
    @Suppress("DEPRECATION")
    fun currentWifi(ctx: Context): String? {
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java) ?: return null
        val ssid = wm.connectionInfo?.ssid ?: return null
        val clean = ssid.trim('"')
        return clean.takeUnless { it.isBlank() || it == "<unknown ssid>" }
    }

    /** Evalúa las condiciones. Es barato: no prende GPS ni micrófono. */
    suspend fun conditions(ctx: Context): Why {
        if (!Prefs.soundOn(ctx)) return Why(false, "desactivada")
        val hour = Instant.now().atZone(Time.zone).hour
        if (hour !in 10..22) return Why(false, "fuera de horario (10 a 23)")
        val dao = Db.dao(ctx)
        val now = System.currentTimeMillis()

        val wifiHome = currentWifi(ctx)?.let { it in Prefs.homeWifis(ctx) } == true
        val home = Prefs.home(ctx)
        val recent = dao.locs(now - 30 * Time.MIN, now + 1).filter { it.acc < 200 }
        val gpsHome = home != null && recent.isNotEmpty() &&
            Aggregator.haversineKm(recent.last().lat, recent.last().lon, home.first, home.second) <= 0.2
        if (!wifiHome && !gpsHome) return Why(false, "no estás en casa")

        // Quieto: menos de 60 pasos en 15 min y, si hay GPS reciente, sin moverse más de 100 m.
        val before = dao.stepBefore(now - 15 * Time.MIN)
        val last = dao.steps(now - 15 * Time.MIN, now + 1).lastOrNull()
        val steps = if (before != null && last != null) (last.total - before.total).coerceAtLeast(0f) else 0f
        if (steps >= 60) return Why(false, "te estás moviendo")
        val last15 = recent.filter { it.ts >= now - 15 * Time.MIN }
        if (last15.size >= 2 &&
            Aggregator.haversineKm(last15.first().lat, last15.first().lon, last15.last().lat, last15.last().lon) > 0.1
        ) return Why(false, "te estás moviendo")
        return Why(true, "en casa y quieto")
    }

    /** Llamado cada 15 min por el servicio. [micReady]: el servicio tiene acceso al micrófono. */
    suspend fun maybeRun(ctx: Context, micReady: Boolean) {
        if (!conditions(ctx).ok) return
        val dao = Db.dao(ctx)
        val am = ctx.getSystemService(AudioManager::class.java)
        val busy = am.mode != AudioManager.MODE_NORMAL || am.activeRecordingConfigurations.isNotEmpty()
        val r = if (!micReady || !micGranted(ctx) || busy) null else runCatching { listen(ctx) }.getOrNull()
        val sample = r ?: SoundSample(
            ts = System.currentTimeMillis(), speech = 0.0, music = 0.0, tv = 0.0, silence = 0.0,
            db = -999.0, top = if (!micReady) "sin acceso al micrófono" else if (busy) "micrófono ocupado" else "error", tag = null,
        )
        val id = dao.insertSound(sample)
        if (!micReady && micGranted(ctx)) askReopen(ctx)
        if (r != null && !Aggregator.hasVoices(r) && Prefs.asksToday(ctx) < 3 && Random.nextDouble() < 0.35) {
            Prefs.countAsk(ctx)
            ask(ctx, id)
        }
    }

    @SuppressLint("MissingPermission")
    private fun listen(ctx: Context): SoundSample {
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, RATE),
        )
        val pcm = ShortArray(RATE * SECONDS)
        try {
            rec.startRecording()
            var off = 0
            while (off < pcm.size) {
                val n = rec.read(pcm, off, minOf(RATE / 4, pcm.size - off))
                if (n <= 0) break
                off += n
            }
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
        val f = FloatArray(pcm.size) { pcm[it] / 32768f }
        var sum = 0.0
        f.forEach { sum += it * it }
        val db = 20 * log10(sqrt(sum / f.size).coerceAtLeast(1e-9))

        val classifier = AudioClassifier.createFromOptions(
            ctx,
            AudioClassifier.AudioClassifierOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("yamnet.tflite").build())
                .setRunningMode(RunningMode.AUDIO_CLIPS)
                .setMaxResults(8)
                .build(),
        )
        try {
            val data = AudioData.create(
                AudioData.AudioDataFormat.builder().setNumOfChannels(1).setSampleRate(RATE.toFloat()).build(),
                f.size,
            )
            data.load(f)
            val result = classifier.classify(data)
            // Cada resultado es una ventana de ~1 s. Se cuenta en qué fracción de las ventanas aparece cada cosa.
            val windows = result.classificationResults().map { cr ->
                cr.classifications().firstOrNull()?.categories().orEmpty().associate { it.categoryName() to it.score() }
            }
            if (windows.isEmpty()) error("sin resultados")
            fun frac(min: Float, vararg names: String) =
                windows.count { w -> names.any { (w[it] ?: 0f) >= min } }.toDouble() / windows.size
            val mean = mutableMapOf<String, Double>()
            windows.forEach { w -> w.forEach { (k, v) -> mean[k] = (mean[k] ?: 0.0) + v / windows.size } }
            val top = mean.entries.sortedByDescending { it.value }.take(5)
                .joinToString(", ") { "%s %.2f".format(it.key, it.value) }
            return SoundSample(
                ts = System.currentTimeMillis(),
                speech = frac(0.3f, "Speech", "Conversation", "Narration, monologue", "Child speech, kid speaking", "Laughter"),
                music = frac(0.3f, "Music", "Singing"),
                tv = frac(0.2f, "Television", "Radio"),
                silence = frac(0.5f, "Silence"),
                db = db,
                top = top,
                tag = null,
            )
        } finally {
            classifier.close()
        }
    }

    // ---------- "¿Qué estabas haciendo?" ----------

    const val ACTION_TAG = "app.animo.TAG_SOUND"
    const val EXTRA_ID = "id"
    const val EXTRA_TAG = "tag"
    private const val NOTIF_ID = 77
    val TAGS = listOf("nada" to "Nada", "algo" to "Algo útil", "gente" to "Con gente")

    private fun ask(ctx: Context, id: Long) {
        if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) return
        val b = NotificationCompat.Builder(ctx, App.CH_ASK)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("¿Qué estabas haciendo recién?")
            .setContentText("Sirve para calibrar el detector de tiempo muerto.")
            .setAutoCancel(true)
            .setTimeoutAfter(20 * 60_000L)
        TAGS.forEachIndexed { i, (tag, label) ->
            val pi = PendingIntent.getBroadcast(
                ctx, 700 + i,
                Intent(ctx, TagReceiver::class.java).setAction(ACTION_TAG).putExtra(EXTRA_ID, id).putExtra(EXTRA_TAG, tag),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            b.addAction(0, label, pi)
        }
        runCatching { NotificationManagerCompat.from(ctx).notify(NOTIF_ID, b.build()) }
    }

    /**
     * Android no deja sumar el micrófono a un servicio que arrancó solo (al prender el teléfono
     * o si el sistema lo reinició). Abrir la app lo reactiva; se avisa una vez por día.
     */
    private fun askReopen(ctx: Context) {
        val sp = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val today = Time.today().toString()
        if (sp.getString("reopen_day", null) == today) return
        if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) return
        sp.edit().putString("reopen_day", today).apply()
        val open = PendingIntent.getActivity(
            ctx, 78, Intent(ctx, app.animo.MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, App.CH_ASK)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("La escucha está en pausa")
            .setContentText("Tocá para abrir Ánimo y reactivarla (Android la frena después de reiniciar).")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(78, n) }
    }

    class TagReceiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val id = intent.getLongExtra(EXTRA_ID, -1)
            val tag = intent.getStringExtra(EXTRA_TAG) ?: return
            ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
            if (id < 0) return
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try { Db.dao(ctx).tagSound(id, tag) } finally { pending.finish() }
            }
        }
    }
}
