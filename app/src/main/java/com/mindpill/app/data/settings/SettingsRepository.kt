package com.mindpill.app.data.settings

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.mindpill.app.security.SecurePreferences
import com.mindpill.app.domain.Platform
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.LocalDate

/** Encrypted at rest with the Keystore master key (see SecurePreferences). */
private val Context.dataStore: DataStore<Preferences> get() = SecurePreferences.get(this, "mindpill_settings")

class SettingsRepository(context: Context) {
    private val store = context.applicationContext.dataStore

    private object Keys {
        /** Legacy shared limit (before per-platform limits); seeds both new limits once. */
        val legacyDailyLimit = intPreferencesKey("daily_limit")
        val instagramLimit = intPreferencesKey("instagram_limit")
        val youtubeLimit = intPreferencesKey("youtube_limit")
        val glass = floatPreferencesKey("glass_translucency")
        /** Legacy on/off switch for the overlay island (before modes). */
        val legacyIsland = booleanPreferencesKey("dynamic_island")
        val islandMode = stringPreferencesKey("island_mode")
        val pillEnabled = booleanPreferencesKey("pill_enabled")
        val pillSize = stringPreferencesKey("pill_size")
        val manualLock = booleanPreferencesKey("manual_lock")
        val nightLock = booleanPreferencesKey("night_lock")
        val nightStart = intPreferencesKey("night_start")
        val nightEnd = intPreferencesKey("night_end")
        val atLimit = booleanPreferencesKey("at_limit")
        val cooldown = booleanPreferencesKey("cooldown")
        val cooldownReels = intPreferencesKey("cooldown_reels")
        val cooldownHours = intPreferencesKey("cooldown_hours")
        val strictLock = booleanPreferencesKey("strict_lock")
        val shield = booleanPreferencesKey("shield")
        val shieldStrict = booleanPreferencesKey("shield_strict")
        val shieldKeywords = stringSetPreferencesKey("shield_keywords")
        val shieldDomains = stringSetPreferencesKey("shield_domains")
        val onboardingDone = booleanPreferencesKey("onboarding_done")
        val firstUseDay = longPreferencesKey("first_use_day")
        val themeMode = stringPreferencesKey("theme_mode")
        val longLimit = booleanPreferencesKey("long_video_limit")
        val longMinutes = intPreferencesKey("long_video_minutes")
        val lockPinHash = stringPreferencesKey("lock_pin_hash")
        /** When any synced setting last changed (last edit wins across devices). */
        val updatedAt = longPreferencesKey("settings_updated_at")
    }

    val settings: Flow<AppSettings> = store.data.map { p ->
        val d = AppSettings()
        AppSettings(
            instagramLimit = p[Keys.instagramLimit] ?: p[Keys.legacyDailyLimit] ?: d.instagramLimit,
            youtubeLimit = p[Keys.youtubeLimit] ?: p[Keys.legacyDailyLimit] ?: d.youtubeLimit,
            glassTranslucency = (p[Keys.glass] ?: d.glassTranslucency).coerceIn(0f, 1f),
            islandMode = p[Keys.islandMode]?.let { runCatching { IslandMode.valueOf(it) }.getOrNull() }
                ?: if (p[Keys.legacyIsland] == false) IslandMode.OFF else IslandMode.defaultFor(Build.VERSION.SDK_INT),
            pillEnabled = p[Keys.pillEnabled] ?: d.pillEnabled,
            pillSize = p[Keys.pillSize]?.let { runCatching { PillSize.valueOf(it) }.getOrNull() } ?: d.pillSize,
            manualLock = p[Keys.manualLock] ?: d.manualLock,
            nightLockEnabled = p[Keys.nightLock] ?: d.nightLockEnabled,
            nightStartMinute = p[Keys.nightStart] ?: d.nightStartMinute,
            nightEndMinute = p[Keys.nightEnd] ?: d.nightEndMinute,
            atLimitEnabled = p[Keys.atLimit] ?: d.atLimitEnabled,
            cooldownEnabled = p[Keys.cooldown] ?: d.cooldownEnabled,
            cooldownReels = p[Keys.cooldownReels] ?: d.cooldownReels,
            cooldownHours = p[Keys.cooldownHours] ?: d.cooldownHours,
            strictLock = p[Keys.strictLock] ?: d.strictLock,
            shieldEnabled = p[Keys.shield] ?: d.shieldEnabled,
            shieldStrict = p[Keys.shieldStrict] ?: d.shieldStrict,
            shieldKeywords = p[Keys.shieldKeywords] ?: d.shieldKeywords,
            shieldDomains = p[Keys.shieldDomains] ?: d.shieldDomains,
            onboardingDone = p[Keys.onboardingDone] ?: d.onboardingDone,
            firstUseEpochDay = p[Keys.firstUseDay] ?: d.firstUseEpochDay,
            longVideoLimitEnabled = p[Keys.longLimit] ?: d.longVideoLimitEnabled,
            longVideoLimitMinutes = p[Keys.longMinutes] ?: d.longVideoLimitMinutes,
            lockPinHash = p[Keys.lockPinHash],
            themeMode = p[Keys.themeMode]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: d.themeMode,
        )
    }.distinctUntilChanged()

