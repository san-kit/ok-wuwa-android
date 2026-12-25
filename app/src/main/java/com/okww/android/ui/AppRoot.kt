package com.okww.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.okww.android.App
import com.okww.android.engine.ConnectionStatus
import com.okww.android.engine.TaskInfo
import com.okww.android.engine.displayString
import kotlinx.coroutines.launch

enum class Dest(val label: String, val icon: ImageVector, val selectedIcon: ImageVector, val blurb: String) {
    Home("Home", Icons.Outlined.Home, Icons.Rounded.Home, "Engine, game and setup"),
    Tasks("Tasks", Icons.Outlined.PlayCircle, Icons.Rounded.PlayCircle, "One-time tasks and their options"),
    Triggers("Triggers", Icons.Outlined.Bolt, Icons.Rounded.Bolt, "Automatic background tasks"),
    Schedule("Schedule", Icons.Outlined.CalendarMonth, Icons.Rounded.CalendarMonth, "Run tasks at set times"),
    Script("Script", Icons.Outlined.Code, Icons.Rounded.Code, "Custom script tasks and the recorder"),
    Templates("Templates", Icons.Outlined.Image, Icons.Rounded.Image, "Image templates for scripts"),
    Diagnosis("Diagnosis", Icons.Outlined.MonitorHeart, Icons.Rounded.MonitorHeart, "Capture, OCR and touch checks"),
    Logs("Logs", Icons.AutoMirrored.Outlined.ReceiptLong, Icons.AutoMirrored.Rounded.ReceiptLong, "Engine log"),
    Settings("Settings", Icons.Outlined.Settings, Icons.Rounded.Settings, "Game, notifications and app options"),
}

/** Shows a short message in the app's snackbar. */
val LocalMessenger = staticCompositionLocalOf<(String) -> Unit> { {} }

/** Shows a message with an action button (label, callback) in the app's snackbar. */
val LocalActionMessenger = staticCompositionLocalOf<(String, String, () -> Unit) -> Unit> { { _, _, _ -> } }

/** Portrait bottom bar: these pages, then "More" for the rest. */
private val BAR_DESTS = listOf(Dest.Home, Dest.Tasks, Dest.Triggers, Dest.Logs)
private val MORE_DESTS = Dest.entries.filter { it !in BAR_DESTS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(app: App) {
    var dest by rememberSaveable { mutableStateOf(Dest.Home) }
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var moreSheet by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val messenger: (String) -> Unit = remember {
        { msg -> scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(msg) } }
    }
    val actionMessenger: (String, String, () -> Unit) -> Unit = remember {
        { msg, label, action ->
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                if (snackbar.showSnackbar(msg, actionLabel = label, withDismissAction = true, duration = SnackbarDuration.Long) ==
                    SnackbarResult.ActionPerformed
                ) action()
            }
        }
    }
    val config = LocalConfiguration.current
    val landscape = config.screenWidthDp > config.screenHeightDp
    val go: (Dest) -> Unit = { d -> dest = d; showAbout = false }

    BackHandler(enabled = showAbout) { showAbout = false }
    BackHandler(enabled = !showAbout && dest != Dest.Home) { dest = Dest.Home }

    val status by app.client.status.collectAsStateWithLifecycle()
    val state by app.client.state.collectAsStateWithLifecycle()
    val taskInfo by app.client.taskInfo.collectAsStateWithLifecycle()
    val page = if (showAbout) null else dest

    CompositionLocalProvider(LocalMessenger provides messenger, LocalActionMessenger provides actionMessenger) {
        Row(Modifier.fillMaxSize()) {
            if (landscape) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)),
                ) {
                    // scrollable: the destinations do not all fit a short landscape screen
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Dest.entries.forEach { d ->
                            NavigationRailItem(
                                selected = page == d,
                                onClick = { go(d) },
                                icon = { Icon(if (page == d) d.selectedIcon else d.icon, null) },
                                label = { Text(d.label, maxLines = 1) },
                                colors = NavigationRailItemDefaults.colors(
                                    indicatorColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f),
                                    selectedIconColor = MaterialTheme.colorScheme.onSurface,
                                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                            )
                        }
                    }
                }
            }
            Scaffold(
                modifier = Modifier.weight(1f),
                topBar = {
                    AppTopBar(
                        title = if (showAbout) "About" else dest.label,
                        showBack = showAbout,
                        onBack = { showAbout = false },
                        status = status,
                        state = state,
                        onAbout = { showAbout = true },
                        landscape = landscape,
                    )
                },
                bottomBar = {
                    // a bottom bar holds up to five items: the other pages are in the "More" sheet
                    if (!landscape) AppNavigationBar(page = page, showAbout = showAbout, onGo = go, onMore = { moreSheet = true })
                },
                snackbarHost = { SnackbarHost(snackbar) },
                contentWindowInsets = if (landscape) WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Bottom)
                else WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            ) { padding ->
                Column(Modifier.padding(padding).fillMaxSize()) {
                    // Page changes happen many times a day: a short fade only, no movement.
                    AnimatedContent(
                        targetState = page,
                        transitionSpec = { fadeIn(tween(150, delayMillis = 40, easing = Motion.EaseOut)) togetherWith fadeOut(tween(90)) },
                        label = "page",
                        modifier = Modifier.weight(1f),
                    ) { p ->
                        Box(Modifier.fillMaxSize()) {
                            when (p) {
                                null -> AboutScreen()
                                Dest.Home -> HomeScreen(app, onOpen = go)
                                Dest.Tasks -> TasksScreen(app)
                                Dest.Triggers -> TriggersScreen(app)
                                Dest.Schedule -> ScheduleScreen(app)
                                Dest.Script -> ScriptScreen(app)
                                Dest.Templates -> TemplatesScreen(app)
                                Dest.Diagnosis -> DiagnosisScreen(app)
                                Dest.Logs -> LogsScreen(app)
                                Dest.Settings -> SettingsScreen(app, onAbout = { showAbout = true })
                            }
                        }
                    }

                    // The running task follows you around the app (Home shows it in its own card). It sits in the
                    // layout flow, above the navigation, so it never covers the end of a page.
                    val st = state
                    val current = st?.task(st.currentTask)?.takeIf { status == ConnectionStatus.Connected }
                    val shown = remember { mutableStateOf<TaskInfo?>(null) }
                    if (current != null) shown.value = current
                    AnimatedVisibility(
                        visible = current != null && page != Dest.Home,
                        enter = expandVertically(Motion.layout(), expandFrom = Alignment.Top) + fadeIn(Motion.enter()),
                        exit = shrinkVertically(tween(180, easing = Motion.EaseOut), shrinkTowards = Alignment.Top) + fadeOut(Motion.exit()),
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) {
                        // keeps the last task while the bar animates out
                        shown.value?.let { t ->
                            RunningBar(
                                task = t,
                                log = (taskInfo[t.id] ?: t.info)["Log"]?.displayString(),
                                paused = st?.paused == true,
                                onPauseToggle = { scope.launch { (if (st?.paused == true) app.client.resume() else app.client.pause())?.let(messenger) } },
                                onStop = { scope.launch { app.client.stopTask()?.let(messenger) } },
                                onClick = { go(Dest.Tasks) },
                            )
                        }
                    }
                }
            }
        }

        if (moreSheet) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { moreSheet = false },
                sheetState = sheetState,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                val close: (() -> Unit) -> Unit = { then ->
                    scope.launch { sheetState.hide() }.invokeOnCompletion { moreSheet = false; then() }
                }
                Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp).navigationBarsPadding()) {
                    MORE_DESTS.forEach { d ->
                        MoreRow(d.selectedIcon, d.label, d.blurb, selected = page == d) { close { go(d) } }
                    }
                    MoreRow(Icons.Rounded.Info, "About", "Version, license and credits", selected = showAbout) {
                        close { showAbout = true }
                    }
                }
            }
        }
    }
}

