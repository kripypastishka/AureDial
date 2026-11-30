package dev.auredial.app

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import android.view.HapticFeedbackConstants
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.auredial.domain.t9Matches
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun DialPage(initial: String, isDefault: Boolean, revision: Int, back: () -> Unit, onDial: (String) -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var number by rememberSaveable { mutableStateOf(initial.toDialInput()) }
    var contacts by remember { mutableStateOf(emptyList<PhoneRow>()) }
    var saveNumber by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(revision) {
        contacts = withContext(Dispatchers.IO) {
            runCatching { readPeople(context, false) }.getOrDefault(emptyList())
        }
    }
    val matches = remember(contacts, number) {
        if (number.length < 2) emptyList() else contacts.asSequence()
            .filter { t9Matches(number, it.name, it.number) }.take(3).toList()
    }
    val header: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                PageTop(stringResource(R.string.dial), back, closeLabel = stringResource(R.string.close_keypad))
            }
            AureIconButton(R.drawable.aure_person_add, stringResource(R.string.save_contact),
                onClick = { saveNumber = true }, enabled = number.any(Char::isDigit))
        }
        if (!isDefault) {
            Text(stringResource(R.string.dial_note), Modifier.fillMaxWidth(),
                color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
    val input: @Composable () -> Unit = {
        OutlinedTextField(
            value = number, onValueChange = { number = it.toDialInput() }, singleLine = true,
            shape = AureShapes.large, label = { Text(stringResource(R.string.phone_number)) },
            textStyle = MaterialTheme.typography.titleLarge.copy(
                fontSize = 28.sp, letterSpacing = 0.5.sp, textAlign = TextAlign.Center,
            ),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = scheme.surface, unfocusedContainerColor = scheme.surface,
            ),
            trailingIcon = {
                AureIconButton(
                    R.drawable.aure_erase, stringResource(R.string.delete_digit), { number = number.dropLast(1) },
                    modifier = Modifier.padding(end = 6.dp), enabled = number.isNotEmpty(), onLongClick = { number = "" },
                )
            },
        )
    }
    val call: @Composable () -> Unit = {
        AureAction(
            stringResource(if (isDefault) R.string.make_call else R.string.open_dialer),
            onClick = { onDial(number) }, modifier = Modifier.fillMaxWidth(), icon = R.drawable.aure_answer,
            enabled = number.isNotBlank() && number != "+", color = scheme.primary, ink = scheme.onPrimary,
        )
    }
    if (saveNumber) {
        AureSheet(onDismiss = { saveNumber = false }) { SaveNumberOptions(number) { saveNumber = false } }
    }
    val select: (PhoneRow) -> Unit = { number = it.number.toDialInput() }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val twoColumns = maxWidth >= 520.dp && maxWidth > maxHeight
        val shortKeys = maxHeight < 620.dp
        val keys: @Composable () -> Unit = {
            DigitGrid(
                letters = stringResource(R.string.keypad_letters).split('|'),
                shortKeys = shortKeys, inlineHints = twoColumns,
                onZeroHold = { if (number.isEmpty()) number = "+" },
            ) { number = (number + it).toDialInput() }
        }
        if (twoColumns) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(
                    Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    header()
                    input()
                    if (matches.isNotEmpty()) AureCard {
                        for (row in matches) {
                            AureOption(row.name ?: row.number, R.drawable.aure_person,
                                subtitle = row.number.takeIf { row.name != null }, onClick = { select(row) })
                        }
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.BottomCenter) { keys() }
                    call()
                }
            }
        } else {
            Column(
                Modifier.widthIn(max = 470.dp).fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // The call action stays reachable even when the system keyboard or large type reduces the viewport.
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val bodyHeight = maxHeight
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = bodyHeight),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        header()
                        Spacer(Modifier.weight(1f))
                        DialSuggestions(matches, select)
                        input()
                        keys()
                    }
                }
                call()
            }
        }
    }
}

@Composable
private fun DialSuggestions(matches: List<PhoneRow>, select: (PhoneRow) -> Unit) {
    val typography = MaterialTheme.typography
    val scheme = MaterialTheme.colorScheme
    val rowHeight = with(LocalDensity.current) {
        (typography.titleMedium.lineHeight.toDp() + typography.bodySmall.lineHeight.toDp() + 12.dp)
            .coerceAtLeast(48.dp)
    }
    // A constant-height rail keeps every digit in the same place as matches appear and disappear.
    BoxWithConstraints(Modifier.fillMaxWidth().height(rowHeight)) {
        val itemWidth = if (matches.size == 1) maxWidth else (maxWidth * 0.72f).coerceAtMost(240.dp)
        val scroll = rememberScrollState()
        LaunchedEffect(matches) { scroll.scrollTo(0) }
        Row(Modifier.horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in matches) {
                Column(
                    Modifier.width(itemWidth).fillMaxHeight().clip(AureShapes.medium)
                        .background(scheme.secondaryContainer).pressable { select(row) }
                        .padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(row.name ?: row.number, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = typography.titleMedium, color = scheme.onSecondaryContainer)
                    if (row.name != null) Text(row.number, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = typography.bodySmall, color = scheme.onSecondaryContainer)
                }
            }
        }
    }
}

@Composable
internal fun DigitGrid(
    letters: List<String>? = null,
    shortKeys: Boolean = false,
    inlineHints: Boolean = false,
    onZeroHold: (() -> Unit)? = null,
    onDigit: (Char) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val view = LocalView.current
    val compact = letters == null
    val digitStyle = if (compact || shortKeys) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall
    val hintStyle = MaterialTheme.typography.labelSmall
    val keyHeight = with(LocalDensity.current) {
        val lines = digitStyle.lineHeight.toDp() + if (inlineHints || compact) 0.dp else hintStyle.lineHeight.toDp()
        (lines + 8.dp).coerceAtLeast(if (compact || shortKeys) 48.dp else 63.dp)
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compact || shortKeys) 5.dp else 8.dp)) {
        listOf("123", "456", "789", "*0#").forEach { digits ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                digits.forEach { digit ->
                    val hint = letters?.getOrNull(digit - '2') ?: "+".takeIf { digit == '0' && onZeroHold != null }
                    val key = Modifier.weight(1f).clip(CircleShape)
                        .background(if (compact) scheme.surfaceContainer else scheme.surface)
                        .pressable(onLongClick = onZeroHold.takeIf { digit == '0' }, onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            onDigit(digit)
                        })
                        .heightIn(min = keyHeight).padding(vertical = 4.dp)
                    val label: @Composable () -> Unit = {
                        Text(digit.toString(), style = digitStyle, color = scheme.onSurface, maxLines = 1)
                        if (hint != null) {
                            Text(hint, Modifier.clearAndSetSemantics {}, style = hintStyle,
                                letterSpacing = 0.9.sp, color = scheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                    if (inlineHints) {
                        Row(key, verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)) { label() }
                    } else {
                        Column(key, horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) { label() }
                    }
                }
            }
        }
    }
}

private fun String.toDialInput(): String = buildString {
    for (character in this@toDialInput) {
        if (length == 40) break
        val digit = Character.digit(character, 10)
        when {
            digit >= 0 -> append(digit)
            character == '+' && isEmpty() -> append(character)
            character in "*#" -> append(character)
            character in ",;" && isNotEmpty() -> append(character)
        }
    }
}
