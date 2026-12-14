package app.animo.data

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

/** Medicamento, suplemento o sustancia a registrar. kind = MED o SUB. */
@Entity(tableName = "item")
data class Item(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: String,
    val active: Boolean = true,
    val createdDay: String,
) {
    companion object {
        const val MED = "MED"
        const val SUB = "SUB"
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
