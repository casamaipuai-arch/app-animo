package app.animo.collect

import android.app.Notification
import android.content.ComponentName
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import app.animo.data.CustomSignal
import app.animo.data.CustomSignals
import app.animo.data.Db
import app.animo.data.PlayInterval
import app.animo.data.Prefs
import app.animo.data.NotifEvent
import app.animo.data.sha
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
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
        } + custom(sbn, n)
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

    /** Señales creadas por el usuario del tipo "notificaciones de una app". */
    private fun custom(sbn: StatusBarNotification, n: Notification): List<NotifEvent> {
        val sigs = CustomSignals.all(applicationContext)
            .filter { it.type == CustomSignal.NOTIFS && it.target == sbn.packageName }
        if (sigs.isEmpty()) return emptyList()
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) != 0) return emptyList()
        val e = n.extras
        val text = listOfNotNull(
            e.getCharSequence(Notification.EXTRA_TITLE),
            e.getCharSequence(Notification.EXTRA_TEXT),
            e.getCharSequence(Notification.EXTRA_BIG_TEXT),
        ).joinToString(" ")
        return sigs.filter { s -> s.word.isNullOrBlank() || text.contains(s.word, ignoreCase = true) }.map { s ->
            NotifEvent(
                ts = sbn.postTime,
                kind = s.key,
                key = sha("${s.key}|${sbn.key}|$text"),
                sender = null,
                amount = null,
            )
        }
    }

    // ---------- Reproducción de audio ----------
    // El permiso de notificaciones deja ver las sesiones de medios activas: cuándo una app
    // empieza y deja de reproducir. Son avisos del sistema, no hay que preguntar nada (no gasta batería).

    private val playing = mutableMapOf<String, Long>()
    private val callbacks = mutableMapOf<MediaController, MediaController.Callback>()
    private var flushJob: Job? = null
    private var sessionsListener: MediaSessionManager.OnActiveSessionsChangedListener? = null

    override fun onListenerConnected() {
        super.onListenerConnected()
        Prefs.markPlaySince(applicationContext)
        runCatching {
            val msm = getSystemService(MediaSessionManager::class.java)
            val comp = ComponentName(this, NotifListener::class.java)
            val l = MediaSessionManager.OnActiveSessionsChangedListener { list -> watch(list.orEmpty()) }
            msm.addOnActiveSessionsChangedListener(l, comp)
            sessionsListener = l
            watch(msm.getActiveSessions(comp))
        }
        flushJob?.cancel()
        flushJob = scope.launch {
            // Cada 10 min se cierra el tramo en curso y se abre otro, para no perder horas si el proceso muere.
            while (isActive) {
                delay(10 * 60_000L)
                val now = System.currentTimeMillis()
                synchronized(playing) {
                    playing.keys.toList().forEach { pkg -> close(pkg, now); playing[pkg] = now }
                }
            }
        }
    }

    private fun watch(list: List<MediaController>) {
        val now = System.currentTimeMillis()
        synchronized(playing) {
            callbacks.forEach { (c, cb) -> runCatching { c.unregisterCallback(cb) } }
            callbacks.clear()
            val active = mutableSetOf<String>()
            list.forEach { c ->
                val pkg = c.packageName
                val cb = object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) = update(pkg, state)
                    override fun onSessionDestroyed() = update(pkg, null)
                }
                c.registerCallback(cb)
                callbacks[c] = cb
                if (c.playbackState?.state == PlaybackState.STATE_PLAYING) active += pkg
            }
            (playing.keys - active).forEach { close(it, now) }
            (active - playing.keys).forEach { playing[it] = now }
        }
    }

    private fun update(pkg: String, state: PlaybackState?) {
        val now = System.currentTimeMillis()
        synchronized(playing) {
            val isPlaying = state?.state == PlaybackState.STATE_PLAYING
            if (isPlaying && pkg !in playing) playing[pkg] = now
            if (!isPlaying && pkg in playing) close(pkg, now)
        }
    }

    private fun close(pkg: String, now: Long) {
        val start = playing.remove(pkg) ?: return
        if (now - start < 5_000) return
        // Scope aparte: tiene que guardarse aunque el listener se esté cerrando.
        CoroutineScope(Dispatchers.IO).launch { Db.dao(applicationContext).insertPlay(PlayInterval(pkg = pkg, start = start, end = now)) }
    }

    override fun onListenerDisconnected() {
        stopWatching()
        super.onListenerDisconnected()
    }

    private fun stopWatching() {
        val now = System.currentTimeMillis()
        synchronized(playing) {
            playing.keys.toList().forEach { close(it, now) }
            callbacks.forEach { (c, cb) -> runCatching { c.unregisterCallback(cb) } }
            callbacks.clear()
        }
        sessionsListener?.let { l -> runCatching { getSystemService(MediaSessionManager::class.java).removeOnActiveSessionsChangedListener(l) } }
        sessionsListener = null
    }

    override fun onDestroy() {
        stopWatching()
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
