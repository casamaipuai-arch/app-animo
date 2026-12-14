package app.animo.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface AppDao {
    @Insert
    suspend fun insertStep(s: StepSample)

    @Query("SELECT * FROM step_sample WHERE ts >= :a AND ts < :b ORDER BY ts")
    suspend fun steps(a: Long, b: Long): List<StepSample>

    @Query("SELECT * FROM step_sample WHERE ts < :a ORDER BY ts DESC LIMIT 1")
    suspend fun stepBefore(a: Long): StepSample?

    @Query("SELECT COUNT(*) FROM step_sample WHERE ts >= :b")
    suspend fun stepsAfter(b: Long): Int

    @Insert
    suspend fun insertLocs(l: List<LocSample>)

    @Query("SELECT * FROM loc_sample WHERE ts >= :a AND ts < :b ORDER BY ts")
    suspend fun locs(a: Long, b: Long): List<LocSample>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNotif(e: NotifEvent)

    @Query("SELECT * FROM notif_event WHERE ts >= :a AND ts < :b")
    suspend fun notifs(a: Long, b: Long): List<NotifEvent>

    @Query("SELECT * FROM item ORDER BY kind, name")
    fun itemsFlow(): Flow<List<Item>>

    @Query("SELECT * FROM item WHERE active = 1 ORDER BY kind, name")
    suspend fun activeItems(): List<Item>

    @Query("SELECT * FROM item ORDER BY kind, name")
    suspend fun allItems(): List<Item>

    @Insert
    suspend fun insertItem(i: Item): Long

    @Update
    suspend fun updateItem(i: Item)

    @Upsert
    suspend fun upsertLog(l: ItemLog)

    @Query("SELECT * FROM item_log WHERE day = :d AND itemId = :id")
    suspend fun log(d: String, id: Long): ItemLog?

    @Query("SELECT * FROM item WHERE id = :id")
    suspend fun item(id: Long): Item?

    @Query("SELECT * FROM item_log WHERE day = :d")
    fun logsFlow(d: String): Flow<List<ItemLog>>

    @Query("SELECT * FROM item_log WHERE day = :d")
    suspend fun logs(d: String): List<ItemLog>

    @Query("SELECT * FROM item_log")
    suspend fun allLogs(): List<ItemLog>

    @Query("SELECT MAX(day) FROM item_log WHERE itemId = :id AND amount > 0")
    suspend fun lastUse(id: Long): String?

    @Upsert
    suspend fun upsertDayLog(d: DayLog)

    @Query("SELECT * FROM day_log WHERE day = :d")
    suspend fun dayLog(d: String): DayLog?

    @Upsert
    suspend fun upsertDaily(d: Daily)

    @Query("SELECT * FROM daily WHERE day = :d")
    suspend fun daily(d: String): Daily?

    @Query("SELECT * FROM daily ORDER BY day")
    fun dailyFlow(): Flow<List<Daily>>

    @Query("SELECT * FROM daily ORDER BY day")
    suspend fun allDaily(): List<Daily>

    @Query("DELETE FROM step_sample WHERE ts < :t")
    suspend fun pruneSteps(t: Long)

    @Query("DELETE FROM loc_sample WHERE ts < :t")
    suspend fun pruneLocs(t: Long)

    @Query("DELETE FROM notif_event WHERE ts < :t")
    suspend fun pruneNotifs(t: Long)

    @Insert
    suspend fun insertPlay(p: PlayInterval)

    /** Tramos que se superponen con [a, b). */
    @Query("SELECT * FROM play_interval WHERE `end` > :a AND start < :b")
    suspend fun plays(a: Long, b: Long): List<PlayInterval>

    @Query("DELETE FROM play_interval WHERE `end` < :t")
    suspend fun prunePlays(t: Long)

    @Insert
    suspend fun insertSound(s: SoundSample): Long

    @Query("SELECT * FROM sound_sample WHERE ts >= :a AND ts < :b ORDER BY ts")
    suspend fun sounds(a: Long, b: Long): List<SoundSample>

    @Query("UPDATE sound_sample SET tag = :tag WHERE id = :id")
    suspend fun tagSound(id: Long, tag: String)

    @Query("SELECT COUNT(*) FROM sound_sample WHERE ts >= :a AND tag IS NOT NULL")
    suspend fun taggedSince(a: Long): Int

    @Query("SELECT * FROM sound_sample ORDER BY ts")
    suspend fun allSounds(): List<SoundSample>
}
