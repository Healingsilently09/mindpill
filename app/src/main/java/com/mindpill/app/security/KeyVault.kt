package com.mindpill.app.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Envelope encryption rooted in hardware.
 *
 * The master key is AES-256-GCM generated inside Android Keystore, in the StrongBox secure
 * element when the phone has one, otherwise in the TEE. It never leaves the secure hardware (it
 * can't be read or exported, even by MindPill) and is destroyed on uninstall. It wraps one random
 * 256-bit data key (noBackupFilesDir/vault.key), unwrapped once per process; the data key then
 * seals MindPill's files and settings and the SQLCipher passphrase. A copy of the files without
 * the secure hardware is ciphertext only, and the app pays for one slow hardware operation per
 * launch instead of one per file.
 */
object KeyVault {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "mindpill.master.v1"
    private const val DATA_KEY_FILE = "vault.key"
    private val DATA_KEY_LABEL = "mindpill-data-key-v1".toByteArray()

    @Volatile private var cached: SecretKey? = null
    @Volatile private var dataKey: SecretKey? = null

    /** The process-wide data key, made on first run and kept wrapped by the hardware master key. */
    fun dataKey(context: Context): SecretKey = dataKey ?: synchronized(this) {
        dataKey ?: run {
            val file = File(context.applicationContext.noBackupFilesDir, DATA_KEY_FILE)
            val unwrapped = if (file.exists()) {
                runCatching { Crypto.open(masterKey(), file.readBytes(), DATA_KEY_LABEL) }.getOrNull()?.takeIf { it.size == 32 }
            } else {
                null
            }
            // No key yet, or the Keystore lost the master key (data sealed before is unreadable for
            // good, and each store falls back to starting fresh): make a new one.
            val bytes = unwrapped ?: Crypto.randomBytes(32).also { fresh ->
                val tmp = File(file.parentFile, "$DATA_KEY_FILE.tmp")
                tmp.writeBytes(Crypto.seal(masterKey(), fresh, DATA_KEY_LABEL))
                if (!tmp.renameTo(file)) {
                    file.delete()
                    tmp.renameTo(file)
                }
            }
            Crypto.softwareKey(bytes).also { dataKey = it }
        }
    }

    fun masterKey(): SecretKey = cached ?: synchronized(this) {
        cached ?: (load() ?: create()).also { cached = it }
    }

    private fun load(): SecretKey? {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        return (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
    }

    private fun create(): SecretKey {
        fun spec(strongBox: Boolean) = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .apply { if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setIsStrongBoxBacked(true) }
            .build()
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                generator.init(spec(strongBox = true))
                return generator.generateKey()
            } catch (e: Exception) {
                // No StrongBox chip (StrongBoxUnavailableException) or it refused this key: use the TEE.
            }
        }
        generator.init(spec(strongBox = false))
        return generator.generateKey()
    }

    fun seal(context: Context, plain: ByteArray, associated: ByteArray? = null): ByteArray = Crypto.seal(dataKey(context), plain, associated)

    fun open(context: Context, sealed: ByteArray, associated: ByteArray? = null): ByteArray = Crypto.open(dataKey(context), sealed, associated)
}

/**
 * A small file sealed with the data key (no backup, app sandbox only). Each file binds its own
 * name as associated data, so one encrypted file can't be swapped in for another. A file written
 * by an older MindPill in plain text is read once and rewritten encrypted.
 */
class SecureFile(context: Context, private val name: String) {
    private val app = context.applicationContext
    private val file = File(app.noBackupFilesDir, name)
    private val label = name.toByteArray()

    fun exists(): Boolean = file.exists()

    fun read(): ByteArray? {
        if (!file.exists()) return null
        val raw = file.readBytes()
        if (!Crypto.isSealed(raw)) {
            // Plain text from an older version: encrypt it in place.
            write(raw)
            return raw
        }
        return KeyVault.open(app, raw, label)
    }

    fun readText(): String? = read()?.toString(Charsets.UTF_8)

    fun write(bytes: ByteArray) {
        val tmp = File(file.parentFile, "$name.tmp")
        tmp.writeBytes(KeyVault.seal(app, bytes, label))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    fun writeText(text: String) = write(text.toByteArray(Charsets.UTF_8))

    fun delete() = file.delete()
}

/**
 * The unlocked end-to-end backup key for each signed-in account, sealed with the Keystore master
 * key so the passphrase is asked only once per phone. The file name is a hash of the account id.
 */
class KeystoreBackupKeys(private val context: Context) : com.mindpill.app.account.BackupKeyStore {
    private fun file(uid: String): SecureFile {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(uid.toByteArray())
        return SecureFile(context, "backup_key_${Hex.encode(digest).take(24)}")
    }

    override fun get(uid: String): ByteArray? = runCatching { file(uid).read() }.getOrNull()?.takeIf { it.size == 32 }
    override fun put(uid: String, key: ByteArray) = file(uid).write(key)
    override fun clear(uid: String) {
        file(uid).delete()
    }
}
