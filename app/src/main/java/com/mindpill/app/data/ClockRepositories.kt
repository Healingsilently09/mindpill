package com.mindpill.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.mindpill.app.security.SecurePreferences
import com.mindpill.app.data.db.AlarmDao
import com.mindpill.app.data.db.AlarmEntity
import com.mindpill.app.domain.clock.AlarmGesture
import com.mindpill.app.domain.clock.AlarmMath
import com.mindpill.app.domain.clock.AlarmRule
import com.mindpill.app.domain.clock.DismissChallenge
import com.mindpill.app.domain.clock.SnoozePolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.DayOfWeek

/** A Smart Alarm as the app uses it. */
data class Alarm(
    val id: Long = 0,
    val hour: Int = 7,
    val minute: Int = 0,
    val days: Set<DayOfWeek> = emptySet(),
    val label: String = "",
    val enabled: Boolean = true,
    val ringtoneUri: String? = null,
    val vibrate: Boolean = true,
    val snoozeMinutes: Int = 9,
    val maxSnoozes: Int = 3,
    val gradualVolume: Boolean = true,
    val ringMinutes: Int = 10,
    val challenge: DismissChallenge = DismissChallenge.SLIDE,
    val gesture: AlarmGesture = AlarmGesture.NONE,
    val reminder: Boolean = false,
    val snoozeCount: Int = 0,
    val snoozedUntil: Long? = null,
    val skipUntil: Long? = null,
) {
    val rule: AlarmRule get() = AlarmRule(hour, minute, days, enabled, snoozedUntil, skipUntil)
    val snooze: SnoozePolicy get() = SnoozePolicy(snoozeMinutes, maxSnoozes)
    val repeats: Boolean get() = days.isNotEmpty()
    val displayLabel: String get() = label.ifBlank { "Alarm" }

    /** After ringing ends (dismissed or auto-silenced): clear snooze, turn one-off alarms off. */
    fun afterRinging(): Alarm = copy(snoozeCount = 0, snoozedUntil = null, skipUntil = null, enabled = enabled && repeats)

    companion object {
        fun fromDefaults(d: AlarmDefaults, hour: Int, minute: Int) = Alarm(
            hour = hour, minute = minute, days = AlarmMath.WEEKDAYS, ringtoneUri = d.ringtoneUri, vibrate = d.vibrate,
            snoozeMinutes = d.snoozeMinutes, maxSnoozes = d.maxSnoozes, gradualVolume = d.gradualVolume,
            ringMinutes = d.ringMinutes, challenge = d.challenge, gesture = d.gesture, reminder = d.reminder,
        )
    }
}

class AlarmRepository(private val dao: AlarmDao) {
    val alarms: Flow<List<Alarm>> = dao.observeAll().map { list -> list.map { it.toAlarm() } }

    suspend fun all(): List<Alarm> = dao.all().map { it.toAlarm() }
    suspend fun get(id: Long): Alarm? = dao.get(id)?.toAlarm()

    /** Inserts a new alarm or updates an existing one; returns its id. */
    suspend fun save(alarm: Alarm): Long =
        if (alarm.id == 0L) dao.insert(alarm.toEntity()) else alarm.id.also { dao.update(alarm.toEntity()) }

    suspend fun delete(alarm: Alarm) = dao.delete(alarm.toEntity())

    private fun AlarmEntity.toAlarm() = Alarm(
        id, hour, minute, AlarmMath.maskToDays(daysMask), label, enabled, ringtoneUri, vibrate, snoozeMinutes, maxSnoozes,
        gradualVolume, ringMinutes,
        runCatching { DismissChallenge.valueOf(challenge) }.getOrDefault(DismissChallenge.SLIDE),
        runCatching { AlarmGesture.valueOf(gesture) }.getOrDefault(AlarmGesture.NONE),
        reminder, snoozeCount, snoozedUntil, skipUntil,
    )

    private fun Alarm.toEntity() = AlarmEntity(
        id, hour, minute, AlarmMath.daysToMask(days), label, enabled, ringtoneUri, vibrate, snoozeMinutes, maxSnoozes,
        gradualVolume, ringMinutes, challenge.name, gesture.name, reminder, snoozeCount, snoozedUntil, skipUntil,
    )
}

