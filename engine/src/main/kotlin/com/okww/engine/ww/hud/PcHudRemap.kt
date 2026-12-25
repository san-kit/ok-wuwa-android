package com.okww.engine.ww.hud

import com.okww.engine.core.HudRemap
import com.okww.engine.core.HudRemapRule

/**
 * Where the PC in-world HUD elements are on the phone (default touch layout, measured on a 3168x1440 screen by
 * matching PC screenshots/templates against phone captures). PC coordinates are 3840x2160 px, phone coordinates
 * 3168x1440 display px.
 *
 * - bottom centre (concerto ring, forte gauge, HP bar): same art and scale as PC, 5 px right / 32 px higher.
 * - skill icons: PC row "tool, resonance, echo, liberation" -> round buttons right of the screen centre
 *   (resonance below echo, liberation left of them), drawn 0.8-1.12x the PC size.
 * - lock-on skull (has_target / no_target): left of the screen centre, above the bottom edge.
 * - character "action" icon (PC slot right of the skull, e.g. heavy attack states) -> the attack button.
 * - minimap and the world/realm icon at the top left.
 * Party portraits are not remapped: the phone shows only the two off-field members (see [MobileTeam]).
 */
object PcHudRemap {
    private const val K_UI = 1440.0 / 2160.0

    val target = setOf(
        "has_target", "no_target", "has_target_cloud", "no_target_cloud", "has_target_169", "no_target_169",
        "box_target_enemy", "box_target_enemy_inner", "box_target_mouse",
    )

    /** PC templates of the action icon next to the skull (heavy-attack states etc.). */
    val action = setOf(
        "luhesi_kick", "qingxiao_h1", "qingxiao_h2", "aemeath_human_heavy", "Augusta_jump_attack", "lily_heavy",
        "douling_heavy", "hsin_h1", "hsin_h2", "hiyuki_left", "hiyuki_right", "iuno_heavy", "box_extra_action",
    )

    val minimap = setOf("box_minimap", "arrow", "box_arrow", "boss_check_mark_minimap")
    val topLeft = setOf("world_earth_icon", "illusive_realm_exit", "multiplayer_world_mark", "illusive_realm_menu")

    /** Menu buttons that are drawn where the PC HUD is (never remapped). */
    val exclude = setOf(
        "gray_button_challenge", "gray_teleport", "remove_custom", "garden_start_game", "garden_next_day",
        "fast_travel_custom", "esc_setting", "team_start_challenge", "gray_start_battle", "a_garden_restart",
        "a_garden_back", "skip_dialog", "skip_dialog_new", "star",
    )

    fun create(): HudRemap = HudRemap(
        listOf(
            HudRemapRule("target", 2440.0, 1860.0, 2960.0, 2060.0, 2898.5, 1946.0, 772.0, 1314.0, 1.04, names = target),
            HudRemapRule("action", 2440.0, 1840.0, 2960.0, 2060.0, 2861.0, 1926.0, 2568.7, 1108.7, 1.48, names = action),
            HudRemapRule("minimap", 0.0, 0.0, 520.0, 520.0, 255.0, 241.8, 352.8, 180.0, 0.66, names = minimap),
            HudRemapRule("top_left", 0.0, 0.0, 400.0, 220.0, 62.5, 117.5, 168.7, 98.7, 0.853, names = topLeft),
            HudRemapRule("bottom_center", 1250.0, 1800.0, 2440.0, 2160.0, 1920.0, 2160.0, 1589.0, 1408.3, K_UI, hcenter = true),
            HudRemapRule("tool", 2990.0, 1860.0, 3120.0, 2060.0, 3056.0, 1928.0, 2571.3, 888.7, 0.80),
            HudRemapRule("resonance", 3150.0, 1860.0, 3345.0, 2060.0, 3252.5, 1934.0, 2354.0, 1262.7, 1.12),
            HudRemapRule("echo", 3345.0, 1860.0, 3535.0, 2060.0, 3438.5, 1935.5, 2347.3, 1016.0, 1.12),
            HudRemapRule("liberation", 3535.0, 1860.0, 3740.0, 2060.0, 3635.0, 1934.0, 2188.7, 1142.0, 0.88),
        ),
        exclude,
    )
}
