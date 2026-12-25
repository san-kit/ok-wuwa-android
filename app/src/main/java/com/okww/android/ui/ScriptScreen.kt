package com.okww.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.automirrored.filled.TextSnippet
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.okww.android.App
import com.okww.android.engine.ConnectionStatus
import com.okww.android.engine.EngineException
import com.okww.engine.script.ScriptSource
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

private data class ScriptEntry(
    val file: String, val taskId: String, val name: String, val description: String, val error: String?, val errorLine: Int,
)

private data class Snippet(val category: String, val title: String, val code: String)

private fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull

private enum class LoopMode(val label: String, val wire: String) {
    None("No loop", "none"), Times("Loop x times", "times"), Infinite("Loop infinitely", "infinite")
}

/** Inserts [code] at the cursor on its own line, indented like the current line. */
private fun insertSnippet(v: TextFieldValue, code: String): TextFieldValue {
    val text = v.text
    val start = v.selection.min.coerceIn(0, text.length)
    val end = v.selection.max.coerceIn(0, text.length)
    val lineStart = text.lastIndexOf('\n', start - 1) + 1
    val lineEnd = text.indexOf('\n', end).let { if (it < 0) text.length else it }
    val indent = text.substring(lineStart).takeWhile { it == ' ' || it == '\t' }
    val before = text.substring(lineStart, start)
    val after = text.substring(end, lineEnd)
    val body = code.lines().mapIndexed { i, l -> if (i == 0 || l.isEmpty()) l else indent + l }.joinToString("\n")
    var insert = if (before.isBlank()) body else "\n" + indent + body
    if (after.isNotBlank()) insert += "\n" + indent
    val newText = text.substring(0, start) + insert + text.substring(end)
    return TextFieldValue(newText, TextRange(start + insert.length))
}

private fun fileNameFor(name: String): String =
    name.trim().lowercase().replace(Regex("\\s+"), "_").replace(Regex("[^\\p{L}\\p{N}_-]"), "").ifEmpty { "task" }

