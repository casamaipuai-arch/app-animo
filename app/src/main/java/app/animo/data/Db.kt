package app.animo.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Database(
    entities = [StepSample::class, LocSample::class, NotifEvent::class, Item::class, ItemLog::class, DayLog::class, Daily::class,
        PlayInterval::class, SoundSample::class],
    version = 3,
    exportSchema = true,
)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): AppDao
}

private val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE item ADD COLUMN maxPerDay INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE item ADD COLUMN icon TEXT")
    }
}

private val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `play_interval` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`pkg` TEXT NOT NULL, `start` INTEGER NOT NULL, `end` INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_play_interval_start` ON `play_interval` (`start`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `sound_sample` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`ts` INTEGER NOT NULL, `speech` REAL NOT NULL, `music` REAL NOT NULL, `tv` REAL NOT NULL, " +
                "`silence` REAL NOT NULL, `db` REAL NOT NULL, `top` TEXT, `tag` TEXT)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_sound_sample_ts` ON `sound_sample` (`ts`)")
    }
}

object Db {
    @Volatile private var instance: AppDb? = null

    fun dao(ctx: Context): AppDao = get(ctx).dao()

    fun get(ctx: Context): AppDb = instance ?: synchronized(this) {
        instance ?: build(ctx.applicationContext).also { instance = it }
    }

    private fun build(ctx: Context): AppDb {
        System.loadLibrary("sqlcipher")
        val pass = DbKey.get(ctx)
        return Room.databaseBuilder(ctx, AppDb::class.java, "animo.db")
            .openHelperFactory(SupportOpenHelperFactory(pass))
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
            .build()
    }
}

/**
 * Clave de la base cifrada: 32 bytes aleatorios, guardados cifrados con una clave
 * del Android Keystore (que nunca sale del hardware del teléfono).
 */
private object DbKey {
    private const val ALIAS = "animo_db"
    private const val PREF = "db_key"

    @Synchronized
    fun get(ctx: Context): ByteArray {
        val prefs = ctx.getSharedPreferences("keys", Context.MODE_PRIVATE)
        val key = keystoreKey()
        val stored = prefs.getString(PREF, null)
        if (stored == null) {
            val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key)
            val out = c.iv + c.doFinal(raw)
            prefs.edit().putString(PREF, Base64.encodeToString(out, Base64.NO_WRAP)).commit()
            return hex(raw)
        }
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        return hex(c.doFinal(bytes, 12, bytes.size - 12))
    }

    private fun hex(b: ByteArray): ByteArray =
        b.joinToString("") { "%02x".format(it) }.toByteArray()

    private fun keystoreKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }
}
