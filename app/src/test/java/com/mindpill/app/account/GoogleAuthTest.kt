package com.mindpill.app.account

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

/** Google as an identity provider in memory: tokens "google:alice@example.com" map to accounts. */
private class FakeAuth(override val configured: Boolean = true) : AuthBackend {
    private val accounts = HashMap<String, AccountUser>()   // uid -> user
    private val byGoogle = HashMap<String, String>()        // email -> uid
    var current: AccountUser? = null
    private var nextUid = 1

    override fun currentUser() = current

    private fun email(token: String): String {
        require(token.startsWith("google:")) { "invalid token" }
        return token.removePrefix("google:")
    }

    override suspend fun signInWithGoogle(idToken: String): AccountUser {
        val e = email(idToken)
        val uid = byGoogle.getOrPut(e) { "u${nextUid++}".also { accounts[it] = AccountUser(it, e.substringBefore("@"), e, setOf(Provider.GOOGLE)) } }
        return accounts.getValue(uid).also { current = it }
    }

    override suspend fun linkGoogle(idToken: String): AccountUser {
        val me = current ?: error("signed out")
        val e = email(idToken)
        if (byGoogle[e]?.let { it != me.uid } == true) throw IllegalStateException("credential already in use")
        byGoogle[e] = me.uid
        return me.copy(email = e, providers = me.providers + Provider.GOOGLE).also { accounts[me.uid] = it; current = it }
    }

    /** An account an older MindPill made with an SMS code (no Google linked), still signed in. */
    fun legacySmsSession(uid: String): AccountUser =
        AccountUser(uid, null, null, emptySet()).also { accounts[uid] = it; current = it }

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

class GoogleAuthTest {
    private var now = 1_000L
    private val cloud = FakeCloud()
    private val profiles = FakeProfiles()

    private fun manager(auth: FakeAuth, local: FakeLocal) =
        AuthManager(auth, profiles, CloudSyncService(local, cloud), clock = { now })

    @Test fun `google sign-in creates one account and returns to it`() = runTest {
        val auth = FakeAuth()
        val m = manager(auth, FakeLocal())
        assertEquals(AuthState.SignedOut, m.state.value)

        m.signInWithGoogle("google:alice@example.com")
        val user = (m.state.value as AuthState.SignedIn).user
        assertEquals(setOf(Provider.GOOGLE), user.providers)
        assertFalse(user.needsGoogle)
        assertEquals(1_000L, profiles.stored.getValue(user.uid).createdAt)

        now = 2_000L
        m.signOut()
        assertEquals(AuthState.SignedOut, m.state.value)
        m.signInWithGoogle("google:alice@example.com")
        assertEquals(user.uid, m.user?.uid)
        val profile = profiles.stored.getValue(user.uid)
        assertEquals(1_000L, profile.createdAt) // the same profile, not a new one
        assertEquals(2_000L, profile.updatedAt)
        assertEquals(1, profiles.stored.size)
    }

    @Test fun `a different google account is a different account`() = runTest {
        val m = manager(FakeAuth(), FakeLocal())
        m.signInWithGoogle("google:alice@example.com")
        val alice = m.user!!.uid
        m.signOut()
        m.signInWithGoogle("google:bob@example.com")
        assertTrue(m.user!!.uid != alice)
    }

    @Test fun `an old sms-only session links google and keeps its account`() = runTest {
        val auth = FakeAuth()
        val legacy = auth.legacySmsSession("u-sms")
        val m = manager(auth, FakeLocal())
        assertTrue((m.state.value as AuthState.SignedIn).user.needsGoogle)

        m.signInWithGoogle("google:dora@example.com")
        assertEquals(legacy.uid, m.user?.uid)
        assertFalse(m.user!!.needsGoogle)
        // And Google now signs back in to that same account.
        m.signOut()
        m.signInWithGoogle("google:dora@example.com")
        assertEquals(legacy.uid, m.user?.uid)
    }

    @Test fun `a google account already used elsewhere can't be taken over`() = runTest {
        val auth = FakeAuth()
        val m = manager(auth, FakeLocal())
        m.signInWithGoogle("google:carol@example.com")
        m.signOut()
        auth.legacySmsSession("u-other")
        val m2 = manager(auth, FakeLocal())
        m2.signInWithGoogle("google:carol@example.com")
        assertTrue(m2.lastError().contains("already linked"))
        assertEquals("u-other", m2.user?.uid)
    }

    @Test fun `a failed google sign-in gives a readable error and stays signed out`() = runTest {
        val m = manager(FakeAuth(), FakeLocal())
        m.signInWithGoogle("not-a-token")
        assertEquals("invalid token", m.error.value)
        assertEquals(AuthState.SignedOut, m.state.value)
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

}

private fun AuthManager.lastError(): String = error.value.orEmpty()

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
