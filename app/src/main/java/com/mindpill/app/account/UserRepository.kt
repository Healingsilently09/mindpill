package com.mindpill.app.account

/** The account's profile document (users/{uid}): how it signs in, and when. No personal data. */
data class UserProfile(
    val uid: String,
    val providers: Set<Provider>,
    val createdAt: Long,
    val updatedAt: Long,
)

/** Stores account profiles. */
interface UserRepository {
    /** Creates the profile on first sign-in, or refreshes it (sign-in method, time) later. */
    suspend fun upsert(user: AccountUser, now: Long)
    suspend fun load(uid: String): UserProfile?
}

/** Builds the stored profile, keeping the original creation time. */
internal fun profileFor(user: AccountUser, existing: UserProfile?, now: Long) = UserProfile(
    uid = user.uid,
    providers = user.providers,
    createdAt = existing?.createdAt ?: now,
    updatedAt = now,
)
