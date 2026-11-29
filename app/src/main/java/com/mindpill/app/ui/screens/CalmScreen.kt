@file:OptIn(ExperimentalLayoutApi::class)

package com.mindpill.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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

/** Focus & Calm: offline tones and real nature recordings, mixed in two layers, with a sleep timer. */
@Composable
fun CalmScreen(onSettings: () -> Unit) {
    val context = LocalContext.current
    val s by CalmAudio.state.collectAsStateWithLifecycle()
    val loading by CalmAudio.loading.collectAsStateWithLifecycle()
    val pick: (Soundscape) -> Unit = { CalmAudio.toggle(context, it) }

    MindScreen("Focus & Calm", "Offline sounds · no streaming, almost no battery", onSettings = onSettings) {
        item("now") {
            NowPlayingCard(s, loading, onPlayPause = { if (s.playing) CalmAudio.pause() else CalmAudio.play(context) })
        }
        item("sleep") { SleepTimerCard(s) }
        soundGrid("tones", "Tones & brainwaves", Soundscape.tones, s.tone, pick)
        soundGrid("nature", "Nature · real field recordings", Soundscape.nature, s.nature, pick)
        item("disclaimer") {
            Text(
                "${Soundscape.DISCLAIMER} Beat sounds (headphones icon) work best with headphones. Keep the volume comfortable.",
                style = MaterialTheme.typography.bodySmall,
                color = MindColors.TextMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun SleepTimerCard(s: CalmState) {
    MindCard {
        SectionLabel("Sleep timer")
        val options = listOf<Int?>(null) + SleepTimer.OPTIONS_MINUTES
        // The chosen length (the timer's own duration, not an estimate from the time left).
        val selectedMinutes = s.sleepDurationMs?.let { (it / 60_000L).toInt() }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { m ->
                FilterChip(
                    selected = selectedMinutes == m,
                    onClick = { CalmAudio.setSleepTimer(m) },
                    label = { Text(m?.let { "${it}m" } ?: "Off") },
                )
            }
        }
        Text(
            when {
                s.sleepEndsAt != null -> "Fades out and stops at ${Instant.ofEpochMilli(s.sleepEndsAt).atZone(ZoneId.systemDefault()).format(STOP_TIME)}"
                s.sleepLeftMs != null -> "${(s.sleepLeftMs + 59_999) / 60_000} min left · counts down while playing"
                else -> "Plays until you stop it"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MindColors.TextSecondary,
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

/** A section label and two-column rows of equal-height tiles; each row is its own lazy item. */
private fun LazyListScope.soundGrid(
    key: String,
    title: String,
    sounds: List<Soundscape>,
    selected: Soundscape?,
    onPick: (Soundscape) -> Unit,
) {
    item("$key-label") { SectionLabel(title, Modifier.padding(top = 6.dp, start = 4.dp)) }
    val rows = sounds.chunked(2)
    items(rows.size, key = { "$key-row-$it" }) { i ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            rows[i].forEach { sound -> SoundTile(sound, sound == selected, Modifier.weight(1f)) { onPick(sound) } }
            if (rows[i].size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

private val TileShape = RoundedCornerShape(18.dp)

/** Fixed-height tile: emoji, one-line name (headphones badge inline) and one-line detail. */
@Composable
private fun SoundTile(sound: Soundscape, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = MindColors
    val surface = if (active) {
        Modifier.background(p.AccentContainer, TileShape).border(1.dp, p.Amber, TileShape)
    } else {
        Modifier.glass(TileShape)
    }
    Row(
        modifier
            .height(TileHeight)
            .then(surface)
            .clip(TileShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { selected = active }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(sound.emoji, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    sound.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (active) p.OnAccentContainer else p.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (sound.headphones) {
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Rounded.Headphones, "Best with headphones", Modifier.size(14.dp), tint = p.Accent)
                }
            }
            Text(
                sound.detail,
                style = MaterialTheme.typography.bodySmall,
                color = p.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (active) {
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Rounded.GraphicEq, "Playing", Modifier.size(18.dp), tint = p.Accent)
        }
    }
}

private val TileHeight = 64.dp
