package com.okww.engine.ww

import com.okww.engine.app.EngineCore
import com.okww.engine.core.Feature
import com.okww.engine.task.BaseTask
import com.okww.engine.task.ConfigOption
import com.okww.engine.task.ConfigType
import com.okww.engine.task.GlobalConfig
import kotlinx.serialization.json.JsonObject
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc

/** Game-specific wiring: task registry, global config options, template pre-processing, HUD layout. */
object WWGame {
    const val GAME_OPTION = "Game"
    const val LAUNCH_GAME = "Launch Game If Not Running"
    const val CHAR_OPTION = "Character Config"
    const val MONTHLY_OPTION = "Monthly Card Config"
    const val CONTROLS_OPTION = "Touch Controls"
    /** ok-script create_basic_options(): the options that exist on a phone (window/DX11/tray/shortcut/MCP ones do not). */
    const val BASIC_OPTION = "Basic Options"
    const val AUTO_START_GAME = "Auto Start Game When App Starts"
    const val EXIT_WHEN_GAME_EXITS = "Exit App when Game Exits"
    const val TRIGGER_INTERVAL = "Trigger Interval"
    const val ENABLE_BLUR = "Enable Blur"
    const val BLUR_ALGORITHM = "Blur Algorithm"
    const val BLUR_INTERVAL = "Blur Interval"

    /**
     * ok-ww blur_area for the phone HUD: the "User ID: …" text at the bottom right (measured at 2376x1080:
     * x 2093-2257, y 1053-1067), anchored to the right edge and scaled with the height, plus a small margin.
     */
    fun blurArea(width: Int, height: Int): List<com.okww.engine.core.Box> {
        val h = height.toDouble()
        val w = 0.16759 * h
        return listOf(
            com.okww.engine.core.Box(
                (width - (0.10185 * h + w)).toInt(), (0.97037 * h).toInt(), w.toInt(), (0.02222 * h).toInt(), name = "blur_uid",
            )
        )
    }

    val knownPackages = listOf(
        "com.kurogame.wutheringwaves.global",
        "com.kurogame.mingchao",
        "com.kurogame.wutheringwaves",
    )

