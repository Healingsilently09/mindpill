package com.mindpill.app.account

import android.app.Activity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How a user can sign in. An account is "secured" once both are linked. */
enum class Provider { GOOGLE, PHONE }

/** The signed-in account as the app sees it. */
data class AccountUser(
    val uid: String,
    val displayName: String?,
    val email: String?,
    val phone: String?,
    val providers: Set<Provider>,
) {
    /** Google and phone are both linked: either one recovers the account on a new phone. */
    val secured: Boolean get() = Provider.GOOGLE in providers && Provider.PHONE in providers
}

/** Result of asking for an SMS code. */
sealed interface PhoneStart {
    /** A code was sent; the user types it in. */
    data class CodeSent(val verificationId: String) : PhoneStart

    /** Android verified the number by itself (instant verification / auto-retrieved SMS). */
    data class AutoVerified(val credential: Any) : PhoneStart
}

/**
 * The identity provider behind MindPill accounts (Firebase Auth in the app, a fake in tests).
 * Every call either succeeds with the up-to-date user or throws with a readable message.
 */
interface AuthBackend {
    val configured: Boolean
    fun currentUser(): AccountUser?
    suspend fun signInWithGoogle(idToken: String): AccountUser
    suspend fun startPhone(activity: Activity, phoneNumber: String): PhoneStart
    suspend fun signInWithPhone(verificationId: String, code: String): AccountUser
    suspend fun signInWithPhoneCredential(credential: Any): AccountUser
    suspend fun linkGoogle(idToken: String): AccountUser
    suspend fun linkPhone(verificationId: String, code: String): AccountUser
    suspend fun linkPhoneCredential(credential: Any): AccountUser
    fun signOut()
}

/** What the account screen shows. */
sealed interface AuthState {
    /** No Firebase project is set up in this build (no google-services.json): accounts are off. */
    data object NotConfigured : AuthState
    data object SignedOut : AuthState

    /** An SMS code is on its way to [phone]; [linking] = adding the phone to a signed-in account. */
    data class CodeSent(val phone: String, val verificationId: String, val linking: Boolean, val user: AccountUser?) : AuthState
    data class SignedIn(val user: AccountUser, val sync: SyncStatus = SyncStatus.Idle) : AuthState
}

sealed interface SyncStatus {
    data object Idle : SyncStatus
    data object Syncing : SyncStatus
    data class Done(val at: Long, val result: SyncResult) : SyncStatus
    data class Failed(val message: String) : SyncStatus

    /**
     * The backup is end-to-end encrypted and this phone doesn't hold its key yet: enter the
     * passphrase ([existing] backup) or create one (no backup yet).
     */
    data class NeedsPassphrase(val existing: Boolean) : SyncStatus
}

/**
 * Sign-in with Google or with an SMS code, linking the other method to the same account, and a
 * cloud sync after every sign-in (local progress merged with the account's backup, both ways).
 * Signing out keeps everything on the phone. Main thread; long calls suspend.
 */
