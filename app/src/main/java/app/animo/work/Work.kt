package app.animo.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.animo.collect.LocationTracking
import app.animo.collect.Reminders
import app.animo.logic.Aggregator
import java.util.concurrent.TimeUnit

object Work {
    fun schedule(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        wm.enqueueUniquePeriodicWork(
            "tick", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<TickWorker>(15, TimeUnit.MINUTES).build()
        )
        wm.enqueueUniquePeriodicWork(
            "aggregate", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<AggregateWorker>(3, TimeUnit.HOURS).build()
        )
    }
}

/** Cada 15 min: asegura los recordatorios aunque el servicio haya muerto. */
class TickWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        runCatching { Reminders.ensure(applicationContext) }
        return Result.success()
    }
}

/** Cada 3 h: calcula métricas de ayer y hoy, y borra datos crudos viejos. */
class AggregateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Aggregator.computeRecent(applicationContext, days = 2)
        Aggregator.prune(applicationContext)
        LocationTracking.start(applicationContext)
        return Result.success()
    }
}