    suspend fun current(): AppSettings = settings.first()

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        store.edit {
            // Only a change to a synced setting counts as "edited" (so setting up a new phone, which
            // touches per-phone state only, never outranks the settings restored from the account).
            val before = it.asMap().filterKeys { k -> k.name in SYNCED }
            block(it)
            if (it.asMap().filterKeys { k -> k.name in SYNCED } != before) it[Keys.updatedAt] = System.currentTimeMillis()
        }
    }

    // ---- Cloud backup ------------------------------------------------------------------------

    /**
     * The settings that follow an account to a new phone, as typed strings ("i:50", "b:true", …),
     * plus when they last changed. Never included: the PIN hash (a secret stays on the device)
     * and per-phone setup state (onboarding, which needs the permissions granted on each phone).
     */
    suspend fun exportForSync(): Pair<Map<String, String>, Long> {
        val p = store.data.first()
        val values = p.asMap().mapNotNull { (key, value) ->
            if (key.name !in SYNCED) return@mapNotNull null
            val encoded = when (value) {
                is Int -> "i:$value"
                is Long -> "l:$value"
                is Boolean -> "b:$value"
                is Float -> "f:$value"
                is String -> "s:$value"
                is Set<*> -> "ss:" + value.joinToString("\u0001")
                else -> null
            }
            encoded?.let { key.name to it }
        }.toMap()
        return values to (p[Keys.updatedAt] ?: 0L)
    }

    /** Applies settings restored from the account (keeping their original change time). */
    suspend fun importFromSync(values: Map<String, String>, updatedAt: Long) {
        store.edit { p ->
            values.forEach { (name, encoded) ->
                if (name !in SYNCED) return@forEach
                val type = encoded.substringBefore(":")
                val v = encoded.substringAfter(":")
                runCatching {
                    when (type) {
                        "i" -> p[intPreferencesKey(name)] = v.toInt()
                        "l" -> p[longPreferencesKey(name)] = v.toLong()
                        "b" -> p[booleanPreferencesKey(name)] = v.toBooleanStrict()
                        "f" -> p[floatPreferencesKey(name)] = v.toFloat()
                        "s" -> p[stringPreferencesKey(name)] = v
                        "ss" -> p[stringSetPreferencesKey(name)] = if (v.isEmpty()) emptySet() else v.split("\u0001").toSet()
                    }
                }
            }
            p[Keys.updatedAt] = updatedAt
        }
    }

    suspend fun ensureFirstUseDay() = edit {
        if (it[Keys.firstUseDay] == null) it[Keys.firstUseDay] = LocalDate.now().toEpochDay()
    }

    suspend fun setLimit(platform: Platform, v: Int) = edit {
        val key = if (platform == Platform.INSTAGRAM) Keys.instagramLimit else Keys.youtubeLimit
        it[key] = v.coerceIn(AppSettings.MIN_LIMIT, AppSettings.MAX_LIMIT)
    }
    suspend fun setGlassTranslucency(v: Float) = edit { it[Keys.glass] = v.coerceIn(0f, 1f) }
    suspend fun setIslandMode(v: IslandMode) = edit { it[Keys.islandMode] = v.name }
    suspend fun setPillEnabled(v: Boolean) = edit { it[Keys.pillEnabled] = v }
    suspend fun setPillSize(v: PillSize) = edit { it[Keys.pillSize] = v.name }
    suspend fun setManualLock(v: Boolean) = edit { it[Keys.manualLock] = v }
    suspend fun setNightLock(v: Boolean) = edit { it[Keys.nightLock] = v }
    suspend fun setNightWindow(start: Int, end: Int) = edit {
        it[Keys.nightStart] = start
        it[Keys.nightEnd] = end
    }
    suspend fun setAtLimit(v: Boolean) = edit { it[Keys.atLimit] = v }
    suspend fun setCooldown(v: Boolean) = edit { it[Keys.cooldown] = v }
    suspend fun setCooldownRule(reels: Int, hours: Int) = edit {
        it[Keys.cooldownReels] = reels.coerceIn(1, 100)
        it[Keys.cooldownHours] = hours.coerceIn(1, 12)
    }
    suspend fun setStrictLock(v: Boolean) = edit { it[Keys.strictLock] = v }
    suspend fun setShield(v: Boolean) = edit { it[Keys.shield] = v }
    suspend fun setShieldStrict(v: Boolean) = edit { it[Keys.shieldStrict] = v }
    suspend fun setShieldKeywords(v: Set<String>) = edit { it[Keys.shieldKeywords] = v }
    suspend fun setShieldDomains(v: Set<String>) = edit { it[Keys.shieldDomains] = v }
    suspend fun setOnboardingDone(v: Boolean) = edit { it[Keys.onboardingDone] = v }
    suspend fun setThemeMode(v: ThemeMode) = edit { it[Keys.themeMode] = v.name }
    suspend fun setLongVideoLimit(v: Boolean) = edit { it[Keys.longLimit] = v }

    /** Stores the PIN's salted hash (never the PIN itself); null removes the PIN. */
    suspend fun setLockPinHash(hash: String?) = edit {
        if (hash == null) it.remove(Keys.lockPinHash) else it[Keys.lockPinHash] = hash
    }
    suspend fun setLongVideoMinutes(v: Int) = edit {
        it[Keys.longMinutes] = v.coerceIn(AppSettings.MIN_LONG_MINUTES, AppSettings.MAX_LONG_MINUTES)
    }

    private companion object {
        /** DataStore keys that sync with the account. */
        val SYNCED = setOf(
            "instagram_limit", "youtube_limit", "daily_limit", "pill_enabled", "pill_size", "manual_lock",
            "night_lock", "night_start", "night_end", "at_limit", "cooldown", "cooldown_reels", "cooldown_hours",
            "strict_lock", "shield", "shield_strict", "shield_keywords", "shield_domains", "theme_mode",
            "long_video_limit", "long_video_minutes", "glass_translucency", "island_mode",
        )
    }
}
