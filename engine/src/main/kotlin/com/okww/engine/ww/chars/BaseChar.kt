package com.okww.engine.ww.chars

import com.okww.engine.ww.hud.MobileActionIcon
import com.okww.engine.ww.hud.MobileCombatHud
import com.okww.engine.ww.hud.MobileHud
import com.okww.engine.core.Box
import com.okww.engine.core.Logger
import com.okww.engine.core.truthy
import com.okww.engine.ww.task.AutoCombatTask
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.task.textWhiteColor
import com.okww.engine.ww.timeNow

/**
 * Port of src/char/BaseChar.py: per-character combat logic (generic rotation, skill helpers).
 *
 * Character subclasses usually override [doPerform]; keep loops bounded by timeouts and call
 * `task.nextFrame()` or [sleep] while waiting for UI state changes. [charType] and [buffTime] are configured by
 * CharFactory. Note: [setCharType]/[setBuffTime] run from the constructor (like Python's __init__), so overrides of
 * [getCharType]/[getBuffTime] must not depend on subclass fields during construction.
 *
 * Times are epoch seconds (Python time.time()).
 */
open class BaseChar(
    val task: BaseCombatTask,
    var index: Int,
    var charName: String? = null,
    var confidence: Double = 1.0,
    var ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) {
    var whiteOffThreshold = 0.01
    var sleepAdjust = 0.0
    var lastSwitchTime = -1.0
    var lastSwitchInTime = -1.0
    var lastFullConSwitchTime = -1.0
    var lastRes = -1.0
    var lastEcho = -1.0
    var lastLiberation = -1.0
    var hasIntro = false
    var hasSubDpsIntro = false
    var isCurrentChar = false
    var _liberationAvailable = false
    var _resonanceAvailable = false
    var _echoAvailable = false
    var fullRingArea = 0.0
    var lastPerform = 0.0
    @get:JvmName("currentConValue")
    @set:JvmName("currentConValue")
    var currentCon = 0.0
    var hasToolBox = false
    open var introMotionFreezeDuration = 0.9
    var lastOutroTime = -1.0
    private var _buffTime = 0.0
    private var _buffTimeConfigured = false
    private var _charType: CharType = CharType.MAIN_DPS
    var lastBuffTime = -1.0
    var checkFOnSwitch = true
    var cycleStartTime = 0.0
    var cycleTimeOut = 1.1
    var cycleIntroTime = 1.2
    var targetBoxShortCombatCheck = false

    /** Optional official display name (Python `display_name` attribute of some characters). */
    open val displayName: String? get() = null

    protected open val logger: Logger by lazy { Logger(name) }

    init {
        setCharType(charType)
        setBuffTime(buffTime)
        checkFOnSwitch = !isHealer
    }

    companion object {
        const val HEALER_FULL_CON_SWITCH_LOCKOUT = 16.0
    }

    /** Sets the team role (default main DPS). */
    fun setCharType(charType: CharType? = CharType.MAIN_DPS) {
        _charType = charType ?: CharType.MAIN_DPS
        if (!_buffTimeConfigured) _buffTime = getDefaultBuffTime(this.charType)
    }

    open fun getCharType(): CharType = _charType

    @get:JvmName("charTypeValue")
    val charType: CharType get() = getCharType()

    fun setBuffTime(buffTime: Double? = null) {
        _buffTimeConfigured = buffTime != null
        _buffTime = buffTime ?: getDefaultBuffTime(charType)
    }

    val type: CharType get() = charType
    val isHealer: Boolean get() = charType == CharType.HEALER
    val isMainDps: Boolean get() = charType == CharType.MAIN_DPS
    val isSubDps: Boolean get() = charType == CharType.SUB_DPS

    open fun getBuffTime(): Double = _buffTime
    @get:JvmName("buffTimeValue")
    val buffTime: Double get() = getBuffTime()

    open fun hasBuff(): Boolean =
        buffTime > 0 && lastBuffTime > 0 && timeElapsedAccountingForFreeze(lastBuffTime) < buffTime

    /** Whether an intro arrives with both teammates' timed buffs active. */
    open fun hasAllBuff(): Boolean {
        if (!hasIntro) return false
        val others = task.chars.filter { it != null && it !== this }
        return others.size == 2 && others.all { it!!.buffTime > 0 && it.hasBuff() }
    }

    open fun cycle() {
        cycleStart()
        while (timeElapsedAccountingForFreeze(cycleStartTime) < cycleTimeOut + cycleIntroTime) {
            if (doCycle()) {
                cycleSleep()
                continue
            } else break
        }
        switchNextChar()
    }

    open fun doCycle(): Boolean = false

    fun cycleStart() {
        cycleStartTime = timeNow()
    }

    fun cycleSleep(duration: Double = 0.1) {
        val toSleep = duration - (timeNow() - cycleStartTime)
        task.checkFBreak()
        sleep(toSleep)
    }

    open fun flyingBasedOnResonance(): Boolean = !hasCd("resonance") && task.boxHighlighted("resonance") == 0

    /** Whether combat-state checks are skipped while this character acts. */
    open fun skipCombatCheck(): Boolean = false

    /** Uses the exploration tool box if equipped. */
    open fun useToolBox() {
        if (hasToolBox) {
            task.sendKey(task.keyConfig["Tool Key"]!!)
            hasToolBox = false
        }
    }

    /** Class name, like Python's `self.__class__.__name__`. */
    open val name: String get() = javaClass.simpleName

    /** isinstance by class name (character classes may not be ported yet). */
    fun isInstanceOfName(vararg names: String): Boolean {
        var c: Class<*>? = javaClass
        while (c != null) {
            if (c.simpleName in names) return true
            c = c.superclass
        }
        return false
    }

    override fun equals(other: Any?): Boolean = other is BaseChar && name == other.name && index == other.index
    override fun hashCode(): Int = name.hashCode() * 31 + index
    override fun toString(): String = javaClass.simpleName

    /** Main action sequence while this character is on field (subclasses override [doPerform]). */
    open fun perform() {
        lastPerform = timeNow()
        doPerform()
        logger.debug("set current char false $index")
    }

    /** Waits for the character to land after an intro. */
    open fun waitDown(click: Boolean = true) {
        if (!task.hasLavitator && hasIntro) {
            if (click) continuesNormalAttack(introMotionFreezeDuration) else sleep(introMotionFreezeDuration)
        } else {
            val start = timeNow()
            while (flying() && timeNow() - start < 2.5) {
                if (click) task.click(interval = 0.2) else sleep(0.2)
                task.nextFrame()
            }
        }
    }

    /** Waits for the intro animation to end. */
    open fun waitIntro(timeOut: Double = 1.2, click: Boolean = true) {
        if (hasIntro) {
            task.waitUntil({ down() }, postAction = if (click) ({ clickWithInterval() }) else null, timeOut = timeOut)
        }
    }

    /** MOBILE-HUD (via the skill icons): landed when resonance or liberation is usable. */
    open fun down(): Boolean =
        (currentResonance() > 0 && !hasCd("resonance")) || (currentLiberation() > 0 && !hasCd("liberation"))

    fun clickWithInterval(interval: Double = 0.1) {
        click(interval = interval)
    }

    /** Proxy to task.click with down_time 0.01. */
    fun click(
        x: Double = -1.0, y: Double = -1.0, moveBack: Boolean = false, name: String? = null, interval: Double = -1.0,
        afterSleep: Double = 0.0, key: String = "left",
    ): Boolean = task.click(x, y, moveBack, name, interval, downTime = 0.01, afterSleep = afterSleep, key = key)

    /**
     * Default conservative rotation: wait for intro, echo/liberation/resonance when available, consume forte with
     * a heavy attack if needed, then switch.
     */
    open fun doPerform() {
        waitIntro(1.2)
        clickEcho(timeOut = 0.0)
        clickLiberation()
        if (!clickResonance().clicked) heavyClickForte { isMouseForteFull() }
        switchNextChar()
    }

    open fun hasCd(boxName: String): Boolean = task.hasCd(boxName)

    fun isAvailable(percent: Double, boxName: String): Boolean = percent == 0.0 || !hasCd(boxName)

    /** State update when switched out. */
    open fun switchOut(conFull: Boolean = false) {
        lastSwitchTime = timeNow()
        val switchedWithFullCon = conFull || currentCon == 1.0
        if (isHealer && switchedWithFullCon) lastFullConSwitchTime = lastSwitchTime
        isCurrentChar = false
        hasIntro = false
        hasSubDpsIntro = false
        if (switchedWithFullCon) {
            if (buffTime > 0) lastBuffTime = lastSwitchTime
            logger.info("switch_out at full con set current_con to 0")
            currentCon = 0.0
        }
    }

    /**
     * Switches to the best teammate (task.switch_next_char). Call when the character has finished its field time;
     * snapshots availability and tool box state first.
     */
    open fun switchNextChar(
        postAction: ((BaseChar, Boolean) -> Unit)? = null, freeIntro: Boolean = false, targetLowCon: Boolean = false,
    ) {
        isForteFull()
        hasIntro = false
        hasSubDpsIntro = false
        _liberationAvailable = liberationAvailable()
        useToolBox()
        task.switchNextChar(this, postAction = postAction, freeIntro = freeIntro, targetLowCon = targetLowCon)
    }

    open fun sleep(sec: Double, checkCombat: Boolean = true) {
        val previous = task.skipCombatCheck
        if (!checkCombat) task.skipCombatCheck = true
        try {
            task.sleep(sec)
        } finally {
            task.skipCombatCheck = previous
        }
    }

    fun alertSkillFailed() {
        task.logError(task.tr("Click skill failed, check if the keybinding is correct in ok-ww settings!"), notify = true)
        task.screenshot("click_resonance too long, breaking")
    }

    /**
     * Presses resonance until it is no longer available. Returns (clicked, duration, animated).
     * [clickF]: once in the animation and past [animationMinDuration], press F every 0.1 s.
     */
    open fun clickResonance(
        postSleep: Double = 0.0, hasAnimation: Boolean = false, sendClick: Boolean = true,
        animationMinDuration: Double = 0.0, checkCd: Boolean = false, timeOut: Double = 0.0, clickF: Boolean = true,
    ): ResonanceResult {
        var clicked = false
        logger.debug("click_resonance start")
        var lastClick = 0.0
        var lastOp = "click"
        var resonanceClickTime = 0.0
        val start = timeNow()
        var animationStart = 0.0
        var lastFClick = 0.0
        var theTimeOut = if (timeOut == 0.0) SKILL_TIME_OUT else timeOut
        while (true) {
            if (timeNow() - start > theTimeOut) {
                task.inLiberation = false
                if (theTimeOut == 0.0) alertSkillFailed()
                break
            } else if (task.inLiberation && timeNow() - start > 6) {
                task.inLiberation = false
                break
            }
            if (hasAnimation) {
                if (!task.inTeam().inTeam) {
                    task.inLiberation = true
                    val now = timeNow()
                    if (animationStart == 0.0) animationStart = now
                    theTimeOut = SKILL_TIME_OUT
                    if (now - resonanceClickTime > 6) {
                        task.inLiberation = false
                        logger.error("resonance animation too long, breaking")
                    }
                    if (clickF && now - animationStart >= animationMinDuration && now - lastFClick >= 0.1) {
                        task.sendKey("f")
                        lastFClick = now
                    }
                    task.nextFrame()
                    checkCombat()
                    continue
                } else if (task.inLiberation) {
                    task.inLiberation = false
                    logger.debug("click_resonance animated break")
                    break
                }
            }
            checkCombat()
            val now = timeNow()
            if (!resonanceAvailable() && (!hasAnimation || now - start > animationMinDuration)) {
                logger.debug("click_resonance not available break")
                break
            }
            if (timeOut == 0.0 && !hasAnimation && resonanceClickTime != 0.0 &&
                now - resonanceClickTime > RESONANCE_STILL_READY_TIME_OUT
            ) {
                // The icon still reads as ready after pressing (charges, follow-up form, or an ignored press).
                logger.info("click_resonance still available ${"%.1f".format(now - resonanceClickTime)}s after first press, stop")
                break
            }
            logger.debug("click_resonance resonance_available click")
            if (now - lastClick > 0.1) {
                if (sendClick && lastOp == "resonance") {
                    task.click()
                    lastOp = "click"
                    continue
                }
                if (resonanceAvailable()) {
                    if (resonanceClickTime == 0.0) {
                        clicked = true
                        resonanceClickTime = now
                        recordResonanceUse()
                    }
                    lastOp = "resonance"
                    sendResonanceKey()
                    if (hasAnimation) sleep(0.2, checkCombat = false) // animation like Jinhsi
                }
                lastClick = now
            }
            task.nextFrame()
        }
        task.inLiberation = false
        if (clicked) sleep(postSleep)
        val duration = if (resonanceClickTime != 0.0) timeNow() - resonanceClickTime else 0.0
        if (animationStart > 0) addFreezeDuration(resonanceClickTime, timeNow() - animationStart)
        logger.debug("click_resonance end clicked $clicked duration $duration animated ${animationStart > 0}")
        return ResonanceResult(clicked, duration, animationStart > 0)
    }

    open fun sendResonanceKey(postSleep: Double = 0.0, interval: Double = -1.0, downTime: Double = 0.01) {
        _resonanceAvailable = false
        task.sendKey(getResonanceKey(), interval = interval, downTime = downTime, afterSleep = postSleep)
    }

    open fun sendEchoKey(afterSleep: Double = 0.0, interval: Double = -1.0, downTime: Double = 0.01) {
        _echoAvailable = false
        task.sendKey(getEchoKey(), interval = interval, downTime = downTime, afterSleep = afterSleep)
    }

    /** Heavy attack held while [checkFun] (default [isForteFull]) is truthy. Python returns success or None. */
    open fun heavyClickForte(checkFun: (() -> Any?)? = null): Boolean? {
        val check: () -> Any? = checkFun ?: { isForteFull() }
        if (truthy(check())) {
            task.mouseDown()
            val success = truthy(task.waitUntil({ !truthy(check()) }, timeOut = 2.0))
            task.mouseUp()
            sleep(0.05)
            return success
        }
        return null
    }

    open fun sendLiberationKey(afterSleep: Double = 0.0, interval: Double = -1.0, downTime: Double = 0.01) {
        _liberationAvailable = false
        task.sendKey(getLiberationKey(), interval = interval, downTime = downTime, afterSleep = afterSleep)
    }

    fun recordResonanceUse() {
        lastRes = timeNow()
    }

    fun recordLiberationUse() {
        lastLiberation = timeNow()
    }

    fun recordEchoUse() {
        lastEcho = timeNow()
    }

    /** Presses echo. [duration] for held echoes; [timeOut] 0 = summon echo (single press if available). */
    open fun clickEcho(duration: Double = 0.0, sleepTime: Double = 0.0, timeOut: Double = 1.0): Boolean {
        if (timeOut == 0.0 && echoAvailable()) {
            sendEchoKey()
            recordEchoUse()
            logger.debug("click echo")
            return true
        }
        if (task.isOpenWorldAutoCombat() && ringIndex == Elements.FIRE) {
            logger.debug("open world do not use motorcycle echo")
            return false
        }
        logger.debug("click_echo start duration: $duration")
        if (hasCd("echo")) {
            logger.debug("click_echo has cd return ")
            return false
        }
        var clicked = false
        val start = timeNow()
        var lastClick = 0.0
        val t = timeOut + duration
        while (true) {
            if (timeNow() - start > t) {
                logger.info("click_echo time out")
                return false
            }
            if (!echoAvailable() && (duration == 0.0 || !clicked)) break
            val now = timeNow()
            if (duration > 0 && start != 0.0) {
                if (now - start > duration) break
            }
            if (now - lastClick > 0.1) {
                if (!clicked) {
                    recordEchoUse()
                    clicked = true
                }
                sendEchoKey()
                lastClick = now
            }
            if (now - start > SKILL_TIME_OUT) {
                logger.error("click_echo too long $clicked")
                alertSkillFailed()
                break
            }
            task.nextFrame()
        }
        logger.debug("click_echo end $clicked")
        return clicked
    }

    fun isOpenWorldAutoCombat(): Boolean = task.isOpenWorldAutoCombat()

    fun checkCombat() = task.checkCombat()

    /** Resets combat state (intro flags, availability); called whenever the team is re-read. */
    open fun resetState() {
        hasIntro = false
        hasSubDpsIntro = false
        currentCon = 0.0
        lastFullConSwitchTime = -1.0
        hasToolBox = false
        _liberationAvailable = false
        _echoAvailable = false
        _resonanceAvailable = false
    }

    /** Casts liberation. [conLessThan] > 0: only when concerto is below it. Returns true if cast. */
    open fun clickLiberation(
        conLessThan: Double = -1.0, sendClick: Boolean = false, waitIfCdReady: Double = 0.1,
        animationMinDuration: Double = 0.0, clickF: Boolean = true,
    ): Boolean {
        if (!task.useLiberation) return false
        if (conLessThan > 0) {
            if (getCurrentCon() > conLessThan) return false
        }
        logger.debug("click_liberation start")
        var start = timeNow()
        var lastClick = 0.0
        var clicked = false
        if (!task.inLiberation) {
            while (liberationAvailable()) { // clicked and still in team wait for animation
                logger.debug("click_liberation liberation_available click")
                if (sendClick) click(interval = 0.1)
                val now = timeNow()
                if (now - lastClick > 0.1) {
                    sendLiberationKey()
                    if (!clicked) clicked = true
                    lastClick = now
                }
                if (timeNow() - start > SKILL_TIME_OUT) {
                    alertSkillFailed()
                    task.raiseNotInCombat("too long clicking a liberation")
                }
                task.nextFrame()
            }
            if (clicked) {
                if (truthy(task.waitUntil({ !task.inTeam().inTeam }, timeOut = 0.4,
                        postAction = if (sendClick) ({ clickWithInterval() }) else null))
                ) {
                    task.inLiberation = true
                    logger.debug("not in_team successfully casted liberation")
                } else {
                    task.inLiberation = false
                    logger.warning("clicked liberation but no effect")
                    return false
                }
            } else {
                start = timeNow()
                while (!hasCd("liberation") && timeNow() - start < waitIfCdReady) {
                    sendLiberationKey(afterSleep = 0.05)
                    if (truthy(task.waitUntil({ !task.inTeam().inTeam }, timeOut = 0.1))) {
                        task.inLiberation = true
                        logger.debug("not in_team successfully casted liberation")
                    }
                }
                if (!task.inLiberation) return false
            }
        }
        start = timeNow()
        var lastFClick = 0.0
        while (!task.inTeam().inTeam) {
            task.inLiberation = true
            if (!clicked) clicked = true
            if (sendClick) click(interval = 0.1)
            val now = timeNow()
            if (clickF && now - start >= animationMinDuration && now - lastFClick >= 0.1) {
                task.sendKey("f")
                lastFClick = now
            }
            if (now - start > 7) {
                task.inLiberation = false
                task.raiseNotInCombat("too long a liberation, the boss was killed by the liberation")
            }
            task.nextFrame()
        }
        val duration = timeNow() - start
        addFreezeDuration(start, duration)
        recordLiberationUse()
        task.inLiberation = false
        _liberationAvailable = false
        if (clicked) logger.info("click_liberation end $duration")
        return clicked
    }

    /** Character-specific cleanup at the end of combat. */
    open fun onCombatEnd(chars: List<BaseChar?>) {}

    fun addFreezeDuration(start: Double, duration: Double = -1.0, freezeTime: Double = 0.1) =
        task.addFreezeDuration(start, duration, freezeTime)

    fun timeElapsedAccountingForFreeze(start: Double, introMotionFreeze: Boolean = false): Double =
        task.timeElapsedAccountingForFreeze(start, introMotionFreeze)

    open fun getLiberationKey(): String = task.getLiberationKey()
    open fun getEchoKey(): String = task.getEchoKey()
    open fun getResonanceKey(): String = task.getResonanceKey()

    /**
     * Whether this character is a normal, required, or blocked switch target. Higher values are selected first;
     * bands are spaced by 100 so callers can return e.g. `SwitchPriority.HIGH + 1`.
     */
    open fun getSwitchPriority(currentChar: BaseChar? = null, hasIntro: Boolean = false, targetLowCon: Boolean = false): Int =
        SwitchPriority.NORMAL

    fun healerFullConSwitchLocked(): Boolean =
        isHealer && lastFullConSwitchTime >= 0 &&
            timeElapsedAccountingForFreeze(lastFullConSwitchTime) < HEALER_FULL_CON_SWITCH_LOCKOUT

    open fun resonanceAvailable(): Boolean = available("resonance", checkColor = false)

    /** On-field: task.available (icon + CD); off-field: remembered CD only. */
    open fun available(box: String, checkColor: Boolean = true, checkCd: Boolean = true): Boolean =
        if (isCurrentChar) task.available(box, checkColor = checkColor, checkCd = checkCd)
        else !task.hasCd(box, index)

    open fun echoAvailable(): Boolean = available("echo", checkColor = false)

    /** Leftmost extra action button. */
    open fun extraActionAvailable(): Boolean = available("extra_action", checkColor = true, checkCd = false)

    open fun isConFull(): Boolean {
        if (currentCon == 1.0) return true
        return task.isConFull()
    }

    open fun getCurrentCon(): Double {
        if (currentCon == 1.0) return 1.0
        currentCon = task.getCurrentCon()
        return currentCon
    }

    /** MOBILE-HUD (via task.findMouseForte): heavy-attack forte full, by template. */
    open fun isMouseForteFull(): Boolean = task.findMouseForte() != null

    /** MOBILE-HUD (via task.findEForte). */
    open fun isEForteFull(): Boolean = task.findEForte() != null

    /** MOBILE-HUD: white pixels in the PC forte gauge (3840x2160 ref box 2251,1993-2311,2016). */
    open fun isForteFull(): Boolean {
        val box = task.boxOfScreenScaled(3840, 2160, 2251, 1993, 2311, 2016, name = "forte_full", hcenter = true)
        val whitePercent = task.calculateColorPercentage(forteWhiteColor, box)
        box.confidence = whitePercent
        task.drawBoxes("forte_full", box)
        return whitePercent > 0.08
    }

    open fun liberationAvailable(checkColor: Boolean = true): Boolean = available("liberation", checkColor = checkColor)

    open fun normalAttackUntilCanSwitch() {
        task.click()
        while (timeElapsedAccountingForFreeze(lastPerform) < 1.1) task.click(interval = 0.1)
    }

    open fun needFastPerform(): Boolean {
        val currentChar = task.getCurrentChar(raiseException = false)
        for (char in task.chars) {
            if (char == null || char == currentChar) continue
            if (char.getSwitchPriority(currentChar = currentChar, hasIntro = false, targetLowCon = false) >= SwitchPriority.MUST) {
                logger.info("In lock with $char")
                return true
            }
        }
        return false
    }

    open fun waitSwitchCd() {
        val sinceLastSwitch = timeElapsedAccountingForFreeze(lastPerform)
        if (sinceLastSwitch <= 1) {
            logger.debug("wait_switch_cd $sinceLastSwitch")
            continuesNormalAttack(1 - sinceLastSwitch)
        }
    }

    /**
     * Normal attacks for [duration] seconds. Returns the click_resonance result when
     * [clickResonanceIfReadyAndReturn] fired, else null.
     */
    open fun continuesNormalAttack(
        duration: Double, interval: Double = 0.1, afterSleep: Double = 0.0,
        clickResonanceIfReadyAndReturn: Boolean = false, untilConFull: Boolean = false,
    ): ResonanceResult? {
        val start = timeNow()
        while (timeNow() - start < duration) {
            if (clickResonanceIfReadyAndReturn && resonanceAvailable()) return clickResonance()
            if (untilConFull && isConFull()) return null
            task.click()
            sleep(interval)
        }
        sleep(afterSleep)
        return null
    }

    /**
     * Left-click until [condition] is truthy or [timeOut] elapses (frame refreshed each retry). A non-positive
     * timeout checks the condition once without clicking.
     */
    open fun continuesClickUntil(condition: () -> Any?, timeOut: Double, interval: Double = 0.1): Boolean {
        if (timeOut <= 0) return truthy(condition())
        return truthy(
            task.waitUntil(condition, timeOut = timeOut, settleTime = 0.0, preAction = { checkCombat() },
                postAction = { click(interval = interval) })
        )
    }

    /** Sends [key] repeatedly for [duration] seconds. */
    open fun continuesClick(key: String, duration: Double, interval: Double = 0.1) {
        val start = timeNow()
        while (timeNow() - start < duration) task.sendKey(key, interval = interval)
    }

    /** Right clicks (dodge) for [duration] seconds, optionally holding a direction key. */
    open fun continuesRightClick(duration: Double, interval: Double = 0.1, directionKey: String? = null) {
        if (directionKey != null) {
            task.sendKeyDown(directionKey)
            task.nextFrame()
        }
        val start = timeNow()
        while (timeNow() - start < duration) task.click(interval = interval, key = "right")
        if (directionKey != null) task.sendKeyUp(directionKey)
    }

    open fun normalAttack() {
        logger.debug("normal attack")
        checkCombat()
        task.click()
    }

    open fun heavyAttack(duration: Double = 0.6) {
        checkCombat()
        logger.debug("heavy attack start")
        task.mouseDown()
        sleep(duration)
        task.mouseUp()
        sleep(0.01)
        logger.debug("heavy attack end")
    }

    /** MOBILE-HUD: white pixel ratio of the PC resonance skill icon (`box_resonance`). */
    open fun currentResonance(): Double = litRatio(MobileCombatHud.resonance)

    /** MOBILE-HUD: white pixel ratio of the PC echo skill icon (`box_echo`). */
    open fun currentEcho(): Double = litRatio(MobileCombatHud.echo)

    /** MOBILE-HUD: white pixel ratio of the PC liberation skill icon (`box_liberation`). */
    open fun currentLiberation(): Double = litRatio(MobileCombatHud.liberation)

    /** MOBILE-HUD: airborne when the PC levitator icon (`edge_levitator`) is not lit. */
    open fun flying(): Boolean {
        if (!task.hasLavitator) return false
        val percent = task.calculateColorPercentage(textWhiteColor, task.getBoxByName("edge_levitator"))
        return percent < 0.1
    }

    /** With an intro: the char_name of the teammate that switched out last (outro source), else "null". */
    open fun checkOutro(): String? {
        if (!hasIntro) return "null"
        var time = 0.0
        var outro: String? = "null"
        for (char in task.chars) {
            if (char == null || char == this) continue
            if (char.lastSwitchTime > time) {
                time = char.lastSwitchTime
                outro = char.charName
            }
        }
        logger.info("erned outro from $outro")
        return outro
    }

    /** Whether this character was on field when combat was triggered. */
    open fun isFirstEngage(): Boolean {
        val d = lastPerform - task.combatStart
        val result = d >= 0 && d < 0.4
        if (result) logger.info("first engage")
        return result
    }

    /** Whether to hold the switch for now. */
    open fun waitSwitch(): Boolean = false

    open fun switchOtherChar(allowAutoCombat: Boolean = false) {
        val charCount = task.chars.size
        var targetIndex: Int? = null
        for (char in task.chars) {
            if (char != null && char.isHealer && char.index != index &&
                char.getSwitchPriority(currentChar = this, hasIntro = false) > SwitchPriority.NO
            ) {
                targetIndex = char.index
                break
            }
        }
        if (targetIndex == null) {
            for (offset in 1 until charCount) {
                val char = task.chars[(index + offset) % charCount]
                if (char != null && char.getSwitchPriority(currentChar = this, hasIntro = false) > SwitchPriority.NO) {
                    targetIndex = char.index
                    break
                }
            }
        }
        if (targetIndex == null) targetIndex = (index + 1) % charCount
        val nextChar = (targetIndex + 1).toString()
        if (task is AutoCombatTask && !allowAutoCombat) {
            logger.debug("AutoCombatTask, skip switch_other_char")
            return
        }
        logger.debug("$charName on_combat_end $index switch next char: $nextChar")
        val start = timeNow()
        while (timeNow() - start < 6) {
            val (inTeam, currentIndex, _) = task.inTeam()
            if (inTeam && currentIndex != index) {
                for (char in task.chars) if (char != null) char.isCurrentChar = char.index == currentIndex
                break
            }
            // Phone: the member is downed, its portrait opened the revival item popup (PC: its number key). Tapping on
            // for 6 s closed and reopened it, so the check for it after the fight missed it and Farm 4C Echo "finished"
            // without fighting. Hand over to the dead-character handling (revive at a beacon, or stop).
            if (MobileHud.revivePopup(task)) task.raiseNotInCombat("switch_other_char: member $nextChar is downed")
            task.sendKey(nextChar)
            sleep(0.2, false)
        }
        logger.debug("switch_other_char on_combat_end $index switch end")
    }

    /**
     * PC: the locked skull is in the "long" slot (the character shows an action icon). Phone: the attack button
     * shows another icon than this character's idle weapon glyph (see [MobileActionIcon]) and a target is locked.
     */
    open fun hasLongAction(): Boolean = actionIconChanged() == true && task.hasTarget()

    /** PC: the locked skull in the "long2" slot (two action icons); the phone cannot tell one from two icons. */
    open fun hasLongAction2(): Boolean = hasLongAction()

    /** PC: the skull in the "short" slot; never on the phone. */
    open fun hasShortAction(): Boolean = task.hasShortAction() != null

    /**
     * White share of a phone skill button, 0 when the icon is not lit (PC callers test "> 0" for a lit icon: on PC
     * greyed icons have no white pixel at all, on the phone cooldown digits and scenery give a little).
     */
    fun litRatio(b: MobileCombatHud.Button): Double {
        val r = MobileCombatHud.whiteRatio(task, b)
        return if (r > MobileCombatHud.LIT_RATIO) r else 0.0
    }

    /** The attack button shows an action icon instead of the idle one (null: idle icon not learned yet). */
    open fun actionIconChanged(): Boolean? = MobileActionIcon.changed(task, charName)

    /** PC `check_res`-style tests of the action layout (skull in a long slot, locked or not). */
    open fun actionLayoutBox(): Box? =
        if (actionIconChanged() == true) MobileActionIcon.region(task) else null

    /**
     * Break with F. If [checkFOnSwitch] is false nothing is pressed before switching out (call it manually).
     */
    open fun fBreak(checkFOnSwitch: Boolean = false, force: Boolean = false): Boolean {
        if (force) task.sendKey("f", afterSleep = 0.05)
        if (checkFOnSwitch && !this.checkFOnSwitch) return false
        return task.fBreak()
    }
}
