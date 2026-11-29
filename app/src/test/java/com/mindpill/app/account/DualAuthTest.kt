package com.mindpill.app.account

import android.app.Activity
import com.mindpill.app.domain.sync.ChallengeRecord
import com.mindpill.app.domain.sync.ReelRecord
import com.mindpill.app.domain.sync.ScheduleRecord
import com.mindpill.app.domain.sync.SyncDelta
import com.mindpill.app.domain.sync.SyncMerge
import com.mindpill.app.domain.sync.SyncSnapshot
import com.mindpill.app.domain.sync.WatchRecord
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An identity provider in memory: Google tokens and phone numbers map to accounts. */
private class FakeAuth(override val configured: Boolean = true) : AuthBackend {
    private val accounts = HashMap<String, AccountUser>()   // uid -> user
    private val byGoogle = HashMap<String, String>()        // email -> uid
    private val byPhone = HashMap<String, String>()         // phone -> uid
    private val pendingCodes = HashMap<String, String>()    // verificationId -> phone
    var current: AccountUser? = null
    private var nextUid = 1

    override fun currentUser() = current

    // Tokens look like "google:alice@example.com".
    private fun email(token: String) = token.removePrefix("google:")

    override suspend fun signInWithGoogle(idToken: String): AccountUser {
        val e = email(idToken)
        val uid = byGoogle.getOrPut(e) { "u${nextUid++}".also { accounts[it] = AccountUser(it, e.substringBefore("@"), e, null, setOf(Provider.GOOGLE)) } }
        return accounts.getValue(uid).also { current = it }
    }

    override suspend fun startPhone(activity: Activity, phoneNumber: String): PhoneStart {
        val id = "v${pendingCodes.size + 1}"
        pendingCodes[id] = phoneNumber
        return PhoneStart.CodeSent(id)
    }

    private fun checkCode(verificationId: String, code: String): String {
        if (code != "123456") throw IllegalArgumentException("invalid verification code")
        return pendingCodes.getValue(verificationId)
    }

    override suspend fun signInWithPhone(verificationId: String, code: String): AccountUser {
        val phone = checkCode(verificationId, code)
        val uid = byPhone.getOrPut(phone) { "u${nextUid++}".also { accounts[it] = AccountUser(it, null, null, phone, setOf(Provider.PHONE)) } }
        return accounts.getValue(uid).also { current = it }
    }

    override suspend fun signInWithPhoneCredential(credential: Any) = throw UnsupportedOperationException()
    override suspend fun linkPhoneCredential(credential: Any) = throw UnsupportedOperationException()

    override suspend fun linkGoogle(idToken: String): AccountUser {
        val me = current ?: error("signed out")
        val e = email(idToken)
        if (byGoogle[e]?.let { it != me.uid } == true) throw IllegalStateException("credential already in use")
        byGoogle[e] = me.uid
        return me.copy(email = e, providers = me.providers + Provider.GOOGLE).also { accounts[me.uid] = it; current = it }
    }

    override suspend fun linkPhone(verificationId: String, code: String): AccountUser {
        val me = current ?: error("signed out")
        val phone = checkCode(verificationId, code)
        byPhone[phone] = me.uid
        return me.copy(phone = phone, providers = me.providers + Provider.PHONE).also { accounts[me.uid] = it; current = it }
    }

    override fun signOut() {
        current = null
    }
}

private class FakeProfiles : UserRepository {
    val stored = HashMap<String, UserProfile>()
    override suspend fun upsert(user: AccountUser, now: Long) {
        stored[user.uid] = profileFor(user, stored[user.uid], now)
    }
    override suspend fun load(uid: String) = stored[uid]
}

/** A phone's local data. */
private class FakeLocal(var data: SyncSnapshot = SyncSnapshot()) : LocalStore {
    override suspend fun snapshot() = data
    override suspend fun apply(delta: SyncDelta) {
        data = SyncMerge.apply(data, delta)
    }
}

/** The cloud, shared between "phones". */
private class FakeCloud : CloudStore {
    val backups = HashMap<String, SyncSnapshot>()
    override suspend fun load(uid: String) = backups[uid]
    override suspend fun save(uid: String, delta: SyncDelta, merged: SyncSnapshot) {
        backups[uid] = SyncMerge.apply(backups[uid] ?: SyncSnapshot(), delta)
    }
}

class DualAuthTest {
    private val activity = Activity()
    private var now = 1_000L
    private val cloud = FakeCloud()
    private val profiles = FakeProfiles()

    private fun manager(auth: FakeAuth, local: FakeLocal) =
        AuthManager(auth, profiles, CloudSyncService(local, cloud), clock = { now })

