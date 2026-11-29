package com.mindpill.app.account

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How a user signs in: Google only (Android's Credential Manager, no password, no SMS). */
enum class Provider { GOOGLE }

/** The signed-in account as the app sees it (name and email stay on this phone). */
data class AccountUser(
    val uid: String,
    val displayName: String?,
    val email: String?,
    val providers: Set<Provider>,
) {
    /**
     * An account from an older MindPill that signed in by SMS code, before sign-in became
     * Google-only: it stays signed in, and linking Google keeps the same account and backup.
     */
    val needsGoogle: Boolean get() = Provider.GOOGLE !in providers
}

/**
 * The identity provider behind MindPill accounts (Firebase Auth in the app, a fake in tests).
 * Every call either succeeds with the up-to-date user or throws with a readable message.
 */
interface AuthBackend {
    val configured: Boolean
    fun currentUser(): AccountUser?
    suspend fun signInWithGoogle(idToken: String): AccountUser
    /** Adds Google to the signed-in account (same account id, so the same backup). */
    suspend fun linkGoogle(idToken: String): AccountUser
    fun signOut()
}

/** What the account screen shows. */
sealed interface AuthState {
    /** No Firebase project is set up in this build (no google-services.json): accounts are off. */
    data object NotConfigured : AuthState
    data object SignedOut : AuthState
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
 * Sign-in with Google, and an end-to-end encrypted cloud sync after every sign-in (local progress
 * merged with the account's backup, both ways). Signing out keeps everything on the phone.
 * Main thread; long calls suspend.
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
        // An older SMS-only session links Google instead, keeping its account and backup.
        val signedIn = if (current != null && current.needsGoogle) backend.linkGoogle(idToken) else backend.signInWithGoogle(idToken)
        onSignedIn(signedIn)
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

/** Turns provider errors into something a person can act on. */
object AuthErrors {
    const val EXPIRED = "Google sign-in didn't go through. Please try again."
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
            msg.contains("already", true) -> ALREADY_LINKED
            msg.contains("blocked", true) || msg.contains("too many", true) -> TOO_MANY
            msg.contains("network", true) -> OFFLINE
            else -> msg.ifBlank { "Something went wrong. Please try again." }
        }
    }
}
