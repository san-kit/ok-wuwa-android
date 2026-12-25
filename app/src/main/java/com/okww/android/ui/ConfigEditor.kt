package com.okww.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.okww.android.engine.ConfigType
import com.okww.android.engine.ValueKind
import com.okww.android.engine.displayString
import com.okww.android.engine.valueKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * Editor for a dynamic config map (task config or global config).
 * [onSet] sends one value and returns an error message or null; [onReset] resets all values.
 */
@Composable
fun ConfigEditor(
    config: JsonObject,
    defaults: JsonObject,
    descriptions: JsonObject,
    types: Map<String, ConfigType>,
    onSet: suspend (key: String, value: JsonElement) -> String?,
    onReset: (suspend () -> String?)? = null,
) {
    val errors = remember { mutableStateMapOf<String, String>() }
    val scope = rememberCoroutineScope()
    val messenger = LocalMessenger.current
    val allKeys = (config.keys + defaults.keys).distinct()
        .filter { !it.startsWith("_") && types[it]?.type != "hidden" }
    // ok-script sub_configs: a controlled key is shown right below its parent, only for the matching parent value
    val controlled = types.values.flatMap { t -> t.subConfigs.values.flatten() }.toSet()
    val keys = mutableListOf<Pair<String, Int>>()
    fun addWithSubs(key: String, depth: Int, seen: MutableSet<String>) {
        if (!seen.add(key)) return
        keys += key to depth
        val subs = types[key]?.subConfigs?.takeIf { it.isNotEmpty() } ?: return
        val v = (config[key] ?: defaults[key]) as? JsonPrimitive
        val current = v?.let { p -> if (!p.isString && p.booleanOrNull != null) p.booleanOrNull.toString() else p.contentOrNull }
        for (sub in subs[current].orEmpty()) if (sub in allKeys) addWithSubs(sub, depth + 1, seen)
    }
    val seen = mutableSetOf<String>()
    for (k in allKeys) if (k !in controlled) addWithSubs(k, 0, seen)

    val send: suspend (String, JsonElement) -> Unit = { key, value ->
        val err = onSet(key, value)
        if (err != null) errors[key] = err else errors.remove(key)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (keys.isEmpty()) {
            Text("No options", style = MaterialTheme.typography.bodySmall)
        }
        keys.forEach { (key, depth) ->
            val value = config[key] ?: defaults[key]
            val kind = (defaults[key] ?: config[key]).valueKind()
            val type = types[key]
            val desc = descriptions[key]?.displayString()?.takeIf { it.isNotBlank() && it != "–" }
            Box(Modifier.padding(start = (14 * depth).dp)) {
                ConfigField(key, value, kind, type, desc, errors[key]) { v -> scope.launch { send(key, v) } }
            }
        }
        if (onReset != null) {
            var confirm by remember { mutableStateOf(false) }
            TextButton(onClick = { confirm = true }) {
                Icon(Icons.Filled.RestartAlt, null)
                Text("  Reset to defaults")
            }
            if (confirm) AlertDialog(
                onDismissRequest = { confirm = false },
                title = { Text("Reset to defaults?") },
                text = { Text("All options of this task will be restored to their default values.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirm = false
                        scope.launch {
                            val err = onReset()
                            errors.clear()
                            messenger(err ?: "Options reset")
                        }
                    }) { Text("Reset") }
                },
                dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConfigField(
    key: String,
    value: JsonElement?,
    kind: ValueKind,
    type: ConfigType?,
    description: String?,
    error: String?,
    onChange: (JsonElement) -> Unit,
) {
    val supporting = error ?: description
    val isError = error != null
    when {
        kind == ValueKind.Bool -> {
            val checked = (value as? JsonPrimitive)?.booleanOrNull ?: false
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(key, style = MaterialTheme.typography.bodyMedium)
                    SupportingText(supporting, isError)
                }
                Switch(checked = checked, onCheckedChange = { onChange(JsonPrimitive(it)) })
            }
        }

        type?.type == "drop_down" && type.options.isNotEmpty() -> {
            val current = (value as? JsonPrimitive)?.contentOrNull.orEmpty()
            Dropdown(key, current, type.options, supporting, isError) { onChange(JsonPrimitive(it)) }
        }

        kind == ValueKind.StringList || type?.type == "multi_selection" -> {
            val selected = (value as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            if (type?.type == "multi_selection" && type.options.isNotEmpty()) {
                Column {
                    Text(key, style = MaterialTheme.typography.bodyMedium)
                    SupportingText(supporting, isError)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        type.options.forEach { opt ->
                            val on = opt in selected
                            FilterChip(
                                selected = on,
                                onClick = {
                                    val next = if (on) selected - opt else type.options.filter { it in selected || it == opt }
                                    onChange(JsonArray(next.map(::JsonPrimitive)))
                                },
                                label = { Text(opt) },
                                leadingIcon = if (on) {
                                    { Icon(Icons.Filled.Check, null) }
                                } else null,
                            )
                        }
                    }
                }
            } else {
                DebouncedTextField(
                    remote = selected.joinToString(", "),
                    label = key,
                    supporting = supporting ?: "Comma-separated",
                    isError = isError,
                    singleLine = false,
                ) { text ->
                    onChange(JsonArray(text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map(::JsonPrimitive)))
                    null
                }
            }
        }

        kind == ValueKind.Int || kind == ValueKind.Double -> {
            val isInt = kind == ValueKind.Int
            val remote = (value as? JsonPrimitive)?.contentOrNull.orEmpty()
            val range = listOfNotNull(type?.min?.let { "min ${fmt(it)}" }, type?.max?.let { "max ${fmt(it)}" })
                .joinToString(", ")
            DebouncedTextField(
                remote = remote,
                label = key,
                supporting = supporting ?: range.ifEmpty { null },
                isError = isError,
                keyboardType = if (isInt) KeyboardType.Number else KeyboardType.Decimal,
            ) { text ->
                val num = text.trim().toDoubleOrNull() ?: return@DebouncedTextField "Not a number"
                if (isInt && text.trim().toLongOrNull() == null) return@DebouncedTextField "Must be a whole number"
                type?.min?.let { if (num < it) return@DebouncedTextField "Minimum is ${fmt(it)}" }
                type?.max?.let { if (num > it) return@DebouncedTextField "Maximum is ${fmt(it)}" }
                onChange(if (isInt) JsonPrimitive(text.trim().toLong()) else JsonPrimitive(num))
                null
            }
        }

        else -> {
            val remote = (value as? JsonPrimitive)?.contentOrNull ?: value?.displayString().orEmpty()
            DebouncedTextField(
                remote = remote,
                label = key,
                supporting = supporting,
                isError = isError,
                singleLine = type?.type != "text_edit",
                minLines = if (type?.type == "text_edit") 3 else 1,
            ) { text ->
                onChange(JsonPrimitive(text))
                null
            }
        }
    }
}

private fun fmt(d: Double): String = if (d == Math.floor(d) && !d.isInfinite()) d.toLong().toString() else d.toString()

@Composable
private fun SupportingText(text: String?, isError: Boolean) {
    if (text.isNullOrBlank()) return
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * Text field that keeps local edits and calls [onCommit] ~600 ms after the user stops typing.
 * [onCommit] returns a local validation error (not sent) or null. Remote updates are applied
 * while the field is not being edited.
 */
@Composable
private fun DebouncedTextField(
    remote: String,
    label: String,
    supporting: String?,
    isError: Boolean,
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    minLines: Int = 1,
    onCommit: (String) -> String?,
) {
    var text by remember { mutableStateOf(remote) }
    var focused by remember { mutableStateOf(false) }
    var dirty by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(remote, focused) { if (!focused && !dirty) text = remote }
    LaunchedEffect(text, dirty) {
        if (!dirty) return@LaunchedEffect
        delay(600)
        localError = onCommit(text)
        dirty = false
    }

    OutlinedTextField(
        value = text,
        onValueChange = { text = it; dirty = true },
        label = { Text(label) },
        supportingText = (localError ?: supporting)?.let { { Text(it) } },
        isError = isError || localError != null,
        singleLine = singleLine,
        minLines = minLines,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
    )
}

@Composable
internal fun Dropdown(
    label: String,
    current: String,
    options: List<String>,
    supporting: String?,
    isError: Boolean,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(
            value = current,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            supportingText = supporting?.let { { Text(it) } },
            isError = isError,
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Box(
            Modifier
                .matchParentSize()
                .padding(top = 8.dp)
                .clickable { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(opt) },
                    onClick = { open = false; if (opt != current) onSelect(opt) },
                    leadingIcon = if (opt == current) {
                        { Icon(Icons.Filled.Check, null) }
                    } else null,
                )
            }
        }
    }
}
