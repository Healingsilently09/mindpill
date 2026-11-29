package com.mindpill.app.account

import android.app.Activity
import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseException
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.mindpill.app.domain.sync.ChallengeRecord
import com.mindpill.app.domain.sync.ReelRecord
import com.mindpill.app.domain.sync.ScheduleRecord
import com.mindpill.app.domain.sync.SyncDelta
import com.mindpill.app.domain.sync.SyncSnapshot
import com.mindpill.app.domain.sync.WatchRecord
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Awaits a Play services [Task] without an extra library. */
internal suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { task ->
        val e = task.exception
        if (e != null) cont.resumeWithException(e) else if (task.isCanceled) cont.cancel() else cont.resume(task.result)
    }
}

/** True when this build carries a Firebase project (google-services.json was present at build time). */
fun firebaseConfigured(context: Context): Boolean =
    runCatching { FirebaseApp.getApps(context).isNotEmpty() || FirebaseApp.initializeApp(context) != null }.getOrDefault(false)

// ---- Auth ------------------------------------------------------------------------------------

class FirebaseAuthBackend(private val context: Context) : AuthBackend {
    override val configured: Boolean by lazy { firebaseConfigured(context) }
    private val auth: FirebaseAuth get() = FirebaseAuth.getInstance()

    override fun currentUser(): AccountUser? = if (!configured) null else auth.currentUser?.toAccount()

    override suspend fun signInWithGoogle(idToken: String): AccountUser =
        auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).awaitResult().user!!.toAccount()

    override suspend fun startPhone(activity: Activity, phoneNumber: String): PhoneStart = suspendCancellableCoroutine { cont ->
        val callbacks = object : PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
            override fun onVerificationCompleted(credential: PhoneAuthCredential) {
                if (cont.isActive) cont.resume(PhoneStart.AutoVerified(credential))
            }

            override fun onVerificationFailed(e: FirebaseException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onCodeSent(verificationId: String, token: PhoneAuthProvider.ForceResendingToken) {
                if (cont.isActive) cont.resume(PhoneStart.CodeSent(verificationId))
            }
        }
        PhoneAuthProvider.verifyPhoneNumber(
            PhoneAuthOptions.newBuilder(auth)
                .setPhoneNumber(phoneNumber)
                .setTimeout(60L, TimeUnit.SECONDS)
                .setActivity(activity)
                .setCallbacks(callbacks)
                .build(),
        )
    }

    override suspend fun signInWithPhone(verificationId: String, code: String): AccountUser =
        signIn(PhoneAuthProvider.getCredential(verificationId, code))

    override suspend fun signInWithPhoneCredential(credential: Any): AccountUser = signIn(credential as AuthCredential)

    override suspend fun linkGoogle(idToken: String): AccountUser = link(GoogleAuthProvider.getCredential(idToken, null))

    override suspend fun linkPhone(verificationId: String, code: String): AccountUser =
        link(PhoneAuthProvider.getCredential(verificationId, code))

    override suspend fun linkPhoneCredential(credential: Any): AccountUser = link(credential as AuthCredential)

    override fun signOut() = auth.signOut()

    private suspend fun signIn(credential: AuthCredential): AccountUser =
        auth.signInWithCredential(credential).awaitResult().user!!.toAccount()

    private suspend fun link(credential: AuthCredential): AccountUser {
        val user = auth.currentUser ?: throw IllegalStateException("Sign in first")
        return user.linkWithCredential(credential).awaitResult().user!!.toAccount()
    }

    private fun FirebaseUser.toAccount(): AccountUser {
        val ids = providerData.map { it.providerId }.toSet()
        return AccountUser(
            uid = uid,
            displayName = displayName,
            email = email,
            phone = phoneNumber?.takeIf { it.isNotBlank() },
            providers = buildSet {
                if (GoogleAuthProvider.PROVIDER_ID in ids) add(Provider.GOOGLE)
                if (PhoneAuthProvider.PROVIDER_ID in ids) add(Provider.PHONE)
            },
        )
    }
}

// ---- Profiles --------------------------------------------------------------------------------

class FirestoreUserRepository : UserRepository {
    private fun doc(uid: String) = FirebaseFirestore.getInstance().collection("users").document(uid)

    override suspend fun upsert(user: AccountUser, now: Long) {
        val profile = profileFor(user, load(user.uid), now)
        doc(user.uid).set(
            mapOf(
                "displayName" to profile.displayName,
                "email" to profile.email,
                "phone" to profile.phone,
                "providers" to profile.providers.map { it.name },
                "createdAt" to profile.createdAt,
                "updatedAt" to profile.updatedAt,
            ),
            SetOptions.merge(),
        ).awaitResult()
    }

    override suspend fun load(uid: String): UserProfile? {
        val snap = doc(uid).get().awaitResult()
        if (!snap.exists()) return null
        return UserProfile(
            uid = uid,
            displayName = snap.getString("displayName"),
            email = snap.getString("email"),
            phone = snap.getString("phone"),
            providers = (snap.get("providers") as? List<*>).orEmpty().mapNotNull { p -> Provider.entries.firstOrNull { it.name == p } }.toSet(),
            createdAt = snap.getLong("createdAt") ?: 0L,
            updatedAt = snap.getLong("updatedAt") ?: 0L,
        )
    }
}

