package com.okww.android.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.okww.android.R
import com.okww.android.engine.TaskInfo

/**
 * Task artwork from ok-wuthering-waves `icons/tasks` (white game glyphs on transparent, trimmed to their visible
 * bounds), shown instead of the emoji prefix of task names like ok-script's task page. The glyphs are drawn in the
 * foreground color on a neutral tile: the shapes tell the tasks apart, color stays reserved for state.
 */
object TaskArt {
    private val ICONS: Map<String, Int> = mapOf(
        "boss" to R.drawable.task_boss,
        "category-all" to R.drawable.task_category_all,
        "category-daily" to R.drawable.task_category_daily,
        "category-onetime" to R.drawable.task_category_onetime,
        "category-trigger" to R.drawable.task_category_trigger,
        "combat" to R.drawable.task_combat,
        "daily" to R.drawable.task_daily,
        "diagnosis" to R.drawable.task_diagnosis,
        "echo-tuning" to R.drawable.task_echo_tuning,
        "echo-upgrade" to R.drawable.task_echo_upgrade,
        "fast-travel" to R.drawable.task_fast_travel,
        "forgery" to R.drawable.task_forgery,
        "garden" to R.drawable.task_garden,
        "login" to R.drawable.task_login,
        "map" to R.drawable.task_map,
        "multi-account" to R.drawable.task_multi_account,
        "nightmare" to R.drawable.task_nightmare,
        "pickup" to R.drawable.task_pickup,
        "settings" to R.drawable.task_settings,
        "simulation" to R.drawable.task_simulation,
        "skip-dialog" to R.drawable.task_skip_dialog,
        "synthesis" to R.drawable.task_synthesis,
        "tacet" to R.drawable.task_tacet,
    )

    /** task_icons._ICON_ALIASES */
    private val ALIASES = mapOf("category-echo" to "echo-tuning")

    /** Icons of tasks that predate the `icon` field of the protocol (an older engine). */
    private val BY_TASK_ID = mapOf(
        "DailyTask" to "daily", "RedeemCodeTask" to "settings", "FarmEchoTask" to "boss",
        "NightmareNestTask" to "nightmare", "TacetTask" to "tacet", "ForgeryTask" to "forgery",
        "SimulationTask" to "simulation", "MergeEchoTask" to "synthesis", "GardenTask" to "garden",
        "DiagnosisTask" to "diagnosis", "AutoCombatTask" to "combat", "AutoPickTask" to "pickup",
        "AutoLoginTask" to "login", "SkipBaseTask" to "skip-dialog", "AutoDialogTask" to "skip-dialog",
        "FastTravelTask" to "fast-travel",
    )

    @DrawableRes
    fun res(name: String?): Int? = name?.let { ICONS[ALIASES[it] ?: it] }

    fun iconOf(task: TaskInfo): String? = task.icon ?: BY_TASK_ID[task.id]

    /** Group icons of config.py / the task classes (`group_icon`). */
    fun groupIcon(group: String?): String? = when (group) {
        "Daily Activities" -> "category-daily"
        "Echo Management" -> "category-echo"
        "Multi-account" -> "multi-account"
        else -> null
    }
}

/**
 * Tint of a task's glyph and of its running highlight: the foreground color for every task. (The PC tool colors
 * task categories; here the glyph shapes already tell them apart, and a single tone keeps the lists calm.)
 */
@Composable
@ReadOnlyComposable
fun taskTint(task: TaskInfo): Color = taskTint(task.group, task.isTrigger)

@Suppress("UNUSED_PARAMETER")
@Composable
@ReadOnlyComposable
fun taskTint(group: String?, trigger: Boolean): Color = MaterialTheme.colorScheme.onSurface

/** Group headings: the secondary text color. */
@Suppress("UNUSED_PARAMETER")
@Composable
@ReadOnlyComposable
fun groupTint(group: String): Color = MaterialTheme.colorScheme.onSurfaceVariant

/** A task glyph tinted with [tint]; falls back to a Material symbol for tasks without artwork (custom scripts). */
@Composable
fun TaskGlyph(icon: String?, tint: Color, size: Dp, modifier: Modifier = Modifier, trigger: Boolean = false) {
    val res = TaskArt.res(icon)
    if (res != null) {
        Image(
            painterResource(res),
            contentDescription = null,
            colorFilter = ColorFilter.tint(tint),
            contentScale = ContentScale.Fit,
            modifier = modifier.size(size),
        )
    } else {
        Icon(
            if (trigger) Icons.Rounded.Bolt else if (icon == "script") Icons.Rounded.Code else Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = tint,
            modifier = modifier.size(size),
        )
    }
}

/** The task glyph on a neutral rounded tile with a hairline edge. */
@Composable
fun TaskIconTile(task: TaskInfo, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    TaskIconTile(TaskArt.iconOf(task), taskTint(task), modifier, size, trigger = task.isTrigger)
}

@Composable
fun TaskIconTile(icon: String?, tint: Color, modifier: Modifier = Modifier, size: Dp = 40.dp, trigger: Boolean = false) {
    val shape = RoundedCornerShape(size * 0.28f)
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        contentAlignment = Alignment.Center,
    ) {
        TaskGlyph(icon, tint.copy(alpha = 0.92f), size * 0.56f, Modifier.padding(0.dp), trigger)
    }
}

/**
 * Display name of a task: the leading emoji of the original names ("📅 Daily Task") removed, like ok-script's task
 * page. Only symbols are stripped, so names that start with a letter, digit or bracket are kept as they are.
 */
fun cleanTaskName(name: String): String {
    var i = 0
    while (i < name.length) {
        val cp = name.codePointAt(i)
        val t = Character.getType(cp)
        val symbol = t == Character.OTHER_SYMBOL.toInt() || t == Character.MODIFIER_SYMBOL.toInt() ||
            t == Character.NON_SPACING_MARK.toInt() || t == Character.ENCLOSING_MARK.toInt() ||
            t == Character.FORMAT.toInt() || t == Character.SURROGATE.toInt() || Character.isWhitespace(cp)
        if (!symbol) break
        i += Character.charCount(cp)
    }
    return name.substring(i).ifEmpty { name }
}