    fun globalOptions(): List<ConfigOption> = listOf(
        ConfigOption(
            BASIC_OPTION,
            linkedMapOf(
                AUTO_START_GAME to false,
                EXIT_WHEN_GAME_EXITS to false,
                TRIGGER_INTERVAL to 1,
                ENABLE_BLUR to false,
                BLUR_ALGORITHM to com.okww.engine.core.Blur.INPAINT_ALGORITHM,
                BLUR_INTERVAL to 1,
            ),
            description = "General options.",
            configDescription = mapOf(
                AUTO_START_GAME to "Start the engine and the game when this app is opened.",
                EXIT_WHEN_GAME_EXITS to "Stop the engine and this app when the game is closed.",
                TRIGGER_INTERVAL to "Increase Delay between Trigger Tasks to Reduce CPU/GPU Usage(Milliseconds)",
                ENABLE_BLUR to "Blur Game UID etc to enhance OLED life",
                BLUR_ALGORITHM to "Method used to obscure configured areas",
                BLUR_INTERVAL to "Seconds between processed overlay updates",
            ),
            configType = mapOf(
                TRIGGER_INTERVAL to ConfigType("", min = 0.0),
                ENABLE_BLUR to ConfigType("", subConfigs = mapOf("true" to listOf(BLUR_ALGORITHM, BLUR_INTERVAL))),
                BLUR_ALGORITHM to ConfigType(
                    "drop_down", listOf(com.okww.engine.core.Blur.BLUR_ALGORITHM, com.okww.engine.core.Blur.INPAINT_ALGORITHM),
                ),
                BLUR_INTERVAL to ConfigType("", min = 0.0),
            ),
        ),
        ConfigOption(
            GAME_OPTION,
            linkedMapOf(
                "Game Package" to knownPackages[0],
                LAUNCH_GAME to true,
            ),
            description = "Which Wuthering Waves client to automate.",
            configDescription = mapOf(
                "Game Package" to "Android package of the game client (Global client by default).",
                LAUNCH_GAME to "Start the game when a task starts and it is not in the foreground, and again if it closes while the task runs.",
            ),
            configType = mapOf("Game Package" to ConfigType("drop_down", knownPackages)),
        ),
        ConfigOption(
            CHAR_OPTION,
            linkedMapOf("Iuno C6" to false, "Roccia C6" to false, "Chisa DPS" to false, "Suoming DPS" to false),
            description = "Character specific combat options.",
        ),
        ConfigOption(
            MONTHLY_OPTION,
            linkedMapOf("Check Monthly Card" to true, "Monthly Card Time" to 4.0),
            description = "Handle the daily Lunite subscription pop-up.",
            configDescription = mapOf(
                "Monthly Card Time" to "Local hour (1-24) at which the pop-up appears (server reset). Decimals for half-hour " +
                    "time zones: 1.5 = 01:30.",
            ),
        ),
        ConfigOption(
            CONTROLS_OPTION,
            linkedMapOf(
                "Tap Duration (ms)" to 60, "Joystick Radius" to 170.0,
                "UI Safe Area Left (px)" to 93, "UI Safe Area Right (px)" to 85,
            ),
            description = "Touch control tuning for the default mobile HUD layout.",
            configDescription = mapOf(
                "Tap Duration (ms)" to "How long HUD buttons are held for a tap.",
                "Joystick Radius" to "How far the virtual joystick is pushed (reference pixels at 1440p).",
                "UI Safe Area Left (px)" to "Horizontal inset of the game's menu UI from the left screen edge, in screen pixels (OnePlus 12: 93).",
                "UI Safe Area Right (px)" to "Horizontal inset of the game's menu UI from the right screen edge, in screen pixels (OnePlus 12: 85).",
            ),
        ),
    )

    fun launchGameIfNotRunning(gc: GlobalConfig): Boolean = runCatching { gc.get(GAME_OPTION).getBool(LAUNCH_GAME) }.getOrDefault(true)

    fun gamePackage(gc: GlobalConfig): String = runCatching { gc.get(GAME_OPTION).getString("Game Package") }.getOrNull()
        ?.takeIf { it.isNotBlank() } ?: knownPackages[0]

    /** Pushes the layout settings into the touch mapping and the template matcher. */
    /** [displayWidth]: the display width in landscape (the insets are screen pixels of the landscape game UI). */
    fun applyLayout(gc: GlobalConfig, interaction: MobileInteraction, featureSet: com.okww.engine.core.FeatureSet, displayWidth: Int) {
        interaction.hud = hudFor(gc)
        val c = runCatching { gc.get(CONTROLS_OPTION) }.getOrNull() ?: return
        val dw = displayWidth.coerceAtLeast(1).toDouble()
        featureSet.uiInsetLeft = c.getInt("UI Safe Area Left (px)").coerceIn(0, 600) / dw
        featureSet.uiInsetRight = c.getInt("UI Safe Area Right (px)").coerceIn(0, 600) / dw
        featureSet.extraScale = ::extraScale
        featureSet.hudRemap = com.okww.engine.ww.hud.PcHudRemap.create()
        featureSet.reload()
    }

    fun hudFor(gc: GlobalConfig): HudLayout {
        val c = runCatching { gc.get(CONTROLS_OPTION) }.getOrNull() ?: return HudLayout()
        return HudLayout(
            minTapSeconds = c.getInt("Tap Duration (ms)").coerceIn(20, 500) / 1000.0,
            joystickRadius = c.getDouble("Joystick Radius").coerceIn(60.0, 400.0),
        )
    }

    /** One-time tasks (UI order) and trigger tasks. */
    fun createTasks(): Pair<List<BaseTask>, List<BaseTask>> = WWTasks.create()

