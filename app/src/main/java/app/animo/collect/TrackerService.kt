package app.animo.collect

import android.Manifest
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.animo.App
import app.animo.MainActivity
import app.animo.R
import app.animo.data.Db
import app.animo.data.Prefs
import app.animo.data.StepSample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Servicio en primer plano liviano: lee el contador de pasos de hardware
 * (que el chip cuenta solo, casi sin batería) y mantiene vivos los recordatorios.
 */
class TrackerService : Service(), SensorEventListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastSaved = 0L
    private var notif: android.app.Notification? = null
    /** El servicio arrancó con la app abierta y tiene acceso al micrófono (Android no lo da si arranca solo al prender). */
    @Volatile private var micReady = false
    private var inForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(this, App.CH_SERVICE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Ánimo")
            .setContentText("Registrando señales en el teléfono")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(open)
            .build()
        notif = n
        // startForeground se llama en onStartCommand, que llega enseguida y trae si se abrió desde la app.
        val sm = getSystemService(SensorManager::class.java)
        sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?.let {
            sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL, 5 * 60 * 1_000_000)
        }
        scope.launch {
            while (isActive) {
                runCatching { Reminders.ensure(this@TrackerService) }
                runCatching { SoundCheck.maybeRun(this@TrackerService, micReady) }
                delay(15 * 60_000L)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Con la app en pantalla se puede sumar el micrófono; queda mientras el servicio viva.
        // Sin la app abierta (arranque al prender, reinicio del sistema) se mantiene lo que ya tenía.
        val ok = goForeground(fromUi = intent?.getBooleanExtra(EXTRA_UI, false) == true)
        if (ok) inForeground = true
        else if (!inForeground) { stopSelf(); return START_NOT_STICKY }
        return START_STICKY
    }

    /**
     * Cada tipo de servicio se pide solo si su permiso está: "health" con actividad física,
     * "microphone" con micrófono y solo desde la app abierta (Android 14+ no lo permite desde segundo plano
     * y Android 15 lo prohíbe al prender el teléfono). Devuelve false si no quedó ningún tipo.
     */
    private fun goForeground(fromUi: Boolean): Boolean {
        val n = notif ?: return false
        val steps = granted(Manifest.permission.ACTIVITY_RECOGNITION)
        val wantMic = fromUi && Prefs.soundOn(this) && SoundCheck.micGranted(this)
        if (Build.VERSION.SDK_INT < 34) {
            if (!steps && !wantMic && !micReady) return false
            return runCatching { startForeground(1, n) }.isSuccess.also { if (fromUi) micReady = wantMic }
        }
        var types = if (steps) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0
        if (wantMic || micReady) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (types == 0) return false
        val ok = runCatching { ServiceCompat.startForeground(this, 1, n, types) }.isSuccess
        if (ok) micReady = (types and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) != 0
        else if (wantMic) {
            // Si el micrófono no se pudo sumar, quedarse al menos con los pasos.
            micReady = false
            if (steps) return runCatching {
                ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH)
            }.isSuccess
        }
        return ok
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    override fun onSensorChanged(e: SensorEvent) {
        val now = System.currentTimeMillis()
        if (now - lastSaved < 5 * 60_000L) return
        lastSaved = now
        val total = e.values[0]
        scope.launch { Db.dao(applicationContext).insertStep(StepSample(ts = now, total = total)) }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onDestroy() {
        getSystemService(SensorManager::class.java).unregisterListener(this)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_UI = "ui"

        /** [fromUi]: llamado con la app abierta (permite activar el micrófono). */
        fun start(ctx: Context, fromUi: Boolean = false) {
            // Arranca si hay al menos un sensor que usar: pasos o micrófono (cada uno se chequea por separado).
            val steps = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACTIVITY_RECOGNITION) ==
                PackageManager.PERMISSION_GRANTED
            val mic = Prefs.soundOn(ctx) && SoundCheck.micGranted(ctx)
            if (!steps && !mic) return
            runCatching {
                ContextCompat.startForegroundService(
                    ctx, Intent(ctx, TrackerService::class.java).putExtra(EXTRA_UI, fromUi)
                )
            }
        }
    }
}
