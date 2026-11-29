package com.mindpill.app.account

import android.app.Activity
import com.mindpill.app.domain.sync.ChallengeRecord
import com.mindpill.app.domain.sync.ReelRecord
import com.mindpill.app.domain.sync.ScheduleRecord
import com.mindpill.app.domain.sync.SnapshotCodec
import com.mindpill.app.domain.sync.SyncDelta
import com.mindpill.app.domain.sync.SyncMerge
import com.mindpill.app.domain.sync.SyncSnapshot
import com.mindpill.app.domain.sync.WatchRecord
import com.mindpill.app.security.Crypto
import com.mindpill.app.security.TamperedException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.random.Random

/** The server side, as an attacker with the whole database would see it. */
private class MemoryRemote : BackupRemote {
    val metas = HashMap<String, BackupMeta>()
    val chunkStore = HashMap<String, ByteArray>()
    var uploads = 0
    /** Runs once, right before the next commit (simulates another phone uploading in between). */
    var beforeCommit: (suspend () -> Unit)? = null

    override suspend fun meta(uid: String) = metas[uid]

    override suspend fun chunks(uid: String, meta: BackupMeta) = (0 until meta.chunks).mapNotNull { chunkStore["$uid/${meta.generation}/${meta.upload}/$it"] }

    override suspend fun commit(uid: String, expectedGeneration: Long?, meta: BackupMeta, chunks: List<ByteArray>): Boolean {
        beforeCommit?.let { beforeCommit = null; it() }
        val upload = "u${uploads++}"
        chunks.forEachIndexed { i, c -> chunkStore["$uid/${meta.generation}/$upload/$i"] = c }
        if (metas[uid]?.generation != expectedGeneration) return false
        metas[uid] = meta.copy(upload = upload)
        return true
    }

    /** Every byte the server holds for [uid]. */
    fun everything(uid: String): ByteArray = (metas[uid]?.let { it.salt + it.check } ?: ByteArray(0)) +
        chunkStore.filterKeys { it.startsWith("$uid/") }.values.fold(ByteArray(0)) { a, b -> a + b }
}

private class MemoryKeys : BackupKeyStore {
    val keys = HashMap<String, ByteArray>()
    override fun get(uid: String) = keys[uid]
    override fun put(uid: String, key: ByteArray) { keys[uid] = key }
    override fun clear(uid: String) { keys.remove(uid) }
}

private class PhoneData(var data: SyncSnapshot = SyncSnapshot()) : LocalStore {
    override suspend fun snapshot() = data
    override suspend fun apply(delta: SyncDelta) {
        data = SyncMerge.apply(data, delta)
    }
}

/** Google sign-in only: token "google:x" is always the same account. */
private class GoogleOnly : AuthBackend {
    private var current: AccountUser? = null
    override val configured = true
    override fun currentUser() = current
    override suspend fun signInWithGoogle(idToken: String) =
        AccountUser("uid-" + idToken.removePrefix("google:"), null, idToken.removePrefix("google:"), null, setOf(Provider.GOOGLE)).also { current = it }
    override suspend fun startPhone(activity: Activity, phoneNumber: String) = throw UnsupportedOperationException()
    override suspend fun signInWithPhone(verificationId: String, code: String) = throw UnsupportedOperationException()
    override suspend fun signInWithPhoneCredential(credential: Any) = throw UnsupportedOperationException()
    override suspend fun linkGoogle(idToken: String) = throw UnsupportedOperationException()
    override suspend fun linkPhone(verificationId: String, code: String) = throw UnsupportedOperationException()
    override suspend fun linkPhoneCredential(credential: Any) = throw UnsupportedOperationException()
    override fun signOut() { current = null }
}

private class NoProfiles : UserRepository {
    override suspend fun upsert(user: AccountUser, now: Long) = Unit
    override suspend fun load(uid: String): UserProfile? = null
}

class EncryptedBackupTest {
    private val remote = MemoryRemote()
    private val passphrase = "correct horse battery staple"

    /** One phone: its own data, its own Keystore. Low PBKDF2 cost keeps the tests fast. */
    private inner class Phone(data: SyncSnapshot = SyncSnapshot(), chunkBytes: Int = EncryptedCloudStore.CHUNK_BYTES) {
        val local = PhoneData(data)
        val keys = MemoryKeys()
        val store = EncryptedCloudStore(remote, keys, iterations = 1_000, chunkBytes = chunkBytes)
        val auth = AuthManager(GoogleOnly(), NoProfiles(), CloudSyncService(local, store), vault = store)
        val sync get() = (auth.state.value as AuthState.SignedIn).sync
        val uid get() = auth.user!!.uid
    }

