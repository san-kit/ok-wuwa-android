package com.okww.android.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.okww.android.App
import com.okww.android.engine.ConnectionStatus
import com.okww.android.engine.DEFAULT_GAME_PACKAGE
import com.okww.android.engine.EngineController.GrantStep
import com.okww.android.engine.EngineException
import com.okww.android.engine.EnginePhase
import com.okww.android.engine.EngineState
import com.okww.android.engine.Hello
import com.okww.android.engine.RootShell.RootStatus
import com.okww.android.engine.TaskInfo
import com.okww.android.engine.displayString
import com.okww.android.service.EngineService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(app: App, onOpen: (Dest) -> Unit = {}) {
    val context = LocalContext.current
    var perms by remember { mutableStateOf(PermissionState.read(context)) }
    LifecycleResumeEffect(Unit) {
        perms = PermissionState.read(context)
        // Overlay permission may just have been granted in Settings.
        if (app.client.status.value != ConnectionStatus.Idle) EngineService.start(context, EngineService.ACTION_REFRESH_OVERLAY)
        onPauseOrDispose { }
    }
    val controller = app.controller
    val client = app.client
    val status by client.status.collectAsStateWithLifecycle()
    val state by client.state.collectAsStateWithLifecycle()
    val hello by client.hello.collectAsStateWithLifecycle()
    val phase by controller.phase.collectAsStateWithLifecycle()
    val mismatch by controller.versionMismatch.collectAsStateWithLifecycle()
    val lastError by client.lastError.collectAsStateWithLifecycle()
    val engineStopped by client.engineStopped.collectAsStateWithLifecycle()
    val taskInfo by client.taskInfo.collectAsStateWithLifecycle()
    val root by controller.root.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val messenger = LocalMessenger.current
    var preview by remember { mutableStateOf(false) }
    var grantReport by remember { mutableStateOf<List<GrantStep>?>(null) }
    var granting by remember { mutableStateOf(false) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        perms = PermissionState.read(context)
        if (!ok) context.startActivity(PermissionIntents.notifications(context))
    }

    val st = state
    val pkg = st?.game?.packageName ?: DEFAULT_GAME_PACKAGE
    val installed = remember(pkg) { context.packageManager.getLaunchIntentForPackage(pkg) != null }
    val current = st?.task(st.currentTask)?.takeIf { status == ConnectionStatus.Connected }
    val connected = status == ConnectionStatus.Connected

    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(340.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
        verticalItemSpacing = 12.dp,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "hero", span = StaggeredGridItemSpan.FullLine) {
            StatusHero(
                status = status,
                state = st,
                phase = phase,
                current = current,
                log = current?.let { (taskInfo[it.id] ?: it.info)["Log"]?.displayString() },
                gameInstalled = installed,
                lastError = lastError,
                engineStopped = engineStopped,
                onStartEngine = controller::start,
                onLaunchGame = { launchGame(context, pkg)?.let(messenger) },
                onPauseToggle = { scope.launch { (if (st?.paused == true) client.resume() else client.pause())?.let(messenger) } },
                onStop = { scope.launch { client.stopTask()?.let(messenger) } },
                onPreview = { preview = true },
            )
        }
        if (connected && st != null && st.oneTimeTasks.isNotEmpty()) {
            item(key = "quick", span = StaggeredGridItemSpan.FullLine) {
                QuickStart(
                    tasks = st.oneTimeTasks,
                    currentTask = st.currentTask,
                    onStart = { t -> scope.launch { client.startTask(t.id)?.let(messenger) } },
                    onStop = { t -> scope.launch { (if (t.id == st.currentTask) client.stopTask() else client.stopTask(t.id))?.let(messenger) } },
                    onAll = { onOpen(Dest.Tasks) },
                )
            }
        }
        item(key = "setup") {
            SetupCard(
                root = root,
                suPresent = controller.suPresent,
                perms = perms,
                granting = granting,
                grantReport = grantReport,
                onCheckRoot = controller::checkRoot,
                onOverlay = { context.startActivity(PermissionIntents.overlay(context)) },
                onNotifications = {
                    if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else context.startActivity(PermissionIntents.notifications(context))
                },
                onBattery = { runCatching { context.startActivity(PermissionIntents.battery(context)) } },
                onGrantAll = {
                    granting = true
                    scope.launch {
                        grantReport = controller.grantPermissionsWithRoot()
                        granting = false
                        perms = PermissionState.read(context)
                    }
                },
            )
        }
        item(key = "engine") {
            EngineDetailsCard(
                status = status,
                hello = hello,
                state = st,
                phase = phase,
                mismatch = mismatch,
                pkg = pkg,
                installed = installed,
                onRestart = controller::restart,
                onStop = controller::stop,
                onDetach = controller::detach,
                onEngineOut = controller::showEngineOut,
                onDismissError = controller::clearError,
            )
        }
    }
    if (preview) PreviewDialog(app) { preview = false }
}

