package app.animo.collect

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.animo.App
import app.animo.MainActivity
import app.animo.R
import app.animo.data.Counter
import app.animo.data.Db
import app.animo.data.DayLog
import app.animo.data.Item
import app.animo.data.Prefs
import app.animo.data.Seed
import app.animo.data.Time
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * Notificaciones fijas:
 *  Diarias, Estimulantes, Sustancias y Hábitos: un botón por ítem; cada toque suma 1 y al pasar
 *  del máximo vuelve a 0. Sustancias muestra además los días sin cada una.
 * Desde Android 14 se pueden deslizar: si se descartan, se vuelven a publicar al instante.
 */
object Reminders {
    private const val PER_ROW = 4

    const val ACTION_TAP = "app.animo.TAP"
    const val ACTION_NOTHING = "app.animo.NOTHING"
    const val EXTRA_ITEM = "item"

    @SuppressLint("MissingPermission")
    suspend fun ensure(ctx: Context) {
        Seed.ensure(ctx)
        val nm = NotificationManagerCompat.from(ctx)
        if (!nm.areNotificationsEnabled()) return
        val dao = Db.dao(ctx)
        val today = Time.today()
        val items = dao.activeItems()
        val counts = dao.logs(today.toString()).associate { it.itemId to it.amount }

        Item.GROUPS.forEachIndexed { i, (kind, title) ->
            val group = items.filter { it.kind == kind }
            var sub: String? = null
            if (kind == Item.SUB && group.isNotEmpty()) {
                val parts = mutableListOf<String>()
                for (s in group) {
                    val last = dao.lastUse(s.id) ?: s.createdDay
                    parts += "${s.name.lowercase()} ${ChronoUnit.DAYS.between(LocalDate.parse(last), today)}"
                }
                sub = "Días sin: " + parts.joinToString(" · ")
            }
            counterNotification(ctx, nm, 100 + i, title, group, counts, sub)
        }
    }

    private fun counterNotification(
        ctx: Context, nm: NotificationManagerCompat, id: Int, title: String,
        items: List<Item>, counts: Map<Long, Double>, subText: String?,
    ) {
        if (items.isEmpty()) { nm.cancel(id); return }
        val collapsed = RemoteViews(ctx.packageName, R.layout.notif_rows)
        val expanded = RemoteViews(ctx.packageName, R.layout.notif_rows)
        items.chunked(PER_ROW).forEachIndexed { i, rowItems ->
            val rowC = RemoteViews(ctx.packageName, R.layout.notif_row)
            val rowE = RemoteViews(ctx.packageName, R.layout.notif_row)
            rowItems.forEach { item ->
                rowC.addView(R.id.row, tile(ctx, item, counts[item.id] ?: 0.0))
                rowE.addView(R.id.row, tile(ctx, item, counts[item.id] ?: 0.0))
            }
            if (i == 0) collapsed.addView(R.id.rows, rowC)
            expanded.addView(R.id.rows, rowE)
        }
        val summary = items.joinToString(" · ") { "${it.name} ${fmt(counts[it.id] ?: 0.0)}" }
        val b = base(ctx, id)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(collapsed)
            .setCustomBigContentView(expanded)
        if (subText != null) b.setSubText(subText)
        notify(nm, id, b)
    }

    private fun tile(ctx: Context, item: Item, value: Double): RemoteViews =
        RemoteViews(ctx.packageName, R.layout.notif_tile).apply {
            setTextViewText(R.id.name, item.name)
            setTextViewText(R.id.value, "${item.glyph} ${fmt(value)}")
            setOnClickPendingIntent(R.id.tile, broadcast(ctx, ACTION_TAP, item.id.toInt(), item.id))
        }

    private fun fmt(v: Double) = if (v % 1.0 == 0.0) v.toInt().toString() else v.toString()

    private fun broadcast(ctx: Context, action: String, code: Int, itemId: Long?): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, code,
            Intent(ctx, RepostReceiver::class.java).setAction(action).apply { itemId?.let { putExtra(EXTRA_ITEM, it) } },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun base(ctx: Context, id: Int) =
        NotificationCompat.Builder(ctx, App.CH_COUNTERS)
            .setSmallIcon(R.drawable.ic_stat)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setSortKey("animo-$id")
            .setContentIntent(
                PendingIntent.getActivity(
                    ctx, id,
                    Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, 1)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .setDeleteIntent(broadcast(ctx, "app.animo.REPOST", 8_000 + id, null))

    @SuppressLint("MissingPermission")
    private fun notify(nm: NotificationManagerCompat, id: Int, b: NotificationCompat.Builder) {
        runCatching { nm.notify(id, b.build()) }
    }
}

/** Recibe los toques de los botones, el "Hoy nada" y el descarte (para volver a publicar). */
class RepostReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    Reminders.ACTION_TAP -> {
                        val id = intent.getLongExtra(Reminders.EXTRA_ITEM, -1)
                        if (id >= 0) Counter.tap(ctx, id)
                    }
                    Reminders.ACTION_NOTHING -> {
                        val day = Time.today().toString()
                        val dao = Db.dao(ctx)
                        dao.upsertDayLog(DayLog(day, dao.dayLog(day)?.medsAt, System.currentTimeMillis()))
                    }
                }
                Reminders.ensure(ctx)
            } finally {
                pending.finish()
            }
        }
    }
}
