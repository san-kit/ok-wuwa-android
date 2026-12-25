package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.core.ColorRange
import com.okww.engine.core.truthy
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow
import java.math.BigDecimal
import java.math.RoundingMode

/** Python Zani.py `State` enum (renamed: Phoebe.py also defines a `State`). */
enum class ZaniState(val value: Int) {
    FORTE_FULL(1),
    CON_FULL(2),
    DONE(3),
    FAILED(4),
    INTERRUPTED(5),
}

private val zani_light_color = ColorRange.rgb(245, 255, 245, 255, 205, 225)
private val zani_blazes_color = ColorRange.rgb(231, 257, 239, 255, 171, 201)
private val zani_forte_color = ColorRange.rgb(239, 255, 222, 255, 156, 196)

/** Port of src/char/Zani.py. */
class Zani(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    var liberationTime = 0.0
    var inLiberation = false
    /** Python Decimal (quantized to 0.01, ROUND_UP) or -1. */
    var blazes = -1.0
    var blazesThreshold = -1.0
    var charPhoebe: Phoebe? = null
    var crisisTime = -1.0
    var nightfallTime = -1.0
    @get:JvmName("stateValue")
    @set:JvmName("stateValue")
    var state = 0
    var chairTime = -1.0
    var lastLiber2 = -1.0
    var dodgeTime = -1.0
    var attackBreakthroughTime = -1.0

    init {
        introMotionFreezeDuration = 1.42
        checkFOnSwitch = false
    }

    override fun resetState() {
        charPhoebe = null
        blazesThreshold = -1.0
        chairTime = -1.0
        super.resetState()
    }

    override fun doPerform() {
        if (blazesThreshold == -1.0) decideTeammate()

        // 等待落地/入场动画，click=False 避免打出无意义普攻
        waitDown()
        checkLiber()

        // 大招状态（branch 0）：保留基线 nightfall/liber2 逻辑
        if (inLiberation) {
            logger.info("in liberation")
            state = 1
            if (shouldEndLiberation()) clickLiber2() else nightfallCombo()
            switchNextChar()
            return
        }

        state = 0
        fBreak()
        crisisTime = -1.0 // 清除上轮可能遗留的过期计时

        // 读屏：焰光、forte 状态、E 图标亮度、大招可用性（缓存一次，全程使用）
        updateBlazes()
        val forteFull = isEForteFull()
        var eAvailable = currentResonance() > 0.05
        var liberAvail = liberationAvailable()
        if (hasIntro && blazes >= 1 && !liberAvail) {
            sleep(0.2, checkCombat = false)
            liberAvail = liberationAvailable()
            eAvailable = currentResonance() > 0.05
        }
        val predicted = blazes + 0.1

        logger.info(
            "Zani entry: blazes=$blazes threshold=$blazesThreshold " +
                "forte_full=$forteFull e_avail=$eAvailable predicted=${"%.2f".format(predicted)} " +
                "liber_avail=$liberAvail has_intro=$hasIntro"
        )

        // 场景3：焰光拉满（1.0）且大招可用 → 直接开大
        // 0.96 can appear for both full and not-full bars; only 1.00 is safe for direct liberation.
        if (blazes >= 1 && liberAvail) {
            logger.info("scene3: blazes full, liberation available, direct liberation")
            if (!_tryLiberation()) {
                sleep(0.1)
                _tryLiberation()
            }
            switchNextChar()
            return
        }

        // scene4: enhanced E ready; cast once, then liberate if needed.
        if (forteFull) {
            logger.info("scene4: enhanced E ready, predicted=${"%.2f".format(predicted)}")
            val shouldLiberate = predicted >= blazesThreshold
            val success = crisisResponseProtocolCombo()
            if (success && shouldLiberate && liberationAvailable()) {
                logger.info("scene4: enhanced E -> liberate")
                _tryLiberation(waitCrisis = true)
            } else {
                logger.info("scene4: enhanced E -> switch")
            }
            switchNextChar()
            return
        }

        // 场景1：普通E 可用，焰光未满 → 完全沿用基线 crisis_response_protocol_combo
        // 内部已包含：E → 持续普攻/蓄力攒 forte → 强化E命中，不再需要自定义 E+一次普攻的写死序列
        if (eAvailable) {
            logger.info("scene1: normal E available, predicted=${"%.2f".format(predicted)}")
            val success = crisisResponseProtocolCombo()
            // combo 结束后即时检查一次大招。
            if (success && blazes >= blazesThreshold) {
                if (liberationAvailable()) {
                    logger.info("scene1: liberate after enhanced E")
                    _tryLiberation(waitCrisis = true)
                }
            }
            switchNextChar()
            return
        }

        // 场景2：E 在 CD → 普攻直到可切人
        logger.info("scene2: E on CD, normal attack until can switch")
        normalAttackUntilCanSwitch()
        switchNextChar()
    }

    // ─── 新增辅助方法 ───────────────────────────────────────────────
    private fun _tryLiberation(waitCrisis: Boolean = false): Boolean {
        if (waitCrisis) {
            waitCrisisProtocolEnd()
            updateBlazes()
        }
        if (echoAvailable()) clickEcho(timeOut = 0.0)
        if (clickLiberation(sendClick = true)) {
            _liberationFollowup()
            return true
        }
        return false
    }

    /** click_liberation 成功后进入大招态的固定收尾序列。 */
    private fun _liberationFollowup() {
        crisisTime = -1.0
        state = 1
        inLiberation = true
        liberationTime = timeNow()
        checkLiber()
        continuesRightClick(0.05)
        continuesNormalAttack(0.15)
        nightfallCombo(cancelLastSmash = true)
        sleep(0.1)
        if (isMouseForteFull()) nightfallCombo()
    }

    // ─── 基线方法（原样保留）──────────────────────────────────────────

    fun basicAttackBreakthroughCombo(): ZaniState {
        if (isEForteFull()) return ZaniState.FORTE_FULL
        logger.info("basic attack - breakthrough")
        val result = basicAttackBreakthrough()
        if (result != ZaniState.DONE) return result
        attackBreakthroughTime = timeNow()
        return ZaniState.DONE
    }

    /** Python returns None in every path (callers test it for truthiness). */
    fun clickLiber2(): Boolean {
        var start = timeNow()
        task.inLiberation = true
        var sendKey = true
        val notLiberBox = task.boxOfScreenScaled(2560, 1440, 1909, 1274, 1957, 1322, name = "zani_not_liber_box", hcenter = true)
        while (task.findOne("target_enemy_long_inner", box = notLiberBox, threshold = 0.75) == null) {
            if (timeNow() - start > 6) {
                task.inLiberation = false
                if (!checkLiber()) updateBlazes()
                return false
            }
            if (currentResonance() == 0.0) start = timeNow()
            else if (timeNow() - start > 1.5) sendKey = false
            if (sendKey) sendLiberationKey()
            task.nextFrame()
        }
        task.inLiberation = false
        val current = timeNow()
        val duration = 2.25
        if (current - start >= duration) {
            lastLiber2 = current
            addFreezeDuration(current - duration, duration, 0.0)
            logger.info("clicked liber2")
        }
        inLiberation = false
        blazes = -1.0
        liberationTime = -1.0
        state = 0
        return false
    }

    fun shouldEndLiberation(timeOnly: Boolean = false): Boolean {
        if (liberationTimeLeft() < 1.7) {
            logger.info("Liberation is about to end, perform liberation2")
            return true
        }
        if (timeOnly || isNightfallReady()) return false
        if (waitResonanceNotGray(sendClick = true, liberTimeCheck = true) == ZaniState.INTERRUPTED) {
            logger.info("Nightfall interrupted, perform liberation2")
            return true
        }
        if (!isMouseForteFull()) {
            logger.info("Cannot perform another nightfall, perform liberation2")
            return true
        }
        return false
    }

    fun liberationTimeLeft(): Double {
        if (!inLiberation || liberationTime <= 0) return 0.0
        val result = 20 - timeElapsedAccountingForFreeze(liberationTime)
        logger.debug("liberation_lasted: $result")
        return result
    }

    fun nightfallCombo(cancelLastSmash: Boolean = false) {
        logger.info("perform nightfall_combo")
        var start = timeNow()
        if (!isNightfallReady()) {
            while (!isNightfallReady() || timeNow() - start < 1.6) {
                click()
                if (timeNow() - start > 3.5 || !inLiberation) return
                if (shouldEndLiberation(timeOnly = true) && clickLiber2()) return
                checkCombat()
                task.nextFrame()
            }
        }
        continuesNormalAttack(0.5)
        if (cancelLastSmash) {
            logger.info("cancel nightfall last smash")
            start = timeNow()
            while (isNightfallReady(threshold = 0.035)) {
                if (timeNow() - start > 2.5) break
                click()
                task.nextFrame()
            }
            sleep(0.25, checkCombat = false)
            continuesRightClick(0.1)
        } else {
            nightfallTime = timeNow()
        }
    }

    fun isNightfallReady(threshold: Double = 0.15): Boolean {
        val box = task.boxOfScreenScaled(2560, 1440, 1853, 1233, 1964, 1344, name = "zani_attack", hcenter = true)
        task.drawBoxes(box.name, box)
        val lightPercent = calculateColorPercentageInMasked(zani_light_color, box, 0.425, 0.490)
        logger.debug("nightfall_percent $lightPercent")
        return lightPercent > threshold
    }

    fun calculateColorPercentageInMasked(targetColor: ColorRange, box: Box, maskR1Ratio: Double = 0.0, maskR2Ratio: Double = 0.0): Double =
        ringMaskedColorPercentage(task.frame, box, targetColor, maskR1Ratio, maskR2Ratio)

    fun nightfallTimeLeft(): Double {
        if (nightfallTime <= 0) return 0.0
        val result = 2.2 - timeElapsedAccountingForFreeze(nightfallTime, introMotionFreeze = true)
        if (nightfallTime <= 0) {
            nightfallTime = -1.0
            return 0.0
        }
        logger.debug("nightfall_time_left: $result")
        return result
    }

    fun standardDefenseProtocolCombo(): ZaniState {
        if (isEForteFull()) return ZaniState.FORTE_FULL
        if (resonanceAvailable()) {
            logger.info("perform standard_defense_protocol")
            clickResonance(sendClick = false)
            sleep(0.2)
            continuesNormalAttack(0.2)
            return ZaniState.DONE
        }
        return ZaniState.FAILED
    }

    fun basicAttackBreakthrough(): ZaniState {
        var waitChair = 1.2
        var result: ZaniState
        if (chairTime == -1.0) {
            result = standardDefenseProtocolCombo()
            if (result == ZaniState.FAILED) {
                val sleep = 0.3 - (timeNow() - dodgeTime)
                result = waitForteFull(sleep)
                if (result != ZaniState.DONE) return result
                task.mouseDown()
                result = waitForteFull(0.6)
                if (result != ZaniState.DONE) return result
                task.mouseUp()
                waitChair = 1.15
                result = waitForteFull(0.85, sendClick = true)
                if (result != ZaniState.DONE) return result
            } else if (result == ZaniState.FORTE_FULL) {
                return ZaniState.FORTE_FULL
            }
        } else {
            waitChair -= (timeNow() - chairTime)
            chairTime = -1.0
        }
        result = waitForteFull(waitChair)
        if (result != ZaniState.DONE) return result
        continuesNormalAttack(0.2)
        return result
    }

    fun crisisResponseProtocolCombo(): Boolean {
        logger.info("perform crisis_response_protocol")
        checkCombat()
        if (!isEForteFull()) {
            var result = ZaniState.DONE
            for (i in 0 until 1) {
                result = basicAttackBreakthrough()
                if (result != ZaniState.DONE) break
                result = waitForteFull(2.2, checkForte = true)
                if (result != ZaniState.DONE) {
                    break
                } else {
                    continuesRightClick(0.05)
                    dodgeTime = timeNow()
                }
            }
            if (result != ZaniState.FORTE_FULL && !isEForteFull()) {
                logger.info("crisis_response_protocol not FORTE_FULL")
                return false
            }
        }
        val start = timeNow()
        waitUntil({ !isEForteFull() }, postAction = { sendResonanceKey() }, timeOut = 1.0)
        val current = timeNow()
        logger.debug("cast resonance duration ${current - start}")
        if (current - start < 0.35) {
            logger.info("failed casting crisis_response_protocol, duration ${current - start}")
            return false
        }
        crisisTime = current
        return true
    }

    /** Python Decimal quantized to 0.001 (ROUND_HALF_UP). */
    fun getForte(): Double {
        val box = task.boxOfScreenScaled(3840, 2160, 1628, 1997, 2183, 2003, name = "zani_forte", hcenter = true)
        task.drawBoxes(box.name, box)
        val raw = task.calculateColorPercentage(zani_forte_color, box)
        val fortePercent = BigDecimal(raw.toString()).setScale(3, RoundingMode.HALF_UP)
        logger.debug("forte_percent $fortePercent")
        return fortePercent.toDouble()
    }

    fun checkForteAction(): () -> Boolean {
        val lastCheckTime = doubleArrayOf(0.0)
        val lastValue = doubleArrayOf(-1.0)
        val startedChecking = booleanArrayOf(false)
        val startTime = doubleArrayOf(timeNow())

        return preAction@{
            val currentTime = timeNow()
            val elapsed = currentTime - startTime[0]
            if (elapsed > 0.8) startedChecking[0] = true
            if (!startedChecking[0]) return@preAction false
            if (currentTime - lastCheckTime[0] >= 0.2) {
                val currentValue = getForte()
                if (lastValue[0] > 0) {
                    val gap = currentValue - lastValue[0]
                    logger.info("check_forte gap: $gap current_value: $currentValue")
                    if (gap < 0.01 && !isEForteFull()) {
                        continuesRightClick(0.05)
                        dodgeTime = timeNow()
                        return@preAction true
                    }
                }
                lastValue[0] = currentValue
                lastCheckTime[0] = currentTime
            }
            false
        }
    }

    fun waitForteFull(timeout: Double = 1.0, sendClick: Boolean = false, checkForte: Boolean = false, settleTime: Double = 0.0): ZaniState {
        if (timeout <= 0) return ZaniState.DONE
        var condition2: () -> Any? = { flying() }
        val postAction: () -> Unit = if (sendClick) ({ clickWithInterval() }) else ({})
        if (checkForte) {
            val preActionFn = checkForteAction()
            condition2 = { flying() || preActionFn() }
        }
        val result = waitUntil({ isEForteFull() }, condition2 = condition2, postAction = postAction, timeOut = timeout, settleTime = settleTime)
        return if (result == ZaniState.INTERRUPTED) ZaniState.INTERRUPTED
        else if (truthy(result)) ZaniState.FORTE_FULL
        else ZaniState.DONE
    }

    /** Zani's own wait loop: true, false or [ZaniState.INTERRUPTED] when [condition2] fires. */
    fun waitUntil(
        condition: () -> Any?, condition2: () -> Any? = { null }, postAction: () -> Unit = {}, timeOut: Double = 0.0,
        settleTime: Double = 0.0,
    ): Any {
        if (timeOut <= 0) return false
        val start = timeNow()
        var stableStart: Double? = null
        var once = true
        while (timeNow() - start < timeOut) {
            if (truthy(condition())) {
                if (settleTime == 0.0) return true
                if (stableStart == null) stableStart = timeNow()
                else if (timeNow() - stableStart >= settleTime) return true
            } else {
                stableStart = null
            }
            if (truthy(condition2())) return ZaniState.INTERRUPTED
            if (once) {
                checkCombat()
                once = false
            }
            postAction()
            task.nextFrame()
        }
        return false
    }

    fun crisisTimeLeft(): Double {
        if (crisisTime <= 0) return 0.0
        val result = 1.6 - timeElapsedAccountingForFreeze(crisisTime, introMotionFreeze = true)
        logger.debug("crisis_time_left: $result")
        return result
    }

    /** Python returns State.DONE or None. */
    fun waitCrisisProtocolEnd(): ZaniState? {
        if (crisisTimeLeft() <= 0) return ZaniState.DONE
        if (lastRes > 0 && timeElapsedAccountingForFreeze(lastRes) < 5) {
            waitUntil({ crisisTimeLeft() <= 0 }, timeOut = 2.0)
        } else {
            waitResonanceNotGray()
        }
        return null
    }

    fun decideTeammate() {
        val char = task.hasChar(Phoebe::class.java)
        if (char != null) {
            charPhoebe = char
            blazesThreshold = 0.6
        } else {
            blazesThreshold = 0.4
        }
    }

    fun updateBlazes() {
        val box = task.boxOfScreenScaled(3840, 2160, 1627, 2014, 2176, 2017, name = "zani_blazes", hcenter = true)
        val raw = task.calculateColorPercentage(zani_blazes_color, box)
        val blazesPercent = BigDecimal(raw.toString()).setScale(2, RoundingMode.UP)
        blazes = blazesPercent.toDouble()
        logger.debug("blazes_percent $blazesPercent")
    }

    fun isPrepared(): Boolean {
        if (isCurrentChar) updateBlazes()
        if (blazes >= blazesThreshold) return true
        val phoebe = charPhoebe
        if (phoebe != null && (phoebe.state["outro"] ?: 0) >= 1 && blazes >= 0.4) return true
        return false
    }

    /**
     * Python discards the inner wait_until result and returns None, so the caller's `== State.INTERRUPTED` check
     * never fires; kept as is (always null).
     */
    fun waitResonanceNotGray(sendClick: Boolean = false, liberTimeCheck: Boolean = false, timeout: Double = 2.5): ZaniState? {
        val postAction: () -> Unit = if (sendClick) ({ clickWithInterval() }) else ({})
        val condition2: () -> Any? = if (liberTimeCheck) ({ liberationTimeLeft() < 1.7 }) else ({ null })
        waitUntil({ currentResonance() != 0.0 }, condition2 = condition2, postAction = postAction, timeOut = timeout, settleTime = 0.1)
        return null
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (inLiberation) return SwitchPriority.MUST
        if (hasIntro && crisisTimeLeft() > 0) return SwitchPriority.NO
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    override fun waitSwitch(): Boolean {
        if (hasIntro && nightfallTimeLeft() > 0) {
            logger.debug("has_intro $hasIntro, wait nightfall end")
            if (nightfallTimeLeft() > 0 && liberationTimeLeft() >= 2) return true
        }
        return false
    }

    fun checkLiber(): Boolean {
        if (!task.inTeamAndWorld()) return inLiberation
        val notLiberBox = task.boxOfScreenScaled(2560, 1440, 1909, 1274, 1957, 1322, name = "zani_not_liber_box", hcenter = true)
        val liberBox = task.boxOfScreenScaled(2560, 1440, 1779, 1273, 1830, 1322, name = "zani_liber_box", hcenter = true)
        if (task.findOne("target_enemy_long_inner", box = notLiberBox, threshold = 0.75) != null) {
            inLiberation = false
        } else if (task.findOne("target_enemy_long_inner", box = liberBox, threshold = 0.75) != null) {
            inLiberation = true
        }
        return inLiberation
    }

    fun getState(): Int {
        if (state == 1 && liberationTimeLeft() <= 0) {
            blazes = -1.0
            state = 0
        }
        return state
    }
}
