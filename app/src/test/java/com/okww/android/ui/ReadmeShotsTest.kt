package com.okww.android.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.okww.android.ThemeMode
import com.okww.android.engine.CaptureInfo
import com.okww.android.engine.ConfigType
import com.okww.android.engine.ConnectionStatus
import com.okww.android.engine.EnginePhase
import com.okww.android.engine.EngineState
import com.okww.android.engine.GameInfo
import com.okww.android.engine.Hello
import com.okww.android.engine.RootShell.RootStatus
import com.okww.android.engine.TaskInfo
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The screenshots in the README: whole pages with the app's own top bar and navigation, rendered on the JVM from
 * demo data (no device, no game frames, no account data). Written to devshots/ui/readme (git-ignored), then copied
 * to docs/images by tools/readme_shots.sh:
 * ./gradlew :app:testDebugUnitTest --tests '*ReadmeShotsTest*'
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w393dp-h852dp-port-night-xhdpi")
class ReadmeShotsTest {
    private fun info(vararg kv: Pair<String, Any>) = JsonObject(kv.associate { (k, v) -> k to JsonPrimitive(v.toString()) })

    private val daily = "Daily Activities"
    private val dailyOptions = JsonObject(
        mapOf(
            "Claim Version Rewards" to JsonPrimitive(true),
            "Which to Farm" to JsonPrimitive("Tacet Suppression"),
            "Which Tacet Suppression to Farm" to JsonPrimitive(3),
            "Farm Nightmare Nest for Daily Echo" to JsonPrimitive(true),
            "Use Echo Box for Daily Echo" to JsonPrimitive(false),
            "Additional Tasks to Run After Daily Task" to JsonArray(listOf(JsonPrimitive("Check Weekly Garden"))),
        ),
    )
    private val dailyDescriptions = info(
        "Claim Version Rewards" to "Check event gifts and collect all mail attachments at the start of each run.",
        "Which Tacet Suppression to Farm" to "The Tacet Suppression number in the F2 list.",
        "Farm Nightmare Nest for Daily Echo" to "Farm 1 Echo from Nightmare Nest to complete Daily Task when needed.",
    )
    private val dailyTypes = mapOf(
        "Which to Farm" to ConfigType("drop_down", listOf("Tacet Suppression", "Forgery Challenge", "Simulation Challenge", "Cultivation Target")),
        "Additional Tasks to Run After Daily Task" to ConfigType(
            "multi_selection",
            listOf("Check Weekly Garden", "Auto Farm all Nightmare Nest", "Merge Echo If discarded > 1000", "Teleport and Farm 4C Echo"),
        ),
    )
    private val tasks = listOf(
        TaskInfo(
            "DailyTask", "Daily Task", "Login, claim monthly card, farm echo, and claim daily reward", daily, "daily", schedulable = true,
            config = dailyOptions, configDefaults = dailyOptions, configDescription = dailyDescriptions, configType = dailyTypes,
        ),
        TaskInfo("FarmEchoTask", "Farm 4C Echo in Dungeon/World", "Click Start after Entering Dungeon or Teleporting to The Boss", daily, "boss"),
        TaskInfo("NightmareNestTask", "Nightmare Nest Task", "Auto Farm all Nightmare Nest", daily, "nightmare", schedulable = true),
        TaskInfo("TacetTask", "Tacet Suppression", "Farms the selected Tacet Suppression, until no stamina. Must be able to teleport (F2).", daily, "tacet", schedulable = true),
        TaskInfo("ForgeryTask", "Forgery Challenge", "Farms the selected Forgery Challenge. Must be able to teleport (F2).", daily, "forgery", schedulable = true),
        TaskInfo("SimulationTask", "Simulation Challenge", "Farms the selected Simulation Challenge. Must be able to teleport (F2).", daily, "simulation", schedulable = true),
        TaskInfo("GardenTask", "Auto Weekly Garden", "Detect and click garden actions until the task is stopped.", daily, "garden"),
        TaskInfo("MergeEchoTask", "Merge Discarded Echoes", "Must have 1000 discarded Echo to Run, Merge discarded Echoes in full batches of 100.", "Echo Management", "synthesis"),
    )
    private val triggers = listOf(
        TaskInfo("AutoCombatTask", "Auto Combat", "Enable auto combat in Abyss, Game World etc", null, "combat", "trigger", enabled = true),
        TaskInfo("AutoPickTask", "Auto Pick", "Auto Pick Flowers in Game World", null, "pickup", "trigger", enabled = true),
        TaskInfo("AutoLoginTask", "Auto Login", "Auto Login After Game Starts", null, "login", "trigger", enabled = true),
        TaskInfo("AutoDialogTask", "Skip Dialog during Quests", "Auto Skip Dialog during Quests", null, "skip-dialog", "trigger"),
        TaskInfo("FastTravelTask", "Fast Travel", "Auto Click Fast Travel in Map", null, "fast-travel", "trigger"),
    )
    private val runLog = "Farming Tacet Suppression 3"
    private fun running(paused: Boolean = false): EngineState {
        val all = (tasks + triggers).map {
            if (it.id == "DailyTask") it.copy(status = if (paused) "Paused" else "Running", info = info("Log" to runLog, "Waveplates" to 120, "Daily points" to "60 / 100"))
            else it
        }
        return EngineState("4.0.02", paused = paused, currentTask = "DailyTask", capture = CaptureInfo(2400, 1080, "display 0", 30.0), game = GameInfo("com.kurogame.wutheringwaves.global", true), tasks = all)
    }
    private val idle = EngineState("4.0.02", capture = CaptureInfo(2400, 1080, "display 0", 30.0), game = GameInfo("com.kurogame.wutheringwaves.global", true), tasks = tasks + triggers)
    private val hello = Hello("4.0.02", 4000200, 4242)
    private val allPerms = PermissionState(overlay = true, notifications = true, batteryUnrestricted = true)

