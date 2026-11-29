package com.mindpill.app.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.IconButton
import androidx.compose.runtime.remember
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.mindpill.app.account.Passphrases
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindpill.app.account.AccountUser
import com.mindpill.app.account.AuthErrors
import com.mindpill.app.account.AuthState
import com.mindpill.app.account.GoogleAuthHelper
import com.mindpill.app.account.SyncStatus
import com.mindpill.app.appContainer
import com.mindpill.app.ui.components.MindCard
import com.mindpill.app.ui.components.MindScreen
import com.mindpill.app.ui.components.SectionLabel
import com.mindpill.app.ui.theme.MindColors
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * Account & cloud backup: sign in with Google (no password, no SMS), and keep this phone's
 * progress merged with the account's end-to-end encrypted backup.
 */
@Composable
fun LoginScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val auth = context.appContainer.auth
    val state by auth.state.collectAsStateWithLifecycle()
    val error by auth.error.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var busy by rememberSaveable { mutableStateOf(false) }
    var localError by rememberSaveable { mutableStateOf<String?>(null) }

    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        localError = null
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                localError = AuthErrors.readable(e)
            } finally {
                busy = false
            }
        }
    }
    val google: () -> Unit = {
        val activity = context.findActivity()
        if (activity != null) run { auth.signInWithGoogle(GoogleAuthHelper.idToken(activity)) }
    }

    MindScreen("Account", "Back up and restore your progress", onBack = onBack) {
        when (val s = state) {
            AuthState.NotConfigured -> item("off") {
                MindCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CloudOff, null, tint = MindColors.TextSecondary)
                        Spacer(Modifier.width(12.dp))
                        Text("Accounts aren't set up in this build", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        "This copy of MindPill was built without a cloud project, so sign-in and backup are off. Everything still works on this phone.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MindColors.TextSecondary,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            AuthState.SignedOut -> item("signin") {
                MindCard {
                    SectionLabel("Sign in")
                    Text(
                        "Use your Google account to back up and restore your progress. No password and no phone number needed.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MindColors.TextSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = google, enabled = !busy, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                        Text("G", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(10.dp))
                        Text("Continue with Google")
                    }
                }
            }
            is AuthState.SignedIn -> {
                item("profile") { ProfileCard(s.user) }
                if (s.user.needsGoogle) {
                    item("link") { LinkGoogleCard(busy = busy, onLink = google) }
                }
                val locked = s.sync as? SyncStatus.NeedsPassphrase
                if (locked != null) {
                    item("passphrase") {
                        PassphraseCard(
                            existing = locked.existing,
                            busy = busy,
                            onCreate = { p, c -> run { auth.createBackup(p, c) } },
                            onUnlock = { p -> run { auth.unlockBackup(p) } },
                            onReset = { p, c -> run { auth.resetBackup(p, c) } },
                        )
                    }
                } else {
                    item("sync") {
                        SyncCard(s.sync, busy = busy, onSync = { run { auth.syncNow() } })
                    }
                }
                item("signout") {
                    OutlinedButton(onClick = auth::signOut, modifier = Modifier.fillMaxWidth()) { Text("Sign out (keeps everything on this phone)") }
                }
            }
        }
        val message = error ?: localError
        if (message != null) {
            item("error") { Text(message, color = MindColors.Over, style = MaterialTheme.typography.bodyMedium) }
        }
        item("privacy") {
            Text(
                "Backed up, end-to-end encrypted on this phone before upload: Reels/Shorts counts, watch time, limits and locks, " +
                    "schedules, challenges, study minutes and appearance. The server stores only ciphertext that needs your passphrase. " +
                    "Never uploaded: your Settings & Lock PIN, your name or email.",
                style = MaterialTheme.typography.bodySmall,
                color = MindColors.TextMuted,
            )
        }
    }
}

@Composable
private fun ProfileCard(user: AccountUser) {
    MindCard {
        SectionLabel("Signed in with Google")
        Text(user.displayName ?: user.email ?: "MindPill account", style = MaterialTheme.typography.titleLarge)
        user.email?.takeIf { user.displayName != null }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MindColors.TextSecondary)
        }
    }
}

/**
 * Accounts made by SMS code in an older MindPill: SMS sign-in is gone, so link Google now
 * (same account, same backup) to be able to sign in again after signing out.
 */