/** Defaults applied to new alarms (edited on the Alarm Settings screen). */
data class AlarmDefaults(
    val vibrate: Boolean = true,
    val snoozeMinutes: Int = 9,
    val maxSnoozes: Int = 3,
    val gradualVolume: Boolean = true,
    val ringMinutes: Int = 10,
    val challenge: DismissChallenge = DismissChallenge.SLIDE,
    val gesture: AlarmGesture = AlarmGesture.NONE,
    val reminder: Boolean = false,
    val ringtoneUri: String? = null,
)

data class CustomTimer(val label: String, val minutes: Int)

data class ClockPrefs(
    val defaults: AlarmDefaults = AlarmDefaults(),
    val worldZones: List<String> = emptyList(),
    val customTimers: List<CustomTimer> = emptyList(),
)

/** Encrypted at rest with the Keystore master key (see SecurePreferences). */
private val Context.clockStore: DataStore<Preferences> get() = SecurePreferences.get(this, "mindpill_clock")

class ClockSettingsRepository(context: Context) {
    private val store = context.applicationContext.clockStore

    private object Keys {
        val vibrate = booleanPreferencesKey("alarm_vibrate")
        val snoozeMinutes = intPreferencesKey("alarm_snooze_minutes")
        val maxSnoozes = intPreferencesKey("alarm_max_snoozes")
        val gradual = booleanPreferencesKey("alarm_gradual")
        val ringMinutes = intPreferencesKey("alarm_ring_minutes")
        val challenge = stringPreferencesKey("alarm_challenge")
        val gesture = stringPreferencesKey("alarm_gesture")
        val reminder = booleanPreferencesKey("alarm_reminder")
        val ringtone = stringPreferencesKey("alarm_ringtone")
        val zones = stringPreferencesKey("world_zones")
        val customTimers = stringSetPreferencesKey("custom_timers")
    }

    val prefs: Flow<ClockPrefs> = store.data.map { p ->
        val d = AlarmDefaults()
        ClockPrefs(
            defaults = AlarmDefaults(
                vibrate = p[Keys.vibrate] ?: d.vibrate,
                snoozeMinutes = p[Keys.snoozeMinutes] ?: d.snoozeMinutes,
                maxSnoozes = p[Keys.maxSnoozes] ?: d.maxSnoozes,
                gradualVolume = p[Keys.gradual] ?: d.gradualVolume,
                ringMinutes = p[Keys.ringMinutes] ?: d.ringMinutes,
                challenge = p[Keys.challenge]?.let { runCatching { DismissChallenge.valueOf(it) }.getOrNull() } ?: d.challenge,
                gesture = p[Keys.gesture]?.let { runCatching { AlarmGesture.valueOf(it) }.getOrNull() } ?: d.gesture,
                reminder = p[Keys.reminder] ?: d.reminder,
                ringtoneUri = p[Keys.ringtone],
            ),
            worldZones = p[Keys.zones]?.split(',')?.filter { it.isNotBlank() }.orEmpty(),
            customTimers = p[Keys.customTimers].orEmpty().mapNotNull { decodeTimer(it) }.sortedBy { it.minutes },
        )
    }.distinctUntilChanged()

    suspend fun current(): ClockPrefs = prefs.first()

    suspend fun setDefaults(d: AlarmDefaults) = store.edit {
        it[Keys.vibrate] = d.vibrate
        it[Keys.snoozeMinutes] = d.snoozeMinutes
        it[Keys.maxSnoozes] = d.maxSnoozes
        it[Keys.gradual] = d.gradualVolume
        it[Keys.ringMinutes] = d.ringMinutes
        it[Keys.challenge] = d.challenge.name
        it[Keys.gesture] = d.gesture.name
        it[Keys.reminder] = d.reminder
        if (d.ringtoneUri == null) it.remove(Keys.ringtone) else it[Keys.ringtone] = d.ringtoneUri
    }

    suspend fun setWorldZones(zones: List<String>) = store.edit { it[Keys.zones] = zones.distinct().joinToString(",") }

    suspend fun addCustomTimer(t: CustomTimer) = store.edit { it[Keys.customTimers] = it[Keys.customTimers].orEmpty() + encodeTimer(t) }

    suspend fun removeCustomTimer(t: CustomTimer) = store.edit { it[Keys.customTimers] = it[Keys.customTimers].orEmpty() - encodeTimer(t) }

    private fun encodeTimer(t: CustomTimer) = "${t.minutes}:${t.label}"
    private fun decodeTimer(s: String): CustomTimer? =
        s.substringBefore(':').toIntOrNull()?.let { CustomTimer(s.substringAfter(':'), it) }
}
