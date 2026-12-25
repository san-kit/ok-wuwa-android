package com.okww.engine.ww

import com.okww.engine.core.Anchor
import com.okww.engine.core.Log
import com.okww.engine.task.Interaction
import com.okww.engine.task.TouchDevice
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A point in the HUD reference space (display pixels of a 3168x1440 landscape screen). */
data class HudPt(val x: Double, val y: Double)

/**
 * Positions of the Wuthering Waves mobile touch controls (default HUD layout), in the 3168x1440 reference space.
 * Mapped to the real display with ok-script's edge anchoring (left half sticks to the left edge, right half to the
 * right edge), which is how the mobile HUD is laid out.
 */
data class HudLayout(
    val refW: Int = 3168,
    val refH: Int = 1440,
    /** Floating joystick: where the thumb goes down, and how far it is pushed. */
    val joystick: HudPt = HudPt(470.0, 1060.0),
    val joystickRadius: Double = 170.0,
    val attack: HudPt = HudPt(2570.0, 1110.0),
    val resonance: HudPt = HudPt(2354.0, 1262.0),
    val echo: HudPt = HudPt(2347.0, 1016.0),
    val liberation: HudPt = HudPt(2189.0, 1142.0),
    /** Lock-on (skull) button. */
    val lockOn: HudPt = HudPt(772.0, 1314.0),
    val jump: HudPt = HudPt(2790.0, 1000.0),
    val dodge: HudPt = HudPt(2790.0, 1250.0),
    val tool: HudPt = HudPt(2566.0, 890.0),
    /** The two off-field character portraits (top, bottom). */
    val portraits: List<HudPt> = listOf(HudPt(2830.0, 360.0), HudPt(2830.0, 544.0)),
    val minimap: HudPt = HudPt(350.0, 180.0),
    /** Terminal (main menu) icon, top-right. */
    val terminal: HudPt = HudPt(2916.0, 84.0),
    /** Guidebook icon (top bar). */
    val guidebook: HudPt = HudPt(2386.0, 84.0),
    /** Resonators (character) menu icon. */
    val resonators: HudPt = HudPt(2774.0, 84.0),
    /** Events (PC F1), Convene and Pioneer Podcast (battle pass) icons of the top bar. */
    val events: HudPt = HudPt(2260.0, 84.0),
    val convene: HudPt = HudPt(2516.0, 84.0),
    val podcast: HudPt = HudPt(2646.0, 84.0),
    /** Leave-realm icon (top left, inside domains/realms): opens the "Leave now?" dialog. */
    val realmExit: HudPt = HudPt(168.0, 85.0),
    /** Terminal: arrow to its second page (Map, Backpack, Utilities, Quests ...) and the Backpack tile there. */
    val terminalNextPage: HudPt = HudPt(2915.0, 696.0),
    val terminalBackpack: HudPt = HudPt(1653.0, 350.0),
    /** First entry of the interaction ("F") list. */
    val interact: HudPt = HudPt(2200.0, 610.0),
    /** Empty area used for camera swipes. */
    val cameraFrom: HudPt = HudPt(1900.0, 520.0),
    val cameraPixelsPer90Deg: Double = 520.0,
    /** Minimum time a HUD button is held for a "tap" (the game samples touches per frame). */
    val minTapSeconds: Double = 0.06,
)

/**
 * Interaction for the WW mobile client: tasks keep talking "PC" (keys, mouse buttons) and this maps everything to
 * multi-touch gestures on the HUD. Coordinates passed by tasks are FRAME pixels (capture resolution).
 *
 * Pointer ids: 0 joystick, 1 dodge/sprint hold, 2 attack hold, 3 generic hold/drag, 4-8 taps (round robin), 9 camera.
 */
class MobileInteraction(private val touch: TouchDevice) : Interaction {
    private val tag = "MobileInteraction"

    @Volatile
    var hud: HudLayout = HudLayout()

    /** Team slot (0..2) of the character on field, kept up to date by the combat code; -1 = unknown. */
    @Volatile
    var currentSlot: Int = -1

    private var frameW = 0
    private var frameH = 0
    private val heldMoveKeys = LinkedHashSet<String>()
    private val heldButtons = HashMap<String, Int>() // key -> pointer
    private var nextTapPointer = 4
    private var genericHeld = false

    override fun setFrameSize(width: Int, height: Int) {
        frameW = width
        frameH = height
    }

    // ------------------------------------------------------------------ coordinate mapping

    private fun dispW() = touch.displayWidth.toDouble()
    private fun dispH() = touch.displayHeight.toDouble()

