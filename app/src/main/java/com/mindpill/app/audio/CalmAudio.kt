package com.mindpill.app.audio

import com.mindpill.app.security.SecureFile
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.annotation.RawRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.mindpill.app.MainActivity
import com.mindpill.app.R
import com.mindpill.app.domain.audio.Pcm
import com.mindpill.app.domain.audio.SleepTimer
import com.mindpill.app.domain.audio.SoundLayer
import com.mindpill.app.domain.audio.SoundSynth
import com.mindpill.app.domain.audio.Soundscape
import com.mindpill.app.data.settings.IslandMode
import com.mindpill.app.service.DynamicIsland
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.app.NotificationCompat.MediaStyle
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The 2-layer mix: one tone + one nature sound, each with its own volume. */
@androidx.compose.runtime.Immutable
data class CalmState(
    val tone: Soundscape? = null,
    val nature: Soundscape? = null,
    val toneVolume: Float = 0.5f,
    val natureVolume: Float = 0.7f,
    val playing: Boolean = false,
    /** When the sleep timer stops playback (wall clock), while playing; null when off or paused. */
    val sleepEndsAt: Long? = null,
    /** The sleep timer's full length (null: no timer). The Calm timeline runs over this. */
    val sleepDurationMs: Long? = null,
    /** Time left on the sleep timer while paused (the timer pauses with the sound). */
    val sleepLeftMs: Long? = null,
    /** True after Pause (sounds kept, ready to resume); false after Stop or before playing. */
    val paused: Boolean = false,
) {
    val hasSound: Boolean get() = tone != null || nature != null

    /** "Rain + 432 Hz" style name of the current mix. */
    val title: String get() = listOfNotNull(nature?.label, tone?.label).joinToString(" + ").ifEmpty { "Focus & Calm" }
    val emoji: String get() = nature?.emoji ?: tone?.emoji ?: "🎧"
}

/**
 * Where playback is within the current loop. Published by the service only on changes (play,
 * pause, seek, track change, loop wrap); readers extrapolate from [at] (elapsed realtime) while
 * [playing], exactly like a MediaSession playback state, so nothing polls the player.
 */
data class TrackProgress(
    val positionMs: Long,
    val durationMs: Long,
    val at: Long,
    val playing: Boolean,
    /** A loop wraps round; a sleep-timer timeline stops at its end. */
    val looping: Boolean = true,
) {
    fun positionAt(elapsedNow: Long): Long = when {
        !playing || durationMs <= 0 -> positionMs
        looping -> (positionMs + (elapsedNow - at)).mod(durationMs)
        else -> (positionMs + (elapsedNow - at)).coerceIn(0, durationMs)
    }

    fun fractionAt(elapsedNow: Long): Float = if (durationMs <= 0) 0f else positionAt(elapsedNow).toFloat() / durationMs
}

/**
 * The sleep timer as the Calm timeline. With a timer set, the duration shown everywhere (media
 * session, notification, Dynamic Island, Calm screen) is the timer's length and the position is
 * the time already played; seeking moves when it stops. The timer pauses with the sound, so a
 * paused mix is never stopped behind your back, and resumes where it was. Pure, unit-tested.
 */
object SleepClock {
    fun set(s: CalmState, nowMs: Long, minutes: Int?): CalmState {
        val length = minutes?.takeIf { it > 0 }?.let { it * 60_000L } ?: return s.copy(sleepEndsAt = null, sleepDurationMs = null, sleepLeftMs = null)
        return if (s.playing) s.copy(sleepEndsAt = nowMs + length, sleepDurationMs = length, sleepLeftMs = null)
        else s.copy(sleepEndsAt = null, sleepDurationMs = length, sleepLeftMs = length)
    }

    fun pause(s: CalmState, nowMs: Long): CalmState =
        s.sleepEndsAt?.let { s.copy(sleepEndsAt = null, sleepLeftMs = (it - nowMs).coerceAtLeast(0)) } ?: s

    fun resume(s: CalmState, nowMs: Long): CalmState =
        s.sleepLeftMs?.let { s.copy(sleepEndsAt = nowMs + it, sleepLeftMs = null) } ?: s