/** The app's top bar: page title, engine status pill and the About button (Back on the About page). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppTopBar(
    title: String,
    showBack: Boolean,
    onBack: () -> Unit,
    status: ConnectionStatus,
    state: com.okww.android.engine.EngineState?,
    onAbout: () -> Unit,
    landscape: Boolean = false,
) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            if (showBack) IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
            }
        },
        actions = {
            StatusPill(status, state)
            if (!showBack) IconButton(onClick = onAbout) { Icon(Icons.Outlined.Info, "About") }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
        windowInsets = if (landscape) WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End)
        else WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
    )
}

/** Portrait bottom navigation: the main pages, then "More" (which shows the page picked from it). */
@Composable
fun AppNavigationBar(page: Dest?, showAbout: Boolean, onGo: (Dest) -> Unit, onMore: () -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        val itemColors = NavigationBarItemDefaults.colors(
            indicatorColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f),
            selectedIconColor = MaterialTheme.colorScheme.onSurface,
            selectedTextColor = MaterialTheme.colorScheme.onSurface,
            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        BAR_DESTS.forEach { d ->
            NavigationBarItem(
                selected = page == d,
                onClick = { onGo(d) },
                icon = { Icon(if (page == d) d.selectedIcon else d.icon, null) },
                label = { Text(d.label, maxLines = 1) },
                colors = itemColors,
            )
        }
        val inMore = page in MORE_DESTS || showAbout
        NavigationBarItem(
            selected = inMore,
            onClick = onMore,
            icon = { Icon(if (page != null && page in MORE_DESTS) page.selectedIcon else Icons.Rounded.MoreHoriz, null) },
            label = { Text(if (page != null && page in MORE_DESTS) page.label else "More", maxLines = 1) },
            colors = itemColors,
        )
    }
}

@Composable
private fun MoreRow(icon: ImageVector, title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        Surface(
            shape = MaterialTheme.shapes.small,
            color = if (selected) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.size(40.dp),
        ) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp)) }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
    }
}

/** Compact "now running" bar: task, its latest log line, pause/resume and stop. */
@Composable
fun RunningBar(
    task: TaskInfo,
    log: String?,
    paused: Boolean,
    onPauseToggle: () -> Unit,
    onStop: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = remember { MutableInteractionSource() }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 6.dp,
        modifier = modifier
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp)
            .widthIn(max = 720.dp)
            .fillMaxWidth()
            .pressScale(source, 0.985f),
    ) {
        Row(
            Modifier
                .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onClick)
                .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TaskIconTile(task, size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(task.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(if (paused) StatusColors.Paused else StatusColors.Running, 6)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        (if (paused) "Paused" else "Running") + (log?.takeIf { it.isNotBlank() && it != "–" }?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            FilledTonalIconButton(onClick = onPauseToggle) {
                Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, if (paused) "Resume" else "Pause")
            }
            Spacer(Modifier.width(4.dp))
            OutlinedIconButton(
                onClick = onStop,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                colors = IconButtonDefaults.outlinedIconButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Icon(Icons.Rounded.Stop, "Stop", modifier = Modifier.size(20.dp)) }
        }
    }
}
