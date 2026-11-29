package com.mindpill.app.account

import com.mindpill.app.domain.sync.SyncDelta
import com.mindpill.app.domain.sync.SyncMerge
import com.mindpill.app.domain.sync.SyncSnapshot

/** This phone's side of the sync (Room, DataStore and the study log in the app; a fake in tests). */
interface LocalStore {
    suspend fun snapshot(): SyncSnapshot
    suspend fun apply(delta: SyncDelta)
}

/** The account's side of the sync (Firestore in the app; a fake in tests). */
interface CloudStore {
    /** The account's backup, or null if it has never synced. */
    suspend fun load(uid: String): SyncSnapshot?
    /** Stores the new backup ([merged]; [delta] is what the cloud was missing). Throws [BackupConflictException] on a race. */
    suspend fun save(uid: String, delta: SyncDelta, merged: SyncSnapshot)
}

/** What a sync moved, for the account screen ("Restored 312 reels…"). */
data class SyncResult(val downloadedReels: Int, val uploadedReels: Int, val downloaded: Int, val uploaded: Int) {
    val nothingChanged: Boolean get() = downloaded == 0 && uploaded == 0
}

/**
 * Two-way sync: this phone's progress and the account's cloud backup are merged by identity
 * ([SyncMerge]), then each side receives only what it is missing. Running it again changes
 * nothing, and signing in on a new or reset phone restores everything without double counting.
 */
class CloudSyncService(private val local: LocalStore, private val cloud: CloudStore) {
    /** Retries on top of the newer backup when another phone uploaded at the same moment. */
    suspend fun sync(uid: String): SyncResult {
        repeat(MAX_ATTEMPTS - 1) {
            try {
                return syncOnce(uid)
            } catch (e: BackupConflictException) {
                // Load the other phone's upload and merge again.
            }
        }
        return syncOnce(uid)
    }

    private suspend fun syncOnce(uid: String): SyncResult {
        val mine = local.snapshot()
        val theirs = cloud.load(uid)
        val merged = SyncMerge.merge(mine, theirs)
        val toLocal = SyncMerge.missing(mine, merged)
        val toCloud = SyncMerge.missing(theirs ?: SyncSnapshot(), merged)
        if (!toLocal.isEmpty) local.apply(toLocal)
        if (!toCloud.isEmpty) cloud.save(uid, toCloud, merged)
        return SyncResult(
            downloadedReels = toLocal.reels.size,
            uploadedReels = toCloud.reels.size,
            downloaded = toLocal.size(),
            uploaded = toCloud.size(),
        )
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
    }

    private fun SyncDelta.size(): Int =
        reels.size + watch.size + schedules.size + challenges.size + study.size + if (settings != null) 1 else 0
}