    @Test fun `google first, then link the phone`() = runTest {
        val auth = FakeAuth()
        val m = manager(auth, FakeLocal())
        assertEquals(AuthState.SignedOut, m.state.value)

        m.signInWithGoogle("google:alice@example.com")
        val signedIn = m.state.value as AuthState.SignedIn
        assertEquals(setOf(Provider.GOOGLE), signedIn.user.providers)
        assertFalse(signedIn.user.secured)

        now = 2_000L
        m.sendCode(activity, "+1 (555) 123-4567")
        val pending = m.state.value as AuthState.CodeSent
        assertTrue(pending.linking)
        assertEquals("+15551234567", pending.phone)
        m.verifyCode("123456")

        val user = (m.state.value as AuthState.SignedIn).user
        assertTrue(user.secured)
        assertEquals("+15551234567", user.phone)
        val profile = profiles.stored.getValue(user.uid)
        assertEquals(setOf(Provider.GOOGLE, Provider.PHONE), profile.providers)
        assertEquals(1_000L, profile.createdAt) // the same profile, linked, not a new one
        assertEquals(2_000L, profile.updatedAt)

        // Either method now recovers the same account.
        m.signOut()
        m.sendCode(activity, "+15551234567")
        m.verifyCode("123456")
        assertEquals(user.uid, m.user?.uid)
        m.signOut()
        m.signInWithGoogle("google:alice@example.com")
        assertEquals(user.uid, m.user?.uid)
    }

    @Test fun `phone first, then link google`() = runTest {
        val m = manager(FakeAuth(), FakeLocal())
        m.sendCode(activity, "+447700900123")
        assertFalse((m.state.value as AuthState.CodeSent).linking)
        m.verifyCode("123 456") // spaces are fine
        assertEquals(setOf(Provider.PHONE), m.user?.providers)

        m.signInWithGoogle("google:bob@example.com") // signed in + Google not linked -> links
        val user = m.user!!
        assertTrue(user.secured)
        assertEquals("bob@example.com", user.email)
        assertEquals(1, profiles.stored.size)
    }

    @Test fun `bad input and wrong codes give readable errors and keep state`() = runTest {
        val m = manager(FakeAuth(), FakeLocal())
        m.sendCode(activity, "5551234567") // no country code
        assertTrue(m.error.value!!.contains("country code"))
        assertEquals(AuthState.SignedOut, m.state.value)

        m.sendCode(activity, "+15551234567")
        m.verifyCode("12345")
        assertEquals("The code has 6 digits", m.error.value)
        m.verifyCode("000000")
        assertTrue(m.error.value!!.contains("isn't right"))
        assertTrue(m.state.value is AuthState.CodeSent)
        m.cancelCode()
        assertEquals(AuthState.SignedOut, m.state.value)
    }

    @Test fun `a google account already linked elsewhere can't be stolen`() = runTest {
        val auth = FakeAuth()
        val m = manager(auth, FakeLocal())
        m.signInWithGoogle("google:carol@example.com")
        m.signOut()
        m.sendCode(activity, "+15550001111")
        m.verifyCode("123456")
        m.signInWithGoogle("google:carol@example.com")
        assertTrue(m.error.value!!.contains("already linked"))
        assertEquals(setOf(Provider.PHONE), m.user?.providers)
    }

    @Test fun `without a cloud project accounts are simply off`() {
        val m = manager(FakeAuth(configured = false), FakeLocal())
        assertEquals(AuthState.NotConfigured, m.state.value)
    }

    @Test fun `re-login merges this phone with the backup, both ways, without duplicates`() = runTest {
        val r1 = ReelRecord(10, "INSTAGRAM")
        val r2 = ReelRecord(20, "YOUTUBE")
        val r3 = ReelRecord(30, "INSTAGRAM")
        // Phone A backs up r1 and r2.
        val phoneA = FakeLocal(SyncSnapshot(reels = setOf(r1, r2)))
        val authA = FakeAuth()
        val a = manager(authA, phoneA)
        a.signInWithGoogle("google:dana@example.com")
        val uid = a.user!!.uid
        assertEquals(setOf(r1, r2), cloud.backups.getValue(uid).reels)

        // Phone B already has r2 (seen while signed out) and r3; signing in merges.
        val phoneB = FakeLocal(SyncSnapshot(reels = setOf(r2, r3), watch = setOf(WatchRecord(5, 60_000, "YOUTUBE", "LONG_FORM"))))
        val b = AuthManager(authA, profiles, CloudSyncService(phoneB, cloud), clock = { now })
        b.signInWithGoogle("google:dana@example.com")
        assertEquals(setOf(r1, r2, r3), phoneB.data.reels)
        assertEquals(setOf(r1, r2, r3), cloud.backups.getValue(uid).reels)
        val done = (b.state.value as AuthState.SignedIn).sync as SyncStatus.Done
        assertEquals(1, done.result.downloadedReels) // r1
        assertEquals(1, done.result.uploadedReels)   // r3 (r2 was already there)

        // Syncing again changes nothing.
        b.syncNow()
        assertTrue(((b.state.value as AuthState.SignedIn).sync as SyncStatus.Done).result.nothingChanged)

        // Phone A picks up r3 and the watch time on its next sync.
        a.syncNow()
        assertEquals(setOf(r1, r2, r3), phoneA.data.reels)
        assertEquals(1, phoneA.data.watch.size)
    }

