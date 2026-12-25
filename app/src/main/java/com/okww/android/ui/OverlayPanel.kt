package com.okww.android.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.okww.android.engine.ConnectionStatus
import com.okww.android.engine.EngineState
import com.okww.android.engine.TaskInfo
import com.okww.android.engine.displayString
import kotlinx.serialization.json.JsonObject

enum class OverlayPage(val label: String) { Tasks("Tasks"), Triggers("Triggers") }

/** Everything the floating panel shows. */
@Immutable
data class OverlayUi(
    val status: ConnectionStatus = ConnectionStatus.Idle,
    val state: EngineState? = null,
    val info: Map<String, JsonObject> = emptyMap(),
    /** The panel paused the engine when it opened (and resumes it when it closes). */
    val autoPaused: Boolean = false,
    /** The panel paused the engine when it opened, and the user chose to keep it paused after closing. */
    val keptPaused: Boolean = false,
)

class OverlayActions(
    val onClose: () -> Unit,
    val onPauseButton: () -> Unit,
    /** "Stay paused after closing" switch (only shown when the panel paused the engine). */
    val onKeepPaused: (Boolean) -> Unit,
    val onStopCurrent: () -> Unit,
    val onStart: (TaskInfo) -> Unit,
    /** Stop the running task or cancel a queued one. */
    val onStopTask: (TaskInfo) -> Unit,
    val onTrigger: (TaskInfo, Boolean) -> Unit,
    val onOpenApp: () -> Unit,
    val onHide: () -> Unit,
)

/** Panel surface color: near-opaque graphite, so the busy game underneath never hurts legibility. */
private val PanelColor = Color(0xF5121213)
private val PanelEdge = Color.White.copy(alpha = 0.08f)

object OverlayDimens {
    /** Transparent margin around the panel inside its window, room for the shadow. */
    val ShadowPad = 12.dp
    /** Top strip of the panel that drags it around. */
    val DragStrip = 60.dp
    val NarrowWidth = 304.dp
    val WideWidth = 620.dp
    val WideLeft = 268.dp
    val MaxWideHeight = 440.dp
}

/**
 * The floating control panel (always dark: it sits on top of the game). Wide screens (the game's landscape) get two
 * panes: status and controls on the left, the task and trigger lists on the right.
 */
@Composable
fun OverlayPanel(
    ui: OverlayUi,
    page: OverlayPage,
    onPage: (OverlayPage) -> Unit,
    actions: OverlayActions,
    wide: Boolean,
    maxHeight: Dp,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = PanelColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, PanelEdge),
        shadowElevation = 10.dp,
        modifier = Modifier.padding(OverlayDimens.ShadowPad),
    ) {
        if (wide) {
            Row(Modifier.width(OverlayDimens.WideWidth).height(minOf(maxHeight, OverlayDimens.MaxWideHeight))) {
                Column(Modifier.width(OverlayDimens.WideLeft).fillMaxHeight().padding(16.dp)) {
                    PanelHeader(ui, actions)
                    Spacer(Modifier.height(14.dp))
                    NowSection(ui, actions)
                    Spacer(Modifier.weight(1f))
                    PanelFooter(actions)
                }
                VerticalDivider(color = PanelEdge)
                Column(Modifier.weight(1f).fillMaxHeight().padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)) {
                    Segments(page, onPage)
                    Spacer(Modifier.height(8.dp))
                    PanelList(ui, page, actions, Modifier.weight(1f))
                }
            }
        } else {
            Column(Modifier.width(OverlayDimens.NarrowWidth).heightIn(max = maxHeight).padding(14.dp)) {
                PanelHeader(ui, actions)
                Spacer(Modifier.height(12.dp))
                NowSection(ui, actions)
                Spacer(Modifier.height(12.dp))
                Segments(page, onPage)
                Spacer(Modifier.height(6.dp))
                PanelList(ui, page, actions, Modifier.weight(1f, fill = false))
                HorizontalDivider(Modifier.padding(vertical = 6.dp), color = PanelEdge)
                PanelFooter(actions)
            }
        }
    }
}

private fun statusLine(ui: OverlayUi): String {
    val st = ui.state
    return when {
        ui.status != ConnectionStatus.Connected -> "Disconnected"
        ui.autoPaused -> "Paused while open"
        st?.paused == true -> "Paused"
        st?.currentTask != null -> "Running"
        else -> "Idle"
    }
}