@Composable
private fun LinkGoogleCard(busy: Boolean, onLink: () -> Unit) {
    MindCard {
        SectionLabel("Link Google")
        Text(
            "MindPill now signs in with Google only. Link your Google account to keep this account and its backup: " +
                "without it you can't sign back in after signing out.",
            style = MaterialTheme.typography.bodyMedium,
            color = MindColors.Caution,
        )
        Spacer(Modifier.height(10.dp))
        Button(onClick = onLink, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Link Google") }
    }
}

@Composable
private fun SyncCard(sync: SyncStatus, busy: Boolean, onSync: () -> Unit) {
    MindCard {
        SectionLabel("Cloud backup")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            when (sync) {
                SyncStatus.Syncing -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MindColors.Accent)
                else -> Icon(if (sync is SyncStatus.Failed) Icons.Rounded.CloudOff else Icons.Rounded.CloudDone, null, tint = MindColors.Accent)
            }
            Text(
                when (sync) {
                    SyncStatus.Idle -> "Not synced yet on this phone"
                    is SyncStatus.NeedsPassphrase -> "Locked: your passphrase is needed"
                    SyncStatus.Syncing -> "Merging this phone with your backup…"
                    is SyncStatus.Failed -> "Couldn't sync: ${sync.message}"
                    is SyncStatus.Done -> {
                        val at = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(sync.at))
                        val r = sync.result
                        if (r.nothingChanged) "Up to date · $at"
                        else "Synced at $at · restored ${r.downloadedReels} and backed up ${r.uploadedReels} reels"
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(10.dp))
        FilledTonalButton(onClick = onSync, enabled = !busy && sync !is SyncStatus.Syncing, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.Sync, null)
            Spacer(Modifier.width(6.dp))
            Text("Sync now")
        }
    }
}

/**
 * The end-to-end backup passphrase: created once (the server never sees it), entered once per
 * phone. Kept in plain `remember` (not saved instance state) so it never lands in a saved Bundle.
 */
@Composable
internal fun PassphraseCard(
    existing: Boolean,
    busy: Boolean,
    onCreate: (String, String) -> Unit,
    onUnlock: (String) -> Unit,
    onReset: (String, String) -> Unit,
) {
    var resetting by remember { mutableStateOf(false) }
    var pass by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val creating = !existing || resetting
    MindCard {
        SectionLabel(
            when {
                resetting -> "Start a new backup"
                existing -> "Unlock your backup"
                else -> "Protect your backup"
            },
        )
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Rounded.Lock, null, tint = MindColors.Accent)
            Spacer(Modifier.width(10.dp))
            Text(
                when {
                    resetting -> "Your old backup can't be opened without its passphrase, by anyone. This replaces it with a new, " +
                        "empty one under a new passphrase and uploads this phone's progress."
                    existing -> "Your backup is end-to-end encrypted. Enter the passphrase you created to restore it on this phone."
                    else -> "Choose a passphrase. Your progress is encrypted with it on this phone, so the server only stores " +
                        "data nobody else can read. Write it down: if you lose it, the backup can't be recovered."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MindColors.TextSecondary,
            )
        }
        Spacer(Modifier.height(12.dp))
        val transform = if (visible) VisualTransformation.None else PasswordVisualTransformation()
        val keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)
        OutlinedTextField(
            value = pass,
            onValueChange = { pass = it.take(200) },
            label = { Text(if (creating) "New passphrase" else "Passphrase") },
            singleLine = true,
            visualTransformation = transform,
            keyboardOptions = keyboard,
            trailingIcon = {
                IconButton(onClick = { visible = !visible }) {
                    Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (visible) "Hide" else "Show")
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (creating) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = confirm,
                onValueChange = { confirm = it.take(200) },
                label = { Text("Type it again") },
                singleLine = true,
                visualTransformation = transform,
                keyboardOptions = keyboard,
                modifier = Modifier.fillMaxWidth(),
            )
            val hint = pass.takeIf { it.isNotEmpty() }?.let(Passphrases::problem)
            Text(
                hint ?: "At least ${Passphrases.MIN_LENGTH} characters. A few unrelated words work well.",
                style = MaterialTheme.typography.bodySmall,
                color = if (hint != null) MindColors.Caution else MindColors.TextMuted,
                modifier = Modifier.padding(top = 6.dp),
            )
            TextButton(onClick = {
                val code = Passphrases.generate()
                pass = code
                confirm = code
                visible = true
            }) { Text("Suggest a strong one") }
        }
        Spacer(Modifier.height(6.dp))
        Button(
            onClick = {
                when {
                    resetting -> onReset(pass, confirm)
                    existing -> onUnlock(pass)
                    else -> onCreate(pass, confirm)
                }
            },
            enabled = !busy && pass.isNotBlank() && (!creating || confirm.isNotBlank()),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MindColors.OnAmber)
                Spacer(Modifier.width(8.dp))
            }
            Text(
                when {
                    resetting -> "Replace backup"
                    existing -> "Unlock and sync"
                    else -> "Encrypt and back up"
                },
            )
        }
        if (existing) {
            TextButton(onClick = { resetting = !resetting; pass = ""; confirm = "" }, modifier = Modifier.fillMaxWidth()) {
                Text(if (resetting) "I remember it after all" else "Forgot it? Start a new backup")
            }
        }
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