/** Port of ok-script's Script page (EditTaskTab): custom JavaScript tasks with editor, snippets and Record. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScriptScreen(app: App) {
    val client = app.client
    val status by client.status.collectAsStateWithLifecycle()
    val state by client.state.collectAsStateWithLifecycle()
    val st = state
    if (status != ConnectionStatus.Connected || st == null) {
        NotConnected(status)
        return
    }
    val scope = rememberCoroutineScope()
    val messenger = LocalMessenger.current

    var scripts by remember { mutableStateOf<List<ScriptEntry>>(emptyList()) }
    var dir by remember { mutableStateOf("") }
    var snippets by remember { mutableStateOf<List<Snippet>>(emptyList()) }
    var categories by remember { mutableStateOf<List<String>>(emptyList()) }
    var guide by remember { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf(TextFieldValue("")) }
    var saved by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var recording by remember { mutableStateOf(false) }
    var loopMode by rememberSaveable { mutableStateOf(LoopMode.None) }
    var loopTimes by rememberSaveable { mutableStateOf("3") }
    var busy by remember { mutableStateOf(false) }

    var showCreate by remember { mutableStateOf(false) }
    var showCopy by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }
    var showSnippets by rememberSaveable { mutableStateOf(false) }
    var showRecordStart by remember { mutableStateOf(false) }
    var recorded by remember { mutableStateOf<String?>(null) }
    var pendingSelect by remember { mutableStateOf<String?>(null) }

    val current = scripts.firstOrNull { it.file == selected }
    val dirty = saved != null && editor.text != saved
    val running = current != null && st.currentTask == current.taskId

    suspend fun refresh() {
        try {
            val d = client.request("scripts.list").jsonObject
            dir = d.s("dir").orEmpty()
            scripts = d["scripts"]?.jsonArray?.map {
                val o = it.jsonObject
                ScriptEntry(
                    o.s("file").orEmpty(), o.s("taskId").orEmpty(), o.s("name").orEmpty(), o.s("description").orEmpty(),
                    o.s("error"), (o["errorLine"] as? JsonPrimitive)?.intOrNull ?: 0,
                )
            }.orEmpty()
        } catch (e: EngineException) {
            messenger(e.message ?: "Cannot list scripts")
        }
    }

    suspend fun load(file: String) {
        try {
            val src = client.request("scripts.get", buildJsonObject { put("file", file) }).jsonObject.s("source").orEmpty()
            selected = file
            editor = TextFieldValue(src)
            saved = src
            error = scripts.firstOrNull { it.file == file }?.error
        } catch (e: EngineException) {
            messenger(e.message ?: "Cannot open $file")
        }
    }

    /** Saves the editor; returns the task id, or null (error shown). */
    suspend fun save(file: String, source: String, create: Boolean = false): String? {
        return try {
            val d = client.request("scripts.save", buildJsonObject {
                put("file", file); put("source", source); if (create) put("create", true)
            }, 20_000).jsonObject
            val err = d.s("error")
            if (err != null) {
                error = err
                messenger("Not saved: $err")
                null
            } else {
                error = null
                refresh()
                d.s("taskId")
            }
        } catch (e: EngineException) {
            messenger(e.message ?: "Save failed")
            null
        }
    }

    LaunchedEffect(Unit) {
        refresh()
        try {
            val t = client.request("scripts.templates").jsonObject
            categories = t["categories"]?.jsonArray?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            snippets = t["templates"]?.jsonArray?.map {
                val o = it.jsonObject
                Snippet(o.s("category") ?: "Other", o.s("title").orEmpty(), o.s("code").orEmpty())
            }.orEmpty()
            guide = t.s("guide").orEmpty()
            recording = client.request("scripts.record.status").jsonObject.s("recording") == "true"
        } catch (_: EngineException) {
        }
        selected?.let { f -> if (saved == null) load(f) }
    }

    // scripts added/removed/renamed elsewhere (engine restart, files copied into the folder + reload)
    val customTasks = st.oneTimeTasks.filter { it.group == ScriptSource.GROUP }.map { it.id + "\u0000" + it.name }
    LaunchedEffect(customTasks) { refresh() }

    fun select(file: String) {
        if (file == selected) return
        if (dirty) pendingSelect = file else scope.launch { load(file) }
    }

    @Composable
    fun ScriptList(modifier: Modifier) {
        SectionCard("Scripts", modifier) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = { showCreate = true }) {
                    Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Create New Task")
                }
                FilledTonalButton(onClick = { showCopy = true }, enabled = scripts.isNotEmpty()) {
                    Icon(Icons.Filled.ContentCopy, null); Spacer(Modifier.width(6.dp)); Text("Copy Task")
                }
                OutlinedButton(onClick = { showGuide = true }) {
                    Icon(Icons.AutoMirrored.Filled.HelpOutline, null); Spacer(Modifier.width(6.dp)); Text("Guide")
                }
            }
            if (scripts.isEmpty()) {
                Text(
                    "No custom tasks yet. Create one: it is a JavaScript file in $dir and shows up under Custom Tasks on the Tasks page.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            scripts.forEach { s ->
                val isSel = s.file == selected
                val isRunning = st.currentTask == s.taskId
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSel) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth().selectable(selected = isSel, onClick = { select(s.file) }),
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Code, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                s.file,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (isRunning) TaskStatusChip("Running")
                        if (s.error != null) {
                            Spacer(Modifier.width(6.dp))
                            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.errorContainer) {
                                Text(
                                    if (s.errorLine > 0) "Error L${s.errorLine}" else "Error",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun Editor(modifier: Modifier) {
        val c = current
        if (c == null || saved == null) {
            SectionCard(null, modifier) {
                Text(
                    "Select a script to edit it, or create a new task.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return
        }
        SectionCard(c.name + if (dirty) " •" else "", modifier) {
            Text(c.file + "  ·  " + c.taskId, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalButton(enabled = !busy && !running, onClick = {
                    scope.launch {
                        busy = true
                        val id = save(c.file, editor.text)
                        if (id != null) {
                            saved = editor.text
                            messenger("Saved")
                        }
                        busy = false
                    }
                }) { Icon(Icons.Filled.Save, null); Spacer(Modifier.width(6.dp)); Text("Save") }
                if (running) {
                    Button(
                        onClick = { scope.launch { client.stopTask()?.let(messenger) } },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) { Icon(Icons.Filled.Stop, null); Spacer(Modifier.width(6.dp)); Text("Stop") }
                } else {
                    Button(enabled = !busy, onClick = {
                        scope.launch {
                            busy = true
                            val text = editor.text
                            val id = if (text != saved || c.error != null) save(c.file, text) else c.taskId
                            if (id != null) {
                                saved = text
                                client.startTask(id)?.let(messenger) ?: messenger("Started ${c.name}")
                            }
                            busy = false
                        }
                    }) { Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Run") }
                }
                if (recording) {
                    Button(
                        onClick = {
                            scope.launch {
                                try {
                                    val d = client.request("scripts.record.stop", buildJsonObject {
                                        put("loop", loopMode.wire); put("times", loopTimes.toIntOrNull()?.coerceAtLeast(1) ?: 1)
                                    }, 20_000).jsonObject
                                    recording = false
                                    recorded = d.s("code").orEmpty()
                                } catch (e: EngineException) {
                                    recording = false
                                    messenger(e.message ?: "Recording failed")
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) { Icon(Icons.Filled.Stop, null); Spacer(Modifier.width(6.dp)); Text("Stop Recording") }
                } else {
                    OutlinedButton(enabled = !running, onClick = { showRecordStart = true }) {
                        Icon(Icons.Filled.FiberManualRecord, null, tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(6.dp)); Text("Record")
                    }
                }
                OutlinedButton(onClick = { showSnippets = !showSnippets }) {
                    Icon(Icons.AutoMirrored.Filled.TextSnippet, null); Spacer(Modifier.width(6.dp)); Text(if (showSnippets) "Hide Snippets" else "Snippets")
                }
                OutlinedButton(enabled = !running, onClick = { showDelete = true }) {
                    Icon(Icons.Filled.Delete, null); Spacer(Modifier.width(6.dp)); Text("Delete")
                }
            }
            if (recording) {
                Text(
                    "Recording (${loopMode.label}${if (loopMode == LoopMode.Times) " ×$loopTimes" else ""}): switch to the game and play. " +
                        "Only touches while the game is in front are recorded. Come back and tap Stop Recording.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            error?.let {
                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }
            AnimatedVisibility(showSnippets) {
                SnippetPanel(categories, snippets) { code -> editor = insertSnippet(editor, code) }
            }
            OutlinedTextField(
                value = editor,
                onValueChange = { editor = it },
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp),
                minLines = 14,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Text),
                modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp),
            )
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 840.dp) {
            Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.width(320.dp).verticalScroll(rememberScrollState())) { ScriptList(Modifier) }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Editor(Modifier) }
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ScriptList(Modifier)
                Editor(Modifier)
            }
        }
    }

    // ------------------------------------------------------------------ dialogs

    if (showCreate) {
        NewScriptDialog(
            title = "Create New Task",
            sources = null,
            onDismiss = { showCreate = false },
        ) { name, file, description, _ ->
            scope.launch {
                val f = try {
                    ScriptSource.validateFileName(file)
                } catch (e: IllegalArgumentException) {
                    messenger(e.message ?: "Invalid file name"); return@launch
                }
                if (save(f, ScriptSource.newTaskTemplate(name, description), create = true) != null) {
                    showCreate = false
                    load(f)
                    messenger("Task created successfully")
                }
            }
        }
    }

    if (showCopy) {
        NewScriptDialog(
            title = "Copy Task",
            sources = scripts,
            initialSource = current,
            onDismiss = { showCopy = false },
        ) { name, file, _, source ->
            val src = source ?: return@NewScriptDialog
            scope.launch {
                val f = try {
                    ScriptSource.validateFileName(file)
                } catch (e: IllegalArgumentException) {
                    messenger(e.message ?: "Invalid file name"); return@launch
                }
                try {
                    val text = client.request("scripts.get", buildJsonObject { put("file", src.file) }).jsonObject.s("source").orEmpty()
                    if (save(f, ScriptSource.withName(text, name), create = true) != null) {
                        showCopy = false
                        load(f)
                        messenger("Task copied")
                    }
                } catch (e: EngineException) {
                    messenger(e.message ?: "Copy failed")
                }
            }
        }
    }

    if (showDelete && current != null) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text("Delete Task") },
            text = { Text("Are you sure you want to delete task\n${current.name} (${current.file})?") },
            confirmButton = {
                TextButton(onClick = {
                    showDelete = false
                    scope.launch {
                        when (val err = client.tryRequest("scripts.delete", buildJsonObject { put("file", current.file) })) {
                            null -> {
                                selected = null; saved = null; error = null; editor = TextFieldValue("")
                                refresh()
                                messenger("Task deleted successfully")
                            }
                            else -> messenger(err)
                        }
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel") } },
        )
    }

    if (showGuide) {
        AlertDialog(
            onDismissRequest = { showGuide = false },
            title = { Text("Guide") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(guide.ifEmpty { "Loading…" }, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { showGuide = false }) { Text("Close") } },
        )
    }

    if (showRecordStart) {
        AlertDialog(
            onDismissRequest = { showRecordStart = false },
            title = { Text("Record") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Records your taps and swipes while the game is in front. When you stop, the recording replaces the body of run().",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    LoopMode.entries.forEach { m ->
                        Row(
                            Modifier.fillMaxWidth().selectable(selected = loopMode == m, onClick = { loopMode = m }),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = loopMode == m, onClick = { loopMode = m })
                            Text(m.label)
                        }
                    }
                    if (loopMode == LoopMode.Times) {
                        OutlinedTextField(
                            value = loopTimes,
                            onValueChange = { v -> loopTimes = v.filter { it.isDigit() }.take(5) },
                            label = { Text("Loop count") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showRecordStart = false
                    scope.launch {
                        try {
                            client.request("scripts.record.start", timeoutMs = 15_000)
                            recording = true
                            messenger("Recording: switch to the game and play")
                        } catch (e: EngineException) {
                            messenger(e.message ?: "Cannot start recording")
                        }
                    }
                }) { Text("Start") }
            },
            dismissButton = { TextButton(onClick = { showRecordStart = false }) { Text("Cancel") } },
        )
    }

    recorded?.let { code ->
        AlertDialog(
            onDismissRequest = { recorded = null },
            title = { Text("Record") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Record will override the current script logic. Continue?")
                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                        Text(
                            code,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(8.dp).fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val text = ScriptSource.replaceRunBody(editor.text, code)
                    editor = TextFieldValue(text, TextRange(text.length))
                    recorded = null
                    messenger("Recorded code inserted; Save to keep it")
                }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { recorded = null }) { Text("Cancel") } },
        )
    }

    pendingSelect?.let { file ->
        AlertDialog(
            onDismissRequest = { pendingSelect = null },
            title = { Text("Unsaved changes") },
            text = { Text("Discard the changes to ${current?.file ?: "the current script"}?") },
            confirmButton = {
                TextButton(onClick = {
                    pendingSelect = null
                    scope.launch { load(file) }
                }) { Text("Discard", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingSelect = null }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SnippetPanel(categories: List<String>, snippets: List<Snippet>, onInsert: (String) -> Unit) {
    val cats = categories.ifEmpty { snippets.map { it.category }.distinct() }
    var cat by rememberSaveable { mutableStateOf(cats.firstOrNull() ?: "") }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                cats.forEach { c -> FilterChip(selected = c == cat, onClick = { cat = c }, label = { Text(c) }) }
            }
            Text("Tap a snippet to insert it at the cursor", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                snippets.filter { it.category == cat }.forEach { s ->
                    AssistChip(onClick = { onInsert(s.code) }, label = { Text(s.title) })
                }
            }
        }
    }
}

/** Create (sources == null) or Copy Task dialog: task name, file name, description / source script. */
@Composable
private fun NewScriptDialog(
    title: String,
    sources: List<ScriptEntry>?,
    initialSource: ScriptEntry? = null,
    onDismiss: () -> Unit,
    onConfirm: (name: String, file: String, description: String, source: ScriptEntry?) -> Unit,
) {
    var source by remember { mutableStateOf(initialSource ?: sources?.firstOrNull()) }
    var name by remember { mutableStateOf(source?.let { "${it.name} Copy" } ?: "") }
    var file by remember { mutableStateOf(source?.let { fileNameFor(it.file.removeSuffix(".js") + "_copy") } ?: "") }
    var fileEdited by remember { mutableStateOf(false) }
    var description by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (sources != null) {
                    val label = { s: ScriptEntry -> "${s.name} (${s.file})" }
                    Dropdown("Copy from", source?.let(label) ?: "", sources.map(label), null, false) { l ->
                        source = sources.firstOrNull { label(it) == l }
                        source?.let {
                            name = "${it.name} Copy"
                            if (!fileEdited) file = fileNameFor(it.file.removeSuffix(".js") + "_copy")
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { v ->
                        name = v
                        if (!fileEdited) file = fileNameFor(v)
                    },
                    label = { Text("Task Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = file,
                    onValueChange = { file = it; fileEdited = true },
                    label = { Text("File Name") },
                    suffix = { Text(".js") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (sources == null) {
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("Description") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && file.isNotBlank() && (sources == null || source != null),
                onClick = { onConfirm(name.trim(), file.trim().removeSuffix(".js") + ".js", description.trim(), source) },
            ) { Text(if (sources == null) "Create" else "Copy") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
