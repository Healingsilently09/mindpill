package com.mindpill.app.security

import android.content.Context
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File

/**
 * The SQLCipher key for MindPill's database: 256 random bits made on first run, stored only
 * sealed by the Keystore master key (noBackupFilesDir, never backed up or synced). SQLCipher 4
 * encrypts every database page with AES-256 and authenticates it with HMAC-SHA512.
 */
object DatabaseKey {
    private const val KEY_FILE = "db.key"
    @Volatile private var loaded = false

    /** The passphrase bytes for SupportOpenHelperFactory. Also encrypts an older plaintext db. */
    fun passphraseFor(context: Context, dbName: String): ByteArray {
        if (!loaded) {
            System.loadLibrary("sqlcipher")
            loaded = true
        }
        val app = context.applicationContext
        val keyFile = SecureFile(app, KEY_FILE)
        val db = app.getDatabasePath(dbName)
        val existing = runCatching { keyFile.read() }.getOrNull()
        val passphrase = existing ?: run {
            if (keyFile.exists() && isEncrypted(db)) {
                // The key can't be unwrapped (Keystore reset): the database is unreadable for good.
                // Set it aside and start fresh rather than crash every launch.
                quarantine(db)
            }
            Hex.encode(Crypto.randomBytes(32)).toByteArray().also(keyFile::write)
        }
        if (db.exists() && isPlaintext(db)) encryptInPlace(db, passphrase)
        return passphrase
    }

    private fun isPlaintext(db: File): Boolean = db.length() >= 16 && db.inputStream().use { input ->
        val header = ByteArray(16)
        input.read(header) == 16 && String(header, Charsets.US_ASCII) == "SQLite format 3\u0000"
    }

    private fun isEncrypted(db: File): Boolean = db.exists() && db.length() > 0 && !isPlaintext(db)

    /**
     * Copies a plaintext database (from a MindPill version before encryption) into a new
     * SQLCipher file with sqlcipher_export, keeps its schema version, then swaps it in.
     */
    private fun encryptInPlace(db: File, passphrase: ByteArray) {
        val tmp = File(db.parentFile, "${db.name}.encrypting")
        tmp.delete()
        val plain = SQLiteDatabase.openDatabase(db.path, "", null, SQLiteDatabase.OPEN_READWRITE, null, null)
        try {
            val version = plain.version
            plain.rawExecSQL("ATTACH DATABASE '${tmp.path.replace("'", "''")}' AS sealed KEY '${String(passphrase)}'")
            plain.rawExecSQL("SELECT sqlcipher_export('sealed')")
            plain.rawExecSQL("PRAGMA sealed.user_version = $version")
            plain.rawExecSQL("DETACH DATABASE sealed")
        } finally {
            plain.close()
        }
        for (suffix in listOf("-wal", "-shm", "-journal")) File(db.path + suffix).delete()
        if (!tmp.renameTo(db)) {
            db.delete()
            check(tmp.renameTo(db)) { "Could not replace the database" }
        }
    }

    private fun quarantine(db: File) {
        for (suffix in listOf("", "-wal", "-shm", "-journal")) {
            val f = File(db.path + suffix)
            if (f.exists()) f.renameTo(File(f.path + ".unreadable"))
        }
    }
}

object Hex {
    private const val DIGITS = "0123456789abcdef"

    fun encode(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) {
            append(DIGITS[(b.toInt() shr 4) and 0xF])
            append(DIGITS[b.toInt() and 0xF])
        }
    }
}

/**
 * Opens the SQLCipher database lazily: Room builds its helper on whatever thread first asks for
 * the database (usually the main thread, at app start), but the key unwrap, the native library
 * load and any one-time encryption of an old database only happen when the first query actually
 * opens it, on Room's background executor. App start never waits on them.
 */
class DeferredCipherFactory(context: Context, private val dbName: String) : androidx.sqlite.db.SupportSQLiteOpenHelper.Factory {
    private val app = context.applicationContext

    override fun create(configuration: androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration): androidx.sqlite.db.SupportSQLiteOpenHelper =
        DeferredHelper(configuration) {
            net.zetetic.database.sqlcipher.SupportOpenHelperFactory(DatabaseKey.passphraseFor(app, dbName))
        }

    private class DeferredHelper(
        private val configuration: androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration,
        private val factory: () -> androidx.sqlite.db.SupportSQLiteOpenHelper.Factory,
    ) : androidx.sqlite.db.SupportSQLiteOpenHelper {
        @Volatile private var helper: androidx.sqlite.db.SupportSQLiteOpenHelper? = null
        @Volatile private var wal: Boolean? = null

        private fun real(): androidx.sqlite.db.SupportSQLiteOpenHelper = helper ?: synchronized(this) {
            helper ?: factory().create(configuration).also { h ->
                wal?.let(h::setWriteAheadLoggingEnabled)
                helper = h
            }
        }

        override val databaseName: String? get() = configuration.name
        override val writableDatabase: androidx.sqlite.db.SupportSQLiteDatabase get() = real().writableDatabase
        override val readableDatabase: androidx.sqlite.db.SupportSQLiteDatabase get() = real().readableDatabase

        override fun setWriteAheadLoggingEnabled(enabled: Boolean) {
            synchronized(this) {
                wal = enabled
                helper?.setWriteAheadLoggingEnabled(enabled)
            }
        }

        override fun close() {
            synchronized(this) { helper?.close() }
        }
    }
}
