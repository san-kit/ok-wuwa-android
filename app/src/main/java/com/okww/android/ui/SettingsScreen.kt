package com.okww.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.okww.android.App
import com.okww.android.ThemeMode
import com.okww.android.engine.ConnectionStatus
import com.okww.android.engine.ENGINE_PORT

@Composable
fun SettingsScreen(app: App, onAbout: () -> Unit) {
    val status by app.client.status.collectAsStateWithLifecycle()
    val state by app.client.state.collectAsStateWithLifecycle()
    val globals = state?.globalConfigs.orEmpty()

    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(340.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
        verticalItemSpacing = 12.dp,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "ah", span = StaggeredGridItemSpan.FullLine) { SectionLabel("App", Modifier.padding(start = 4.dp, top = 4.dp)) }
        item(key = "app") { AppSettingsCard(app) }
        item(key = "advanced") { AdvancedCard(app) }
        item(key = "about") {
            SectionCard(null) {
                Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClick = onAbout).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("About and licenses", style = MaterialTheme.typography.titleMedium)
                        Text("Version, AGPL-3.0 license and open-source credits", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item(key = "gh", span = StaggeredGridItemSpan.FullLine) {
            SectionLabel("Engine settings", Modifier.padding(start = 4.dp, top = 8.dp))
        }
        if (status != ConnectionStatus.Connected || state == null) {
            item(key = "nc", span = StaggeredGridItemSpan.FullLine) {
                Hint("Connect to the engine to edit its global settings.", Modifier.padding(start = 4.dp))
            }
        } else {
            items(globals, key = { "g:" + it.name }) { g ->
                var expanded by rememberSaveable(g.name) { mutableStateOf(false) }
                val chevron by animateFloatAsState(if (expanded) 180f else 0f, Motion.state(), label = "chevron")
                SectionCard(
                    g.name,
                    icon = globalIcon(g.name),
                    trailing = {
                        Icon(
                            Icons.Rounded.ExpandMore,
                            contentDescription = if (expanded) "Collapse" else "Expand",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.rotate(chevron),
                        )
                    },
                    onHeaderClick = { expanded = !expanded },
                ) {
                    if (g.description.isNotBlank()) {
                        Text(g.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AnimatedVisibility(
                        visible = expanded,
                        enter = expandVertically(Motion.layout(), expandFrom = Alignment.Top) + fadeIn(Motion.enter()),
                        exit = shrinkVertically(Motion.layout(), shrinkTowards = Alignment.Top) + fadeOut(Motion.exit()),
                    ) {
                        Column(Modifier.padding(top = 4.dp)) {
                            ConfigEditor(
                                config = g.config,
                                defaults = g.configDefaults,
                                descriptions = g.configDescription,
                                types = g.configType,
                                onSet = { key, value -> app.client.setGlobalConfig(g.name, key, value) },
                            )
                        }
                    }
                    if (!expanded) AppButton("Edit", { expanded = true }, style = ButtonStyle.Text, icon = Icons.Outlined.Edit)
                }
            }
        }
    }
}

/** A Material symbol for each engine settings group. */
private fun globalIcon(name: String): ImageVector = when (name) {
    "Basic Options" -> Icons.Outlined.Tune
    "Game" -> Icons.Outlined.SportsEsports
    "Character Config" -> Icons.Outlined.Groups
    "Monthly Card Config" -> Icons.Outlined.CalendarMonth
    "Touch Controls" -> Icons.Outlined.TouchApp
    "Notification" -> Icons.Outlined.Notifications
    else -> Icons.Outlined.Settings
}

@Composable
private fun AppSettingsCard(app: App) {
    val s = app.settings
    val overlay by s.overlayEnabled.state.collectAsStateWithLifecycle()
    val autoCollapse by s.overlayAutoCollapse.state.collectAsStateWithLifecycle()
    val hideInApp by s.overlayHideInApp.state.collectAsStateWithLifecycle()
    val theme by s.theme.collectAsStateWithLifecycle()

    SectionCard("App", icon = Icons.Outlined.Smartphone) {
        SwitchRow(
            "Floating overlay",
            "A small tab on the screen edge over the game. Opening its panel pauses the running task until it is closed.",
            overlay,
        ) { s.overlayEnabled.value = it }
        SwitchRow("Auto-collapse when a task starts", "So the panel doesn't cover the game", autoCollapse, enabled = overlay) {
            s.overlayAutoCollapse.value = it
        }
        SwitchRow("Hide overlay while this app is open", null, hideInApp, enabled = overlay) { s.overlayHideInApp.value = it }
        AppButton("Reset overlay tab position", { s.resetTab() }, style = ButtonStyle.Text, icon = Icons.Rounded.RestartAlt, enabled = overlay)
        Text("Theme", style = MaterialTheme.typography.bodyMedium)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            ThemeMode.entries.forEachIndexed { i, mode ->
                SegmentedButton(
                    selected = theme == mode,
                    onClick = { s.setTheme(mode) },
                    shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                ) { Text(mode.name) }
            }
        }
    }
}

@Composable
private fun AdvancedCard(app: App) {
    val token by app.settings.token.collectAsStateWithLifecycle()
    val port by app.settings.port.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var editToken by remember(token) { mutableStateOf(token) }
    var editPort by remember(port) { mutableStateOf(port.toString()) }
    val messenger = LocalMessenger.current
    val portValue = editPort.toIntOrNull()?.takeIf { it in 1..65535 }
    val changed = (editToken.isNotBlank() && editToken != token) || (portValue != null && portValue != port)

    val chevron by animateFloatAsState(if (expanded) 180f else 0f, Motion.state(), label = "chevron")
    SectionCard(
        "Advanced",
        icon = Icons.Outlined.Lan,
        trailing = {
            Icon(Icons.Rounded.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.rotate(chevron))
        },
        onHeaderClick = { expanded = !expanded },
    ) {
        Text(
            "Engine at 127.0.0.1:$port. The token authenticates the app to the engine.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (expanded) {
            OutlinedTextField(
                value = editToken,
                onValueChange = { editToken = it.trim() },
                label = { Text("Engine token") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = editPort,
                onValueChange = { editPort = it.filter(Char::isDigit).take(5) },
                label = { Text("Engine port") },
                singleLine = true,
                isError = portValue == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = {
                    Text("Override token/port to connect to an engine started externally (development). Default port $ENGINE_PORT.")
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    enabled = changed,
                    onClick = {
                        app.settings.setToken(editToken)
                        portValue?.let(app.settings::setPort)
                        reconnect(app)
                        messenger("Saved")
                    },
                ) { Text("Save & reconnect") }
                TextButton(onClick = {
                    app.settings.regenerateToken()
                    messenger("New token generated. Restart the engine to use it.")
                }) { Text("Regenerate token") }
            }
        }
    }
}

/** Re-targets the connection after a token change (attaches if an engine answers). */
private fun reconnect(app: App) {
    if (app.client.status.value != ConnectionStatus.Idle) app.client.connect(app.settings.token.value, app.settings.port.value)
    else app.controller.attachIfRunning()
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            subtitle?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
