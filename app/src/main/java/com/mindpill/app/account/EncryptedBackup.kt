package com.mindpill.app.account

import com.mindpill.app.domain.sync.SnapshotCodec
import com.mindpill.app.domain.sync.SyncDelta
import com.mindpill.app.domain.sync.SyncSnapshot
import com.mindpill.app.security.Crypto
import com.mindpill.app.security.TamperedException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.SecretKey

/**
 * The public, non-secret header of an account's encrypted backup. [salt] and [iterations] let
 * any of your phones derive the same key from your passphrase; [check] is a known value sealed
 * with that key, so a wrong passphrase is caught before anything is decrypted or overwritten.
 * [generation] increases with every upload (optimistic concurrency between your phones).
 */
data class BackupMeta(
    val format: Int,
    val iterations: Int,
    val salt: ByteArray,
    val check: ByteArray,
    val generation: Long,
    val chunks: Int,
    val updatedAt: Long,
    /** Which upload the chunks belong to (set by the [BackupRemote]; two phones racing never share chunks). */
    val upload: String = "",
) {
    override fun equals(other: Any?) = other is BackupMeta && other.generation == generation && other.salt.contentEquals(salt) &&
        other.check.contentEquals(check) && other.chunks == chunks && other.iterations == iterations && other.format == format
    override fun hashCode() = generation.hashCode() * 31 + salt.contentHashCode()
}

/** Where the ciphertext lives (Firestore in the app, a map in tests). It never sees a key. */
interface BackupRemote {
    suspend fun meta(uid: String): BackupMeta?
    /** The ciphertext slices [meta] points to, in order. */
    suspend fun chunks(uid: String, meta: BackupMeta): List<ByteArray>

    /**
     * Stores [chunks] for [meta]'s generation and makes [meta] current, but only if the current
     * generation is still [expectedGeneration] (null: no backup may exist yet). False on a race.
     */
    suspend fun commit(uid: String, expectedGeneration: Long?, meta: BackupMeta, chunks: List<ByteArray>): Boolean
}

/** The unlocked backup key per account, kept on this phone only (wrapped by the Keystore in the app). */
interface BackupKeyStore {
    fun get(uid: String): ByteArray?
    fun put(uid: String, key: ByteArray)
    fun clear(uid: String)
}

/** Passphrase actions on the account screen. */
interface BackupVault {
    suspend fun create(uid: String, passphrase: String)
    suspend fun unlock(uid: String, passphrase: String)
    suspend fun reset(uid: String, passphrase: String)
    fun forget(uid: String)

    /** For builds or tests without end-to-end encryption. */
    object None : BackupVault {
        override suspend fun create(uid: String, passphrase: String) = Unit
        override suspend fun unlock(uid: String, passphrase: String) = Unit
        override suspend fun reset(uid: String, passphrase: String) = Unit
        override fun forget(uid: String) = Unit
    }
}

/** Sync needs the backup passphrase on this phone first ([existing]: a backup is already there). */
class NeedsPassphraseException(val existing: Boolean) : Exception(if (existing) "Enter your backup passphrase" else "Create a backup passphrase")

/** Another phone uploaded in between; sync again on top of it. */
class BackupConflictException : Exception("The backup changed on another phone")

/**
 * End-to-end encrypted cloud backup. The whole [SyncSnapshot] is compressed and sealed with
 * AES-256-GCM on this phone, under a key derived from a passphrase only you know
 * (PBKDF2-HMAC-SHA256, 600,000 iterations, random salt). The server stores only ciphertext,
 * split into chunks bound to your account and to the backup generation, so chunks can't be
 * swapped, replayed or mixed between accounts without the decryption failing. Neither Google,
 * Firebase nor anyone with the database can read it, and a lost passphrase can't be recovered.
 */