class AuthManager(
    private val backend: AuthBackend,
    private val profiles: UserRepository,
    private val sync: CloudSyncService,
    private val vault: BackupVault = BackupVault.None,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<AuthState>(initialState())
    val state: StateFlow<AuthState> = _state.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)

    /** The last failure, for a message on the account screen (cleared by the next action). */
    val error: StateFlow<String?> = _error.asStateFlow()

    private fun initialState(): AuthState = when {
        !backend.configured -> AuthState.NotConfigured
        else -> backend.currentUser()?.let { AuthState.SignedIn(it) } ?: AuthState.SignedOut
    }

    val user: AccountUser? get() = (state.value as? AuthState.SignedIn)?.user

    suspend fun signInWithGoogle(idToken: String) = attempt {
        val current = user
        val signedIn = if (current != null && Provider.GOOGLE !in current.providers) {
            backend.linkGoogle(idToken)
        } else {
            backend.signInWithGoogle(idToken)
        }
        onSignedIn(signedIn)
    }

    /** Sends an SMS code to [phoneNumber] (E.164, e.g. +15551234567): to sign in, or to link it. */
    suspend fun sendCode(activity: Activity, phoneNumber: String) = attempt {
        val number = PhoneNumbers.normalize(phoneNumber) ?: fail("Enter the number with its country code, like +1 555 123 4567")
        val current = user
        when (val start = backend.startPhone(activity, number)) {
            is PhoneStart.CodeSent -> _state.value = AuthState.CodeSent(number, start.verificationId, linking = current != null, user = current)
            is PhoneStart.AutoVerified -> onSignedIn(
                if (current != null) backend.linkPhoneCredential(start.credential) else backend.signInWithPhoneCredential(start.credential),
            )
        }
    }

    suspend fun verifyCode(code: String) = attempt {
        val pending = state.value as? AuthState.CodeSent ?: fail("Ask for a new code first")
        val digits = code.filter(Char::isDigit)
        if (digits.length != 6) fail("The code has 6 digits")
        val signedIn = if (pending.linking) backend.linkPhone(pending.verificationId, digits) else backend.signInWithPhone(pending.verificationId, digits)
        onSignedIn(signedIn)
    }

    /** Back from the code step without signing in. */
    fun cancelCode() {
        val pending = state.value as? AuthState.CodeSent ?: return
        _state.value = pending.user?.let { AuthState.SignedIn(it) } ?: AuthState.SignedOut
    }

    /** Merges this phone's progress with the account's cloud backup, both ways. */
    suspend fun syncNow() {
        val current = (state.value as? AuthState.SignedIn) ?: return
        _state.value = current.copy(sync = SyncStatus.Syncing)
        _state.value = try {
            val result = sync.sync(current.user.uid)
            current.copy(sync = SyncStatus.Done(clock(), result))
        } catch (e: NeedsPassphraseException) {
            current.copy(sync = SyncStatus.NeedsPassphrase(e.existing))
        } catch (e: Exception) {
            current.copy(sync = SyncStatus.Failed(AuthErrors.readable(e)))
        }
    }

    /** First backup from this account: sets the passphrase that encrypts it, then syncs. */
    suspend fun createBackup(passphrase: String, confirm: String) = attempt {
        val uid = user?.uid ?: fail("Sign in first")
        if (Passphrases.normalize(passphrase) != Passphrases.normalize(confirm)) fail("The two passphrases don't match")
        vault.create(uid, passphrase)
        syncNow()
    }

    /** A new phone (or after signing in again): unlocks the existing backup, then syncs. */
    suspend fun unlockBackup(passphrase: String) = attempt {
        val uid = user?.uid ?: fail("Sign in first")
        vault.unlock(uid, passphrase)
        syncNow()
    }

    /**
     * Forgotten passphrase: the old backup can't be decrypted by anyone, so it is replaced by a
     * new one under [passphrase], filled from this phone's data.
     */
    suspend fun resetBackup(passphrase: String, confirm: String) = attempt {
        val uid = user?.uid ?: fail("Sign in first")
        if (Passphrases.normalize(passphrase) != Passphrases.normalize(confirm)) fail("The two passphrases don't match")
        vault.reset(uid, passphrase)
        syncNow()
    }

    private var lastAutoSync = 0L

    /** Background sync (app start, leaving the app): signed in only, at most every [minIntervalMs]. */
    suspend fun syncIfDue(minIntervalMs: Long = 15 * 60_000L) {
        val current = state.value as? AuthState.SignedIn ?: return
        if (current.sync is SyncStatus.Syncing || current.sync is SyncStatus.NeedsPassphrase) return
        val now = clock()
        if (now - lastAutoSync < minIntervalMs) return
        lastAutoSync = now
        syncNow()
    }

    /** Signs out of the account; everything stays on this phone. */
    fun signOut() {
        // The backup key stays only while signed in; signing in again asks for the passphrase.
        user?.uid?.let(vault::forget)
        backend.signOut()
        _error.value = null
        _state.value = AuthState.SignedOut
    }

    private suspend fun onSignedIn(account: AccountUser) {
        _state.value = AuthState.SignedIn(account)
        profiles.upsert(account, clock())
        syncNow()
    }

    /** A problem the user can fix (shown as is). */
    private fun fail(message: String): Nothing = throw UserFacingException(message)

    private suspend fun attempt(block: suspend () -> Unit) {
        _error.value = null
        try {
            block()
        } catch (e: UserFacingException) {
            _error.value = e.message
        } catch (e: Exception) {
            _error.value = AuthErrors.readable(e)
        }
    }
}

/** A message meant for the person as is (bad input, wrong step), not a provider error. */
class UserFacingException(message: String) : Exception(message)

/** Phone numbers in the E.164 form Firebase expects. */
object PhoneNumbers {
    /** "+44 7700 900123" -> "+447700900123"; null unless it has a + country code and 8–15 digits. */
    fun normalize(raw: String): String? {
        val t = raw.trim()
        if (!t.startsWith("+")) return null
        val digits = t.drop(1).filter(Char::isDigit)
        if (t.drop(1).any { !it.isDigit() && it !in " -().".toSet() }) return null
        return if (digits.length in 8..15) "+$digits" else null
    }
}

/** Turns provider errors into something a person can act on. */
object AuthErrors {
    const val WRONG_CODE = "That code isn't right. Check the SMS and try again."
    const val ALREADY_LINKED = "That sign-in is already linked to another MindPill account."
    const val TOO_MANY = "Too many attempts. Wait a little and try again."
    const val OFFLINE = "No connection. Check your internet and try again."
    const val NO_GOOGLE_ACCOUNT = "No Google account was chosen."

    fun readable(e: Exception): String {
        if (e is UserFacingException) return e.message.orEmpty()
        // Firebase errors are already translated by type (FirebaseBackends.firebaseError); the
        // message checks below are a fallback that works with obfuscated class names too.
        val msg = e.message.orEmpty()
        return when {
            msg.contains("invalid verification code", true) -> WRONG_CODE
            msg.contains("already", true) -> ALREADY_LINKED
            msg.contains("blocked", true) || msg.contains("too many", true) -> TOO_MANY
            msg.contains("network", true) -> OFFLINE
            else -> msg.ifBlank { "Something went wrong. Please try again." }
        }
    }
}
