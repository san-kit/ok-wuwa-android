package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.core.ColorRange
import com.okww.engine.core.truthy
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow
import org.opencv.core.Mat

/** Port of src/char/Changli.py. */
class Changli(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    var enhancedNormal = false

    override fun resetState() {
        super.resetState()
        enhancedNormal = false
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (hasIntro && currentChar != null && currentChar.charName in setOf("char_brant")) return SwitchPriority.MUST
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    override fun doPerform() {
        // Python: outro = False (unused)
        checkFOnSwitch = true
        if (hasIntro) {
            continuesNormalAttack(0.3)
            enhancedNormal = true
        }
        var forte = judgeForte()
        if (enhancedNormal) {
            logger.debug("Changli has enhanced")
            continuesNormalAttack(0.2)
            sleep(0.2)
            if (checkOutro() in setOf("char_brant")) {
                sleep(0.2)
                doPerformOutro(judgeForte())
                return switchNextChar()
            }
            if (forte == 3) {
                sleep(0.2)
                forte = judgeForte()
            }
        }
        enhancedNormal = false
        if (forte == 4 || isMouseForteFull()) {
            if (flying()) heavyAttack()
            heavyClickForte { isMouseForteFull() }
            checkFOnSwitch = false
            checkCombat()
            return switchNextChar()
        }
        if (!(forte >= 3 && resonanceAvailable()) && liberationAvailable()) {
            if (liberationAndHeavy()) {
                checkFOnSwitch = false
                return switchNextChar()
            }
        }
        if (flickResonance(sendClick = false)) {
            enhancedNormal = true
            return switchNextChar()
        }
        if (clickEcho()) return switchNextChar()
        continuesNormalAttack(0.1)
        switchNextChar()
    }

    fun doPerformOutro(forte0: Int) {
        var forte = forte0
        if (forte == 3) {
            val start = timeNow()
            var forteTime = start
            var res = true
            while (timeNow() - start < 5) {
                if (res && flickResonance(sendClick = false)) {
                    res = false
                    continue
                }
                click(interval = 0.1)
                if (isMouseForteFull()) {
                    if (timeNow() - forteTime > 0.2) break
                } else {
                    forteTime = timeNow()
                }
                checkCombat()
                task.nextFrame()
            }
            if (isMouseForteFull()) {
                heavyClickForte { isMouseForteFull() }
                sleep(1.0)
            }
        } else if (forte >= 4 || isMouseForteFull()) {
            if (flying()) heavyAttack()
            heavyClickForte { isMouseForteFull() }
            forte = 0
            sleep(1.0)
        }
        if (liberationAvailable() && liberationAndHeavy()) {
            sleep(0.6)
            forte = 0
        }
        if (forte < 3 && flickResonance(sendClick = false)) {
            enhancedNormal = true
            return
        }
        clickEcho()
    }

    fun judgeForte(): Int {
        if (isMouseForteFull()) return 4
        val box = task.boxOfScreenScaled(3840, 2160, 1633, 2004, 2160, 2016, name = "changli_forte", hcenter = true)
        val forte = calculateForteNum(changliRedColor, box, 4, 9, 11, 400.0)
        return forte
    }

    fun liberationAndHeavy(
        conLessThan: Double = -1.0, sendClick: Boolean = false, waitIfCdReady: Double = 0.0, timeout: Double = 5.0,
    ): Boolean {
        if (conLessThan > 0) {
            if (getCurrentCon() > conLessThan) return false
        }
        logger.debug("click_liberation start")
        var start = timeNow()
        var lastClick = 0.0
        var clicked = false
        while (timeNow() - start < waitIfCdReady && !liberationAvailable() && !hasCd("liberation")) {
            logger.debug("click_liberation wait ready $waitIfCdReady")
            if (sendClick) click(interval = 0.1)
            task.nextFrame()
        }
        while (liberationAvailable() && task.inTeam().inTeam) { // clicked and still in team wait for animation
            logger.debug("click_liberation liberation_available click")
            val now = timeNow()
            if (now - lastClick > 0.1) {
                sendLiberationKey()
                if (!clicked) {
                    clicked = true
                    recordLiberationUse()
                }
                lastClick = now
            }
            if (timeNow() - start > timeout) task.raiseNotInCombat("too long clicking a liberation")
            task.nextFrame()
        }
        if (clicked) {
            if (truthy(task.waitUntil({ !task.inTeam().inTeam }, timeOut = 0.4))) {
                task.inLiberation = true
                logger.debug("not in_team successfully casted liberation")
            } else {
                task.inLiberation = false
                logger.warning("clicked liberation but no effect")
                return false
            }
        }
        start = timeNow()
        var hold = false
        while (!task.inTeam().inTeam) {
            task.inLiberation = true
            if (!clicked) {
                clicked = true
                recordLiberationUse()
            }
            if (sendClick) click(interval = 0.1)
            if (timeNow() - start > 1.5 && !hold) {
                task.mouseDown()
                hold = true
            }
            if (timeNow() - start > 7) {
                task.inLiberation = false
                task.raiseNotInCombat("too long a liberation, the boss was killed by the liberation")
            }
            task.nextFrame()
        }
        val duration = timeNow() - start
        addFreezeDuration(start, duration)
        task.inLiberation = false
        if (clicked) {
            logger.info("click_liberation end $duration")
            task.waitUntil({ task.inTeam().inTeam && isMouseForteFull() }, timeOut = 0.6)
            task.waitUntil({ task.inTeam().inTeam && !isMouseForteFull() }, timeOut = 0.6)
        }
        task.mouseUp()
        checkCombat()
        return clicked
    }

    fun flickResonance(timeOut: Double = 0.2, sendClick: Boolean = true): Boolean {
        if (sendClick && resonanceAvailable()) {
            task.waitUntil({ currentResonance() > 0 }, postAction = { clickWithInterval() }, timeOut = 0.2)
        }
        if (currentResonance() > 0 && resonanceAvailable()) {
            task.waitUntil({ !resonanceAvailable() }, postAction = { sendResonanceKey() }, timeOut = timeOut)
            return true
        }
        return false
    }

    fun judgeFrequncyAndAmplitude(gray: Mat, minFreq: Int, maxFreq: Int, minAmp: Double): Boolean {
        val (frequncy, amplitude) = forteFrequencyAmplitude(gray) ?: return false
        logger.debug("forte with freq $frequncy & amp $amplitude")
        return (frequncy in minFreq..maxFreq) || amplitude >= minAmp
    }

    fun calculateForteNum(
        forteColor: ColorRange, box: Box, num: Int = 1, minFreq: Int = 39, maxFreq: Int = 41, minAmp: Double = 50.0,
    ): Int {
        val image = colorMaskOfBox(task, box, forteColor)
        val forte = forteNumByColumns(image, num) { judgeFrequncyAndAmplitude(it, minFreq, maxFreq, minAmp) }
        logger.info("Frequncy analysis with forte $forte")
        return forte
    }
}

private val changliRedColor = ColorRange.rgb(240, 255, 85, 105, 95, 115)