    private val sample = SyncSnapshot(
        reels = setOf(ReelRecord(1_700_000_000_000, "INSTAGRAM"), ReelRecord(1_700_000_060_000, "YOUTUBE")),
        watch = setOf(WatchRecord(1_700_000_000_000, 95_000, "YOUTUBE", "LONG_FORM")),
        schedules = setOf(ScheduleRecord("Exam prep", 540, 780, 31, true)),
        challenges = setOf(ChallengeRecord("no_reels_morning", 20_000, "COMPLETED", 20_003), ChallengeRecord("detox", 20_010, "ACTIVE", null)),
        study = mapOf(20_000L to listOf(25, 45)),
        settings = mapOf("instagram_limit" to "i:20", "theme" to "s:Ünïcødé ☕"),
        settingsUpdatedAt = 500,
    )

    @Test fun `first sign-in asks for a new passphrase, then backs up only ciphertext`() = runTest {
        val phone = Phone(sample)
        phone.auth.signInWithGoogle("google:dana")
        assertEquals(SyncStatus.NeedsPassphrase(existing = false), phone.sync)
        assertTrue(remote.metas.isEmpty())

        phone.auth.createBackup(passphrase, passphrase)
        assertTrue(phone.sync is SyncStatus.Done)
        val stored = remote.everything(phone.uid)
        assertTrue(stored.size > 28)
        // Nothing readable on the server: no names, platforms, settings or the passphrase.
        for (secret in listOf("Exam prep", "INSTAGRAM", "YOUTUBE", "instagram_limit", "no_reels_morning", "horse", "Ünïcødé")) {
            assertFalse("found '$secret' on the server", stored.containsSubsequence(secret.toByteArray()))
        }
        // And not merely compressed: the plain encoding isn't there either.
        assertFalse(stored.containsSubsequence(SnapshotCodec.encode(sample).copyOfRange(0, 24)))
    }

    @Test fun `a new phone needs the passphrase, refuses a wrong one, then restores everything`() = runTest {
        val a = Phone(sample)
        a.auth.signInWithGoogle("google:dana")
        a.auth.createBackup(passphrase, passphrase)

        val b = Phone()
        b.auth.signInWithGoogle("google:dana")
        assertEquals(SyncStatus.NeedsPassphrase(existing = true), b.sync)

        b.auth.unlockBackup("Correct horse battery staple") // one letter different
        assertEquals(EncryptedCloudStore.WRONG_PASSPHRASE, b.auth.error.value)
        assertEquals(SyncStatus.NeedsPassphrase(existing = true), b.sync)
        assertTrue(b.local.data.isEmpty)

        b.auth.unlockBackup("  $passphrase ") // stray spaces are forgiven
        assertNull(b.auth.error.value)
        assertEquals(sample.reels, b.local.data.reels)
        assertEquals(sample.watch, b.local.data.watch)
        assertEquals(sample.schedules, b.local.data.schedules)
        assertEquals(sample.challenges, b.local.data.challenges)
        assertEquals(sample.study, b.local.data.study)
        assertEquals(sample.settings, b.local.data.settings)
    }

    @Test fun `two phones merge through the encrypted backup without duplicates`() = runTest {
        val r3 = ReelRecord(1_700_000_120_000, "INSTAGRAM")
        val a = Phone(sample)
        a.auth.signInWithGoogle("google:dana")
        a.auth.createBackup(passphrase, passphrase)
        val b = Phone(SyncSnapshot(reels = setOf(sample.reels.first(), r3)))
        b.auth.signInWithGoogle("google:dana")
        b.auth.unlockBackup(passphrase)
        assertEquals(sample.reels + r3, b.local.data.reels)
        a.auth.syncNow()
        assertEquals(sample.reels + r3, a.local.data.reels)
        a.auth.syncNow()
        assertTrue((a.sync as SyncStatus.Done).result.nothingChanged)
    }

    @Test fun `an upload racing another phone retries on top of it instead of overwriting`() = runTest {
        val a = Phone(SyncSnapshot(reels = setOf(ReelRecord(1, "INSTAGRAM"))))
        a.auth.signInWithGoogle("google:dana")
        a.auth.createBackup(passphrase, passphrase)
        val b = Phone(SyncSnapshot(reels = setOf(ReelRecord(2, "YOUTUBE"))))
        b.auth.signInWithGoogle("google:dana")
        b.auth.unlockBackup(passphrase)

        a.local.data = a.local.data.copy(reels = a.local.data.reels + ReelRecord(3, "INSTAGRAM"))
        // B uploads reel 4 just as A is about to commit.
        remote.beforeCommit = {
            b.local.data = b.local.data.copy(reels = b.local.data.reels + ReelRecord(4, "YOUTUBE"))
            b.auth.syncNow()
        }
        a.auth.syncNow()
        assertTrue(a.sync is SyncStatus.Done)
        val fresh = Phone()
        fresh.auth.signInWithGoogle("google:dana")
        fresh.auth.unlockBackup(passphrase)
        assertEquals((1L..4L).toSet(), fresh.local.data.reels.map { it.timestamp }.toSet())
    }

