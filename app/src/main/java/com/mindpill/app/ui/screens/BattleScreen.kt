package com.mindpill.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindpill.app.domain.Badge
import com.mindpill.app.domain.ChallengeStatus
import com.mindpill.app.domain.DayResult
import com.mindpill.app.ui.ActiveChallenge
import com.mindpill.app.ui.BattleViewModel
import com.mindpill.app.ui.components.*
import com.mindpill.app.ui.containerViewModel
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.MindMotion
import androidx.compose.animation.core.animateFloatAsState

@Composable
fun BattleScreen(onSettings: () -> Unit) {
    val vm = containerViewModel { BattleViewModel(it) }
    val s by vm.state.collectAsStateWithLifecycle()

    MindScreen("Battle", "Solo discipline challenges, fully offline", onSettings = onSettings) {
        item("streak") {
            MindCard {
                SectionLabel("Daily goal streak")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${s.streak}", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = MindColors.Gold)
                        Text("day streak", style = MaterialTheme.typography.bodyMedium, color = MindColors.TextSecondary)
                    }
                    StatPill("Best", "${s.bestStreak}")
                    Spacer(Modifier.width(8.dp))
                    StatPill("Goal days", "${s.goalDays}")
                }
                Spacer(Modifier.height(16.dp))
                Text("Last 14 days", style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    s.lastDays.forEach { (_, r) ->
                        Box(Modifier.size(16.dp).clip(CircleShape).background(resultColor(r)))
                    }
                }
            }
        }

        if (s.active.isNotEmpty()) {
            item("active-label") { SectionLabel("Active challenges", Modifier.padding(top = 4.dp, start = 4.dp)) }
            items(s.active, key = { "active-${it.run.id}" }) { ActiveChallengeCard(it, onGiveUp = { vm.giveUp(it) }) }
        }

        item("start-label") { SectionLabel("Start a challenge", Modifier.padding(top = 4.dp, start = 4.dp)) }
        items(s.available, key = { "challenge-${it.id}" }) { ch ->
            MindCard(contentPadding = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ch.emoji, style = MaterialTheme.typography.headlineMedium)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(ch.title, style = MaterialTheme.typography.titleMedium)
                        Text(ch.description, style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
                    }
                    Spacer(Modifier.width(8.dp))
                    FilledTonalButton(onClick = { vm.start(ch) }) { Text("Start") }
                }
            }
        }

        if (s.finished.isNotEmpty()) {
            item("results-label") { SectionLabel("Recent results", Modifier.padding(top = 4.dp, start = 4.dp)) }
            item("results") {
            MindCard(contentPadding = 16.dp) {
                s.finished.forEach { a ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(a.challenge.emoji)
                        Spacer(Modifier.width(10.dp))
                        Text(a.challenge.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        val won = a.run.status == ChallengeStatus.COMPLETED
                        Text(if (won) "Won" else "Missed", color = if (won) MindColors.Good else MindColors.Over, style = MaterialTheme.typography.labelLarge)
                        TextButton(onClick = { vm.dismiss(a) }) { Text("Clear") }
                    }
                }
            }
            }
        }

        item("badges-label") { SectionLabel("Milestone badges", Modifier.padding(top = 4.dp, start = 4.dp)) }
        item("badges") {
            MindCard(contentPadding = 16.dp) {
                s.badges.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        row.forEach { BadgeTile(it, Modifier.weight(1f)) }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatPill(label: String, value: String) {
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).background(MindColors.CardHigh).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = MindColors.TextPrimary)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
    }
}

@Composable
private fun ActiveChallengeCard(a: ActiveChallenge, onGiveUp: () -> Unit) {
    MindCard(contentPadding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(a.challenge.emoji, style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(a.challenge.title, style = MaterialTheme.typography.titleMedium)
                Text(a.challenge.description, style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
            }
        }
        Spacer(Modifier.height(12.dp))
        val progress by animateFloatAsState(a.progress.fraction, MindMotion.calm(0.001f), label = "challenge")
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
            color = MindColors.Amber,
            trackColor = MindColors.Track,
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Day ${a.progress.daysDone} of ${a.progress.totalDays} · today ${if (a.progress.todayOnTrack) "on track" else "slipping"}",
                style = MaterialTheme.typography.bodySmall,
                color = if (a.progress.todayOnTrack) MindColors.Good else MindColors.Over,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onGiveUp) { Text("Give up", color = MindColors.TextSecondary) }
        }
    }
}

@Composable
private fun BadgeTile(b: Badge, modifier: Modifier) {
    Column(modifier.alpha(if (b.unlocked) 1f else 0.35f), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(if (b.unlocked) MindColors.AccentContainer else MindColors.CardHigh),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (b.unlocked) b.emoji else "🔒", style = MaterialTheme.typography.titleLarge)
        }
        Spacer(Modifier.height(4.dp))
        Text(b.title, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = MindColors.TextPrimary, maxLines = 2)
    }
}

@Composable
fun resultColor(r: DayResult): Color = when (r) {
    DayResult.SUCCESS -> MindColors.Good
    DayResult.TODAY_ON_TRACK -> MindColors.Good.copy(alpha = 0.55f)
    DayResult.FAILED, DayResult.TODAY_OVER -> MindColors.Over
    DayResult.FUTURE, DayResult.NOT_TRACKED -> MindColors.Track
}