    fun clear(s: CalmState): CalmState = s.copy(sleepEndsAt = null, sleepDurationMs = null, sleepLeftMs = null)

    /** Scrub the timeline: [positionMs] played, so it stops after the rest (and always fades out). */
    fun seek(s: CalmState, nowMs: Long, positionMs: Long): CalmState {
        val length = s.sleepDurationMs ?: return s
        val position = positionMs.coerceIn(0, (length - SleepTimer.FADE_MS).coerceAtLeast(0))
        val left = length - position
        return if (s.sleepEndsAt != null) s.copy(sleepEndsAt = nowMs + left) else s.copy(sleepLeftMs = left)
    }

    fun leftMs(s: CalmState, nowMs: Long): Long? =
        s.sleepEndsAt?.let { (it - nowMs).coerceAtLeast(0) } ?: s.sleepLeftMs

    /** The timer's timeline (null without a timer), anchored at [elapsedNow] like a playback state. */
    fun progress(s: CalmState, nowMs: Long, elapsedNow: Long): TrackProgress? {
        val length = s.sleepDurationMs ?: return null
        val left = leftMs(s, nowMs) ?: return null
        return TrackProgress(
            positionMs = (length - left).coerceIn(0, length),
            durationMs = length,
            at = elapsedNow,
            playing = s.playing && s.sleepEndsAt != null,
            looping = false,
        )
    }
}

/** Controller the UI talks to; [CalmAudioService] reacts to [state] (event-driven, no polling). */
object CalmAudio {
    private val _state = MutableStateFlow(CalmState())
    val state: StateFlow<CalmState> = _state.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    /** Tapping a sound puts it on its layer (or clears it if already there) and plays the mix. */
    fun toggle(context: Context, sound: Soundscape) {
        val s = _state.value
        val next = when (sound.layer) {
            SoundLayer.TONE -> s.copy(tone = if (s.tone == sound) null else sound)
            SoundLayer.NATURE -> s.copy(nature = if (s.nature == sound) null else sound)
        }
        set(next.copy(playing = next.hasSound, paused = false).let { if (it.hasSound) it else SleepClock.clear(it) })
        if (next.hasSound) startService(context)
    }

    fun clear(layer: SoundLayer) {
        val s = _state.value
        val next = if (layer == SoundLayer.TONE) s.copy(tone = null) else s.copy(nature = null)
        set(next.copy(playing = next.playing && next.hasSound, paused = next.paused && next.hasSound))
    }

    fun setVolume(layer: SoundLayer, volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        set(if (layer == SoundLayer.TONE) _state.value.copy(toneVolume = v) else _state.value.copy(natureVolume = v))
    }

    fun play(context: Context) {
        if (!_state.value.hasSound) return
        set(_state.value.copy(playing = true, paused = false))
        startService(context)
    }

    fun pause() {
        if (!_state.value.playing) return
        set(_state.value.copy(playing = false, paused = true))
    }

    fun stop() {
        set(SleepClock.clear(_state.value.copy(playing = false, paused = false)))
    }

    private val _progress = MutableStateFlow<TrackProgress?>(null)

    /** Timeline of the nature loop (null for tones only, or when nothing plays). */
    val progress: StateFlow<TrackProgress?> = _progress.asStateFlow()

    internal fun publishProgress(p: TrackProgress?) {
        _progress.value = p
    }

    private val _seeks = MutableSharedFlow<Long>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    internal val seeks: SharedFlow<Long> = _seeks.asSharedFlow()

    /**
     * Scrub the timeline: with a sleep timer, that's the timer (when it stops); otherwise the
     * position within the current nature loop.
     */
    fun seekTo(positionMs: Long) {
        val s = _state.value
        if (s.sleepDurationMs != null) set(SleepClock.seek(s, System.currentTimeMillis(), positionMs))
        else _seeks.tryEmit(positionMs.coerceAtLeast(0))
    }

    /**
     * Next / previous "track": steps through the nature sounds (the layer with a timeline), or the
     * tones when only a tone is playing. Keeps the other layer and starts playing.
     */
    fun next(context: Context) = step(context, +1)

