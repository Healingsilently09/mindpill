package com.mindpill.app.account

import android.app.Activity
import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/**
 * Google Sign-In through Android's Credential Manager: the system bottom sheet lists the phone's
 * Google accounts (one tap, no password), and returns an ID token that Firebase turns into a
 * MindPill sign-in. Falls back to the full "Sign in with Google" flow when no account on the
 * phone has used MindPill before.
 */
object GoogleAuthHelper {
    /** The OAuth web client id the google-services plugin generates from google-services.json. */
    fun webClientId(context: Context): String? {
        val id = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        return if (id == 0) null else context.getString(id).takeIf { it.isNotBlank() }
    }

    suspend fun idToken(activity: Activity): String = try {
        requestIdToken(activity)
    } catch (e: GetCredentialCancellationException) {
        throw UserFacingException(AuthErrors.NO_GOOGLE_ACCOUNT)
    } catch (e: NoCredentialException) {
        throw UserFacingException(AuthErrors.NO_GOOGLE_ACCOUNT)
    }

    private suspend fun requestIdToken(activity: Activity): String {
        val clientId = webClientId(activity) ?: throw IllegalStateException("Google Sign-In isn't set up in this build")
        val manager = CredentialManager.create(activity)
        val quick = GetGoogleIdOption.Builder()
            .setServerClientId(clientId)
            .setFilterByAuthorizedAccounts(false)
            .setAutoSelectEnabled(true)
            .build()
        val response = try {
            manager.getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(quick).build())
        } catch (e: NoCredentialException) {
            manager.getCredential(
                activity,
                GetCredentialRequest.Builder().addCredentialOption(GetSignInWithGoogleOption.Builder(clientId).build()).build(),
            )
        }
        val credential = response.credential
        if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            return GoogleIdTokenCredential.createFrom(credential.data).idToken
        }
        throw IllegalStateException("Google didn't return an account")
    }
}
