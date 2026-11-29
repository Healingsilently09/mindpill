package com.mindpill.app.domain.sync

/**
 * Everything MindPill backs up to the cloud for a signed-in user, in a form that merges without
 * double counting. Each record has a natural identity, so merging a phone's local data with the
 * account's cloud copy is a union: the same reel or session never appears twice, however many
 * times you sign in, reinstall or switch phones.
 */
data class SyncSnapshot(
    /** One counted Reel/Short: epoch-ms timestamp + platform name. */
    val reels: Set<ReelRecord> = emptySet(),
    val watch: Set<WatchRecord> = emptySet(),
    val schedules: Set<ScheduleRecord> = emptySet(),
    val challenges: Set<ChallengeRecord> = emptySet(),
    /** Study minutes per epoch day (each entry one session). */
    val study: Map<Long, List<Int>> = emptyMap(),
    /** Settings as typed strings (see SettingsRepository.exportForSync), with their last-edit time. */
    val settings: Map<String, String> = emptyMap(),
    val settingsUpdatedAt: Long = 0L,
) {
    val isEmpty: Boolean
        get() = reels.isEmpty() && watch.isEmpty() && schedules.isEmpty() && challenges.isEmpty() && study.isEmpty() && settings.isEmpty()
}

data class ReelRecord(val timestamp: Long, val platform: String) {
    fun encode() = "$timestamp|$platform"

    companion object {
        fun decode(s: String): ReelRecord? = s.split("|").takeIf { it.size == 2 }?.let { f ->
            f[0].toLongOrNull()?.let { ReelRecord(it, f[1]) }
        }
    }
}

data class WatchRecord(val start: Long, val durationMs: Long, val platform: String, val kind: String) {
    fun encode() = "$start|$durationMs|$platform|$kind"

    companion object {
        fun decode(s: String): WatchRecord? = s.split("|").takeIf { it.size == 4 }?.let { f ->
            val start = f[0].toLongOrNull() ?: return null
            val duration = f[1].toLongOrNull() ?: return null
            WatchRecord(start, duration, f[2], f[3])
        }
    }
}

data class ScheduleRecord(val name: String, val startMinute: Int, val endMinute: Int, val daysMask: Int, val enabled: Boolean) {
    /** Same window under the same name = the same schedule (whether enabled or not). */
    val identity: String get() = "$name|$startMinute|$endMinute|$daysMask"
}

data class ChallengeRecord(val challengeId: String, val startEpochDay: Long, val status: String, val endedEpochDay: Long?) {
    val identity: String get() = "$challengeId|$startEpochDay"
    val finished: Boolean get() = status != "ACTIVE"
}

/** What one side is missing compared with the merged result. */
data class SyncDelta(
    val reels: Set<ReelRecord> = emptySet(),
    val watch: Set<WatchRecord> = emptySet(),
    val schedules: Set<ScheduleRecord> = emptySet(),
    val challenges: Set<ChallengeRecord> = emptySet(),
    val study: Map<Long, List<Int>> = emptyMap(),
    val settings: Map<String, String>? = null,
    val settingsUpdatedAt: Long = 0L,
) {
    val isEmpty: Boolean
        get() = reels.isEmpty() && watch.isEmpty() && schedules.isEmpty() && challenges.isEmpty() && study.isEmpty() && settings == null
}

/**
 * The merge rules (pure, unit-tested):
 *  - reels and watch time: union by identity, so nothing is lost or counted twice;
 *  - schedules: union by name + window; if both sides have it, the local copy wins (it's the one
 *    you're looking at);
 *  - challenge runs: union by challenge + start day; a finished result beats a still-active one;
 *  - study log: per day, the side with more minutes (the same sessions logged on one phone, so a
 *    sum would double them);
 *  - settings: last edit wins.
 */
object SyncMerge {
    fun merge(local: SyncSnapshot, cloud: SyncSnapshot?): SyncSnapshot {
        if (cloud == null) return local
        val schedules = (cloud.schedules.associateBy { it.identity } + local.schedules.associateBy { it.identity }).values.toSet()
        val challenges = (local.challenges + cloud.challenges)
            .groupBy { it.identity }
            .values
            .map { group -> group.firstOrNull { it.finished } ?: group.first() }
            .toSet()
        val study = (local.study.keys + cloud.study.keys).associateWith { day ->
            val a = local.study[day].orEmpty()
            val b = cloud.study[day].orEmpty()
            if (b.sum() > a.sum()) b else a
        }
        val cloudNewer = cloud.settingsUpdatedAt > local.settingsUpdatedAt
        return SyncSnapshot(
            reels = local.reels + cloud.reels,
            watch = local.watch + cloud.watch,
            schedules = schedules,
            challenges = challenges,
            study = study,
            settings = if (cloudNewer) cloud.settings else local.settings,
            settingsUpdatedAt = maxOf(local.settingsUpdatedAt, cloud.settingsUpdatedAt),
        )
    }

    /** What [side] must receive to match [merged]. */
    fun missing(side: SyncSnapshot, merged: SyncSnapshot): SyncDelta {
        val sideChallenges = side.challenges.associateBy { it.identity }
        return SyncDelta(
            reels = merged.reels - side.reels,
            watch = merged.watch - side.watch,
            schedules = merged.schedules.filter { m -> side.schedules.none { it.identity == m.identity } }.toSet(),
            challenges = merged.challenges.filter { m -> sideChallenges[m.identity] != m }.toSet(),
            study = merged.study.filter { (day, list) -> side.study[day] != list },
            settings = merged.settings.takeIf { merged.settingsUpdatedAt > side.settingsUpdatedAt && it != side.settings },
            settingsUpdatedAt = merged.settingsUpdatedAt,
        )
    }

    /** Applies a delta to a snapshot (what the receiving side will hold afterwards). */
    fun apply(side: SyncSnapshot, delta: SyncDelta): SyncSnapshot = side.copy(
        reels = side.reels + delta.reels,
        watch = side.watch + delta.watch,
        schedules = side.schedules + delta.schedules,
        challenges = (side.challenges.associateBy { it.identity } + delta.challenges.associateBy { it.identity }).values.toSet(),
        study = side.study + delta.study,
        settings = delta.settings ?: side.settings,
        settingsUpdatedAt = if (delta.settings != null) delta.settingsUpdatedAt else side.settingsUpdatedAt,
    )
}
