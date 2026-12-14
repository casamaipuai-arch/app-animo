package app.animo.collect

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.animo.App
import app.animo.MainActivity
import app.animo.R
import app.animo.data.Db
import app.animo.data.Item
import app.animo.data.Prefs
import app.animo.data.Time
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * Notificaciones "permanentes" de medicación y sustancias.
 * Desde Android 14 el usuario puede deslizarlas: si lo hace, se vuelven a publicar
 * al instante (deleteIntent) hasta que se guarde el registro del día.
 */
object Reminders {
    private const val ID_MEDS = 100
    private const val ID_SUBS = 101

    @SuppressLint("MissingPermission")
    suspend fun ensure(ctx: Context) {
        val nm = NotificationManagerCompat.from(ctx)
        if (!nm.areNotificationsEnabled()) return
        val dao = Db.dao(ctx)
        val today = Time.today()
        val items = dao.activeItems()
        val dayLog = dao.dayLog(today.toString())
        val due = LocalTime.now().hour >= Prefs.reminderHour(ctx)

        val meds = items.filter { it.kind == Item.MED }
        if (meds.isNotEmpty() && dayLog?.medsAt == null && due) {
            nm.notify(
                ID_MEDS,
                build(ctx, ID_MEDS, "Medicación de hoy", "Tocá para registrar. Si no registrás, cuenta como no tomada.")
            )
        } else {
            nm.cancel(ID_MEDS)
        }

        val subs = items.filter { it.kind == Item.SUB }
        if (subs.isNotEmpty()) {
            val parts = subs.map { s ->
                val last = dao.lastUse(s.id) ?: s.createdDay
                val days = ChronoUnit.DAYS.between(LocalDate.parse(last), today)
                "${s.name}: $days d"
            }
            val title = if (dayLog?.subsAt == null && due) "Registrá sustancias de hoy" else "Días sin"
            nm.notify(ID_SUBS, build(ctx, ID_SUBS, title, parts.joinToString(" · ")))
        } else {
            nm.cancel(ID_SUBS)
        }
    }

    private fun build(ctx: Context, id: Int, title: String, text: String) =
        NotificationCompat.Builder(ctx, App.CH_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    ctx, id,
                    Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, 1)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .setDeleteIntent(
                PendingIntent.getBroadcast(
                    ctx, id, Intent(ctx, RepostReceiver::class.java), PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()
}

class RepostReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                Reminders.ensure(ctx)
            } finally {
                pending.finish()
            }
        }
    }
}