// ---- Cloud backup ----------------------------------------------------------------------------

/**
 * Layout (all under users/{uid}, readable and writable only by that user, see
 * firebase/firestore.rules):
 *  - days/{utcDay}: reels ["ts|PLATFORM", …] and watch ["start|ms|PLATFORM|KIND", …], one
 *    document per day so none grows large; new entries are added with arrayUnion (idempotent);
 *  - backup/meta: schedules, challenge runs, the study log and settings (small, rewritten whole).
 * The optional Settings & Lock PIN is never uploaded.
 */
class FirestoreCloudStore : CloudStore {
    private fun user(uid: String) = FirebaseFirestore.getInstance().collection("users").document(uid)

    override suspend fun load(uid: String): SyncSnapshot? {
        val meta = user(uid).collection("backup").document("meta").get().awaitResult()
        val days = user(uid).collection("days").get().awaitResult()
        if (!meta.exists() && days.isEmpty) return null
        val reels = HashSet<ReelRecord>()
        val watch = HashSet<WatchRecord>()
        for (d in days.documents) {
            (d.get("reels") as? List<*>).orEmpty().forEach { (it as? String)?.let(ReelRecord::decode)?.let(reels::add) }
            (d.get("watch") as? List<*>).orEmpty().forEach { (it as? String)?.let(WatchRecord::decode)?.let(watch::add) }
        }
        return SyncSnapshot(
            reels = reels,
            watch = watch,
            schedules = (meta.get("schedules") as? List<*>).orEmpty().mapNotNull { decodeSchedule(it) }.toSet(),
            challenges = (meta.get("challenges") as? List<*>).orEmpty().mapNotNull { decodeChallenge(it) }.toSet(),
            study = (meta.get("study") as? Map<*, *>).orEmpty().mapNotNull { (k, v) ->
                val day = (k as? String)?.toLongOrNull() ?: return@mapNotNull null
                day to (v as? List<*>).orEmpty().mapNotNull { (it as? Number)?.toInt() }
            }.toMap(),
            settings = (meta.get("settings") as? Map<*, *>).orEmpty().mapNotNull { (k, v) -> (k as? String)?.let { key -> (v as? String)?.let { key to it } } }.toMap(),
            settingsUpdatedAt = meta.getLong("settingsUpdatedAt") ?: 0L,
        )
    }

    override suspend fun save(uid: String, delta: SyncDelta, merged: SyncSnapshot) {
        val db = FirebaseFirestore.getInstance()
        val writes = ArrayList<Pair<String, Map<String, Any>>>()
        delta.reels.groupBy { utcDay(it.timestamp) }.forEach { (day, list) ->
            writes += day.toString() to mapOf("reels" to FieldValue.arrayUnion(*list.map { it.encode() }.toTypedArray()))
        }
        delta.watch.groupBy { utcDay(it.start) }.forEach { (day, list) ->
            writes += day.toString() to mapOf("watch" to FieldValue.arrayUnion(*list.map { it.encode() }.toTypedArray()))
        }
        // Firestore batches hold up to 500 writes.
        writes.chunked(450).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { (day, data) -> batch.set(user(uid).collection("days").document(day), data, SetOptions.merge()) }
            batch.commit().awaitResult()
        }
        user(uid).collection("backup").document("meta").set(
            mapOf(
                "schedules" to merged.schedules.map { mapOf("name" to it.name, "start" to it.startMinute, "end" to it.endMinute, "days" to it.daysMask, "enabled" to it.enabled) },
                "challenges" to merged.challenges.map { mapOf("id" to it.challengeId, "start" to it.startEpochDay, "status" to it.status, "ended" to it.endedEpochDay) },
                "study" to merged.study.mapKeys { it.key.toString() },
                "settings" to merged.settings,
                "settingsUpdatedAt" to merged.settingsUpdatedAt,
            ),
        ).awaitResult()
    }

    private fun utcDay(ms: Long) = Math.floorDiv(ms, 86_400_000L)

    private fun decodeSchedule(raw: Any?): ScheduleRecord? {
        val m = raw as? Map<*, *> ?: return null
        return ScheduleRecord(
            name = m["name"] as? String ?: return null,
            startMinute = (m["start"] as? Number)?.toInt() ?: return null,
            endMinute = (m["end"] as? Number)?.toInt() ?: return null,
            daysMask = (m["days"] as? Number)?.toInt() ?: return null,
            enabled = m["enabled"] as? Boolean ?: true,
        )
    }

    private fun decodeChallenge(raw: Any?): ChallengeRecord? {
        val m = raw as? Map<*, *> ?: return null
        return ChallengeRecord(
            challengeId = m["id"] as? String ?: return null,
            startEpochDay = (m["start"] as? Number)?.toLong() ?: return null,
            status = m["status"] as? String ?: return null,
            endedEpochDay = (m["ended"] as? Number)?.toLong(),
        )
    }
}