    fun previous(context: Context) = step(context, -1)

    private fun step(context: Context, by: Int) {
        val s = _state.value
        val next = if (s.nature != null || s.tone == null) {
            s.copy(nature = Soundscape.nature.cycle(s.nature, by))
        } else {
            s.copy(tone = Soundscape.tones.cycle(s.tone, by))
        }
        set(next.copy(playing = true, paused = false))
        startService(context)
    }

    private fun List<Soundscape>.cycle(from: Soundscape?, by: Int): Soundscape {
        val i = indexOf(from)
        return if (i < 0) first() else this[(i + by).mod(size)]
    }

    fun setSleepTimer(minutes: Int?) {
        set(SleepClock.set(_state.value, System.currentTimeMillis(), minutes))
    }

    /** The chosen mix, sealed with the Keystore master key (older plain SharedPreferences moved in once). */
    private var mixFile: SecureFile? = null
    private val saver = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Every change goes through here; the chosen mix and volumes are saved (playback isn't resumed). */
    private fun set(requested: CalmState) {
        val before = _state.value
        // The sleep timer runs only while the sound plays: it pauses and resumes with it.
        val now = System.currentTimeMillis()
        val next = when {
            requested.playing && !before.playing -> SleepClock.resume(requested, now)
            !requested.playing && before.playing -> SleepClock.pause(requested, now)
            else -> requested
        }
        _state.value = next
        // Once the mix is changed by hand, a late background restore must not undo it.
        if (next.tone != before.tone || next.nature != before.nature || next.toneVolume != before.toneVolume || next.natureVolume != before.natureVolume) {
            mixChanged = true
        }
        // Volumes ride along with the next sound or play/pause change (a slider drag is many updates).
        if (next.tone != before.tone || next.nature != before.nature || next.playing != before.playing) {
            val text = listOf(
                "$KEY_TONE=${next.tone?.name.orEmpty()}",
                "$KEY_NATURE=${next.nature?.name.orEmpty()}",
                "$KEY_TONE_VOLUME=${next.toneVolume}",
                "$KEY_NATURE_VOLUME=${next.natureVolume}",
            ).joinToString("\n")
            mixFile?.let { f -> saver.execute { runCatching { f.writeText(text) } } }
        }
    }

    @Volatile private var mixChanged = false

    /** Where the mix is saved; cheap (no file access), called first thing in Application.onCreate. */
    fun attach(context: Context) {
        if (mixFile == null) mixFile = SecureFile(context.applicationContext, "calm_mix.bin")
    }

    /** The saved mix, decrypted (any thread: Application.onCreate reads it in the background). */
    fun readSaved(context: Context): Map<String, String> {
        val app = context.applicationContext
        attach(app)
        return runCatching { mixFile?.readText() }.getOrNull()
            ?.lines()?.mapNotNull { line -> line.split("=", limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }?.toMap()
            ?: legacyMix(app)
    }

    /**
     * Brings back the last mix (sounds and volumes) after the app was closed or killed; it waits
     * silently until you press Play. Main thread; skipped if the mix was already changed by hand.
     */
    fun applyRestored(saved: Map<String, String>) {
        if (mixChanged || saved.isEmpty()) return
        fun sound(key: String, layer: SoundLayer) =
            saved[key]?.let { runCatching { Soundscape.valueOf(it) }.getOrNull() }?.takeIf { it.layer == layer }
        val d = CalmState()
        _state.value = _state.value.copy(
            tone = sound(KEY_TONE, SoundLayer.TONE),
            nature = sound(KEY_NATURE, SoundLayer.NATURE),
            toneVolume = (saved[KEY_TONE_VOLUME]?.toFloatOrNull() ?: d.toneVolume).coerceIn(0f, 1f),
            natureVolume = (saved[KEY_NATURE_VOLUME]?.toFloatOrNull() ?: d.natureVolume).coerceIn(0f, 1f),
        )
    }

    /** Reads (then deletes) the plain SharedPreferences an older MindPill used for the mix. */
    private fun legacyMix(app: Context): Map<String, String> {
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.all.isEmpty()) return emptyMap()
        val out = p.all.mapValues { it.value?.toString().orEmpty() }
        p.edit().clear().commit()
        app.deleteSharedPreferences(PREFS)
        return out
    }

    private const val PREFS = "calm_mix"
    private const val KEY_TONE = "tone"
    private const val KEY_NATURE = "nature"
    private const val KEY_TONE_VOLUME = "tone_volume"
    private const val KEY_NATURE_VOLUME = "nature_volume"

    internal fun setLoading(on: Boolean) {
        _loading.value = on
    }

    private fun startService(context: Context) {
        runCatching { ContextCompat.startForegroundService(context, Intent(context, CalmAudioService::class.java)) }
    }
}

/** Tones are tiny pure sine loops, rendered once per play and kept in memory. */
class ToneBank {
    private val memory = HashMap<Soundscape, Pcm>()

