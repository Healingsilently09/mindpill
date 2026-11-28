@file:OptIn(ExperimentalLayoutApi::class)

package com.mindpill.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindpill.app.audio.CalmAudio
import com.mindpill.app.audio.CalmState
import com.mindpill.app.domain.audio.SleepTimer
import com.mindpill.app.domain.audio.SoundLayer
import com.mindpill.app.domain.audio.Soundscape
import com.mindpill.app.ui.components.*
import com.mindpill.app.ui.theme.MindColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val STOP_TIME = DateTimeFormatter.ofPattern("h:mm a")

/** Focus & Calm: offline tones and nature sounds, mixed in two layers, with a sleep timer. */
@Composable
fun CalmScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val s by CalmAudio.state.collectAsStateWithLifecycle()
    val loading by CalmAudio.loading.collectAsStateWithLifecycle()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Column {
                Text("Focus & Calm", style = MaterialTheme.typography.headlineMedium)
                Text("Offline sounds · no streaming, almost no battery", style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
            }
        }

        NowPlayingCard(s, loading, onPlayPause = { if (s.playing) CalmAudio.pause() else CalmAudio.play(context) })

        MindCard {
            SectionLabel("Sleep timer")
            val options = listOf<Int?>(null) + SleepTimer.OPTIONS_MINUTES
            val selectedMinutes = remember(s.sleepEndsAt) {
                s.sleepEndsAt?.let { ends -> SleepTimer.OPTIONS_MINUTES.minByOrNull { kotlin.math.abs(it * 60_000L - (ends - System.currentTimeMillis())) } }
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                options.forEach { m ->
                    FilterChip(
                        selected = if (m == null) s.sleepEndsAt == null else selectedMinutes == m,
                        onClick = { CalmAudio.setSleepTimer(m) },
                        label = { Text(m?.let { "${it}m" } ?: "Off") },
                    )
                }
            }
            Text(
                s.sleepEndsAt?.let { "Fades out and stops at ${Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(STOP_TIME)}" }
                    ?: "Plays until you stop it",
                style = MaterialTheme.typography.bodySmall,
                color = MindColors.TextSecondary,
            )
        }

        SoundGrid("Tones & brainwaves", Soundscape.tones, s.tone) { CalmAudio.toggle(context, it) }
        SoundGrid("Nature", Soundscape.nature, s.nature) { CalmAudio.toggle(context, it) }

        Text(
            "${Soundscape.DISCLAIMER} Beat sounds (🎧) work best with headphones. Keep the volume comfortable.",
            style = MaterialTheme.typography.bodySmall,
            color = MindColors.TextMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
        )
    }
}

@Composable
private fun NowPlayingCard(s: CalmState, loading: Boolean, onPlayPause: () -> Unit) {
    MindCard {
        SectionLabel("Now playing")
        if (!s.hasSound) {
            Text(
                "Pick a tone and a nature sound below. They play together as two layers.",
                style = MaterialTheme.typography.bodyMedium,
                color = MindColors.TextSecondary,
            )
            return@MindCard
        }
        LayerRow(SoundLayer.TONE, s.tone, s.toneVolume)
        LayerRow(SoundLayer.NATURE, s.nature, s.natureVolume)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onPlayPause, modifier = Modifier.weight(1f).height(48.dp)) {
                Icon(if (s.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null)
                Spacer(Modifier.width(6.dp))
                Text(if (s.playing) "Pause" else "Play")
            }
            if (loading) {
                Spacer(Modifier.width(12.dp))
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MindColors.Accent)
            }
        }
    }
}

@Composable
private fun LayerRow(layer: SoundLayer, sound: Soundscape?, volume: Float) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(sound?.emoji ?: if (layer == SoundLayer.TONE) "🎵" else "🌲", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                sound?.label ?: if (layer == SoundLayer.TONE) "No tone" else "No nature sound",
                style = MaterialTheme.typography.titleSmall,
                color = if (sound != null) MindColors.TextPrimary else MindColors.TextMuted,
            )
            if (sound != null) {
                // Keep the drag local; only the value goes to the mixer (no full recomposition storm).
                var v by remember(sound) { mutableFloatStateOf(volume) }
                Slider(
                    value = v,
                    onValueChange = { v = it; CalmAudio.setVolume(layer, it) },
                    colors = SliderDefaults.colors(thumbColor = MindColors.Amber, activeTrackColor = MindColors.Amber, inactiveTrackColor = MindColors.Track),
                    modifier = Modifier.height(28.dp),
                )
            }
        }
        if (sound != null) {
            IconButton(onClick = { CalmAudio.clear(layer) }) { Icon(Icons.Rounded.Close, "Remove ${sound.label}", tint = MindColors.TextMuted) }
        }
    }
}

@Composable
private fun SoundGrid(title: String, sounds: List<Soundscape>, selected: Soundscape?, onPick: (Soundscape) -> Unit) {
    MindCard {
        SectionLabel(title)
        sounds.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { sound -> SoundTile(sound, sound == selected, Modifier.weight(1f)) { onPick(sound) } }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SoundTile(sound: Soundscape, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier
            .clip(shape)
            .background(if (active) MindColors.AccentContainer else MindColors.CardHigh, shape)
            .border(1.dp, if (active) MindColors.Amber else MindColors.Outline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { selected = active }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(sound.emoji, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                sound.label + if (sound.headphones) " 🎧" else "",
                style = MaterialTheme.typography.labelLarge,
                color = if (active) MindColors.OnAccentContainer else MindColors.TextPrimary,
                maxLines = 2,
            )
            Text(sound.detail, style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary, maxLines = 2)
        }
        if (active) Icon(Icons.Rounded.GraphicEq, "Playing", Modifier.size(18.dp), tint = MindColors.Accent)
    }
}
