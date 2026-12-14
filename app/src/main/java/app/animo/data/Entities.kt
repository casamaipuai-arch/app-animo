package app.animo.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Lectura del contador de pasos de hardware (acumulado desde el último reinicio). */
@Entity(tableName = "step_sample")
data class StepSample(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    val total: Float,
)

/** Punto de ubicación crudo. Se borra a los 14 días; solo quedan métricas diarias. */
@Entity(tableName = "loc_sample")
data class LocSample(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    val lat: Double,
    val lon: Double,
    val acc: Float,
)

/**
 * Evento derivado de una notificación (mensaje de WhatsApp, compra en MercadoPago).
 * [key] y [sender] son hashes: nunca se guarda el texto ni los nombres.
 */
@Entity(tableName = "notif_event", indices = [Index(value = ["key"], unique = true)])
data class NotifEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    val kind: String,
    val key: String,
    val sender: String?,
    val amount: Double?,
)

/**
 * Ítem a registrar. kind: MED (diarias), SUPP (estimulantes), SUB (sustancias), HAB (hábitos).
 * Cada toque suma 1 y al pasar de [maxPerDay] vuelve a 0.
 */
@Entity(tableName = "item")
data class Item(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: String,
    val active: Boolean = true,
    val createdDay: String,
    @ColumnInfo(defaultValue = "1") val maxPerDay: Int = 1,
    val icon: String? = null,
) {
    val glyph: String get() = icon ?: when (kind) {
        MED -> "💊"
        SUPP -> "⚡"
        SUB -> "🚬"
        else -> "✔️"
    }

    companion object {
        const val MED = "MED"
        const val SUPP = "SUPP"
        const val SUB = "SUB"
        const val HAB = "HAB"

        /** Bloques en el orden en que se muestran. */
        val GROUPS = listOf(MED to "Diarias", SUPP to "Estimulantes", SUB to "Sustancias", HAB to "Hábitos")
        fun groupName(kind: String) = GROUPS.firstOrNull { it.first == kind }?.second ?: kind
    }
}

/** Cantidad registrada de un ítem en un día (1 = tomado para medicación; unidades para sustancias). */
@Entity(tableName = "item_log", primaryKeys = ["day", "itemId"])
data class ItemLog(
    val day: String,
    val itemId: Long,
    val amount: Double,
)

/** Cuándo se guardó el registro del día. Sin registro de medicación = no tomada. */
@Entity(tableName = "day_log")
data class DayLog(
    @PrimaryKey val day: String,
    val medsAt: Long?,
    val subsAt: Long?,
)

/** Métricas de un día, como JSON {clave: valor}. Así se agregan métricas sin migrar la base. */
@Entity(tableName = "daily")
data class Daily(
    @PrimaryKey val day: String,
    val values: String,
)

/** Tramo en que una app estuvo reproduciendo audio (Spotify, YouTube Music, podcasts...). */
@Entity(tableName = "play_interval", indices = [Index(value = ["start"])])
data class PlayInterval(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pkg: String,
    val start: Long,
    val end: Long,
)

/**
 * Resultado de una escucha de 30 s. Nunca se guarda el audio: solo qué fracción de la
 * escucha el clasificador del teléfono reconoció como voz, música, TV o silencio.
 * [still]: en casa, quieto, en horario activo (la condición para escuchar).
 * [tag]: lo que respondiste a "¿qué estabas haciendo?", si respondiste.
 */
@Entity(tableName = "sound_sample", indices = [Index(value = ["ts"])])
data class SoundSample(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    val speech: Double,
    val music: Double,
    val tv: Double,
    val silence: Double,
    val db: Double,
    val top: String?,
    val tag: String?,
)
