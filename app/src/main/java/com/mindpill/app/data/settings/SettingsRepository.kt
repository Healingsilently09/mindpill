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
import androidx.datastore.preferences.preferencesDataStore
import com.mindpill.app.domain.Platform
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.LocalDate

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "mindpill_settings")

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
        store.edit { block(it) }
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
}
