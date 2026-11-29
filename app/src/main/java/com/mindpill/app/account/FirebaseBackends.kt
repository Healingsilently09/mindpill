package com.mindpill.app.account

import android.app.Activity
import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Awaits a Play services [Task] without an extra library. */
internal suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { task ->
        val e = task.exception
        if (e != null) cont.resumeWithException(firebaseError(e)) else if (task.isCanceled) cont.cancel() else cont.resume(task.result)
    }
}

/**
 * Firebase failures as readable messages, matched by type (class names are obfuscated in the
 * release build, so they can't be matched by name).
 */
internal fun firebaseError(e: Exception): Exception = when (e) {
    is FirebaseAuthInvalidCredentialsException -> UserFacingException(AuthErrors.WRONG_CODE)
    is FirebaseAuthUserCollisionException -> UserFacingException(AuthErrors.ALREADY_LINKED)
    is FirebaseTooManyRequestsException -> UserFacingException(AuthErrors.TOO_MANY)
    is FirebaseNetworkException -> UserFacingException(AuthErrors.OFFLINE)
    else -> e
}

/**
 * Locks Firebase down before anything uses it (call once, first thing in Application.onCreate):
 *  - App Check: every Auth and Firestore request carries a short-lived token proving it comes
 *    from the genuine, unmodified MindPill on a real device (Play Integrity), so a script with the
 *    project's public API key can't talk to the backend once enforcement is on in the console;
 *  - Firestore keeps no disk cache: documents (ciphertext and the profile) are held in memory
 *    only for the session, so nothing from the cloud is left in the app's storage.
 * Does nothing in a build without a Firebase project.
 */