    suspend fun load(sound: Soundscape): Pcm = memory[sound] ?: withContext(Dispatchers.Default) {
        SoundSynth.render(sound).also { memory[sound] = it }
    }

    fun clear() = memory.clear()
}

/** The bundled nature loop for a sound (CC0 field recordings; see tools/soundscapes/SOURCES.md). */
@get:RawRes
val Soundscape.loopRes: Int
    get() = when (this) {
        Soundscape.HEAVY_RAIN -> R.raw.nature_heavy_rain
        Soundscape.WATERFALL -> R.raw.nature_waterfall
        Soundscape.MOUNTAIN_WIND -> R.raw.nature_mountain_wind
        Soundscape.MORNING_BIRDS -> R.raw.nature_morning_birds
        Soundscape.OCEAN_WAVES -> R.raw.nature_ocean_waves
        Soundscape.NIGHT_CRICKETS -> R.raw.nature_night_crickets
        Soundscape.BROWN_NOISE -> R.raw.nature_brown_noise
        else -> error("$this is a tone, not a nature loop")
    }

/** One playing layer of the mix. */
interface LayerPlayer {
    val volume: Float
    fun start()
    fun setVolume(v: Float)
    fun pause()
    fun resume()
    fun release()

    /** Position within the loop, or null when the layer has no timeline (tones). */
    val positionMs: Long? get() = null
    val durationMs: Long? get() = null
    fun seekTo(ms: Long) = Unit
}

/** A short stepped fade (a few dozen volume changes, then it stops). */
suspend fun LayerPlayer.fadeTo(target: Float, durationMs: Long = 320) {
    val steps = 12
    val from = volume
    for (i in 1..steps) {
        setVolume(from + (target - from) * i / steps)
        delay(durationMs / steps)
    }
}

private val MEDIA_ATTRIBUTES: AudioAttributes =
    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

/**
 * One seamless tone loop on a static AudioTrack: the PCM is written once and the system mixer
 * repeats it forever (loop points), so the app does no work while it plays.
 */
class LoopPlayer(pcm: Pcm) : LayerPlayer {
    private val track: AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(MEDIA_ATTRIBUTES)
        .setAudioFormat(
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(pcm.sampleRate)
                .setChannelMask(if (pcm.channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO)
                .build(),
        )
        .setTransferMode(AudioTrack.MODE_STATIC)
        .setBufferSizeInBytes(pcm.samples.size * 2)
        .build()

    override var volume: Float = 0f
        private set

    init {
        track.write(pcm.samples, 0, pcm.samples.size)
        track.setLoopPoints(0, pcm.frames, -1)
    }

    override fun start() {
        setVolume(0f)
        track.play()
    }

    override fun setVolume(v: Float) {
        volume = v
        track.setVolume(v)
    }

    override fun pause() {
        runCatching { track.pause() }
    }

    override fun resume() {
        runCatching { track.play() }
    }

    override fun release() {
        runCatching { track.stop() }
        track.release()
    }
}

/**
 * A bundled 2-minute stereo OGG loop, decoded by the platform media framework (no app-side DSP, ~1%
 * CPU). Two players are chained with [MediaPlayer.setNextMediaPlayer], the platform's gapless
 * hand-over, so the end of one pass flows into the next with no gap or click; the loop itself is
 * built to be seamless.
 */
class NatureLoopPlayer private constructor(
    private val context: Context,
    @RawRes private val res: Int,
    private var current: MediaPlayer,
) : LayerPlayer {
    private var next: MediaPlayer? = null
    private var released = false

    /** Called each time the loop wraps round (the timeline restarts at 0). */
    var onLoop: (() -> Unit)? = null

    override val positionMs: Long? get() = runCatching { current.currentPosition.toLong() }.getOrNull()
    override val durationMs: Long? get() = runCatching { current.duration.toLong() }.getOrNull()?.takeIf { it > 0 }

    override fun seekTo(ms: Long) {
        runCatching { current.seekTo(ms.coerceIn(0, (durationMs ?: 0) - 1).toInt()) }
    }

    override fun pause() {
        runCatching { if (current.isPlaying) current.pause() }
    }

    override fun resume() {
        runCatching { if (!current.isPlaying) current.start() }
    }

    override var volume: Float = 0f
        private set

    override fun start() {
        current.setVolume(0f, 0f)
        current.start()
        queueNext()
    }

    /**
     * Prepares the next pass in the background (async prepare: never blocks the UI thread) and
     * hands over to it gaplessly when this one ends.
     */
    private fun queueNext() {
        if (released) return
        val upcoming = runCatching { newPlayer(context, res) }.getOrNull()
        if (upcoming == null) {
            current.isLooping = true // fall back to the framework loop
            return
        }
        next = upcoming
        upcoming.setOnPreparedListener { prepared ->
            if (released || next !== prepared) return@setOnPreparedListener
            prepared.setVolume(volume, volume)
            if (runCatching { current.setNextMediaPlayer(prepared) }.isFailure) {
                prepared.release()
                next = null
                current.isLooping = true
                return@setOnPreparedListener
            }
            current.setOnCompletionListener { finished ->
                finished.release()
                if (released) return@setOnCompletionListener
                current = prepared
                next = null
                queueNext()
                onLoop?.invoke()
            }
        }
        upcoming.prepareAsync()
    }

    override fun setVolume(v: Float) {
        volume = v
        runCatching { current.setVolume(v, v) }
        runCatching { next?.setVolume(v, v) }
    }

    override fun release() {
        released = true
        listOfNotNull(current, next).forEach { p ->
            runCatching { p.setOnCompletionListener(null) }
            runCatching { p.stop() }
            p.release()
        }
        next = null
    }

    companion object {
        /** Prepares the loop off the main thread; null if the file can't be opened. */
        suspend fun open(context: Context, sound: Soundscape): NatureLoopPlayer? = withContext(Dispatchers.IO) {
            val player = runCatching { newPlayer(context, sound.loopRes) }.getOrNull() ?: return@withContext null
            if (runCatching { player.prepare() }.isFailure) {
                player.release()
                return@withContext null
            }
            NatureLoopPlayer(context, sound.loopRes, player)
        }

        /** OGG is stored uncompressed in the APK, so the decoder reads it straight from the file. */
        private fun newPlayer(context: Context, @RawRes res: Int): MediaPlayer {
            val player = MediaPlayer()
            try {
                player.setAudioAttributes(MEDIA_ATTRIBUTES)
                context.resources.openRawResourceFd(res).use { afd ->
                    player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
            } catch (e: Exception) {
                player.release()
                throw e
            }
            return player
        }
    }
}

/**
 * Plays the current mix. It exists while something plays or is paused (so the system media
 * controls and capsules keep showing the paused state with a Play button) and stops itself on
 * Stop, when the mix is emptied, or after [PAUSED_TIMEOUT_MS] paused.
 *
 * In the System island mode it runs a full [MediaSessionCompat]: title and MindPill branding art,
 * playing/paused state with the loop position (so system capsules can draw and scrub a progress
 * bar), and Play/Pause, Previous/Next, Seek and Stop. Overlay/Off keep a plain notification so the
 * phone's own island never duplicates MindPill's capsule.
 */
class CalmAudioService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tones = ToneBank()
    private var tonePlayer: LayerPlayer? = null
    private var toneSound: Soundscape? = null
    private var naturePlayer: LayerPlayer? = null
    private var natureSound: Soundscape? = null
    private var focusRequest: AudioFocusRequest? = null
    private var pausedByFocus = false
    private var sleepJob: Job? = null
    private var pausedStopJob: Job? = null
    private var session: MediaSessionCompat? = null
    private var sleepScheduledFor: Long? = null
    private var art: Bitmap? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        dropLegacyCache()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        val ok = runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, build(CalmAudio.state.value), type) }.isSuccess
        if (!ok) {
            stopSelf()
            return
        }
        scope.launch { CalmAudio.state.collectLatest { apply(it) } }
        scope.launch { CalmAudio.seeks.collect(::seek) }
        // Switching island mode swaps the media session / notification style live.
        scope.launch {
            DynamicIsland.mode.drop(1).collect {
                val s = CalmAudio.state.value
                syncSession(s)
                notifyNow(s)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> CalmAudio.stop()
            ACTION_PAUSE -> CalmAudio.pause()
            ACTION_PLAY -> CalmAudio.play(this)
            ACTION_NEXT -> CalmAudio.next(this)
            ACTION_PREVIOUS -> CalmAudio.previous(this)
        }
        return START_NOT_STICKY
    }