    /** Frame px -> display px. */
    fun frameToDisplay(x: Double, y: Double): Pair<Float, Float> {
        if (frameW <= 0 || frameH <= 0) return x.toFloat() to y.toFloat()
        return (x * dispW() / frameW).toFloat() to (y * dispH() / frameH).toFloat()
    }

    /** HUD reference px -> display px (edge anchored). */
    fun hudToDisplay(p: HudPt): Pair<Float, Float> {
        val h = hud
        val dw = dispW()
        val dh = dispH()
        if (dw.roundToInt() == h.refW && dh.roundToInt() == h.refH) return p.x.toFloat() to p.y.toFloat()
        val scale = min(dw / h.refW, dh / h.refH)
        val x = Anchor.scaleByAnchor(p.x, h.refW.toDouble(), dw, scale, false)
        val y = Anchor.scaleByAnchor(p.y, h.refH.toDouble(), dh, scale, false)
        return x.toFloat() to y.toFloat()
    }

    /** HUD reference px -> frame px (for tasks that want to look at a control). */
    fun hudToFrame(p: HudPt): Pair<Int, Int> {
        val (dx, dy) = hudToDisplay(p)
        if (frameW <= 0) return dx.toInt() to dy.toInt()
        return (dx * frameW / dispW()).roundToInt() to (dy * frameH / dispH()).roundToInt()
    }

    private fun hudScale(): Double = min(dispW() / hud.refW, dispH() / hud.refH)

    // ------------------------------------------------------------------ primitives

    private fun sleepS(s: Double) {
        if (s > 0) Thread.sleep((s * 1000).toLong())
    }

    private fun tapPointer(): Int {
        val p = nextTapPointer
        nextTapPointer = if (nextTapPointer >= 8) 4 else nextTapPointer + 1
        return p
    }

    @Synchronized
    private fun tapDisplay(x: Float, y: Float, downTime: Double) {
        val id = tapPointer()
        touch.down(id, x, y)
        sleepS(max(downTime, hud.minTapSeconds))
        touch.up(id)
    }

    private fun tapHud(p: HudPt, downTime: Double = 0.0) {
        val (x, y) = hudToDisplay(p)
        tapDisplay(x, y, downTime)
    }

    @Synchronized
    private fun holdHud(key: String, pointer: Int, p: HudPt) {
        if (heldButtons.containsKey(key)) return
        val (x, y) = hudToDisplay(p)
        touch.down(pointer, x, y)
        heldButtons[key] = pointer
    }

    @Synchronized
    private fun releaseHeld(key: String) {
        val p = heldButtons.remove(key) ?: return
        touch.up(p)
    }

    fun debugTap(x: Float, y: Float, ms: Int) = tapDisplay(x, y, ms / 1000.0)

