package com.mindpill.app.ui.components

import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.IconButton
import androidx.compose.material3.Button
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Check
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mindpill.app.domain.PinAttempts
import com.mindpill.app.domain.PinHasher
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.MindMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DialogShape = RoundedCornerShape(28.dp)

/** Wrong-PIN attempts survive the dialog closing, so cancelling doesn't reset the lockout. */
private val sharedAttempts = PinAttempts()

/**
 * Asks for the Settings & Lock secret; [onVerified] runs only for the right one. A PIN gets the
 * keypad (finish with ✓; an old 4-digit PIN also finishes by itself), a password gets the keyboard.
 */
@Composable
fun PinVerifyDialog(title: String, pinHash: String, onVerified: () -> Unit, onCancel: () -> Unit) {
    val kind = remember(pinHash) { PinHasher.kindOfHash(pinHash) }
    val legacyFour = remember(pinHash) { PinHasher.isLegacyFourDigit(pinHash) }
    var entered by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val shake = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val locked = sharedAttempts.isLocked(now)

    // Live lockout countdown.
    LaunchedEffect(locked) {
        while (sharedAttempts.isLocked(System.currentTimeMillis())) {
            now = System.currentTimeMillis()
            delay(500)
        }
        now = System.currentTimeMillis()
    }

    // An old fixed 4-digit PIN needs no ✓: check as soon as 4 digits are in.
    LaunchedEffect(entered) {
        if (legacyFour && kind == PinHasher.Kind.PIN && entered.length == 4) submitted = entered
    }

    LaunchedEffect(submitted) {
        val attempt = submitted ?: return@LaunchedEffect
        checking = true
        // PBKDF2 is deliberately slow: keep it off the main thread so the UI stays fluid.
        val ok = withContext(Dispatchers.Default) { PinHasher.verify(attempt, pinHash) }
        checking = false
        submitted = null
        if (ok) {
            sharedAttempts.registerSuccess()
            onVerified()
        } else {
            sharedAttempts.registerFailure(System.currentTimeMillis())
            now = System.currentTimeMillis()
            error = if (kind == PinHasher.Kind.PIN) "That PIN isn't right" else "That password isn't right"
            entered = ""
            scope.launch { shake.snapTo(0f); shake.animateTo(0f, spring(dampingRatio = 0.18f, stiffness = Spring.StiffnessMedium), initialVelocity = 2400f) }
        }
    }

    val subtitle = when {
        sharedAttempts.isLocked(now) -> "Too many tries. Breathe, then try again in ${(sharedAttempts.remainingLockMs(now) + 999) / 1000}s"
        checking -> "Checking…"
        error != null -> error!!
        kind == PinHasher.Kind.PASSWORD -> "Enter your password"
        else -> "Enter your PIN"
    }
    PinDialogFrame(title = title, subtitle = subtitle, subtitleIsError = error != null || locked, onCancel = onCancel) {
        SecretInput(
            kind = kind,
            value = entered,
            onValue = { error = null; entered = it },
            enabled = !checking && !sharedAttempts.isLocked(now),
            submitLabel = "Unlock",
            onSubmit = { if (entered.length >= PinHasher.MIN_LENGTH) submitted = entered },
            shake = { shake.value },
        )
    }
}

/**
 * Two-step creation (enter, then confirm) of a 4-16 digit PIN or a 4-16 character password
 * (letters and digits). [onSet] receives the salted hash, never the secret.
 */
@Composable
fun PinSetupDialog(onSet: (String) -> Unit, onCancel: () -> Unit) {
    var kind by remember { mutableStateOf(PinHasher.Kind.PIN) }
    var first by remember { mutableStateOf<String?>(null) }
    var entered by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val shake = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    fun submit() {
        val secret = entered
        val valid = if (kind == PinHasher.Kind.PIN) PinHasher.isValidNumericPin(secret) else PinHasher.isValidPin(secret)
        if (!valid) {
            error = if (kind == PinHasher.Kind.PIN) "Use ${PinHasher.MIN_LENGTH}-${PinHasher.MAX_LENGTH} digits" else "Use ${PinHasher.MIN_LENGTH}-${PinHasher.MAX_LENGTH} letters or digits"
            return
        }
        val chosen = first
        when {
            chosen == null -> {
                first = secret
                entered = ""
                error = null
            }
            chosen == secret -> {
                saving = true
                scope.launch {
                    val hash = withContext(Dispatchers.Default) { PinHasher.hash(secret) }
                    onSet(hash)
                }
            }
            else -> {
                first = null
                entered = ""
                error = "Those didn't match. Start again"
                scope.launch { shake.snapTo(0f); shake.animateTo(0f, spring(dampingRatio = 0.18f, stiffness = Spring.StiffnessMedium), initialVelocity = 2400f) }
            }
        }
    }

    val noun = if (kind == PinHasher.Kind.PIN) "PIN" else "password"
    val subtitle = when {
        saving -> "Saving…"
        error != null -> error!!
        first == null && kind == PinHasher.Kind.PIN -> "Choose a PIN of ${PinHasher.MIN_LENGTH}-${PinHasher.MAX_LENGTH} digits"
        first == null -> "Choose a password of ${PinHasher.MIN_LENGTH}-${PinHasher.MAX_LENGTH} letters or digits"
        else -> "Enter the $noun once more to confirm"
    }
    PinDialogFrame(title = "Settings & Lock PIN", subtitle = subtitle, subtitleIsError = error != null, onCancel = onCancel) {
        SecretInput(
            kind = kind,
            value = entered,
            onValue = { error = null; entered = it },
            enabled = !saving,
            submitLabel = if (first == null) "Next" else "Save",
            onSubmit = ::submit,
            shake = { shake.value },
        )
        if (first == null && !saving) {
            TextButton(onClick = {
                kind = if (kind == PinHasher.Kind.PIN) PinHasher.Kind.PASSWORD else PinHasher.Kind.PIN
                entered = ""
                error = null
            }) { Text(if (kind == PinHasher.Kind.PIN) "Use a password instead" else "Use a numeric PIN instead") }
        }
    }
}

