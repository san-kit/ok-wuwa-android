package com.okww.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.okww.android.App
import com.okww.android.engine.LogLine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LevelFilter(val label: String, val min: Int) { All("All", 0), Warn("Warnings+", 2), Error("Errors", 3) }

private fun levelRank(level: String) = when (level.uppercase()) {
    "DEBUG" -> 0
    "INFO" -> 1
    "WARN", "WARNING" -> 2
    "ERROR", "CRITICAL", "FATAL" -> 3
    else -> 1
}

private fun levelColor(level: String, default: Color): Color = when (levelRank(level)) {
    0 -> Color(0xFF8A8A86)
    2 -> StatusColors.Paused
    3 -> StatusColors.Error
    else -> default
}

private val timeFormat = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue() = SimpleDateFormat("HH:mm:ss", Locale.US)
}

private fun LogLine.format(): String =
    "${timeFormat.get()!!.format(Date(time))} ${level.padEnd(5)} [$tag] $message"

@Composable
fun LogsScreen(app: App) {
    val context = LocalContext.current
    val logs by app.client.logs.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(LevelFilter.All) }
    var autoScroll by rememberSaveable { mutableStateOf(true) }
    // ok-script log page: "Filter logs..." (case-insensitive, whole records) and Pause/Resume of the live view
    var query by rememberSaveable { mutableStateOf("") }
    var paused by rememberSaveable { mutableStateOf(false) }
    var frozen by remember { mutableStateOf<List<LogLine>?>(null) }
    val source = if (paused) frozen ?: logs else logs
    val shown = remember(source, filter, query) {
        val q = query.trim()
        source.filter {
            levelRank(it.level) >= filter.min &&
                (q.isEmpty() || it.message.contains(q, ignoreCase = true) || it.tag.contains(q, ignoreCase = true))
        }
    }
    val listState = rememberLazyListState()
    val messenger = LocalMessenger.current

    // Dragging the list pauses auto-scroll; the toggle re-enables it.
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) autoScroll = false }
    }
    LaunchedEffect(shown.size, autoScroll) {
        if (autoScroll && shown.isNotEmpty()) listState.scrollToItem(shown.lastIndex)
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LevelFilter.entries.forEach { f ->
                FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Filter logs...") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, "Clear filter") }
                },
                textStyle = MaterialTheme.typography.bodySmall,
                modifier = Modifier.width(240.dp).padding(vertical = 4.dp),
            )
            Spacer(Modifier.width(8.dp))
            IconToggleButton(checked = paused, onCheckedChange = {
                paused = it
                frozen = if (it) logs else null
            }) {
                Icon(
                    if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                    contentDescription = if (paused) "Resume" else "Pause",
                    tint = if (paused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconToggleButton(checked = autoScroll, onCheckedChange = { autoScroll = it }) {
                Icon(
                    Icons.Filled.VerticalAlignBottom,
                    contentDescription = "Auto-scroll",
                    tint = if (autoScroll) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = {
                copyToClipboard(context, shown.joinToString("\n") { it.format() })
                messenger("Copied ${shown.size} lines")
            }) { Icon(Icons.Filled.ContentCopy, "Copy all") }
            IconButton(onClick = { shareText(context, shown.joinToString("\n") { it.format() }) }) {
                Icon(Icons.Filled.Share, "Share")
            }
            IconButton(onClick = { app.client.clearLogs() }) { Icon(Icons.Filled.DeleteSweep, "Clear") }
        }
        HorizontalDivider()
        if (shown.isEmpty()) {
            Text(
                "No log lines yet",
                modifier = Modifier.padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val defaultColor = MaterialTheme.colorScheme.onSurface
        val dim = MaterialTheme.colorScheme.onSurfaceVariant
        SelectionContainer(Modifier.weight(1f)) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(shown, key = { it.seq }) { line ->
                    val color = levelColor(line.level, defaultColor)
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = dim)) { append(timeFormat.get()!!.format(Date(line.time))) }
                            append(" ")
                            withStyle(SpanStyle(color = color)) { append(line.level.take(1)) }
                            withStyle(SpanStyle(color = dim)) { append(" ${line.tag}: ") }
                            withStyle(SpanStyle(color = color)) { append(line.message) }
                        },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(vertical = 1.dp),
                    )
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("OK-WUWA logs", text))
}

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, "Share logs").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
