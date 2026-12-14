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
        try {
            ServiceCompat.startForeground(
                this, 1, n,
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0
            )
        } catch (e: Exception) {
            stopSelf()
            return
        }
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
        // Con la app en pantalla se puede sumar el micrófono al servicio; queda mientras el servicio viva.
        val n = notif
        if (intent?.getBooleanExtra(EXTRA_UI, false) == true && n != null && Build.VERSION.SDK_INT >= 34) {
            if (Prefs.soundOn(this) && SoundCheck.micGranted(this)) {
                micReady = runCatching {
                    ServiceCompat.startForeground(
                        this, 1, n,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                    )
                }.isSuccess
            }
        } else if (intent?.getBooleanExtra(EXTRA_UI, false) == true && Build.VERSION.SDK_INT < 34) {
            micReady = SoundCheck.micGranted(this)
        }
        return START_STICKY
    }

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
            val ok = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACTIVITY_RECOGNITION) ==
                PackageManager.PERMISSION_GRANTED
            if (!ok) return
            runCatching {
                ContextCompat.startForegroundService(
                    ctx, Intent(ctx, TrackerService::class.java).putExtra(EXTRA_UI, fromUi)
                )
            }
        }
    }
}