    @Test fun `large backups are split into chunks and reassembled`() = runTest {
        val rnd = Random(7)
        val many = SyncSnapshot(reels = List(20_000) { ReelRecord(rnd.nextLong(1L shl 40), if (it % 2 == 0) "INSTAGRAM" else "YOUTUBE") }.toSet())
        val a = Phone(many, chunkBytes = 16 * 1024)
        a.auth.signInWithGoogle("google:dana")
        a.auth.createBackup(passphrase, passphrase)
        assertTrue(remote.metas.getValue(a.uid).chunks > 3)
        val b = Phone(chunkBytes = 16 * 1024)
        b.auth.signInWithGoogle("google:dana")
        b.auth.unlockBackup(passphrase)
        assertEquals(many.reels, b.local.data.reels)
    }

    @Test fun `a modified or swapped chunk is rejected and nothing on the phone changes`() = runTest {
        val a = Phone(sample)
        a.auth.signInWithGoogle("google:dana")
        a.auth.createBackup(passphrase, passphrase)
        val key = remote.chunkStore.keys.single()
        remote.chunkStore[key] = remote.chunkStore.getValue(key).also { it[it.size / 2] = (it[it.size / 2].toInt() xor 1).toByte() }

        val b = Phone(SyncSnapshot(reels = setOf(ReelRecord(9, "YOUTUBE"))))
        b.auth.signInWithGoogle("google:dana")
        b.auth.unlockBackup(passphrase)
        assertTrue(b.sync is SyncStatus.Failed)
        assertEquals(setOf(ReelRecord(9, "YOUTUBE")), b.local.data.reels)
    }

    @Test fun `another account's ciphertext can't be passed off as yours`() = runTest {
        val dana = Phone(sample)
        dana.auth.signInWithGoogle("google:dana")
        dana.auth.createBackup(passphrase, passphrase)
        val eve = Phone(SyncSnapshot(reels = setOf(ReelRecord(5, "YOUTUBE"))))
        eve.auth.signInWithGoogle("google:eve")
        eve.auth.createBackup(passphrase, passphrase) // even with the same passphrase
        // Copy Dana's header and chunks over Eve's.
        val danaMeta = remote.metas.getValue(dana.uid)
        remote.metas[eve.uid] = danaMeta
        remote.chunkStore["${eve.uid}/${danaMeta.generation}/${danaMeta.upload}/0"] =
            remote.chunkStore.getValue("${dana.uid}/${danaMeta.generation}/${danaMeta.upload}/0")
        eve.auth.syncNow()
        assertEquals(SyncStatus.NeedsPassphrase(existing = true), eve.sync)
        eve.auth.unlockBackup(passphrase)
        assertEquals(EncryptedCloudStore.WRONG_PASSPHRASE, eve.auth.error.value)
        assertEquals(setOf(ReelRecord(5, "YOUTUBE")), eve.local.data.reels)
    }

    @Test fun `forgotten passphrase starts a new backup and other phones must re-enter it`() = runTest {
        val a = Phone(sample)
        a.auth.signInWithGoogle("google:dana")
        a.auth.createBackup(passphrase, passphrase)
        val b = Phone(SyncSnapshot(reels = setOf(ReelRecord(42, "YOUTUBE"))))
        b.auth.signInWithGoogle("google:dana")
        assertEquals(SyncStatus.NeedsPassphrase(existing = true), b.sync)

        b.auth.resetBackup("new passphrase here", "different")
        assertEquals("The two passphrases don't match", b.auth.error.value)
        b.auth.resetBackup("new passphrase here", "new passphrase here")
        assertTrue(b.sync is SyncStatus.Done)

        a.auth.syncNow()
        assertEquals(SyncStatus.NeedsPassphrase(existing = true), a.sync)
        assertNull(a.keys.get(a.uid)) // the stale key is dropped
        a.auth.unlockBackup(passphrase)
        assertEquals(EncryptedCloudStore.WRONG_PASSPHRASE, a.auth.error.value)
        a.auth.unlockBackup("new passphrase here")
        assertTrue(a.sync is SyncStatus.Done)
        assertTrue(ReelRecord(42, "YOUTUBE") in a.local.data.reels)
        assertTrue(sample.reels.all { it in a.local.data.reels })
    }