    private suspend fun apply(s: CalmState) {
        if (!s.hasSound || (!s.playing && !s.paused)) {
            shutDown()
            return
        }
        if (s.paused) {
            listOfNotNull(tonePlayer, naturePlayer).forEach { it.pause() }
            scheduleSleep(null)
            publishProgress(playing = false)
            syncSession(s)
            notifyNow(s)
            pausedStopJob?.cancel()
            pausedStopJob = scope.launch {
                delay(PAUSED_TIMEOUT_MS)
                CalmAudio.stop()
            }
            return
        }
        pausedStopJob?.cancel()
        pausedByFocus = false
        requestFocus()
        // Also reload when a previous load was interrupted (sound recorded but no player yet).
        if (s.tone != toneSound || (s.tone != null && tonePlayer == null)) {
            swap(tonePlayer) { tonePlayer = null }
            toneSound = s.tone
            s.tone?.let { tonePlayer = startLayer(it, s.toneVolume) }
        } else {
            tonePlayer?.resume()
            tonePlayer?.setVolume(s.toneVolume)
        }
        if (s.nature != natureSound || (s.nature != null && naturePlayer == null)) {
            swap(naturePlayer) { naturePlayer = null }
            natureSound = s.nature
            s.nature?.let { sound ->
                naturePlayer = startLayer(sound, s.natureVolume)?.also { player ->
                    (player as? NatureLoopPlayer)?.onLoop = { publishProgress(playing = true) }
                }
            }
        } else {
            naturePlayer?.resume()
            naturePlayer?.setVolume(s.natureVolume)
        }
        scheduleSleep(s.sleepEndsAt)
        publishProgress(playing = true)
        syncSession(s)
        notifyNow(s)
    }

