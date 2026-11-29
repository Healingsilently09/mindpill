package com.mindpill.app.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Build
import android.os.IBinder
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
import kotlinx.coroutines.flow.MutableStateFlow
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
    val sleepEndsAt: Long? = null,
    /** True after Pause (sounds kept, ready to resume); false after Stop or before playing. */
    val paused: Boolean = false,
) {
    val hasSound: Boolean get() = tone != null || nature != null

    /** "Rain + 432 Hz" style name of the current mix. */
    val title: String get() = listOfNotNull(nature?.label, tone?.label).joinToString(" + ").ifEmpty { "Focus & Calm" }
    val emoji: String get() = nature?.emoji ?: tone?.emoji ?: "🎧"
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
        set(next.copy(playing = next.hasSound, paused = false, sleepEndsAt = if (next.hasSound) next.sleepEndsAt else null))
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
        set(_state.value.copy(playing = false, paused = false, sleepEndsAt = null))
    }

    fun setSleepTimer(minutes: Int?) {
        set(_state.value.copy(sleepEndsAt = SleepTimer.endsAt(System.currentTimeMillis(), minutes)))
    }

    private var prefs: SharedPreferences? = null

    /** Every change goes through here; the chosen mix and volumes are saved (playback isn't resumed). */
    private fun set(next: CalmState) {
        val before = _state.value
        _state.value = next
        // Volumes ride along with the next sound or play/pause change (a slider drag is many updates).
        if (next.tone != before.tone || next.nature != before.nature || next.playing != before.playing) {
            prefs?.edit()
                ?.putString(KEY_TONE, next.tone?.name)
                ?.putString(KEY_NATURE, next.nature?.name)
                ?.putFloat(KEY_TONE_VOLUME, next.toneVolume)
                ?.putFloat(KEY_NATURE_VOLUME, next.natureVolume)
                ?.apply()
        }
    }

    /**
     * Brings back the last mix (sounds and volumes) after the app was closed or killed; it waits
     * silently until you press Play. Called once from Application.onCreate.
     */
    fun restore(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also { prefs = it }
        fun sound(key: String, layer: SoundLayer) =
            p.getString(key, null)?.let { runCatching { Soundscape.valueOf(it) }.getOrNull() }?.takeIf { it.layer == layer }
        val d = CalmState()
        _state.value = d.copy(
            tone = sound(KEY_TONE, SoundLayer.TONE),
            nature = sound(KEY_NATURE, SoundLayer.NATURE),
            toneVolume = p.getFloat(KEY_TONE_VOLUME, d.toneVolume).coerceIn(0f, 1f),
            natureVolume = p.getFloat(KEY_NATURE_VOLUME, d.natureVolume).coerceIn(0f, 1f),
        )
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
    fun release()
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

/** Plays the current mix while it is playing; otherwise it does not exist. */
class CalmAudioService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tones = ToneBank()
    private var tonePlayer: LayerPlayer? = null
    private var toneSound: Soundscape? = null
    private var naturePlayer: LayerPlayer? = null
    private var natureSound: Soundscape? = null
    private var focusRequest: AudioFocusRequest? = null
    private var sleepJob: Job? = null
    private var session: MediaSessionCompat? = null
    private var sleepScheduledFor: Long? = null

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
        // Switching island mode while playing swaps the media session / notification style live.
        scope.launch {
            DynamicIsland.mode.drop(1).collect {
                val s = CalmAudio.state.value
                if (s.playing) {
                    syncSession(s)
                    runCatching { NotificationManagerCompat.from(this@CalmAudioService).notify(NOTIFICATION_ID, build(s)) }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> CalmAudio.stop()
            ACTION_PAUSE -> CalmAudio.pause()
        }
        return START_NOT_STICKY
    }

    private suspend fun apply(s: CalmState) {
        if (!s.playing || !s.hasSound) {
            shutDown()
            return
        }
        requestFocus()
        // Also reload when a previous load was interrupted (sound recorded but no player yet).
        if (s.tone != toneSound || (s.tone != null && tonePlayer == null)) {
            swap(tonePlayer) { tonePlayer = null }
            toneSound = s.tone
            s.tone?.let { tonePlayer = startLayer(it, s.toneVolume) }
        } else {
            tonePlayer?.setVolume(s.toneVolume)
        }
        if (s.nature != natureSound || (s.nature != null && naturePlayer == null)) {
            swap(naturePlayer) { naturePlayer = null }
            natureSound = s.nature
            s.nature?.let { naturePlayer = startLayer(it, s.natureVolume) }
        } else {
            naturePlayer?.setVolume(s.natureVolume)
        }
        scheduleSleep(s.sleepEndsAt)
        syncSession(s)
        runCatching { NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, build(s)) }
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
                // A call, alarm or other media takes over: pause rather than talk over it.
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) CalmAudio.pause()
            }
            .build()
        getSystemService(AudioManager::class.java)?.requestAudioFocus(request)
        focusRequest = request
    }

    private fun shutDown() {
        sleepJob?.cancel()
        sleepJob = null
        sleepScheduledFor = null
        listOfNotNull(tonePlayer, naturePlayer).forEach { runCatching { it.release() } }
        tonePlayer = null
        naturePlayer = null
        toneSound = null
        natureSound = null
        focusRequest?.let { getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(it) }
        focusRequest = null
        releaseSession()
        tones.clear()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        releaseSession()
        listOfNotNull(tonePlayer, naturePlayer).forEach { runCatching { it.release() } }
        focusRequest?.let { getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(it) }
        scope.cancel()
        super.onDestroy()
    }

    /**
     * A media session exists only in Native island mode and only while playing: title, state and
     * Play/Pause/Stop for the lock screen, the system media player and OEM islands.
     */
    private fun syncSession(s: CalmState) {
        if (DynamicIsland.mode.value != IslandMode.NATIVE || !s.playing) {
            releaseSession()
            return
        }
        val ms = session ?: MediaSessionCompat(this, "MindPillCalm").also { created ->
            created.setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = CalmAudio.play(this@CalmAudioService)
                override fun onPause() = CalmAudio.pause()
                override fun onStop() = CalmAudio.stop()
            })
            session = created
        }
        ms.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, s.title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "MindPill · Focus & Calm")
                .build(),
        )
        ms.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_STOP)
                .setState(PlaybackStateCompat.STATE_PLAYING, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build(),
        )
        ms.isActive = true
    }

    private fun releaseSession() {
        session?.let {
            it.isActive = false
            it.release()
        }
        session = null
    }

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

    private fun build(s: CalmState): Notification {
        val mix = listOfNotNull(s.tone?.label, s.nature?.label).joinToString(" + ").ifEmpty { "Focus & Calm" }
        val until = s.sleepEndsAt?.let { " · stops ${Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(TIME)}" }.orEmpty()
        val open = PendingIntent.getActivity(
            this, 21,
            Intent(this, MainActivity::class.java).putExtra(EXTRA_OPEN_CALM, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 22, Intent(this, CalmAudioService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pause = PendingIntent.getService(
            this, 23, Intent(this, CalmAudioService::class.java).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_brain)
            .setContentTitle(mix)
            .setContentText("Playing offline$until")
            .setContentIntent(open)
            .addAction(R.drawable.ic_island_pause, "Pause", pause)
            .addAction(R.drawable.ic_island_stop, "Stop", stop)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        // Native island mode: a real media notification tied to the media session, which is what
        // system media controls and OEM islands (Now Bar, HyperIsland, Fluid Cloud) surface.
        // Overlay/Off: a plain notification, so no second island appears next to MindPill's.
        val token = session?.sessionToken
        if (token != null) {
            builder.setStyle(MediaStyle().setMediaSession(token).setShowActionsInCompactView(0, 1))
        }
        return builder.build()
    }

    companion object {
        const val EXTRA_OPEN_CALM = "open_calm"
        private const val ACTION_STOP = "com.mindpill.app.calm.STOP"
        private const val ACTION_PAUSE = "com.mindpill.app.calm.PAUSE"
        private const val CHANNEL_ID = "calm_audio"
        private const val NOTIFICATION_ID = 7_301
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
    }
}