    /** config.py template_matching.hcenter_features (same order). */
    val hcenterFeatures: Set<String> = setOf(
        "monthly_card", "suisui_forte3", "message_dialog", "claim_stamina_sign",
        "skip_dialog_check", "skip_quest_confirm", "skip_quest_confirm_new",
        "login_close", "garden_confirm", "garden_continue_game",
        "garden_unpause", "garden_get_gold", "garden_get_purple", "garden_get_skip",
        "garden_not_interested_confirm", "garden_not_interested", "a_garden_back",
        "garden_get_confirm_gray", "the_garden_max", "garden_shop_close", "garden_new_stage",
        "a_garden_restart", "suisui_forte2", "e_forte", "f_break_full",
    )
    val vcenterFeatures: Set<String> = setOf("monthly_card", "skip_dialog_check")

    // ------------------------------------------------------------------ template pre-processing (process_feature)

    /** All channels in [lo,255] -> white, else black; result is 3-channel BGR. */
    fun convertBw(image: Mat, lo: Double = 244.0): Mat {
        val mask = Mat()
        Core.inRange(image, Scalar(lo, lo, lo), Scalar(255.0, 255.0, 255.0), mask)
        val out = Mat()
        Imgproc.cvtColor(mask, out, Imgproc.COLOR_GRAY2BGR)
        mask.release()
        return out
    }

    /** gray > threshold -> 255 else 0; returned as 3-channel BGR. */
    /**
     * gray > threshold -> 255. Python returns it as BGR; here it stays single-channel: the template (processed the
     * same way) and the frame match on one channel instead of three identical ones, the same TM_CCOEFF_NORMED score
     * for a third of the work (the phone matches binarized HUD glyphs on every trigger pass).
     */
    fun binarizeForMatching(image: Mat, threshold: Double = 244.0): Mat {
        val gray = Mat()
        if (image.channels() == 1) image.copyTo(gray) else Imgproc.cvtColor(image, gray, Imgproc.COLOR_BGR2GRAY)
        Imgproc.threshold(gray, gray, threshold, 255.0, Imgproc.THRESH_BINARY)
        return gray
    }

    fun convertDialogIcon(image: Mat): Mat = convertBw(image, 210.0)

    /** Gray level above which mobile HUD glyphs count as white (templates named mhud_* are matched binarized). */
    const val MHUD_WHITE = 200.0

    /** PC templates whose art is drawn larger on the mobile HUD (character portraits, liberation-ready marks). */
    private val pcSlotText = Regex("^char_\\d_.*")
    fun extraScale(name: String): Double = when {
        name.startsWith("char_") && !pcSlotText.matches(name) -> 1.25
        name in com.okww.engine.ww.chars.CharFactory.charDict -> 1.25
        name.startsWith("lib_ready_") || name.startsWith("con_full_") || name.startsWith("lib_mark_char_") ||
            name.startsWith("con_mark_char_") || name.endsWith("_lib_check_mark") -> 1.25
        else -> 1.0
    }

    fun processFeature(name: String, feature: Feature) {
        if (name.startsWith("mhud_")) {
            feature.mat = binarizeForMatching(feature.mat, MHUD_WHITE)
            return
        }
        when (name) {
            "illusive_realm_exit", "world_earth_icon" -> feature.mat = convertBw(feature.mat)
            "purple_target_distance_icon", "abyss_tower_start_marker", "mouse_forte" -> feature.mat = binarizeForMatching(feature.mat)
            "e_forte" -> feature.mat = binarizeForMatching(feature.mat, 220.0)
            "skip_dialog_new" -> feature.mat = convertDialogIcon(feature.mat)
            // Douling's hexagram strokes: the frame is processed the same way in Douling.gua()
            "douling_gen", "douling_zhen" -> feature.mat = com.okww.engine.ww.task.isolateGuaStrokes(feature.mat)
        }
    }

    // ------------------------------------------------------------------ debugging

    /** Named probes callable through `debug.eval` (used from the Mac while calibrating). */
    fun debugProbe(engine: EngineCore, name: String, args: JsonObject): Any? = WWTasks.debugProbe(engine, name, args)
}
