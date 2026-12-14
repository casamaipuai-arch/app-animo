package app.animo.collect

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import app.animo.data.Db
import app.animo.data.LocSample
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Pide ubicaciones cada ~10 minutos con precisión balanceada (Wi-Fi/antenas, poca batería).
 * Android las entrega en lotes cuando la app está en segundo plano.
 */
object LocationTracking {
    @SuppressLint("MissingPermission")
    fun start(ctx: Context) {
        val ok = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!ok) return
        val req = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 10 * 60_000L)
            .setMinUpdateIntervalMillis(5 * 60_000L)
            .setMaxUpdateDelayMillis(30 * 60_000L)
            .build()
        runCatching {
            LocationServices.getFusedLocationProviderClient(ctx).requestLocationUpdates(req, pendingIntent(ctx))
        }
    }

    private fun pendingIntent(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, 0, Intent(ctx, LocationReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
}

class LocationReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val result = LocationResult.extractResult(intent) ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                Db.dao(ctx).insertLocs(result.locations.map {
                    LocSample(ts = it.time, lat = it.latitude, lon = it.longitude, acc = it.accuracy)
                })
            } finally {
                pending.finish()
            }
        }
    }
}