/** The keypad for a PIN (dots, digits, ✓ to finish) or a masked text field for a password. */
@Composable
private fun SecretInput(
    kind: PinHasher.Kind,
    value: String,
    onValue: (String) -> Unit,
    enabled: Boolean,
    submitLabel: String,
    onSubmit: () -> Unit,
    shake: () -> Float,
) {
    if (kind == PinHasher.Kind.PIN) {
        PinDots(value.length, Modifier.graphicsLayer { translationX = shake() })
        Spacer(Modifier.height(20.dp))
        PinKeypad(
            enabled = enabled,
            canSubmit = value.length >= PinHasher.MIN_LENGTH,
            onDigit = { if (value.length < PinHasher.MAX_LENGTH) onValue(value + it) },
            onBackspace = { onValue(value.dropLast(1)) },
            onSubmit = onSubmit,
        )
    } else {
        var visible by remember { mutableStateOf(false) }
        OutlinedTextField(
            value = value,
            onValueChange = { typed -> onValue(typed.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }.take(PinHasher.MAX_LENGTH)) },
            enabled = enabled,
            singleLine = true,
            label = { Text("Password") },
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { if (value.length >= PinHasher.MIN_LENGTH) onSubmit() }),
            trailingIcon = {
                IconButton(onClick = { visible = !visible }) {
                    Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (visible) "Hide" else "Show")
                }
            },
            modifier = Modifier.fillMaxWidth().graphicsLayer { translationX = shake() },
        )
        Spacer(Modifier.height(12.dp))
        Button(onClick = onSubmit, enabled = enabled && value.length >= PinHasher.MIN_LENGTH, modifier = Modifier.fillMaxWidth()) {
            Text(submitLabel)
        }
    }
}

@Composable
private fun PinDialogFrame(
    title: String,
    subtitle: String,
    subtitleIsError: Boolean,
    onCancel: () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(dismissOnClickOutside = false)) {
        GlassDialogContent {
            Surface(shape = DialogShape, color = Color.Transparent, modifier = Modifier.glass(DialogShape, strong = true, elevation = 24.dp)) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = MindColors.Accent)
                    Spacer(Modifier.height(8.dp))
                    Text(title, style = MaterialTheme.typography.titleLarge, color = MindColors.TextPrimary, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(6.dp))
                    val subtitleColor by animateColorAsState(
                        if (subtitleIsError) MindColors.Over else MindColors.TextSecondary, MindMotion.quick(), label = "subtitle",
                    )
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = subtitleColor, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(20.dp))
                    content()
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onCancel) { Text("Cancel") }
                }
            }
        }
    }
}

@Composable
private fun PinDots(filled: Int, modifier: Modifier = Modifier) {
    // At least 4 places; more appear as a longer PIN is typed (up to 16).
    val slots = filled.coerceAtLeast(PinHasher.MIN_LENGTH)
    Row(modifier.semantics { contentDescription = "$filled digits entered" }, horizontalArrangement = Arrangement.spacedBy(if (slots > 8) 6.dp else 14.dp)) {
        repeat(slots) { i ->
            val on = i < filled
            val fill by animateColorAsState(if (on) MindColors.Amber else Color.Transparent, MindMotion.quick(), label = "dot")
            Box(
                Modifier
                    .size(if (slots > 8) 10.dp else 16.dp)
                    .clip(CircleShape)
                    .background(fill)
                    .border(1.5.dp, if (on) MindColors.Amber else MindColors.OutlineStrong, CircleShape),
            )
        }
    }
}

@Composable
private fun PinKeypad(enabled: Boolean, canSubmit: Boolean, onDigit: (String) -> Unit, onBackspace: () -> Unit, onSubmit: () -> Unit) {
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("ok", "0", "<"))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                row.forEach { key ->
                    when (key) {
                        "ok" -> PinKey(enabled && canSubmit, "Done", onClick = onSubmit) {
                            Icon(Icons.Rounded.Check, contentDescription = null, tint = MindColors.Accent)
                        }
                        "<" -> PinKey(enabled, "Delete", onClick = onBackspace) {
                            Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = null, tint = MindColors.TextSecondary)
                        }
                        else -> PinKey(enabled, key, onClick = { onDigit(key) }) {
                            Text(key, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Medium, color = MindColors.TextPrimary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PinKey(enabled: Boolean, label: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(64.dp)
            .fluidPress(interaction)
            .glass(CircleShape, elevation = 2.dp)
            .clickable(interactionSource = interaction, indication = ripple(), enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label }
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f },
        contentAlignment = Alignment.Center,
    ) { content() }
}
