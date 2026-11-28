package com.mindpill.app.audio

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
import android.os.Build
import android.os.IBinder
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The 2-layer mix: one tone + one nature sound, each with its own volume. */
data class CalmState(
    val tone: Soundscape? = null,
    val nature: Soundscape? = null,
    val toneVolume: Float = 0.5f,
    val natureVolume: Float = 0.7f,
    val playing: Boolean = false,
    val sleepEndsAt: Long? = null,
) {
    val hasSound: Boolean get() = tone != null || nature != null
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
        _state.value = next.copy(playing = next.hasSound, sleepEndsAt = if (next.hasSound) next.sleepEndsAt else null)
        if (next.hasSound) startService(context)
    }

    fun clear(layer: SoundLayer) {
        val s = _state.value
        val next = if (layer == SoundLayer.TONE) s.copy(tone = null) else s.copy(nature = null)
        _state.value = next.copy(playing = next.playing && next.hasSound)
    }

    fun setVolume(layer: SoundLayer, volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        _state.value = if (layer == SoundLayer.TONE) _state.value.copy(toneVolume = v) else _state.value.copy(natureVolume = v)
    }

    fun play(context: Context) {
        if (!_state.value.hasSound) return
        _state.value = _state.value.copy(playing = true)
        startService(context)
    }

    fun pause() {
        _state.value = _state.value.copy(playing = false)
    }

    fun stop() {
        _state.value = _state.value.copy(playing = false, sleepEndsAt = null)
    }

    fun setSleepTimer(minutes: Int?) {
        _state.value = _state.value.copy(sleepEndsAt = SleepTimer.endsAt(System.currentTimeMillis(), minutes))
    }

    internal fun setLoading(on: Boolean) {
        _loading.value = on
    }

    private fun startService(context: Context) {
        runCatching { ContextCompat.startForegroundService(context, Intent(context, CalmAudioService::class.java)) }
    }
}

/**
 * Synthesises each sound once. Nature loops are cached to app storage ("pre-baked") so later plays
 * just read a file; tones are tiny and rendered on the fly.
 */
class SoundBank(private val context: Context) {
    private val memory = HashMap<Soundscape, Pcm>()

    suspend fun load(sound: Soundscape): Pcm = memory[sound] ?: withContext(Dispatchers.Default) {
        val pcm = if (sound.layer == SoundLayer.NATURE) readOrBake(sound) else SoundSynth.render(sound)
        pcm.also { memory[sound] = it }
    }

    fun clear() = memory.clear()

    private fun readOrBake(sound: Soundscape): Pcm {
        val file = File(context.filesDir, "soundscapes/${sound.name.lowercase()}_v$VERSION.pcm")
        val expected = SoundSynth.NATURE_RATE * SoundSynth.NATURE_SECONDS
        if (file.length() == expected * 2L) {
            runCatching {
                val shorts = ShortArray(expected)
                ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
                return Pcm(shorts, SoundSynth.NATURE_RATE, 1)
            }
        }
        val pcm = SoundSynth.render(sound)
        runCatching {
            file.parentFile?.mkdirs()
            val bytes = ByteBuffer.allocate(pcm.samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            bytes.asShortBuffer().put(pcm.samples)
            file.writeBytes(bytes.array())
        }
        return pcm
    }

    private companion object {
        const val VERSION = 1
    }
}

/**
 * One seamless loop on a static AudioTrack: the PCM is written once and the system mixer repeats
 * it forever (loop points), so the app does no work while it plays.
 */
class LoopPlayer(pcm: Pcm) {
    private val track: AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
        )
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

    var volume: Float = 0f
        private set

    init {
        track.write(pcm.samples, 0, pcm.samples.size)
        track.setLoopPoints(0, pcm.frames, -1)
    }

    fun start() {
        setVolume(0f)
        track.play()
    }

    fun setVolume(v: Float) {
        volume = v
        track.setVolume(v)
    }

    /** A short stepped fade (a few dozen volume changes, then it stops). */
    suspend fun fadeTo(target: Float, durationMs: Long = 320) {
        val steps = 12
        val from = volume
        for (i in 1..steps) {
            setVolume(from + (target - from) * i / steps)
            delay(durationMs / steps)
        }
    }

    fun release() {
        runCatching { track.stop() }
        track.release()
    }
}

/** Plays the current mix while it is playing; otherwise it does not exist. */
class CalmAudioService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var bank: SoundBank
    private var tonePlayer: LoopPlayer? = null
    private var toneSound: Soundscape? = null
    private var naturePlayer: LoopPlayer? = null
    private var natureSound: Soundscape? = null
    private var focusRequest: AudioFocusRequest? = null
    private var sleepJob: Job? = null
    private var sleepScheduledFor: Long? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        bank = SoundBank(applicationContext)
        ensureChannel()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        val ok = runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, build(CalmAudio.state.value), type) }.isSuccess
        if (!ok) {
            stopSelf()
            return
        }
        scope.launch { CalmAudio.state.collectLatest { apply(it) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) CalmAudio.stop()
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
        runCatching { NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, build(s)) }
    }

    private suspend fun startLayer(sound: Soundscape, volume: Float): LoopPlayer? {
        CalmAudio.setLoading(true)
        val pcm = try {
            bank.load(sound)
        } finally {
            CalmAudio.setLoading(false)
        }
        val player = runCatching { LoopPlayer(pcm) }.getOrNull() ?: return null
        player.start()
        scope.launch { player.fadeTo(volume) }
        return player
    }

    /** Fades out and releases an old layer without blocking the new one. */
    private fun swap(old: LoopPlayer?, detach: () -> Unit) {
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
        bank.clear()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        listOfNotNull(tonePlayer, naturePlayer).forEach { runCatching { it.release() } }
        focusRequest?.let { getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(it) }
        scope.cancel()
        super.onDestroy()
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
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_brain)
            .setContentTitle(mix)
            .setContentText("Playing offline$until")
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
    }

    companion object {
        const val EXTRA_OPEN_CALM = "open_calm"
        private const val ACTION_STOP = "com.mindpill.app.calm.STOP"
        private const val CHANNEL_ID = "calm_audio"
        private const val NOTIFICATION_ID = 7_301
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
    }
}