    private fun seek(positionMs: Long) {
        val player = naturePlayer ?: return
        player.seekTo(positionMs)
        val s = CalmAudio.state.value
        publishProgress(playing = s.playing)
        syncSession(s)
    }

    /**
     * The timeline for the island, media session and notification (no polling): the sleep timer
     * when one is set (duration = its length, seek = when it stops), else the nature loop.
     */
    private fun publishProgress(playing: Boolean) {
        val s = CalmAudio.state.value
        SleepClock.progress(s, System.currentTimeMillis(), SystemClock.elapsedRealtime())?.let {
            CalmAudio.publishProgress(it)
            return
        }
        val p = naturePlayer
        val duration = p?.durationMs
        val position = p?.positionMs
        CalmAudio.publishProgress(
            if (duration == null || position == null) null
            else TrackProgress(position, duration, SystemClock.elapsedRealtime(), playing),
        )
    }

    private suspend fun startLayer(sound: Soundscape, volume: Float): LayerPlayer? {
        CalmAudio.setLoading(true)
        val player = try {
            when (sound.layer) {
                SoundLayer.TONE -> runCatching { LoopPlayer(tones.load(sound)) }.getOrNull()
                SoundLayer.NATURE -> NatureLoopPlayer.open(applicationContext, sound)
            }
        } finally {
            CalmAudio.setLoading(false)
        } ?: return null
        player.start()
        scope.launch { player.fadeTo(volume) }
        return player
    }

