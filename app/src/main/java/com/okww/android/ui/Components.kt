package com.okww.android.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.okww.android.engine.ConnectionStatus
import com.okww.android.engine.EngineState
import com.okww.android.engine.displayString
import kotlinx.serialization.json.JsonObject

// ------------------------------------------------------------------ engine state

fun engineColor(status: ConnectionStatus, state: EngineState?): Color = when {
    status != ConnectionStatus.Connected -> StatusColors.Off
    state?.paused == true -> StatusColors.Paused
    state?.currentTask != null -> StatusColors.Running
    else -> StatusColors.Idle
}

fun engineLabel(status: ConnectionStatus, state: EngineState?): String = when (status) {
    ConnectionStatus.Idle -> "Offline"
    ConnectionStatus.Connecting -> "Connecting"
    ConnectionStatus.Reconnecting -> "Reconnecting"
    ConnectionStatus.Connected -> when {
        state?.paused == true -> "Paused"
        state?.currentTask != null -> "Running"
        else -> "Idle"
    }
}

@Composable
fun StatusDot(color: Color, size: Int = 10) {
    val c by animateColorAsState(color, Motion.state(), label = "dot")
    Box(Modifier.size(size.dp).clip(CircleShape).background(c))
}

@Composable
fun StatusPill(status: ConnectionStatus, state: EngineState?, modifier: Modifier = Modifier) {
    val color = engineColor(status, state)
    val tint by animateColorAsState(color, Motion.state(), label = "pill")
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.padding(end = 4.dp),
    ) {
        Row(
            Modifier.animateContentSize(Motion.layout()).padding(start = 10.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (status == ConnectionStatus.Connecting || status == ConnectionStatus.Reconnecting) {
                Spinner(Modifier.size(9.dp), color = tint, strokeWidth = 1.5.dp)
            } else {
                StatusDot(color, 8)
            }
            Spacer(Modifier.width(7.dp))
            Text(engineLabel(status, state), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** Task state as a small capsule: a colored dot and a neutral label. */
@Composable
fun TaskStatusChip(status: String) {
    if (status.isBlank()) return
    val color = when (status) {
        "Running" -> StatusColors.Running
        "Paused" -> StatusColors.Paused
        "In Queue" -> StatusColors.Idle
        "Enabled", "Ready" -> MaterialTheme.colorScheme.onSurface
        "Error", "Failed" -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(start = 7.dp, end = 9.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusDot(color, 6)
            Spacer(Modifier.width(6.dp))
            Text(
                if (status == "In Queue") "Queued" else status,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
            )
        }
    }
}

// ------------------------------------------------------------------ surfaces

/** The standard content card: hairline edge, 20 dp corners, optional icon + title header. */
@Composable
fun SectionCard(
    title: String?,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
    onHeaderClick: (() -> Unit)? = null,
    icon: ImageVector? = null,
    contentSpacing: Int = 10,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(contentSpacing.dp)) {
            if (title != null || trailing != null) {
                Row(
                    Modifier
                        .then(if (onHeaderClick != null) Modifier.clip(MaterialTheme.shapes.small).clickable(onClick = onHeaderClick) else Modifier)
                        .heightIn(min = 28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (icon != null) {
                        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(
                        title.orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    trailing?.invoke()
                }
            }
            content()
        }
    }
}

/** Small uppercase label above a group of rows, with an optional glyph. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant, leading: @Composable (() -> Unit)? = null, trailing: String? = null) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(8.dp))
        }
        Text(text.uppercase(), style = SectionLabelStyle, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            Text(trailing, style = SectionLabelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
        }
    }
}

@Composable
fun KeyValueRow(key: String, value: String, mono: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(
            key,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.4f).padding(end = 12.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall.let { if (mono) it.copy(fontFamily = FontFamily.Monospace) else it.copy(fontFeatureSettings = "tnum") },
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(0.6f),
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Live info panel of a task (key/value table). */
@Composable
fun InfoTable(info: JsonObject) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
            if (info.isEmpty()) Text("No info yet", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            info.forEach { (k, v) -> KeyValueRow(k, v.displayString()) }
        }
    }
}

@Composable
fun Banner(text: String, warning: Boolean, modifier: Modifier = Modifier) {
    val color = if (warning) StatusColors.Paused else MaterialTheme.colorScheme.error
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, color.copy(alpha = 0.28f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
            Icon(if (warning) Icons.Rounded.Warning else Icons.Rounded.ErrorOutline, null, tint = color, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** A quiet note with an info glyph. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.Top) {
        Icon(Icons.Rounded.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f), modifier = Modifier.size(16.dp).padding(top = 1.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun MonoBox(text: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (isDarkTheme) MaterialTheme.colorScheme.surfaceContainerLowest else MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
    ) {
        SelectionContainer {
            Text(
                text,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(10.dp),
            )
        }
    }
}

/** Centered empty/blocked state: glyph tile, title, body, optional action. */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    body: String? = null,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 360.dp)) {
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.size(16.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            if (body != null) {
                Spacer(Modifier.size(6.dp))
                Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            if (action != null) {
                Spacer(Modifier.size(20.dp))
                action()
            }
        }
    }
}

/** The engine is not connected: shown instead of pages that need it. */
@Composable
fun NotConnected(status: ConnectionStatus, onStart: (() -> Unit)? = null) {
    when (status) {
        ConnectionStatus.Connected -> EmptyState(Icons.Rounded.PowerSettingsNew, "Loading…")
        ConnectionStatus.Idle -> EmptyState(
            Icons.Rounded.PowerSettingsNew,
            "The engine is not running",
            "It runs as a separate root process that captures the screen and taps for the tasks.",
            action = onStart?.let { start -> { AppButton("Start engine", start, icon = Icons.Rounded.PowerSettingsNew) } },
        )
        else -> EmptyState(Icons.Rounded.PowerSettingsNew, "Connecting to the engine…")
    }
}

// ------------------------------------------------------------------ progress

/** Indeterminate linear progress; static in previews and screenshot tests (endless animations never settle). */
@Composable
fun ActivityBar(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, trackColor: Color = color.copy(alpha = 0.14f)) {
    if (LocalInspectionMode.current) LinearProgressIndicator({ 0.62f }, modifier, color = color, trackColor = trackColor, drawStopIndicator = {})
    else LinearProgressIndicator(modifier, color = color, trackColor = trackColor)
}

/** Indeterminate spinner; static in previews and screenshot tests. */
@Composable
fun Spinner(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, strokeWidth: androidx.compose.ui.unit.Dp = 2.5.dp) {
    if (LocalInspectionMode.current) CircularProgressIndicator({ 0.7f }, modifier, color = color, strokeWidth = strokeWidth)
    else CircularProgressIndicator(modifier, color = color, strokeWidth = strokeWidth)
}

// ------------------------------------------------------------------ buttons

/** Press feedback: a quick scale to 0.97 while pressed, so the control visibly responds on touch-down. */
fun Modifier.pressScale(source: InteractionSource, pressed: Float = 0.97f): Modifier = composed {
    val isPressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (isPressed) pressed else 1f, Motion.press(), label = "press")
    graphicsLayer { scaleX = scale; scaleY = scale }
}

enum class ButtonStyle { Filled, Tonal, Outlined, Text, Danger }

/** One button API for the app: M3 buttons with press feedback and an optional leading icon. */
@Composable
fun AppButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: ButtonStyle = ButtonStyle.Filled,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val source = remember { MutableInteractionSource() }
    val m = modifier.pressScale(source)
    val padding = if (icon != null) PaddingValues(start = 16.dp, end = 20.dp, top = 10.dp, bottom = 10.dp)
    else if (style == ButtonStyle.Text) ButtonDefaults.TextButtonContentPadding else ButtonDefaults.ContentPadding
    val content: @Composable RowScope.() -> Unit = {
        if (icon != null) {
            Icon(icon, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    when (style) {
        ButtonStyle.Filled -> Button(onClick, m, enabled, contentPadding = padding, interactionSource = source, content = content)
        ButtonStyle.Tonal -> FilledTonalButton(onClick, m, enabled, contentPadding = padding, interactionSource = source, content = content)
        ButtonStyle.Outlined -> OutlinedButton(onClick, m, enabled, contentPadding = padding, interactionSource = source, content = content)
        ButtonStyle.Text -> TextButton(onClick, m, enabled, contentPadding = padding, interactionSource = source, content = content)
        ButtonStyle.Danger -> OutlinedButton(
            onClick, m, enabled,
            colors = dangerColors(),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = if (enabled) 0.45f else 0.15f)),
            contentPadding = padding, interactionSource = source, content = content,
        )
    }
}

/** Destructive actions: error-colored text and icon on no fill (paired with an error hairline). */
@Composable
fun dangerColors(): ButtonColors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
