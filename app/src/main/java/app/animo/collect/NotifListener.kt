package app.animo.collect

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import app.animo.data.Db
import app.animo.data.NotifEvent
import app.animo.data.sha
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Lee notificaciones de WhatsApp (mensajes recibidos) y MercadoPago (compras).
 * Solo guarda conteos, hashes y montos: nunca el texto ni los nombres.
 */
class NotifListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val n = sbn.notification ?: return
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        val events = when (sbn.packageName) {
            in WHATSAPP -> whatsapp(sbn, n)
            in PURCHASES -> purchase(sbn, n)
            else -> emptyList()
        }
        if (events.isEmpty()) return
        scope.launch {
            val dao = Db.dao(applicationContext)
            events.forEach { dao.insertNotif(it) }
        }
    }

    private fun whatsapp(sbn: StatusBarNotification, n: Notification): List<NotifEvent> {
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        if (style != null && style.messages.isNotEmpty()) {
            val conv = style.conversationTitle?.toString() ?: title
            return style.messages.map { m ->
                val sender = m.person?.name?.toString() ?: conv
                NotifEvent(
                    ts = m.timestamp,
                    kind = "wa",
                    key = sha("wa|$conv|$sender|${m.timestamp}"),
                    sender = sha("p|$sender"),
                    amount = null,
                )
            }
        }
        if (n.category != Notification.CATEGORY_MESSAGE) return emptyList()
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        return listOf(
            NotifEvent(
                ts = sbn.postTime,
                kind = "wa",
                key = sha("wa|$title|$text|${sbn.postTime / 60_000}"),
                sender = sha("p|$title"),
                amount = null,
            )
        )
    }

    private fun purchase(sbn: StatusBarNotification, n: Notification): List<NotifEvent> {
        val e = n.extras
        val text = listOfNotNull(
            e.getCharSequence(Notification.EXTRA_TITLE),
            e.getCharSequence(Notification.EXTRA_TEXT),
            e.getCharSequence(Notification.EXTRA_BIG_TEXT),
        ).joinToString(" ")
        if (!PURCHASE_WORDS.containsMatchIn(text) || INCOMING_WORDS.containsMatchIn(text)) return emptyList()
        return listOf(
            NotifEvent(
                ts = sbn.postTime,
                kind = "mp",
                key = sha("mp|$text|${sbn.postTime / 60_000}"),
                sender = null,
                amount = parseAmount(text),
            )
        )
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        val WHATSAPP = setOf("com.whatsapp", "com.whatsapp.w4b")
        val PURCHASES = setOf("com.mercadopago.wallet", "com.mercadolibre")
        private val PURCHASE_WORDS = Regex(
            "(?i)(pagaste|compraste|pago aprobado|transferiste|enviaste|realizaste un pago|tu compra|débito|debitamos)"
        )
        private val INCOMING_WORDS = Regex("(?i)(recibiste|te (enviaron|transfirieron|pagaron))")
        private val AMOUNT = Regex("\\$\\s?([0-9]{1,3}(?:\\.[0-9]{3})+(?:,[0-9]{1,2})?|[0-9]+(?:,[0-9]{1,2})?)")

        fun parseAmount(text: String): Double? {
            val m = AMOUNT.find(text) ?: return null
            return m.groupValues[1].replace(".", "").replace(",", ".").toDoubleOrNull()
        }
    }
}