    /** Fades out and releases an old layer without blocking the new one. */
    private fun swap(old: LayerPlayer?, detach: () -> Unit) {
        detach()
        old ?: return
        scope.launch {
            old.fadeTo(0f, 220)
            old.release()
        }
    }

    /** One scheduled wake-up: fade out over the last seconds, then stop. */
    private fun scheduleSleep(endsAt: Long?) {
        if (endsAt == sleepScheduledFor) return
        sleepJob?.cancel()
        sleepScheduledFor = endsAt
        if (endsAt == null) return
        sleepJob = scope.launch {
            val now = System.currentTimeMillis()
            delay(SleepTimer.fadeStartsAt(now, endsAt) - now)
            val fadeMs = (endsAt - System.currentTimeMillis()).coerceIn(500, SleepTimer.FADE_MS)
            listOfNotNull(tonePlayer, naturePlayer).forEach { p -> launch { p.fadeTo(0f, fadeMs) } }
            delay(fadeMs)
            CalmAudio.stop()
        }
    }

    private fun requestFocus() {
        if (focusRequest != null) return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    // A call or alarm takes over for a moment: pause, and resume when it's done.
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (CalmAudio.state.value.playing) {
                        pausedByFocus = true
                        CalmAudio.pause()
                    }
                    // Other media took over for good: pause rather than talk over it.
                    AudioManager.AUDIOFOCUS_LOSS -> {
                        pausedByFocus = false
                        CalmAudio.pause()
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> if (pausedByFocus) {
                        pausedByFocus = false
                        CalmAudio.play(this)
                    }
                }
            }
            .build()
        getSystemService(AudioManager::class.java)?.requestAudioFocus(request)
        focusRequest = request
    }

    private fun shutDown() {
        sleepJob?.cancel()
        sleepJob = null
        pausedStopJob?.cancel()
        sleepScheduledFor = null
        listOfNotNull(tonePlayer, naturePlayer).forEach { runCatching { it.release() } }
        tonePlayer = null
        naturePlayer = null
        toneSound = null
        natureSound = null
        focusRequest?.let { getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(it) }
        focusRequest = null
        CalmAudio.publishProgress(null)
        releaseSession()
        tones.clear()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        releaseSession()
        CalmAudio.publishProgress(null)
        listOfNotNull(tonePlayer, naturePlayer).forEach { runCatching { it.release() } }
        focusRequest?.let { getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(it) }
        scope.cancel()
        super.onDestroy()
    }

    // ---- Media session ---------------------------------------------------------------------

    private fun syncSession(s: CalmState) {
        val live = s.hasSound && (s.playing || s.paused)
        if (DynamicIsland.mode.value != IslandMode.NATIVE || !live) {
            releaseSession()
            return
        }
        val ms = session ?: createSession().also { session = it }
        val progress = CalmAudio.progress.value
        ms.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, s.title)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, s.title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, BRAND)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, "$BRAND · Focus & Calm")
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, "Focus & Calm")
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, progress?.durationMs ?: -1L)
                .apply { brandArt()?.let { putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it); putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, it) } }
                .build(),
        )
        var actions = PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_STOP or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
        if (progress != null) actions = actions or PlaybackStateCompat.ACTION_SEEK_TO
        ms.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(
                    if (s.playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                    progress?.positionMs ?: PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN,
                    if (s.playing) 1f else 0f,
                    progress?.at ?: SystemClock.elapsedRealtime(),
                )
                .build(),
        )
        ms.isActive = true
    }

    private fun createSession(): MediaSessionCompat = MediaSessionCompat(this, "MindPillCalm").also { created ->
        created.setSessionActivity(openCalmIntent())
        created.setCallback(object : MediaSessionCompat.Callback() {
            override fun onPlay() = CalmAudio.play(this@CalmAudioService)
            override fun onPause() = CalmAudio.pause()
            override fun onStop() = CalmAudio.stop()
            override fun onSkipToNext() = CalmAudio.next(this@CalmAudioService)
            override fun onSkipToPrevious() = CalmAudio.previous(this@CalmAudioService)
            override fun onSeekTo(pos: Long) = CalmAudio.seekTo(pos)
        })
    }

    private fun releaseSession() {
        session?.let {
            it.isActive = false
            it.release()
        }
        session = null
    }

    /** MindPill's brain on the app's dark brand colour: artwork for media controls and capsules. */
    private fun brandArt(): Bitmap? = art ?: runCatching {
        val size = 256
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(ContextCompat.getColor(this, R.color.obsidian))
        ContextCompat.getDrawable(this, R.drawable.brain_happy)?.let { d ->
            val inset = size / 8
            d.setBounds(inset, inset, size - inset, size - inset)
            d.draw(canvas)
        }
        bitmap
    }.getOrNull().also { art = it }

    /** Older versions synthesised nature sounds on the device and cached them here. */
    private fun dropLegacyCache() {
        scope.launch(Dispatchers.IO) { runCatching { File(filesDir, "soundscapes").deleteRecursively() } }
    }

    private fun ensureChannel() {
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Focus & Calm audio", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while calm sounds are playing."
                setSound(null, null)
                setShowBadge(false)
            },
        )
    }

    private fun notifyNow(s: CalmState) {
        runCatching { NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, build(s)) }
    }

    private fun openCalmIntent(): PendingIntent = PendingIntent.getActivity(
        this, 21,
        Intent(this, MainActivity::class.java).putExtra(EXTRA_OPEN_CALM, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(code: Int, action: String): PendingIntent = PendingIntent.getService(
        this, code, Intent(this, CalmAudioService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun build(s: CalmState): Notification {
        val until = s.sleepEndsAt?.let { " · stops ${Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(TIME)}" }.orEmpty()
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_brain)
            .setContentTitle(s.title)
            .setContentText(if (s.playing) "Playing offline$until" else "Paused")
            .setSubText(BRAND)
            .setContentIntent(openCalmIntent())
            .setDeleteIntent(action(26, ACTION_STOP))
            .addAction(R.drawable.ic_island_prev, "Previous", action(24, ACTION_PREVIOUS))
            .apply {
                if (s.playing) addAction(R.drawable.ic_island_pause, "Pause", action(23, ACTION_PAUSE))
                else addAction(R.drawable.ic_island_play, "Play", action(27, ACTION_PLAY))
            }
            .addAction(R.drawable.ic_island_next, "Next", action(25, ACTION_NEXT))
            .addAction(R.drawable.ic_island_stop, "Stop", action(22, ACTION_STOP))
            .setOngoing(s.playing)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        // System island mode: a real media notification tied to the media session, which is what
        // system media controls and OEM capsules (Now Bar, HyperIsland, Fluid Cloud, Origin
        // Island) surface, with artwork, a seekable progress bar and the transport controls.
        // Overlay/Off: a plain notification, so no second island appears next to MindPill's.
        val token = session?.sessionToken
        if (token != null) {
            builder.setLargeIcon(brandArt())
            builder.setStyle(MediaStyle().setMediaSession(token).setShowActionsInCompactView(0, 1, 2))
        }
        return builder.build()
    }

    companion object {
        const val EXTRA_OPEN_CALM = "open_calm"
        private const val BRAND = "MindPill"
        private const val ACTION_STOP = "com.mindpill.app.calm.STOP"
        private const val ACTION_PAUSE = "com.mindpill.app.calm.PAUSE"
        private const val ACTION_PLAY = "com.mindpill.app.calm.PLAY"
        private const val ACTION_NEXT = "com.mindpill.app.calm.NEXT"
        private const val ACTION_PREVIOUS = "com.mindpill.app.calm.PREVIOUS"
        private const val CHANNEL_ID = "calm_audio"
        private const val NOTIFICATION_ID = 7_301
        private const val PAUSED_TIMEOUT_MS = 15 * 60_000L
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
    }
}