private fun launchGame(context: Context, pkg: String): String? {
    val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return "Game not installed: $pkg"
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    return null
}

// ------------------------------------------------------------------ status hero

/** The top card: what the engine is doing right now and the one or two things you would do next. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatusHero(
    status: ConnectionStatus,
    state: EngineState?,
    phase: EnginePhase,
    current: TaskInfo?,
    log: String?,
    gameInstalled: Boolean,
    lastError: String?,
    onStartEngine: () -> Unit,
    onLaunchGame: () -> Unit,
    onPauseToggle: () -> Unit,
    onStop: () -> Unit,
    onPreview: () -> Unit,
    /** Reconnecting, but the engine process is gone (connections refused). */
    engineStopped: Boolean = false,
) {
    val connected = status == ConnectionStatus.Connected
    val paused = state?.paused == true
    val stopped = engineStopped && status == ConnectionStatus.Reconnecting
    val busy = phase is EnginePhase.Working
    val inFront = state?.game?.inFront == true
    val color = engineColor(status, state)
    val tint by animateColorAsState(color, Motion.state(), label = "hero")

    val headline: String
    val supporting: String
    when {
        busy -> {
            headline = "Starting the engine"; supporting = (phase as EnginePhase.Working).message
        }
        status == ConnectionStatus.Idle -> {
            headline = "Engine offline"
            supporting = "Start the engine to capture the screen and run tasks."
        }
        status == ConnectionStatus.Connecting -> {
            headline = "Connecting"; supporting = "Waiting for the engine to answer…"
        }
        stopped -> {
            headline = "Engine stopped"
            supporting = "The engine isn't running any more. Start it again; its last output is under Engine and game › engine.out."
        }
        status == ConnectionStatus.Reconnecting -> {
            headline = "Reconnecting"; supporting = "Lost the connection to the engine, retrying." + (lastError?.let { "\n$it" } ?: "")
        }
        current != null -> {
            headline = current.name
            supporting = (if (paused) "Paused" else "Running") + (log?.takeIf { it.isNotBlank() && it != "–" }?.let { " · $it" } ?: "")
        }
        paused -> {
            headline = "Paused"; supporting = "Triggers and tasks wait until you resume."
        }
        else -> {
            headline = "Ready"
            supporting = when {
                !gameInstalled -> "Wuthering Waves is not installed."
                inFront -> "Wuthering Waves is in front. Start a task below or from the floating tab."
                else -> "Open Wuthering Waves, then start a task here or from the floating tab."
            }
        }
    }

    val fg = MaterialTheme.colorScheme.onSurface
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    val tileShape = RoundedCornerShape(14.dp)
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(tileShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, tileShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            busy || status == ConnectionStatus.Connecting || status == ConnectionStatus.Reconnecting ->
                                Spinner(Modifier.size(22.dp), color = fg, strokeWidth = 2.dp)
                            current != null -> TaskGlyph(TaskArt.iconOf(current), fg, 26.dp, trigger = current.isTrigger)
                            else -> Icon(
                                when {
                                    !connected -> Icons.Rounded.PowerSettingsNew
                                    paused -> Icons.Rounded.Pause
                                    else -> Icons.Rounded.CheckCircle
                                },
                                null, tint = fg, modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(headline, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.Top) {
                            // the state's color, as a dot on the first line of the status text
                            Box(Modifier.padding(top = 7.dp)) { StatusDot(tint, 7) }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                supporting,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (connected) {
                        Spacer(Modifier.width(8.dp))
                        FilledTonalIconButton(onClick = onPreview) {
                            Icon(Icons.Rounded.Videocam, "Live preview", modifier = Modifier.size(20.dp))
                        }
                    }
                }
                if (current != null && !paused) {
                    ActivityBar(Modifier.fillMaxWidth().height(2.dp).clip(CircleShape), color = fg, trackColor = fg.copy(alpha = 0.08f))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        status == ConnectionStatus.Idle || stopped ->
                            AppButton("Start engine", onStartEngine, icon = Icons.Rounded.PowerSettingsNew, enabled = !busy)
                        !connected -> Unit
                        current != null -> {
                            if (paused) AppButton("Resume", onPauseToggle, icon = Icons.Rounded.PlayArrow)
                            else AppButton("Pause", onPauseToggle, style = ButtonStyle.Tonal, icon = Icons.Rounded.Pause)
                            AppButton("Stop", onStop, style = ButtonStyle.Danger, icon = Icons.Rounded.Stop)
                        }
                        else -> {
                            if (paused) AppButton("Resume", onPauseToggle, icon = Icons.Rounded.PlayArrow)
                            AppButton(
                                "Launch game", onLaunchGame,
                                style = if (inFront || paused) ButtonStyle.Tonal else ButtonStyle.Filled,
                                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                enabled = gameInstalled,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ quick start

/** One-time tasks as tiles: tap to start (or stop the running one). */
@Composable
fun QuickStart(
    tasks: List<TaskInfo>,
    currentTask: String?,
    onStart: (TaskInfo) -> Unit,
    onStop: (TaskInfo) -> Unit,
    onAll: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Start a task", Modifier.weight(1f))
            AppButton("All tasks", onAll, style = ButtonStyle.Text)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 2.dp)) {
            items(tasks, key = { it.id }) { t ->
                val running = t.id == currentTask
                val queued = t.status == "In Queue"
                QuickTile(t, running, queued) { if (running || queued) onStop(t) else onStart(t) }
            }
        }
    }
}

@Composable
private fun QuickTile(task: TaskInfo, running: Boolean, queued: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val tint = taskTint(task)
    val border by animateColorAsState(
        if (running) tint.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant, Motion.state(), label = "tile",
    )
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, border),
        modifier = Modifier.width(124.dp).pressScale(source),
    ) {
        Column(
            Modifier
                .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onClick)
                .padding(12.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                TaskIconTile(task, size = 40.dp)
                Spacer(Modifier.weight(1f))
                Icon(
                    when {
                        running || queued -> Icons.Rounded.Stop
                        else -> Icons.Rounded.PlayArrow
                    },
                    contentDescription = if (running || queued) "Stop" else "Start",
                    tint = if (running || queued) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                task.name,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                minLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            // status line only while it matters; the space stays so tiles line up
            Row(Modifier.alpha(if (running || queued) 1f else 0f).padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusDot(if (queued) StatusColors.Idle else StatusColors.Running, 6)
                Spacer(Modifier.width(6.dp))
                Text(
                    if (queued) "Queued" else "Running",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ setup

@Composable
fun SetupCard(
    root: RootStatus,
    suPresent: Boolean,
    perms: PermissionState,
    granting: Boolean,
    grantReport: List<GrantStep>?,
    onCheckRoot: () -> Unit,
    onOverlay: () -> Unit,
    onNotifications: () -> Unit,
    onBattery: () -> Unit,
    onGrantAll: () -> Unit,
) {
    val rootOk = root == RootStatus.Granted
    val done = rootOk && perms.all
    var open by rememberSaveable { mutableStateOf(false) }
    val expanded = !done || open
    val count = listOf(rootOk, perms.overlay, perms.notifications, perms.batteryUnrestricted).count { it }
    val chevron by animateFloatAsState(if (open) 180f else 0f, Motion.state(), label = "chevron")

    SectionCard(
        title = if (done) "Setup complete" else "Setup",
        icon = Icons.Outlined.AdminPanelSettings,
        onHeaderClick = if (done) ({ open = !open }) else null,
        trailing = {
            if (done) Icon(
                Icons.Rounded.ExpandMore, if (open) "Collapse" else "Expand",
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.rotate(chevron),
            )
            else Text("$count of 4", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        },
    ) {
        if (done && !open) {
            Text(
                "Root, overlay, notifications and unrestricted battery are all set.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(Motion.layout()) + fadeIn(Motion.enter()),
            exit = shrinkVertically(Motion.layout()) + fadeOut(Motion.exit()),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val (rootText, rootState) = when (root) {
                    RootStatus.Unknown -> (if (suPresent) "su found, not checked yet" else "No su binary found") to null
                    RootStatus.Checking -> "Waiting for the root prompt…" to null
                    RootStatus.Granted -> "Granted" to true
                    RootStatus.NoSu -> "This app needs a rooted device" to false
                    is RootStatus.Denied -> "Denied: ${root.detail}" to false
                }
                SetupRow(Icons.Rounded.Shield, "Root access", rootText, rootState) {
                    if (!rootOk && root != RootStatus.Checking) AppButton("Check", onCheckRoot, style = ButtonStyle.Text)
                }
                SetupRow(Icons.Rounded.Layers, "Overlay", if (perms.overlay) "Floating controls allowed" else "Needed for the floating controls", perms.overlay) {
                    if (!perms.overlay) AppButton("Allow", onOverlay, style = ButtonStyle.Text)
                }
                SetupRow(Icons.Rounded.Notifications, "Notifications", if (perms.notifications) "Allowed" else "Task results and errors", perms.notifications) {
                    if (!perms.notifications) AppButton("Allow", onNotifications, style = ButtonStyle.Text)
                }
                SetupRow(
                    Icons.Rounded.BatteryChargingFull, "Battery",
                    if (perms.batteryUnrestricted) "Unrestricted" else "Optimized: Android may stop the app in the background",
                    perms.batteryUnrestricted,
                ) {
                    if (!perms.batteryUnrestricted) AppButton("Allow", onBattery, style = ButtonStyle.Text)
                }
                if (!perms.all) {
                    Spacer(Modifier.height(4.dp))
                    AppButton(
                        if (granting) "Granting…" else "Grant all with root",
                        onGrantAll,
                        style = ButtonStyle.Tonal,
                        icon = Icons.Rounded.Shield,
                        enabled = !granting && root != RootStatus.NoSu && suPresent,
                    )
                }
                grantReport?.let { steps ->
                    Spacer(Modifier.height(4.dp))
                    steps.forEach { s ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                            Icon(
                                if (s.ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null,
                                tint = if (s.ok) StatusColors.Running else MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                s.label + if (!s.ok && s.output.isNotBlank()) ": ${s.output}" else "",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Hint(
                    "The floating tab sits in the strip at the screen edge that the game leaves empty. Opening its " +
                        "panel pauses the running task until you close it.",
                )
            }
        }
    }
}

@Composable
private fun SetupRow(icon: ImageVector, title: String, state: String, ok: Boolean?, action: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Box(contentAlignment = Alignment.BottomEnd) {
            Box(
                Modifier.size(36.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)) }
            StateBadge(ok)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(state, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        action()
    }
}

@Composable
private fun StateBadge(ok: Boolean?) {
    val (icon, tint) = when (ok) {
        true -> Icons.Rounded.CheckCircle to StatusColors.Running
        false -> Icons.Rounded.ErrorOutline to MaterialTheme.colorScheme.error
        null -> Icons.Rounded.RadioButtonUnchecked to StatusColors.Off
    }
    Box(
        Modifier.padding(start = 24.dp, top = 24.dp).size(16.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp)) }
}

// ------------------------------------------------------------------ engine details

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EngineDetailsCard(
    status: ConnectionStatus,
    hello: Hello?,
    state: EngineState?,
    phase: EnginePhase,
    mismatch: Boolean,
    pkg: String,
    installed: Boolean,
    onRestart: () -> Unit,
    onStop: () -> Unit,
    onDetach: () -> Unit,
    onEngineOut: () -> Unit,
    onDismissError: () -> Unit,
) {
    val busy = phase is EnginePhase.Working
    val connected = status == ConnectionStatus.Connected
    SectionCard("Engine and game", icon = Icons.Outlined.Memory) {
        if (connected && hello != null) {
            KeyValueRow("Engine", "${hello.version} (${hello.versionCode}) · PID ${hello.pid}")
            state?.capture?.let { c ->
                KeyValueRow("Capture", "${c.width}×${c.height} at ${"%.1f".format(c.fps)} fps")
                c.display?.let { KeyValueRow("Display", it) }
            }
        } else {
            KeyValueRow("Engine", engineLabel(status, state))
        }
        KeyValueRow("Game", if (!installed) "Not installed" else if (state?.game?.inFront == true) "In front" else "Installed")
        KeyValueRow("Package", pkg, mono = true)

        if (mismatch && connected) {
            Banner("The running engine was started from a different build of the app. Restart it to use this version.", warning = true)
        }
        if (phase is EnginePhase.Failed) {
            Banner(phase.message, warning = false)
            phase.engineOut?.let { out ->
                Text("engine.out", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                MonoBox(out.ifBlank { "(empty)" })
            }
            AppButton("Dismiss", onDismissError, style = ButtonStyle.Text)
        }
        if (status != ConnectionStatus.Idle) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AppButton("Restart", onRestart, style = ButtonStyle.Text, icon = Icons.Rounded.RestartAlt, enabled = !busy)
                AppButton("Stop engine", onStop, style = ButtonStyle.Text, icon = Icons.Rounded.PowerSettingsNew, enabled = !busy)
                AppButton("Disconnect", onDetach, style = ButtonStyle.Text, icon = Icons.Rounded.LinkOff, enabled = !busy)
                AppButton("engine.out", onEngineOut, style = ButtonStyle.Text, icon = Icons.Rounded.Terminal, enabled = !busy)
            }
        } else {
            AppButton("Show engine.out", onEngineOut, style = ButtonStyle.Text, icon = Icons.Rounded.Terminal, enabled = !busy)
        }
    }
}

// ------------------------------------------------------------------ live preview

@Composable
private fun PreviewDialog(app: App, onDismiss: () -> Unit) {
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf("") }
    var refresh by remember { mutableStateOf(0) }

    LaunchedEffect(refresh) {
        loading = true
        error = null
        try {
            val shot = app.client.screenshot()
            bitmap = withContext(Dispatchers.Default) {
                val bytes = Base64.decode(shot.jpeg, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
            info = "${shot.width}×${shot.height}"
            if (bitmap == null) error = "Could not decode the image"
        } catch (e: EngineException) {
            error = e.message
        }
        loading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth(0.92f).widthIn(max = 900.dp),
        icon = { Icon(Icons.Rounded.Videocam, null) },
        title = { Text("Live preview" + if (info.isNotEmpty()) " · $info" else "") },
        text = {
            Box(
                Modifier.fillMaxWidth().heightIn(min = 120.dp).clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                contentAlignment = Alignment.Center,
            ) {
                bitmap?.let {
                    Image(
                        it.asImageBitmap(),
                        contentDescription = "Engine capture",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(it.width.toFloat() / it.height.coerceAtLeast(1))
                            .alpha(if (loading) 0.5f else 1f),
                    )
                }
                if (loading) CircularProgressIndicator()
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.padding(16.dp)) }
            }
        },
        confirmButton = {
            TextButton(onClick = { refresh++ }, enabled = !loading) {
                Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Refresh")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
