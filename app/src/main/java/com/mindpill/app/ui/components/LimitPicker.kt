@file:OptIn(ExperimentalLayoutApi::class)

package com.mindpill.app.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mindpill.app.data.settings.AppSettings
import com.mindpill.app.ui.theme.MindColors

/** Daily swipe limit: −/+ steppers, quick presets, and a custom number input (1–999). */
@Composable
fun DailyLimitPicker(current: Int, parse: (String) -> Int?, onApply: (Int) -> Unit) {
    var input by remember(current) { mutableStateOf(current.toString()) }
    val parsed = parse(input)
    val invalid = input.isNotEmpty() && parsed == null
    val focus = LocalFocusManager.current
    val submit: () -> Unit = {
        if (parsed != null) {
            onApply(parsed)
            focus.clearFocus()
        }
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(onClick = { onApply(current - 1) }, enabled = current > AppSettings.MIN_LIMIT) {
            Icon(Icons.Rounded.Remove, "One fewer reel per day")
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$current", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = MindColors.Gold)
            Text("reels & shorts a day", style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
        }
        FilledTonalIconButton(onClick = { onApply(current + 1) }, enabled = current < AppSettings.MAX_LIMIT) {
            Icon(Icons.Rounded.Add, "One more reel per day")
        }
    }
    Spacer(Modifier.height(12.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        AppSettings.LIMIT_PRESETS.forEach { preset ->
            FilterChip(selected = current == preset, onClick = { onApply(preset) }, label = { Text("$preset") })
        }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = input,
        onValueChange = { input = it.filter(Char::isDigit).take(3) },
        label = { Text("Custom daily limit") },
        singleLine = true,
        isError = invalid,
        supportingText = { Text(if (invalid) "Enter a number from ${AppSettings.MIN_LIMIT} to ${AppSettings.MAX_LIMIT}" else "Any number from ${AppSettings.MIN_LIMIT} to ${AppSettings.MAX_LIMIT}") },
        trailingIcon = {
            TextButton(onClick = submit, enabled = parsed != null && parsed != current) { Text("Set") }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        modifier = Modifier.fillMaxWidth(),
    )
}