fun installFirebaseHardening(context: Context) {
    if (!firebaseConfigured(context)) return
    runCatching {
        FirebaseAppCheck.getInstance().apply {
            installAppCheckProviderFactory(appCheckProviderFactory())
            setTokenAutoRefreshEnabled(true)
        }
    }
    runCatching {
        FirebaseFirestore.getInstance().firestoreSettings = FirebaseFirestoreSettings.Builder()
            .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build())
            .build()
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
                if (cont.isActive) cont.resumeWithException(firebaseError(e))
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

/**
 * The account's profile document holds no personal data: only which sign-in methods are linked
 * and when. Name, email and phone number stay with Firebase Authentication (needed to sign in)
 * and on this phone; they are never copied into the database.
 */
class FirestoreUserRepository : UserRepository {
    private fun doc(uid: String) = FirebaseFirestore.getInstance().collection("users").document(uid)

    override suspend fun upsert(user: AccountUser, now: Long) {
        val profile = profileFor(user, load(user.uid), now)
        doc(user.uid).set(
            mapOf(
                "providers" to profile.providers.map { it.name },
                "createdAt" to profile.createdAt,
                "updatedAt" to profile.updatedAt,
                // Removes the personal fields an earlier version wrote.
                "displayName" to FieldValue.delete(),
                "email" to FieldValue.delete(),
                "phone" to FieldValue.delete(),
            ),
            SetOptions.merge(),
        ).awaitResult()
    }

    override suspend fun load(uid: String): UserProfile? {
        val snap = doc(uid).get().awaitResult()
        if (!snap.exists()) return null
        return UserProfile(
            uid = uid,
            displayName = null,
            email = null,
            phone = null,
            providers = (snap.get("providers") as? List<*>).orEmpty().mapNotNull { p -> Provider.entries.firstOrNull { it.name == p } }.toSet(),
            createdAt = snap.getLong("createdAt") ?: 0L,
            updatedAt = snap.getLong("updatedAt") ?: 0L,
        )
    }
}

// ---- End-to-end encrypted backup -------------------------------------------------------------

/**
 * Ciphertext storage for [EncryptedCloudStore]. Layout (only the signed-in user can read or write
 * their own documents, see firebase/firestore.rules):
 *  - users/{uid}/backup/meta: format, kdf iterations, salt, key check, generation, chunk count;
 *  - users/{uid}/backup_chunks/{generation}_{upload}_{index}: one AES-256-GCM ciphertext slice each.
 * New chunks are written first (under a random upload id, so two phones never overwrite each
 * other's), then the meta document is swapped in a transaction that checks no other phone
 * uploaded in between; older generations' chunks are deleted afterwards.
 */
class FirestoreBackupRemote : BackupRemote {
    private fun user(uid: String) = FirebaseFirestore.getInstance().collection("users").document(uid)
    private fun metaDoc(uid: String) = user(uid).collection("backup").document("meta")
    private fun chunkDoc(uid: String, generation: Long, upload: String, index: Int) =
        user(uid).collection("backup_chunks").document("${generation}_${upload}_$index")

    override suspend fun meta(uid: String): BackupMeta? = metaDoc(uid).get().awaitResult().toMeta()

    override suspend fun chunks(uid: String, meta: BackupMeta): List<ByteArray> = (0 until meta.chunks).map { i ->
        val snap = chunkDoc(uid, meta.generation, meta.upload, i).get().awaitResult()
        snap.getBlob("data")?.toBytes() ?: throw IllegalStateException("The cloud backup is incomplete, so it wasn't used")
    }

    override suspend fun commit(uid: String, expectedGeneration: Long?, meta: BackupMeta, chunks: List<ByteArray>): Boolean {
        val db = FirebaseFirestore.getInstance()
        val upload = com.mindpill.app.security.Hex.encode(com.mindpill.app.security.Crypto.randomBytes(8))
        // Each chunk is up to 700 KiB, so a few per batch keeps every commit under 10 MiB.
        chunks.withIndex().chunked(8).forEach { group ->
            val batch = db.batch()
            group.forEach { (i, bytes) ->
                batch.set(chunkDoc(uid, meta.generation, upload, i), mapOf("gen" to meta.generation, "upload" to upload, "data" to Blob.fromBytes(bytes)))
            }
            batch.commit().awaitResult()
        }
        val swapped = db.runTransaction { tx ->
            val current = tx.get(metaDoc(uid)).toMeta()
            if (current?.generation != expectedGeneration) return@runTransaction false
            tx.set(
                metaDoc(uid),
                mapOf(
                    "format" to meta.format,
                    "kdf" to "PBKDF2-HMAC-SHA256",
                    "iterations" to meta.iterations,
                    "salt" to Blob.fromBytes(meta.salt),
                    "check" to Blob.fromBytes(meta.check),
                    "gen" to meta.generation,
                    "chunks" to meta.chunks,
                    "updatedAt" to meta.updatedAt,
                    "upload" to upload,
                ),
            )
            true
        }.awaitResult()
        // Best effort: remove chunks nothing points to any more: older generations once this upload
        // is current, or this upload's own chunks if another phone won the race.
        runCatching {
            val stale = user(uid).collection("backup_chunks").get().awaitResult().documents.filter { doc ->
                if (swapped) (doc.getLong("gen") ?: -1) < meta.generation else doc.getString("upload") == upload
            }
            stale.chunked(400).forEach { group ->
                val batch = db.batch()
                group.forEach { batch.delete(it.reference) }
                batch.commit().awaitResult()
            }
        }
        return swapped == true
    }

    private fun DocumentSnapshot.toMeta(): BackupMeta? {
        if (!exists()) return null
        val format = getLong("format")?.toInt() ?: return null // a plaintext layout from before encryption
        return BackupMeta(
            format = format,
            iterations = getLong("iterations")?.toInt() ?: return null,
            salt = getBlob("salt")?.toBytes() ?: return null,
            check = getBlob("check")?.toBytes() ?: return null,
            generation = getLong("gen") ?: return null,
            chunks = getLong("chunks")?.toInt() ?: 0,
            updatedAt = getLong("updatedAt") ?: 0L,
            upload = getString("upload").orEmpty(),
        )
    }
}
