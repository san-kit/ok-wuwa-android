package com.okww.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.okww.android.ThemeMode
import com.okww.android.engine.CaptureInfo
import com.okww.android.engine.ConnectionStatus
import com.okww.android.engine.EngineController.GrantStep
import com.okww.android.engine.EnginePhase
import com.okww.android.engine.EngineState
import com.okww.android.engine.GameInfo
import com.okww.android.engine.Hello
import com.okww.android.engine.RootShell.RootStatus
import com.okww.android.engine.TaskInfo
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders UI pieces to PNGs under devshots/ui (git-ignored) for design review without a device:
 * ./gradlew :app:testDebugUnitTest --tests '*UiShotsTest*'
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w411dp-h905dp-port-night-xxhdpi")
class UiShotsTest {
    private fun shot(name: String, dark: Boolean = true, content: @Composable () -> Unit) {
        captureRoboImage("$name.png") {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                OkWwTheme(if (dark) ThemeMode.Dark else ThemeMode.Light) {
                    androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
                }
            }
        }
    }

    private fun info(vararg kv: Pair<String, Any>) = JsonObject(kv.associate { (k, v) -> k to JsonPrimitive(v.toString()) })

    private val daily = "Daily Activities"
    private val tasks = listOf(
        TaskInfo("DailyTask", "Daily Task", "Login, claim monthly card, farm echo, and claim daily reward", daily, "daily", schedulable = true),
        TaskInfo("FarmEchoTask", "Farm 4C Echo in Dungeon/World", "Click Start after Entering Dungeon or Teleporting to The Boss", daily, "boss"),
        TaskInfo("NightmareNestTask", "Nightmare Nest Task", "Auto Farm all Nightmare Nest", daily, "nightmare", schedulable = true),
        TaskInfo("TacetTask", "Tacet Suppression", "Farms the selected Tacet Suppression, until no stamina. Must be able to teleport (F2).", daily, "tacet", schedulable = true),
        TaskInfo("ForgeryTask", "Forgery Challenge", "Farms the selected Forgery Challenge. Must be able to teleport (F2).", daily, "forgery", schedulable = true),
        TaskInfo("SimulationTask", "Simulation Challenge", "Farms the selected Simulation Challenge. Must be able to teleport (F2).", daily, "simulation", schedulable = true),
        TaskInfo("MergeEchoTask", "Merge Discarded Echoes", "Must have 1000 discarded Echo to Run, Merge discarded Echoes in full batches of 100.", "Echo Management", "synthesis"),
        TaskInfo("GardenTask", "Auto Weekly Garden", "Detect and click garden actions until the task is stopped.", daily, "garden"),
        TaskInfo("DiagnosisTask", "Diagnosis", "Checks capture, OCR and touch mapping, and logs what the engine detects.", "Tools", "diagnosis"),
    )
    private val triggers = listOf(
        TaskInfo("AutoCombatTask", "Auto Combat", "Enable auto combat in Abyss, Game World etc", null, "combat", "trigger", enabled = true),
        TaskInfo("AutoPickTask", "Auto Pick", "Auto Pick Flowers in Game World", null, "pickup", "trigger", enabled = true),
        TaskInfo("AutoLoginTask", "Auto Login", "Auto Login After Game Starts", null, "login", "trigger", enabled = true),
        TaskInfo("AutoDialogTask", "Skip Dialog during Quests", "Auto Skip Dialog during Quests", null, "skip-dialog", "trigger"),
        TaskInfo("FastTravelTask", "Fast Travel", "Auto Click Fast Travel in Map", null, "fast-travel", "trigger"),
    )
    private fun running(id: String = "DailyTask", paused: Boolean = false): EngineState {
        val all = (tasks + triggers).map { if (it.id == id) it.copy(status = if (paused) "Paused" else "Running", info = info("Log" to "Claiming the Battle Pass rewards", "Waveplates" to 180, "Daily points" to "80 / 100")) else it }
            .map { if (it.id == "TacetTask") it.copy(status = "In Queue") else it }
        return EngineState("4.0.1", paused = paused, currentTask = id, capture = CaptureInfo(2376, 1080, "display 0", 29.8), game = GameInfo("com.kurogame.wutheringwaves.global", true), tasks = all)
    }
    private val idle = EngineState("4.0.1", capture = CaptureInfo(2376, 1080, "display 0", 30.0), game = GameInfo("com.kurogame.wutheringwaves.global", false), tasks = tasks + triggers)
    private val hello = Hello("4.0.1", 4000100, 4242)
    private val allPerms = PermissionState(overlay = true, notifications = true, batteryUnrestricted = true)

    @Composable
    private fun Page(content: @Composable () -> Unit) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }

    @Composable
    private fun Hero(status: ConnectionStatus, st: EngineState?, phase: EnginePhase = EnginePhase.Idle) {
        val current = st?.task(st.currentTask)
        StatusHero(status, st, phase, current, current?.info?.get("Log")?.let { (it as JsonPrimitive).content }, true, null, {}, {}, {}, {}, {})
    }

    @Test
    fun home() = shot("home_running") {
        Page {
            Hero(ConnectionStatus.Connected, running())
            QuickStart(running().oneTimeTasks, "DailyTask", {}, {}, {})
            SetupCard(RootStatus.Granted, true, allPerms, false, null, {}, {}, {}, {}, {})
            EngineDetailsCard(ConnectionStatus.Connected, hello, running(), EnginePhase.Idle, false, "com.kurogame.wutheringwaves.global", true, {}, {}, {}, {}, {})
        }
    }

    @Test
    fun homeStates() = shot("home_states") {
        Page {
            Hero(ConnectionStatus.Idle, null)
            Hero(ConnectionStatus.Connected, idle)
            Hero(ConnectionStatus.Connected, running(paused = true))
            Hero(ConnectionStatus.Connecting, null, EnginePhase.Working("Starting the root engine…"))
            SetupCard(
                RootStatus.Granted, true, PermissionState(overlay = true, notifications = false, batteryUnrestricted = false), false,
                listOf(GrantStep("Overlay", true, "appops"), GrantStep("Notifications", false, "pm grant", "Operation not permitted")),
                {}, {}, {}, {}, {},
            )
        }
    }

    @Test
    fun homeLight() = shot("home_light", dark = false) {
        Page {
            Hero(ConnectionStatus.Connected, running())
            QuickStart(running().oneTimeTasks, "DailyTask", {}, {}, {})
            TaskCardContent(tasks[3], false, false, JsonObject(emptyMap()), false, {}, {}, {}, {}, {}) {}
            TaskCardContent(triggers[0], false, false, JsonObject(emptyMap()), false, {}, {}, {}, {}, {}) {}
        }
    }

    @Test
    fun tasks() = shot("tasks") {
        val st = running()
        Page {
            PausedBanner {}
            st.oneTimeTasks.groupBy { it.group ?: "Other" }.forEach { (g, list) ->
                GroupHeader(g, list.size)
                list.forEach { t ->
                    TaskCardContent(t, t.id == st.currentTask, false, t.info, t.id == "ForgeryTask", {}, {}, {}, {}, {}) {
                        Hint("Options of the task (ConfigEditor) render here.")
                    }
                }
            }
        }
    }

    @Test
    fun triggers() = shot("triggers") {
        Page {
            Hint("Trigger tasks run automatically in the background whenever their condition is met, as long as the engine is not paused.")
            triggers.forEach { t -> TaskCardContent(t, false, false, JsonObject(emptyMap()), false, {}, {}, {}, {}, {}) {} }
            RunningBar(running().task("DailyTask")!!, "Claiming the Battle Pass rewards", false, {}, {}, {})
            RunningBar(running(paused = true).task("DailyTask")!!, null, true, {}, {}, {})
        }
    }

    private val actions = OverlayActions({}, {}, {}, {}, {}, {}, { _, _ -> }, {}, {})

    @Test
    @Config(qualifiers = "w905dp-h411dp-land-night-xxhdpi")
    fun overlayWide() = captureRoboImage("overlay_wide.png") {
        OkWwTheme(ThemeMode.Dark) {
            Box(Modifier.fillMaxSize().background(Color(0xFF6B8FA8)), contentAlignment = Alignment.CenterEnd) {
                OverlayPanel(OverlayUi(ConnectionStatus.Connected, running(), mapOf("DailyTask" to info("Log" to "Claiming the Battle Pass rewards")), autoPaused = true), OverlayPage.Tasks, {}, actions, true, 380.dp)
            }
        }
    }

    @Test
    @Config(qualifiers = "w905dp-h411dp-land-night-xxhdpi")
    fun overlayWideTriggers() = captureRoboImage("overlay_wide_triggers.png") {
        OkWwTheme(ThemeMode.Dark) {
            Box(Modifier.fillMaxSize().background(Color(0xFFB9A27A)), contentAlignment = Alignment.CenterEnd) {
                OverlayPanel(OverlayUi(ConnectionStatus.Connected, idle, emptyMap(), autoPaused = false), OverlayPage.Triggers, {}, actions, true, 380.dp)
            }
        }
    }

    @Test
    fun overlayNarrow() = captureRoboImage("overlay_narrow.png") {
        OkWwTheme(ThemeMode.Dark) {
            Row(Modifier.fillMaxSize().background(Color(0xFF3D5566)).padding(top = 40.dp), horizontalArrangement = Arrangement.End) {
                OverlayPanel(OverlayUi(ConnectionStatus.Connected, running(paused = true), emptyMap(), autoPaused = false), OverlayPage.Tasks, {}, actions, false, 760.dp)
            }
        }
    }

    @Test
    fun about() = shot("about") { AboutScreen() }
}