    @Synchronized
    fun debugSwipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Int) = dragDisplay(3, x1, y1, x2, y2, ms, 0.0)

    /** A drag with [pointer] in display px, in ~16 ms steps. */
    private fun dragDisplay(pointer: Int, x1: Float, y1: Float, x2: Float, y2: Float, ms: Int, settle: Double) {
        touch.down(pointer, x1, y1)
        val steps = max(2, ms / 16)
        val stepMs = max(1L, ms.toLong() / steps)
        for (i in 1..steps) {
            val t = i.toFloat() / steps
            Thread.sleep(stepMs)
            touch.move(pointer, x1 + (x2 - x1) * t, y1 + (y2 - y1) * t)
        }
        if (settle > 0) sleepS(settle)
        touch.up(pointer)
    }

    // ------------------------------------------------------------------ joystick

    @Synchronized
    private fun updateJoystick() {
        var vx = 0.0
        var vy = 0.0
        for (k in heldMoveKeys) when (k) {
            "w" -> vy -= 1.0
            "s" -> vy += 1.0
            "a" -> vx -= 1.0
            "d" -> vx += 1.0
        }
        val len = hypot(vx, vy)
        val (cx, cy) = hudToDisplay(hud.joystick)
        if (len < 1e-6) {
            if (joystickDown) {
                touch.up(0)
                joystickDown = false
            }
            return
        }
        val r = hud.joystickRadius * hudScale()
        val tx = (cx + vx / len * r).toFloat()
        val ty = (cy + vy / len * r).toFloat()
        if (!joystickDown) {
            touch.down(0, cx, cy)
            joystickDown = true
            Thread.sleep(20)
            touch.move(0, (cx + (tx - cx) * 0.5f), (cy + (ty - cy) * 0.5f))
            Thread.sleep(20)
        }
        touch.move(0, tx, ty)
    }

    private var joystickDown = false

    // ------------------------------------------------------------------ key mapping

    /** Maps a PC key name to a HUD control (null = movement / unsupported). */
    fun controlFor(key: String): HudPt? {
        val h = hud
        return when (key.lowercase()) {
            "e" -> h.resonance
            "q" -> h.echo
            "r" -> h.liberation
            "t" -> h.tool
            "space" -> h.jump
            "lshift", "shift", "dodge" -> h.dodge
            "attack" -> h.attack
            "m" -> h.minimap
            "f" -> h.interact
            "f1" -> h.events
            "f2" -> h.guidebook
            "c" -> h.resonators
            "1", "2", "3" -> portraitFor(key.toInt() - 1)
            else -> null
        }
    }

    /** Portrait position for team slot [slot] given [currentSlot]; the HUD lists the two off-field members in order. */
    fun portraitFor(slot: Int): HudPt? {
        val cur = currentSlot
        val idx = if (cur in 0..2) {
            if (slot == cur) return null
            if (slot < cur) slot else slot - 1
        } else slot.coerceAtMost(1)
        return hud.portraits.getOrNull(idx)
    }

    private fun isMoveKey(k: String) = k == "w" || k == "a" || k == "s" || k == "d"

    override fun sendKey(key: String, downTime: Double) {
        val k = key.lowercase()
        if (isMoveKey(k)) {
            sendKeyDown(k)
            sleepS(max(downTime, 0.05))
            sendKeyUp(k)
            return
        }
        when (k) {
            "esc", "escape" -> {
                back(); return
            }
            "enter" -> {
                touch.key(KEYCODE_ENTER, true); touch.key(KEYCODE_ENTER, false); return
            }
            "alt", "lalt", "ralt" -> return
        }
        val p = controlFor(k)
        if (p == null) {
            Log.w(tag, "sendKey: no touch control for '$key'")
            return
        }
        tapHud(p, downTime)
    }

    override fun sendKeyDown(key: String) {
        val k = key.lowercase()
        if (isMoveKey(k)) {
            synchronized(this) {
                heldMoveKeys += k
                updateJoystick()
            }
            return
        }
        if (k == "alt" || k == "lalt" || k == "ralt") return
        val p = controlFor(k) ?: run {
            Log.w(tag, "sendKeyDown: no touch control for '$key'"); return
        }
        val pointer = when (k) {
            "lshift", "shift", "dodge" -> 1
            "attack" -> 2
            else -> 3
        }
        holdHud(k, pointer, p)
    }

    override fun sendKeyUp(key: String) {
        val k = key.lowercase()
        if (isMoveKey(k)) {
            synchronized(this) {
                heldMoveKeys -= k
                updateJoystick()
            }
            return
        }
        releaseHeld(k)
    }

    // ------------------------------------------------------------------ mouse mapping

    override fun click(x: Int, y: Int, downTime: Double, key: String) {
        when (key) {
            "right" -> tapHud(hud.dodge, downTime)
            "middle" -> tapHud(hud.lockOn, downTime) // PC middle click = lock-on toggle -> the skull button
            else -> {
                if (x < 0 || y < 0) tapHud(hud.attack, downTime)
                else {
                    val (dx, dy) = frameToDisplay(x.toDouble(), y.toDouble())
                    lastTap = dx to dy
                    tapDisplay(dx, dy, downTime)
                }
            }
        }
    }

    override fun mouseDown(x: Int, y: Int, key: String) {
        when (key) {
            "right" -> holdHud("mouse_right", 1, hud.dodge)
            "middle" -> {}
            else -> {
                if (x < 0 || y < 0) holdHud("mouse_left", 2, hud.attack)
                else synchronized(this) {
                    val (dx, dy) = frameToDisplay(x.toDouble(), y.toDouble())
                    touch.down(3, dx, dy)
                    genericHeld = true
                }
            }
        }
    }

    override fun move(x: Int, y: Int) {
        synchronized(this) {
            if (genericHeld) {
                val (dx, dy) = frameToDisplay(x.toDouble(), y.toDouble())
                touch.move(3, dx, dy)
            }
        }
    }

    override fun mouseUp(key: String) {
        when (key) {
            "right" -> releaseHeld("mouse_right")
            "middle" -> {}
            else -> synchronized(this) {
                if (heldButtons.containsKey("mouse_left")) releaseHeld("mouse_left")
                if (genericHeld) {
                    touch.up(3); genericHeld = false
                }
            }
        }
    }

    override fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, durationMs: Int, settleTime: Double) {
        val (x1, y1) = frameToDisplay(fromX.toDouble(), fromY.toDouble())
        val (x2, y2) = frameToDisplay(toX.toDouble(), toY.toDouble())
        synchronized(this) { dragDisplay(3, x1, y1, x2, y2, max(50, durationMs), settleTime) }
    }

    /** PC wheel: positive = up/away (content moves down). Implemented as a short drag at (x, y). */
    override fun scroll(x: Int, y: Int, count: Int) {
        if (count == 0) return
        val (dx, dy) = frameToDisplay(x.toDouble(), y.toDouble())
        val step = (dispH() * 0.09).toFloat()
        val dist = (step * count).coerceIn(-dispH().toFloat() * 0.45f, dispH().toFloat() * 0.45f)
        val y1 = dy - dist / 2
        val y2 = dy + dist / 2
        synchronized(this) { dragDisplay(3, dx, y1, dx, y2, 300, 0.15) }
    }

    /** Turn the camera horizontally by [degrees] (positive = right) with a swipe in the empty area. */
    fun turnCamera(degrees: Double, durationMs: Int = 250) {
        val (sx, sy) = hudToDisplay(hud.cameraFrom)
        val px = (degrees / 90.0 * hud.cameraPixelsPer90Deg * hudScale()).toFloat()
        synchronized(this) { dragDisplay(9, sx, sy, sx + px, sy, durationMs, 0.05) }
    }

    /** Tilt the camera vertically (positive = look down). */
    fun tiltCamera(pixels: Double, durationMs: Int = 250) {
        val (sx, sy) = hudToDisplay(hud.cameraFrom)
        val py = (pixels * hudScale()).toFloat()
        synchronized(this) { dragDisplay(9, sx, sy, sx, sy + py, durationMs, 0.05) }
    }

    /** Display point of the last plain click (the text field a task tapped before typing). */
    @Volatile
    private var lastTap: Pair<Float, Float>? = null

    /**
     * Types into the game's text field, which the task tapped just before. The game's (Unreal) text fields often only
     * take focus on the first tap and open the keyboard on the second: if no keyboard shows, tap the field again and
     * wait for it.
     *
     * In landscape the keyboard is full screen and covers the game. On PC typing leaves the screen as it was and the
     * next click (a dialog's Confirm, a search result) reaches the game, so the text is committed with Enter (the
     * keyboard's Done) and the keyboard is closed here. Without that the next tap typed a letter instead.
     */
    override fun inputText(text: String) {
        if (touch.imeShown() == false) {
            lastTap?.let { (x, y) -> tapDisplay(x, y, 0.05) }
            val deadline = System.currentTimeMillis() + 3000
            while (touch.imeShown() == false && System.currentTimeMillis() < deadline) Thread.sleep(250)
            if (touch.imeShown() == false) Log.w("MobileInteraction", "keyboard did not open for text input")
            Thread.sleep(300)
        }
        if (!touch.text(text)) Log.w("MobileInteraction", "text input not fully injected: ${text.length} chars")
        Thread.sleep(200)
        if (touch.imeShown() == false) return
        touch.key(KEYCODE_ENTER, true); touch.key(KEYCODE_ENTER, false)
        val deadline = System.currentTimeMillis() + 2000
        while (touch.imeShown() == true && System.currentTimeMillis() < deadline) Thread.sleep(150)
        if (touch.imeShown() == true) {
            Log.w("MobileInteraction", "keyboard still open after Enter, closing it with Back")
            touch.key(KEYCODE_BACK, true); touch.key(KEYCODE_BACK, false)
            Thread.sleep(500)
        }
        Thread.sleep(300) // the field shows the committed text
    }

    override fun back() {
        // Android BACK. NOTE: in the open world this opens the "exit game?" dialog; tasks must only call it while a
        // menu/popup is open (ensure_main does), or use closeTopMenu-style helpers.
        touch.key(KEYCODE_BACK, true)
        touch.key(KEYCODE_BACK, false)
    }

    override fun releaseAll() {
        synchronized(this) {
            heldMoveKeys.clear()
            if (joystickDown) {
                touch.up(0); joystickDown = false
            }
            for (p in heldButtons.values.toList()) touch.up(p)
            heldButtons.clear()
            if (genericHeld) {
                touch.up(3); genericHeld = false
            }
        }
        touch.cancelAll()
    }

    fun tapHudPoint(p: HudPt, downTime: Double = 0.0) = tapHud(p, downTime)

    fun describe(): Map<String, Any?> = mapOf(
        "display" to "${touch.displayWidth}x${touch.displayHeight}",
        "frame" to "${frameW}x$frameH",
        "currentSlot" to currentSlot,
        "heldMoveKeys" to heldMoveKeys.toList(),
        "heldButtons" to heldButtons.keys.toList(),
        "hud" to hud.toString(),
    )

    companion object {
        const val KEYCODE_BACK = 4
        const val KEYCODE_ENTER = 66
    }
}

@Suppress("unused")
private fun near(a: Double, b: Double) = abs(a - b) < 1e-6