class EncryptedCloudStore(
    private val remote: BackupRemote,
    private val keys: BackupKeyStore,
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val chunkBytes: Int = CHUNK_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
) : CloudStore, BackupVault {
    private val loaded = ConcurrentHashMap<String, BackupMeta>()

    override suspend fun load(uid: String): SyncSnapshot? {
        val meta = remote.meta(uid)
        val key = keys.get(uid)?.let(Crypto::softwareKey) ?: throw NeedsPassphraseException(existing = meta != null)
        if (meta == null) {
            // The backup was deleted: a key for it is useless now.
            keys.clear(uid)
            throw NeedsPassphraseException(existing = false)
        }
        if (!opens(key, meta, uid)) {
            // The passphrase was changed (backup reset) on another phone.
            keys.clear(uid)
            throw NeedsPassphraseException(existing = true)
        }
        loaded[uid] = meta
        if (meta.chunks == 0) return null
        val parts = remote.chunks(uid, meta)
        if (parts.size != meta.chunks) throw IllegalStateException("The cloud backup is incomplete, so it wasn't used")
        val sealed = java.io.ByteArrayOutputStream(parts.sumOf { it.size }).apply { parts.forEach(::write) }.toByteArray()
        val plain = try {
            Crypto.open(key, sealed, payloadLabel(uid, meta.generation))
        } catch (e: TamperedException) {
            throw IllegalStateException("The cloud backup is damaged or was modified, so it wasn't used")
        }
        return withContext(Dispatchers.Default) { SnapshotCodec.decode(plain) }
    }

    override suspend fun save(uid: String, delta: SyncDelta, merged: SyncSnapshot) {
        val key = keys.get(uid)?.let(Crypto::softwareKey) ?: throw NeedsPassphraseException(existing = true)
        val base = loaded[uid] ?: remote.meta(uid) ?: throw NeedsPassphraseException(existing = false)
        val generation = base.generation + 1
        val sealed = withContext(Dispatchers.Default) { Crypto.seal(key, SnapshotCodec.encode(merged), payloadLabel(uid, generation)) }
        val chunks = (sealed.indices step chunkBytes).map { sealed.copyOfRange(it, minOf(it + chunkBytes, sealed.size)) }
        // The server rules cap a backup at MAX_CHUNKS slices (about 44 MiB compressed).
        if (chunks.size > MAX_CHUNKS) throw UserFacingException("Your backup has grown too large to upload.")
        val next = base.copy(generation = generation, chunks = chunks.size, updatedAt = clock())
        if (!remote.commit(uid, base.generation, next, chunks)) {
            loaded.remove(uid)
            throw BackupConflictException()
        }
        loaded.remove(uid)
    }

    override suspend fun create(uid: String, passphrase: String) {
        if (remote.meta(uid) != null) throw UserFacingException("This account already has a backup. Enter its passphrase instead.")
        val (meta, key) = newHeader(uid, passphrase, generation = 0)
        if (!remote.commit(uid, null, meta, emptyList())) throw UserFacingException("Another phone just created this backup. Enter its passphrase.")
        keys.put(uid, key)
        loaded[uid] = meta
    }

    override suspend fun unlock(uid: String, passphrase: String) {
        val meta = remote.meta(uid) ?: throw UserFacingException("There's no backup yet. Create a passphrase to start one.")
        val key = derive(passphrase, meta.salt, meta.iterations)
        if (!opens(Crypto.softwareKey(key), meta, uid)) throw UserFacingException(WRONG_PASSPHRASE)
        keys.put(uid, key)
        loaded[uid] = meta
    }

    /** Forgotten passphrase: replaces the cloud backup with a new, empty one under a new passphrase (this phone keeps its data and uploads it next). */
    override suspend fun reset(uid: String, passphrase: String) {
        val current = remote.meta(uid)
        val (meta, key) = newHeader(uid, passphrase, generation = (current?.generation ?: -1) + 1)
        if (!remote.commit(uid, current?.generation, meta, emptyList())) throw UserFacingException("The backup changed on another phone. Try again.")
        keys.put(uid, key)
        loaded[uid] = meta
    }

    override fun forget(uid: String) {
        keys.clear(uid)
        loaded.remove(uid)
    }

    private suspend fun newHeader(uid: String, passphrase: String, generation: Long): Pair<BackupMeta, ByteArray> {
        Passphrases.problem(passphrase)?.let { throw UserFacingException(it) }
        val salt = Crypto.randomBytes(16)
        val key = derive(passphrase, salt, iterations)
        val check = Crypto.seal(Crypto.softwareKey(key), CHECK, checkLabel(uid))
        return BackupMeta(FORMAT, iterations, salt, check, generation, chunks = 0, updatedAt = clock()) to key
    }

    private suspend fun derive(passphrase: String, salt: ByteArray, rounds: Int): ByteArray = withContext(Dispatchers.Default) {
        val chars = Passphrases.normalize(passphrase).toCharArray()
        try {
            Crypto.deriveKey(chars, salt, rounds).encoded
        } finally {
            chars.fill('\u0000')
        }
    }

    private fun opens(key: SecretKey, meta: BackupMeta, uid: String): Boolean =
        runCatching { Crypto.open(key, meta.check, checkLabel(uid)).contentEquals(CHECK) }.getOrDefault(false)

    private fun checkLabel(uid: String) = "mindpill-backup-check|$uid".toByteArray()
    private fun payloadLabel(uid: String, generation: Long) = "mindpill-backup|$uid|$generation".toByteArray()

    companion object {
        const val FORMAT = 1
        const val DEFAULT_ITERATIONS = 600_000
        /** Under Firestore's 1 MiB document limit with room for the other fields. */
        const val CHUNK_BYTES = 700 * 1024
        /** Same limit as firebase/firestore.rules. */
        const val MAX_CHUNKS = 64
        const val WRONG_PASSPHRASE = "That passphrase doesn't open this backup."
        private val CHECK = "mindpill-backup-key-check-v1".toByteArray()
    }
}

/** Rules and helpers for the backup passphrase. */
object Passphrases {
    const val MIN_LENGTH = 12

    /** The same passphrase however the keyboard composed its characters, ignoring stray spaces at the ends. */
    fun normalize(p: String): String = Normalizer.normalize(p.trim(), Normalizer.Form.NFKC)

    fun problem(p: String): String? {
        val n = normalize(p)
        return when {
            n.length < MIN_LENGTH -> "Use at least $MIN_LENGTH characters (a few words work well)."
            n.toSet().size < 5 -> "That's too easy to guess. Mix in more different characters or words."
            else -> null
        }
    }

    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    /** A random recovery code: 24 characters from 32 symbols = 120 bits, grouped for writing down. */
    fun generate(): String = Crypto.randomBytes(24).map { ALPHABET[(it.toInt() and 0xFF) % ALPHABET.length] }
        .chunked(4).joinToString("-") { it.joinToString("") }
}
