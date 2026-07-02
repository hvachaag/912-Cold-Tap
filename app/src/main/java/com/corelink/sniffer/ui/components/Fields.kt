package com.corelink.sniffer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.PopupProperties
import com.corelink.sniffer.decode.CoreLinkProfile
import com.corelink.sniffer.model.RegisterDef
import com.corelink.sniffer.ui.theme.MonoFamily

/**
 * Numeric field that can be fully cleared while editing (ColdTap C2). The
 * transient text may be empty; a valid in-range number commits on every
 * keystroke, and focus loss reverts anything invalid to the last good value.
 */
@Composable
fun NumField(
    label: String,
    value: Int,
    modifier: Modifier = Modifier,
    range: IntRange? = null,
    onCommit: (Int) -> Unit,
) {
    var text by remember { mutableStateOf(value.toString()) }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(value) { if (!editing) text = value.toString() }

    val outOfRange = text.toIntOrNull()?.let { range != null && it !in range } == true
    OutlinedTextField(
        value = text,
        onValueChange = { s ->
            if (s.length <= 6 && s.all { it.isDigit() }) {
                text = s
                s.toIntOrNull()?.let { n -> if (range == null || n in range) onCommit(n) }
            }
        },
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Clip, softWrap = false) },
        singleLine = true,
        isError = outOfRange,
        supportingText = if (outOfRange && range != null) {
            { Text("${range.first} to ${range.last}", maxLines = 1) }
        } else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier.onFocusChanged { f ->
            editing = f.isFocused
            if (!f.isFocused) {
                val n = text.toIntOrNull()
                if (n == null || (range != null && n !in range)) text = value.toString()
            }
        },
    )
}

/**
 * Smart register input (ColdTap C3): digits are taken as a raw Modbus register;
 * letters search the decode profile by name and description and offer an
 * autocomplete list. The resolved point name shows under the field, or
 * "unknown@reg" for numbers outside the profile.
 */
@Composable
fun SmartRegisterField(
    profile: CoreLinkProfile,
    register: Int?,
    label: String = "Reg",
    modifier: Modifier = Modifier,
    onCommit: (Int) -> Unit,
) {
    var text by remember { mutableStateOf(register?.toString() ?: "") }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(register) { if (!editing) text = register?.toString() ?: "" }

    val suggestions = remember(text, editing) {
        if (editing && text.isNotBlank() && text.any { it.isLetter() }) {
            profile.registers.filter {
                it.name.contains(text, true) || it.description.contains(text, true)
            }.take(8)
        } else emptyList()
    }
    val resolvedName = register?.let { profile.lookup(it)?.name ?: "unknown@$it" }

    Box(modifier) {
        OutlinedTextField(
            value = text,
            onValueChange = { s ->
                text = s
                if (s.isNotBlank() && s.all { it.isDigit() }) s.toIntOrNull()?.let(onCommit)
            },
            label = { Text(label, maxLines = 1, overflow = TextOverflow.Clip, softWrap = false) },
            placeholder = { Text("number or name", style = MaterialTheme.typography.bodySmall) },
            singleLine = true,
            supportingText = resolvedName?.let {
                { Text(it, fontFamily = MonoFamily, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            },
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { f ->
                    editing = f.isFocused
                    if (!f.isFocused && text.toIntOrNull() == null) {
                        text = register?.toString() ?: ""
                    }
                },
        )
        DropdownMenu(
            expanded = suggestions.isNotEmpty(),
            onDismissRequest = {},
            properties = PopupProperties(focusable = false),
        ) {
            suggestions.forEach { def -> SuggestionItem(def) { picked ->
                text = picked.register.toString()
                onCommit(picked.register)
            } }
        }
    }
}

@Composable
private fun SuggestionItem(def: RegisterDef, onPick: (RegisterDef) -> Unit) {
    DropdownMenuItem(
        text = {
            Column {
                Text(def.name, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "${def.register}  ${def.description}",
                    fontFamily = MonoFamily,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        onClick = { onPick(def) },
    )
}
