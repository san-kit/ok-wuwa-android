package com.okww.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.okww.android.App
import com.okww.android.engine.ConnectionStatus
import com.okww.android.engine.EngineState
import com.okww.android.engine.TaskInfo
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

@Composable
fun TasksScreen(app: App) {
    val status by app.client.status.collectAsStateWithLifecycle()
    val state by app.client.state.collectAsStateWithLifecycle()
    val st = state
    if (status != ConnectionStatus.Connected || st == null) {
        NotConnected(status, onStart = app.controller::start)
        return
    }
    val groups = st.oneTimeTasks.groupBy { it.group ?: "Other" }
    TaskGrid(app, st) {
        groups.forEach { (group, tasks) ->
            item(key = "g:$group", span = StaggeredGridItemSpan.FullLine) { GroupHeader(group, tasks.size) }
            items(tasks, key = { it.id }) { TaskCard(app, st, it) }
        }
    }
}

@Composable
fun TriggersScreen(app: App) {
    val status by app.client.status.collectAsStateWithLifecycle()
    val state by app.client.state.collectAsStateWithLifecycle()
    val st = state
    if (status != ConnectionStatus.Connected || st == null) {
        NotConnected(status, onStart = app.controller::start)
        return
    }
    TaskGrid(app, st) {
        item(key = "hint", span = StaggeredGridItemSpan.FullLine) {
            Hint(
                "Trigger tasks run automatically in the background whenever their condition is met, " +
                    "as long as the engine is not paused.",
                Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        if (st.triggerTasks.isEmpty()) item(key = "empty", span = StaggeredGridItemSpan.FullLine) {
            EmptyState(Icons.Rounded.Bolt, "No trigger tasks")
        }
        items(st.triggerTasks, key = { it.id }) { TaskCard(app, st, it) }
    }
}

@Composable
private fun TaskGrid(app: App, state: EngineState, content: LazyStaggeredGridScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    val messenger = LocalMessenger.current
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(340.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
        verticalItemSpacing = 10.dp,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (state.paused) {
            item(key = "paused", span = StaggeredGridItemSpan.FullLine) {
                PausedBanner { scope.launch { app.client.resume()?.let(messenger) } }
            }
        }
        content()
    }
}

@Composable
fun PausedBanner(onResume: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, StatusColors.Paused.copy(alpha = 0.35f)),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Pause, null, tint = StatusColors.Paused, modifier = Modifier.size(20.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("The engine is paused", style = MaterialTheme.typography.titleSmall)
                Text("Tasks and triggers wait until you resume.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AppButton("Resume", onResume, style = ButtonStyle.Text, icon = Icons.Rounded.PlayArrow)
        }
    }
}

/** Group heading with the group's glyph (like the PC task page), in the secondary text color. */
@Composable
fun GroupHeader(title: String, count: Int? = null) {
    val tint = groupTint(title)
    SectionLabel(
        title,
        Modifier.padding(start = 4.dp, top = 10.dp, bottom = 2.dp),
        color = tint,
        leading = TaskArt.groupIcon(title)?.let { icon -> { TaskGlyph(icon, tint, 16.dp) } },
        trailing = count?.toString(),
    )
}

@Composable
private fun TaskCard(app: App, state: EngineState, task: TaskInfo) {
    val client = app.client
    val scope = rememberCoroutineScope()
    val messenger = LocalMessenger.current
    val taskInfo by client.taskInfo.collectAsStateWithLifecycle()
    var expanded by rememberSaveable(task.id) { mutableStateOf(false) }
    TaskCardContent(
        task = task,
        running = task.id == state.currentTask || task.status == "Running" || task.status == "Paused",
        paused = state.paused,
        info = taskInfo[task.id] ?: task.info,
        expanded = expanded,
        onToggleExpanded = { expanded = !expanded },
        onStart = { scope.launch { client.startTask(task.id)?.let(messenger) } },
        onStop = { scope.launch { client.stopTask()?.let(messenger) } },
        onCancel = { scope.launch { client.stopTask(task.id)?.let(messenger) } },
        onToggleTrigger = { on -> scope.launch { client.setTriggerEnabled(task.id, on)?.let(messenger) } },
    ) {
        ConfigEditor(
            config = task.config,
            defaults = task.configDefaults,
            descriptions = task.configDescription,
            types = task.configType,
            onSet = { key, value -> client.setConfig(task.id, key, value) },
            onReset = { client.resetConfig(task.id) },
        )
    }
}

/** A task card: glyph tile, name, description, the primary action, and its options when expanded. */
@Composable
fun TaskCardContent(
    task: TaskInfo,
    running: Boolean,
    paused: Boolean,
    info: JsonObject,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    onToggleTrigger: (Boolean) -> Unit,
    options: @Composable () -> Unit,
) {
    val queued = task.status == "In Queue"
    val tint = taskTint(task)
    val border by animateColorAsState(
        if (running) tint.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant, Motion.state(), label = "border",
    )
    val chevron by animateFloatAsState(if (expanded) 180f else 0f, Motion.state(), label = "chevron")
    val source = remember { MutableInteractionSource() }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, border),
    ) {
        Column(Modifier.fillMaxWidth()) {
            if (running) {
                // indeterminate while it runs, a full quiet track while paused
                if (paused) Spacer(Modifier.fillMaxWidth().height(2.dp))
                else ActivityBar(Modifier.fillMaxWidth().height(2.dp), color = tint, trackColor = tint.copy(alpha = 0.08f))
            }
            Row(
                Modifier
                    .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onToggleExpanded)
                    .padding(start = 14.dp, end = 8.dp, top = if (running) 10.dp else 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TaskIconTile(task, size = 44.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            task.name,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f, fill = false),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!task.isTrigger && task.status.isNotBlank()) {
                            Spacer(Modifier.width(8.dp))
                            TaskStatusChip(if (running && paused) "Paused" else task.status)
                        }
                    }
                    if (task.description.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            task.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (expanded) Int.MAX_VALUE else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                if (task.isTrigger) {
                    Switch(checked = task.enabled, onCheckedChange = onToggleTrigger)
                } else {
                    when {
                        running -> RoundAction(Icons.Rounded.Stop, "Stop", onStop, danger = true)
                        queued -> RoundAction(Icons.Rounded.Close, "Cancel", onCancel)
                        else -> RoundAction(Icons.Rounded.PlayArrow, "Start", onStart)
                    }
                }
                Icon(
                    Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Hide options" else "Show options",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp).size(24.dp).clip(CircleShape).rotate(chevron),
                )
            }
            if (running && info.isNotEmpty()) {
                Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) { InfoTable(info) }
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(Motion.layout(), expandFrom = Alignment.Top) + fadeIn(Motion.enter()),
                exit = shrinkVertically(Motion.layout(), shrinkTowards = Alignment.Top) + fadeOut(Motion.exit()),
            ) {
                Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
                    if (!running && info.isNotEmpty()) {
                        SectionLabel("Last run", Modifier.padding(bottom = 6.dp))
                        InfoTable(info)
                        Spacer(Modifier.height(12.dp))
                    }
                    HorizontalDivider(Modifier.padding(bottom = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    options()
                }
            }
        }
    }
}

/**
 * A round icon action (start/stop/cancel) with press feedback; the label is its content description. Start and
 * cancel sit on a neutral tonal disc; stop is outlined in the error color, like the other destructive actions.
 */
@Composable
fun RoundAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, danger: Boolean = false) {
    val source = remember { MutableInteractionSource() }
    val m = Modifier.size(44.dp).pressScale(source, 0.92f)
    if (danger) OutlinedIconButton(
        onClick = onClick,
        interactionSource = source,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
        colors = IconButtonDefaults.outlinedIconButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = m,
    ) { Icon(icon, label, modifier = Modifier.size(20.dp)) }
    else FilledTonalIconButton(
        onClick = onClick,
        interactionSource = source,
        colors = IconButtonDefaults.filledTonalIconButtonColors(),
        modifier = m,
    ) { Icon(icon, label, modifier = Modifier.size(22.dp)) }
}
