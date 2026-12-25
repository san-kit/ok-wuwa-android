package com.okww.android.ui

import android.app.KeyguardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.okww.android.App
import com.okww.android.schedule.SCHEDULABLE_FALLBACK
import com.okww.android.schedule.Schedule
import com.okww.android.schedule.Scheduler
import com.okww.android.schedule.TriggerType
import com.okww.android.engine.TaskInfo
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Surface
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Delete
import kotlinx.coroutines.delay

/** Port of ok-script's Schedule page: run a task every day, week or month without opening the app. */
@Composable
fun ScheduleScreen(app: App) {
    val schedules by app.schedules.items.collectAsStateWithLifecycle()
    val state by app.client.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val messenger = LocalMessenger.current
    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Schedule?>(null) }
    var deleting by remember { mutableStateOf<Schedule?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            app.schedules.reload()
            now = System.currentTimeMillis()
            delay(20_000)
        }
    }
    val tasks: List<Pair<String, String>> = state?.oneTimeTasks?.filter { it.schedulable }?.map { it.id to it.name }
        ?.takeIf { it.isNotEmpty() } ?: SCHEDULABLE_FALLBACK.toList()
    val secureLock = remember { context.getSystemService(KeyguardManager::class.java).isDeviceSecure }

    fun changed(message: String) {
        Scheduler.rearm(context)
        now = System.currentTimeMillis()
        messenger(message)
    }

    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(340.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
        verticalItemSpacing = 10.dp,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "header", span = StaggeredGridItemSpan.FullLine) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                Text(
                    "Scheduled tasks start the engine and run at the chosen time, even when the app is closed. " +
                        "The screen is woken up for the run." +
                        if (secureLock) " Your phone has a screen lock: unlock it when a run starts so the game can come to the front." else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(12.dp))
                AppButton("Create task", { creating = true }, icon = Icons.Rounded.Add)
            }
        }
        if (schedules.isEmpty()) {
            item(key = "empty", span = StaggeredGridItemSpan.FullLine) {
                EmptyState(
                    Icons.Rounded.CalendarMonth,
                    "No scheduled tasks",
                    "Run a task every day, week or month without opening the app.",
                    Modifier.padding(top = 24.dp),
                )
            }
        }
        items(schedules, key = { it.id }) { s ->
            val running = state?.currentTask == s.taskId && s.lastRun > 0 && now - s.lastRun < 12 * 3_600_000L
            ScheduleCard(
                s, now, running,
                onToggle = { on ->
                    app.schedules.update { list ->
                        list.map {
                            if (it.id != s.id) it
                            // runs missed while disabled are not caught up
                            else it.copy(enabled = on, handledUntil = if (on) maxOf(it.handledUntil, System.currentTimeMillis()) else it.handledUntil)
                        }
                    }
                    changed(if (on) "Task enabled" else "Task disabled")
                },
                onEdit = { editing = s },
                onDelete = { deleting = s },
            )
        }
    }

    if (creating || editing != null) {
        val current = editing
        ScheduleDialog(
            existing = current,
            tasks = tasks,
            onDismiss = { creating = false; editing = null },
            onSave = { taskId, taskName, trigger, hour, minute, days, hours, timeout, autoExit ->
                if (current == null) {
                    app.schedules.update { it + Schedule.create(taskId, taskName, trigger, hour, minute, days, hours, timeout, autoExit) }
                    changed("Task created successfully")
                } else {
                    // like the original (delete + create): a fresh StartBoundary, the enabled state is kept
                    val updated = Schedule.create(
                        current.taskId, current.taskName, trigger, hour, minute, days, hours, timeout, autoExit,
                        enabled = current.enabled, id = current.id,
                    ).copy(lastRun = current.lastRun)
                    app.schedules.update { list -> list.map { if (it.id == current.id) updated else it } }
                    changed("Task modified successfully")
                }
                creating = false; editing = null
            },
        )
    }

    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete Task") },
            text = { Text("Are you sure you want to delete task\n${cleanTaskName(s.taskName)}?") },
            confirmButton = {
                TextButton(onClick = {
                    app.schedules.update { list -> list.filter { it.id != s.id } }
                    deleting = null
                    changed("Task deleted successfully")
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ScheduleCard(
    s: Schedule,
    now: Long,
    running: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val next = s.nextRun(now)
    val status = when {
        running -> "Running"
        !s.enabled -> "Disabled"
        next == null -> "Finished"
        else -> "Ready"
    }
    // every schedulable task is in Daily Activities (support_schedule_task)
    val tint = taskTint("Daily Activities", trigger = false)
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, if (running) tint.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp)) {
            TaskIconTile(TaskArt.iconOf(TaskInfo(s.taskId)), tint, size = 44.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        cleanTaskName(s.taskName), style = MaterialTheme.typography.titleMedium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(8.dp))
                    TaskStatusChip(status)
                }
                Text(
                    s.triggerText() + (next?.let { " · next ${Schedule.format(it)}" } ?: ""),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val extras = buildList {
                    if (s.autoExit) add("Auto exit")
                    if (s.timeoutHours > 0) add("Timeout ${s.timeoutHours} h")
                    if (s.lastRun > 0) add("Last run ${Schedule.format(s.lastRun)}")
                }
                if (extras.isNotEmpty()) Text(
                    extras.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = s.enabled, onCheckedChange = onToggle)
            IconButton(onClick = onEdit) { Icon(Icons.Outlined.Edit, "Modify", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, "Delete", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScheduleDialog(
    existing: Schedule?,
    tasks: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onSave: (taskId: String, taskName: String, trigger: TriggerType, hour: Int, minute: Int, days: Int, hours: Int, timeout: Int, autoExit: Boolean) -> Unit,
) {
    var taskIndex by remember { mutableStateOf(0) }
    var trigger by remember { mutableStateOf(existing?.trigger ?: TriggerType.Daily) }
    val time = rememberTimePickerState(existing?.hour ?: 9, existing?.minute ?: 0, is24Hour = true)
    var days by remember { mutableStateOf((existing?.intervalDays ?: 0).toString()) }
    var hours by remember { mutableStateOf((existing?.intervalHours ?: 0).toString()) }
    var timeout by remember { mutableStateOf((existing?.timeoutHours ?: 0).toString()) }
    var autoExit by remember { mutableStateOf(existing?.autoExit ?: true) }
    var editingTime by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Create Schedule Task" else "Modify Schedule Task") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (existing == null) {
                    Dropdown(
                        label = "Select Task",
                        current = tasks.getOrNull(taskIndex)?.second ?: "No tasks available",
                        options = tasks.map { it.second },
                        supporting = null,
                        isError = false,
                    ) { name -> taskIndex = tasks.indexOfFirst { it.second == name }.coerceAtLeast(0) }
                } else {
                    Text("Task Name: ${cleanTaskName(existing.taskName)}", style = MaterialTheme.typography.bodyMedium)
                }
                Dropdown(
                    label = "Trigger Type",
                    current = trigger.label,
                    options = TriggerType.entries.map { it.label },
                    supporting = when (trigger) {
                        TriggerType.Weekly -> "Every Monday"
                        TriggerType.Monthly -> "On the 1st of every month"
                        TriggerType.Once -> "At the next time shown below"
                        TriggerType.Custom -> "Every N days, or every N hours (days take precedence)"
                        TriggerType.Daily -> "Every day"
                    },
                    isError = false,
                ) { label -> trigger = TriggerType.entries.first { it.label == label } }
                Text("Start Time", style = MaterialTheme.typography.labelLarge)
                // TimeInput focuses its hour field as soon as it is shown, and the keyboard then covers the dialog:
                // show the time as a button first (like ok-script's time box) and edit it on request.
                if (editingTime) {
                    TimeInput(state = time)
                } else {
                    OutlinedButton(onClick = { editingTime = true }) {
                        Text("%02d:%02d".format(time.hour, time.minute), style = MaterialTheme.typography.headlineSmall)
                    }
                }
                if (trigger == TriggerType.Custom) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumberField("Days", days, Modifier.weight(1f)) { days = it }
                        NumberField("Hours", hours, Modifier.weight(1f)) { hours = it }
                    }
                }
                NumberField("Timeout (hours, 0 = unlimited)", timeout, Modifier.fillMaxWidth()) { timeout = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = autoExit, onCheckedChange = { autoExit = it })
                    Text("Auto exit after task done (close the game, stop the engine)", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = existing != null || tasks.isNotEmpty(),
                onClick = {
                    val (id, name) = if (existing != null) existing.taskId to existing.taskName else tasks[taskIndex]
                    onSave(
                        id, name, trigger, time.hour, time.minute,
                        (days.toIntOrNull() ?: 0).coerceIn(0, 365), (hours.toIntOrNull() ?: 0).coerceIn(0, 23),
                        (timeout.toIntOrNull() ?: 0).coerceIn(0, 12), autoExit,
                    )
                },
            ) { Text(if (existing == null) "Create" else "Modify") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun NumberField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(3)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}