    @Test fun `signing in on a reset phone restores everything`() = runTest {
        val full = SyncSnapshot(
            reels = setOf(ReelRecord(1, "INSTAGRAM"), ReelRecord(2, "YOUTUBE")),
            schedules = setOf(ScheduleRecord("Exam prep", 540, 780, 31, true)),
            challenges = setOf(ChallengeRecord("no_reels_morning", 20_000, "COMPLETED", 20_003)),
            study = mapOf(20_000L to listOf(25, 45)),
            settings = mapOf("instagram_limit" to "i:20"),
            settingsUpdatedAt = 500,
        )
        val auth = FakeAuth()
        manager(auth, FakeLocal(full)).signInWithGoogle("google:eve@example.com")
        auth.signOut()

        val fresh = FakeLocal()
        manager(auth, fresh).signInWithGoogle("google:eve@example.com")
        assertEquals(full.reels, fresh.data.reels)
        assertEquals(full.schedules, fresh.data.schedules)
        assertEquals(full.challenges, fresh.data.challenges)
        assertEquals(full.study, fresh.data.study)
        assertEquals("i:20", fresh.data.settings["instagram_limit"])
    }

    @Test fun `phone numbers are normalised or rejected`() {
        assertEquals("+15551234567", PhoneNumbers.normalize(" +1 (555) 123-4567 "))
        assertNull(PhoneNumbers.normalize("5551234567"))
        assertNull(PhoneNumbers.normalize("+1 555 abc 4567"))
        assertNull(PhoneNumbers.normalize("+123"))
    }
}

class SyncMergeTest {
    @Test fun `latest settings edit wins`() {
        val local = SyncSnapshot(settings = mapOf("instagram_limit" to "i:30"), settingsUpdatedAt = 100)
        val cloud = SyncSnapshot(settings = mapOf("instagram_limit" to "i:15"), settingsUpdatedAt = 200)
        assertEquals("i:15", SyncMerge.merge(local, cloud).settings["instagram_limit"])
        assertEquals("i:30", SyncMerge.merge(local.copy(settingsUpdatedAt = 300), cloud).settings["instagram_limit"])
    }

    @Test fun `study days keep the fuller record instead of doubling`() {
        val local = SyncSnapshot(study = mapOf(1L to listOf(25), 2L to listOf(45)))
        val cloud = SyncSnapshot(study = mapOf(1L to listOf(25, 30), 3L to listOf(60)))
        assertEquals(mapOf(1L to listOf(25, 30), 2L to listOf(45), 3L to listOf(60)), SyncMerge.merge(local, cloud).study)
    }

    @Test fun `a finished challenge beats the same run still active`() {
        val active = ChallengeRecord("streak_3", 10, "ACTIVE", null)
        val done = ChallengeRecord("streak_3", 10, "FAILED", 12)
        assertEquals(setOf(done), SyncMerge.merge(SyncSnapshot(challenges = setOf(active)), SyncSnapshot(challenges = setOf(done))).challenges)
        assertEquals(setOf(done), SyncMerge.merge(SyncSnapshot(challenges = setOf(done)), SyncSnapshot(challenges = setOf(active))).challenges)
    }

    @Test fun `schedules union by name and window, local wins a tie`() {
        val localOff = ScheduleRecord("Work", 540, 1020, 31, enabled = false)
        val cloudOn = ScheduleRecord("Work", 540, 1020, 31, enabled = true)
        val other = ScheduleRecord("Gym", 1080, 1140, 96, enabled = true)
        val merged = SyncMerge.merge(SyncSnapshot(schedules = setOf(localOff)), SyncSnapshot(schedules = setOf(cloudOn, other)))
        assertEquals(setOf(localOff, other), merged.schedules)
    }

    @Test fun `records survive their encoding`() {
        assertEquals(ReelRecord(123, "YOUTUBE"), ReelRecord.decode(ReelRecord(123, "YOUTUBE").encode()))
        assertEquals(WatchRecord(5, 600, "YOUTUBE", "LONG_FORM"), WatchRecord.decode(WatchRecord(5, 600, "YOUTUBE", "LONG_FORM").encode()))
        assertNull(ReelRecord.decode("nonsense"))
    }
}
