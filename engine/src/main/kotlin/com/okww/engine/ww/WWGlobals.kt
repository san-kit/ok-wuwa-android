package com.okww.engine.ww

import com.okww.engine.task.FinishedException
import com.okww.engine.task.TaskDisabledException

/** Port of src/globals.py (`og.my_app`): process-wide game state. YOLO is `executor.detector`. */
object WWGlobals {
    /** og.my_app.logged_in */
    @Volatile
    var loggedIn: Boolean = false
        set(value) {
            field = value
            if (value) gameStartedAt = 0.0
        }

    /**
     * Monotonic time a game process was seen starting (launched by the engine, or a new process appeared), 0 when none
     * is starting. Phone: until the HUD shows, tasks must not press BACK, which quits the game on its splash and Kuro
     * SDK login screens (PC's Esc is harmless there).
     */
    @Volatile
    var gameStartedAt: Double = 0.0

    /** Longest start-up (launch to HUD) during which BACK stays off; afterwards the Python behaviour is back. */
    const val GAME_START_GRACE = 240.0

    fun markGameStarting() {
        loggedIn = false
        gameStartedAt = monotonic()
    }

    fun gameStarting(): Boolean = !loggedIn && gameStartedAt > 0 && monotonic() - gameStartedAt < GAME_START_GRACE
}

/**
 * Fixed in-game key bindings (the PC "Game Hotkey" global config does not exist on mobile).
 * [com.okww.engine.ww.MobileInteraction] maps these PC keys to the touch HUD.
 */
object WWKeys {
    const val RESONANCE = "e"
    const val ECHO = "q"
    const val LIBERATION = "r"
    const val TOOL = "t"
    const val JUMP = "space"
    const val DODGE = "lshift"
    const val WHEEL = "tab"
    const val GUIDEBOOK = "f2"
    const val BAG = "b"

    /** Same keys as the PC `Game Hotkey` config so ported code can keep `key_config['Tool Key']` lookups. */
    fun defaultKeyConfig(): MutableMap<String, String> = linkedMapOf(
        "Resonance Key" to RESONANCE,
        "Echo Key" to ECHO,
        "Liberation Key" to LIBERATION,
        "Tool Key" to TOOL,
        "Jump Key" to JUMP,
        "Dodge Key" to DODGE,
        "Wheel Key" to WHEEL,
        "Guidebook Key" to GUIDEBOOK,
        "Bag Key" to BAG,
    )
}

/** Python time.time(): epoch seconds. */
fun timeNow(): Double = System.currentTimeMillis() / 1000.0

/** Python time.monotonic(): seconds. */
fun monotonic(): Double = System.nanoTime() / 1e9

/** Python `except Exception` must never swallow the cooperative stop / shutdown signals. */
fun Throwable.rethrowIfControl() {
    if (this is TaskDisabledException || this is FinishedException) throw this
}