@Composable
private fun PanelHeader(ui: OverlayUi, actions: OverlayActions) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(44.dp)) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(Color.White.copy(alpha = 0.06f)), contentAlignment = Alignment.Center) {
            StatusDot(if (ui.autoPaused) StatusColors.Paused else engineColor(ui.status, ui.state), 10)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("OK-WUWA", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(statusLine(ui), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = actions.onClose) { Icon(Icons.Rounded.Close, "Close", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** The running task (or the engine's paused/idle state) and its controls. */
@Composable
private fun NowSection(ui: OverlayUi, actions: OverlayActions) {
    val st = ui.state
    val connected = ui.status == ConnectionStatus.Connected
    val current = st?.task(st.currentTask)
    val paused = st?.paused == true
    if (!connected) {
        Callout(Icons.Rounded.LinkOff, "Not connected to the engine. Open the app to start it.")
        return
    }
    if (current == null && !paused) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 2.dp)) {
            val triggersOn = st?.triggerTasks?.count { it.enabled } ?: 0
            Fact(Icons.Outlined.SportsEsports, if (st?.game?.inFront == true) "Game in front" else "Game not in front")
            Fact(Icons.Rounded.Bolt, if (triggersOn == 0) "No triggers on" else "$triggersOn trigger${if (triggersOn == 1) "" else "s"} on")
            Text(
                "Pick a task to start it; the panel gets out of the way.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        return
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color.White.copy(alpha = 0.05f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, PanelEdge),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (current != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TaskIconTile(current, size = 38.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(current.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val log = ui.info[current.id]?.get("Log")?.displayString()?.takeIf { it.isNotBlank() && it != "–" }
                        Text(
                            log ?: if (paused) "Paused" else "Running",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                Text("The engine is paused", style = MaterialTheme.typography.titleSmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (current != null) AppButton("Stop", actions.onStopCurrent, Modifier.weight(1f), ButtonStyle.Danger, Icons.Rounded.Stop)
                if (paused) AppButton("Resume", actions.onPauseButton, Modifier.weight(1f), ButtonStyle.Filled, Icons.Rounded.PlayArrow)
                else AppButton("Pause", actions.onPauseButton, Modifier.weight(1f), ButtonStyle.Outlined, Icons.Rounded.Pause)
            }
            if (ui.autoPaused || ui.keptPaused) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(indication = ripple(), interactionSource = null) { actions.onKeepPaused(!ui.keptPaused) }
                        .padding(start = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.PushPin, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Stay paused after closing", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Switch(
                        checked = ui.keptPaused,
                        onCheckedChange = actions.onKeepPaused,
                        colors = SwitchDefaults.colors(checkedThumbColor = PanelColor),
                        modifier = Modifier.scale(0.8f),
                    )
                }
            }
        }
    }
}

@Composable
private fun Fact(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Callout(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.05f)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Two-way segmented control with a sliding thumb. */
@Composable
private fun Segments(page: OverlayPage, onPage: (OverlayPage) -> Unit) {
    val pages = OverlayPage.entries
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(38.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.06f)).padding(3.dp),
    ) {
        val segment = maxWidth / pages.size
        val x by animateDpAsState(segment * pages.indexOf(page), spring(dampingRatio = 1f, stiffness = 520f), label = "thumb")
        Box(Modifier.offset(x = x).width(segment).fillMaxHeight().clip(CircleShape).background(Color.White.copy(alpha = 0.12f)))
        Row(Modifier.fillMaxSize()) {
            pages.forEach { p ->
                val selected = p == page
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(CircleShape).clickable(indication = null, interactionSource = null) { onPage(p) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        p.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun PanelList(ui: OverlayUi, page: OverlayPage, actions: OverlayActions, modifier: Modifier) {
    val st = ui.state
    val connected = ui.status == ConnectionStatus.Connected && st != null
    AnimatedContent(
        targetState = page,
        transitionSpec = { fadeIn(tween(140, delayMillis = 30)) togetherWith fadeOut(tween(80)) },
        label = "list",
        modifier = modifier,
    ) { p ->
        if (!connected) {
            Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                Text("Start the engine to see tasks", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@AnimatedContent
        }
        val s = st!!
        LazyColumn(
            contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
            modifier = Modifier.drawWithContent {
                drawContent()
                // soft edge where the list runs under the panel's bottom instead of a hard cut
                val h = 18.dp.toPx()
                drawRect(
                    Brush.verticalGradient(listOf(Color.Transparent, PanelColor), startY = size.height - h, endY = size.height),
                    topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - h),
                )
            },
        ) {
            if (p == OverlayPage.Tasks) {
                s.oneTimeTasks.groupBy { it.group ?: "Other" }.forEach { (group, tasks) ->
                    item(key = "g:$group") { GroupHeader(group) }
                    items(tasks, key = { it.id }) { t ->
                        val running = t.id == s.currentTask
                        val queued = t.status == "In Queue"
                        PanelTaskRow(t, running, queued) { if (running || queued) actions.onStopTask(t) else actions.onStart(t) }
                    }
                }
            } else {
                if (s.triggerTasks.isEmpty()) item { Text("No trigger tasks", style = MaterialTheme.typography.bodySmall) }
                items(s.triggerTasks, key = { it.id }) { t -> PanelTriggerRow(t) { on -> actions.onTrigger(t, on) } }
            }
        }
    }
}

@Composable
private fun PanelTaskRow(task: TaskInfo, running: Boolean, queued: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (running) Color.White.copy(alpha = 0.06f) else Color.Transparent)
            .clickable(indication = ripple(), interactionSource = null, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TaskIconTile(task, size = 34.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(task.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (running || queued) Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(if (running) StatusColors.Running else StatusColors.Idle, 6)
                Spacer(Modifier.width(6.dp))
                Text(
                    if (running) "Running · tap to stop" else "Queued · tap to cancel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(
            when {
                running -> Icons.Rounded.Stop
                queued -> Icons.Rounded.Close
                else -> Icons.Rounded.PlayArrow
            },
            contentDescription = if (running) "Stop" else if (queued) "Cancel" else "Start",
            tint = if (running) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(4.dp))
    }
}

@Composable
private fun PanelTriggerRow(task: TaskInfo, onToggle: (Boolean) -> Unit) {
    val tint = taskTint(task)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(indication = ripple(), interactionSource = null) { onToggle(!task.enabled) }
            .padding(start = 6.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TaskIconTile(task, size = 34.dp)
        Spacer(Modifier.width(12.dp))
        Text(task.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Switch(checked = task.enabled, onCheckedChange = onToggle, modifier = Modifier.scale(0.8f))
    }
}

@Composable
private fun ColumnScope.PanelFooter(actions: OverlayActions) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AppButton("Open app", actions.onOpenApp, style = ButtonStyle.Text, icon = Icons.AutoMirrored.Rounded.OpenInNew)
        Spacer(Modifier.weight(1f))
        AppButton("Hide", actions.onHide, style = ButtonStyle.Text, icon = Icons.Rounded.VisibilityOff)
    }
}