    /** A whole page: the app's top bar and bottom navigation around [content]. */
    private fun page(name: String, dest: Dest, state: EngineState, dark: Boolean = true, content: @Composable () -> Unit) {
        captureRoboImage("readme/$name.png") {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                OkWwTheme(if (dark) ThemeMode.Dark else ThemeMode.Light) {
                    Scaffold(
                        containerColor = MaterialTheme.colorScheme.background,
                        topBar = { AppTopBar(dest.label, false, {}, ConnectionStatus.Connected, state, {}) },
                        bottomBar = { AppNavigationBar(dest, false, {}, {}) },
                    ) { padding ->
                        Column(
                            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) { content() }
                    }
                }
            }
        }
    }

    @Composable
    private fun HomeContent(st: EngineState) {
        val current = st.task(st.currentTask)
        StatusHero(ConnectionStatus.Connected, st, EnginePhase.Idle, current, current?.let { runLog }, true, null, {}, {}, {}, {}, {})
        QuickStart(st.oneTimeTasks, st.currentTask, {}, {}, {})
        SetupCard(RootStatus.Granted, true, allPerms, false, null, {}, {}, {}, {}, {})
        EngineDetailsCard(ConnectionStatus.Connected, hello, st, EnginePhase.Idle, false, "com.kurogame.wutheringwaves.global", true, {}, {}, {}, {}, {})
    }

    @Test
    fun home() = page("home", Dest.Home, running()) { HomeContent(running()) }

    @Test
    fun homeLight() = page("home_light", Dest.Home, running(), dark = false) { HomeContent(running()) }

    @Test
    fun tasks() = page("tasks", Dest.Tasks, running()) {
        val st = running()
        GroupHeader(daily, st.oneTimeTasks.count { it.group == daily })
        st.oneTimeTasks.filter { it.group == daily }.forEach { t ->
            val run = t.id == st.currentTask
            TaskCardContent(t, run, false, t.info, run, {}, {}, {}, {}, {}) {
                ConfigEditor(t.config, t.configDefaults, t.configDescription, t.configType, { _, _ -> null })
            }
        }
    }

    @Test
    fun triggers() = page("triggers", Dest.Triggers, idle) {
        Hint("Trigger tasks run automatically in the background whenever their condition is met, as long as the engine is not paused.")
        triggers.forEach { t -> TaskCardContent(t, false, false, JsonObject(emptyMap()), false, {}, {}, {}, {}, {}) {} }
    }

    private val actions = OverlayActions({}, {}, {}, {}, {}, {}, { _, _ -> }, {}, {})

    /** The floating panel over a plain backdrop standing in for the game (no game frame in the picture). */
    @Test
    @Config(qualifiers = "w852dp-h393dp-land-night-xhdpi")
    fun overlay() = captureRoboImage("readme/overlay.png") {
        OkWwTheme(ThemeMode.Dark) {
            Box(Modifier.fillMaxSize().background(Color(0xFF3B4148)), contentAlignment = Alignment.Center) {
                OverlayPanel(OverlayUi(ConnectionStatus.Connected, running(), mapOf("DailyTask" to info("Log" to runLog)), autoPaused = true), OverlayPage.Tasks, {}, actions, true, 380.dp)
            }
        }
    }

    @Test
    @Config(qualifiers = "w852dp-h393dp-land-night-xhdpi")
    fun overlayTriggers() = captureRoboImage("readme/overlay_triggers.png") {
        OkWwTheme(ThemeMode.Dark) {
            Box(Modifier.fillMaxSize().background(Color(0xFF3B4148)), contentAlignment = Alignment.Center) {
                OverlayPanel(OverlayUi(ConnectionStatus.Connected, idle, emptyMap(), autoPaused = false), OverlayPage.Triggers, {}, actions, true, 380.dp)
            }
        }
    }

    /** The launcher icon (adaptive icon layers) for the README header. */
    @Test
    @Config(qualifiers = "w256dp-h256dp-port-night-xhdpi")
    fun icon() = captureRoboImage("readme/icon.png") {
        Box(Modifier.fillMaxSize().background(Color.Transparent), contentAlignment = Alignment.Center) {
            Box(Modifier.size(216.dp).clip(RoundedCornerShape(52.dp)).background(Color(0xFF111112)), contentAlignment = Alignment.Center) {
                Image(painterResource(com.okww.android.R.drawable.ic_launcher_foreground), null, Modifier.size(324.dp))
            }
        }
    }
}
