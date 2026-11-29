package com.mindpill.app.account

/** The account's profile document (users/{uid}): who it is and how it can sign in. */
data class UserProfile(
    val uid: String,
    val displayName: String?,
    val email: String?,
    val phone: String?,
    val providers: Set<Provider>,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * Stores account profiles. Linking a second sign-in method updates the same profile, so one
 * profile can be recovered with either Google or the phone number.
 */
interface UserRepository {
    /** Creates the profile on first sign-in, or refreshes it (providers, phone, email) later. */
    suspend fun upsert(user: AccountUser, now: Long)
    suspend fun load(uid: String): UserProfile?
}

/** Builds the stored profile, keeping the original creation time. */
internal fun profileFor(user: AccountUser, existing: UserProfile?, now: Long) = UserProfile(
    uid = user.uid,
    displayName = user.displayName ?: existing?.displayName,
    email = user.email ?: existing?.email,
    phone = user.phone ?: existing?.phone,
    providers = user.providers,
    createdAt = existing?.createdAt ?: now,
    updatedAt = now,
)