    @Test fun `signing out forgets the backup key on this phone`() = runTest {
        val a = Phone(sample)
        a.auth.signInWithGoogle("google:dana")
        a.auth.createBackup(passphrase, passphrase)
        assertNotNull(a.keys.get(a.uid))
        val uid = a.uid
        a.auth.signOut()
        assertNull(a.keys.get(uid))
        a.auth.signInWithGoogle("google:dana")
        assertEquals(SyncStatus.NeedsPassphrase(existing = true), a.sync)
    }

    @Test fun `weak or mismatched passphrases are refused before anything is uploaded`() = runTest {
        val a = Phone(sample)
        a.auth.signInWithGoogle("google:dana")
        a.auth.createBackup("short", "short")
        assertTrue(a.auth.error.value!!.contains("at least"))
        a.auth.createBackup("aaaaaaaaaaaaaaaa", "aaaaaaaaaaaaaaaa")
        assertTrue(a.auth.error.value!!.contains("too easy"))
        a.auth.createBackup(passphrase, "$passphrase!")
        assertEquals("The two passphrases don't match", a.auth.error.value)
        assertTrue(remote.metas.isEmpty())
        assertTrue(remote.chunkStore.isEmpty())
    }

    private fun ByteArray.containsSubsequence(needle: ByteArray): Boolean =
        (0..size - needle.size).any { i -> needle.indices.all { this[i + it] == needle[it] } }
}

class CryptoTest {
    private val key = Crypto.softwareKey(Crypto.randomBytes(32))

    @Test fun `seal and open round trip with a fresh nonce every time`() {
        val plain = "hello MindPill".toByteArray()
        val a = Crypto.seal(key, plain, "label".toByteArray())
        val b = Crypto.seal(key, plain, "label".toByteArray())
        assertFalse(a.contentEquals(b))
        assertArrayEquals(plain, Crypto.open(key, a, "label".toByteArray()))
        assertTrue(Crypto.isSealed(a))
        assertFalse(Crypto.isSealed(plain))
    }

    @Test fun `any change, another key or another label is detected`() {
        val sealed = Crypto.seal(key, ByteArray(100) { it.toByte() }, "a".toByteArray())
        for (i in 4 until sealed.size step 7) {
            val bad = sealed.copyOf().also { it[i] = (it[i].toInt() xor 0x10).toByte() }
            assertTamper { Crypto.open(key, bad, "a".toByteArray()) }
        }
        assertTamper { Crypto.open(key, sealed, "b".toByteArray()) }
        assertTamper { Crypto.open(Crypto.softwareKey(Crypto.randomBytes(32)), sealed, "a".toByteArray()) }
        assertTamper { Crypto.open(key, sealed.copyOf(sealed.size - 1), "a".toByteArray()) }
        assertTamper { Crypto.open(key, sealed.copyOf(10), "a".toByteArray()) }
    }

    @Test fun `PBKDF2 is deterministic for the same salt and different for another`() {
        val salt = Crypto.randomBytes(16)
        val k1 = Crypto.deriveKey("passphrase".toCharArray(), salt, 1_000).encoded
        val k2 = Crypto.deriveKey("passphrase".toCharArray(), salt, 1_000).encoded
        val k3 = Crypto.deriveKey("passphrase".toCharArray(), Crypto.randomBytes(16), 1_000).encoded
        assertEquals(32, k1.size)
        assertArrayEquals(k1, k2)
        assertFalse(k1.contentEquals(k3))
    }

    @Test fun `snapshot codec round trips every field`() {
        val s = SyncSnapshot(
            reels = setOf(ReelRecord(1, "INSTAGRAM")),
            watch = setOf(WatchRecord(2, 3, "YOUTUBE", "SHORT_FORM")),
            schedules = setOf(ScheduleRecord("Night", 1320, 420, 127, false)),
            challenges = setOf(ChallengeRecord("c", 5, "ACTIVE", null), ChallengeRecord("d", 6, "FAILED", 9)),
            study = mapOf(3L to listOf(1, 2, 3), 4L to emptyList()),
            settings = mapOf("k" to "s:✓ unicode", "" to ""),
            settingsUpdatedAt = 77,
        )
        assertEquals(s, SnapshotCodec.decode(SnapshotCodec.encode(s)))
        assertEquals(SyncSnapshot(), SnapshotCodec.decode(SnapshotCodec.encode(SyncSnapshot())))
    }

    @Test fun `recovery codes are strong and pass the passphrase rules`() {
        val codes = List(50) { Passphrases.generate() }
        assertEquals(50, codes.toSet().size)
        codes.forEach {
            assertTrue(it, Regex("([A-HJ-NP-Z2-9]{4}-){5}[A-HJ-NP-Z2-9]{4}").matches(it))
            assertNull(Passphrases.problem(it))
        }
    }

    private fun assertTamper(block: () -> Unit) {
        try {
            block()
            fail("tampering was not detected")
        } catch (e: TamperedException) {
            // expected
        }
    }
}
