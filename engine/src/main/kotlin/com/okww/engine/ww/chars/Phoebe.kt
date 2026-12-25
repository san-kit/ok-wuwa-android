package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.core.ColorRange
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow
import org.opencv.core.Mat

/** Python Phoebe.py `State` enum (renamed: Zani.py also defines a `State`). */
enum class PhoebeState(val value: Int) {
    SUCCESS(1),
    UNAVAILABLE(2),
    TIMEOUT(3),
}

private val phoebe_blue_color = ColorRange.rgb(124, 134, 176, 186, 250, 255)

@Suppress("unused")
private val phoebe_light_color = ColorRange.rgb(250, 255, 250, 255, 175, 185)
private val phoebe_forte_light_color = ColorRange.rgb(240, 255, 240, 255, 165, 195)
private val phoebe_forte_blue_color = ColorRange.rgb(225, 255, 225, 255, 190, 225)
private val phoebe_star_light_color = ColorRange.rgb(235, 255, 220, 250, 160, 190)
private val phoebe_star_blue_color = ColorRange.rgb(240, 255, 240, 255, 240, 255)

private fun newPhoebeActionState(): MutableMap<String, Int> = linkedMapOf(
    "enter_status" to 0,
    "starflash_combo" to 0,
    "liberation" to 0,
    "outro" to 0,
    "priority_liberation_cast" to 0,
)

/** Port of src/char/Phoebe.py. */
class Phoebe(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    var performIntro = 0
    /** 0 = undecided, 1 = attacker, 2 = support. */
    var attribute = 0
    var starAvailable = false
    var charZani: Zani? = null
    var attributeMismatch = false
    var firstRotationDone = false
    var state: MutableMap<String, Int> = newPhoebeActionState()

    private fun incState(key: String) {
        state[key] = (state[key] ?: 0) + 1
    }

    override fun resetState() {
        super.resetState()
        performIntro = 0
        attribute = 0
        starAvailable = false
        charZani = null
        firstRotationDone = false
    }

    override fun doPerform() {
        lastOutroTime = -1.0
        val start = timeNow()
        if (attribute == 0) decideTeammate()
        if (hasIntro) {
            continuesNormalAttack(1.5)
        } else {
            // 非变奏切人后会自然接一段普攻，先等它结算协奏，再抢大招。
            sleep(0.01)
        }
        _tryLiberationNow()

        if (attribute == 1) clickEcho(timeOut = 0.0)
        if (flying()) {
            logger.info("flying")
            continuesNormalAttack(0.1)
            switchNextChar()
            return
        }

        val attributeMismatch = checkAttributeMismatch()

        if (attribute == 2 && charZani != null) {
            if (!starAvailable) absolutionOrConfession()
            if (zaniLinkage()) {
                switchNextChar()
                return
            }
        }

        val waitUiTime = 0.35 - (timeNow() - start)
        if (waitUiTime > 0 && starAvailable && judgeForte() == 0) {
            logger.info("wait for UI")
            continuesNormalAttack(waitUiTime)
        }

        val statusEntered = absolutionOrConfession()
        checkCombat()
        if ((!attributeMismatch || statusEntered == PhoebeState.SUCCESS) &&
            starAvailable &&
            clickLiberation(sendClick = true)
        ) {
            incState("liberation")
            state["priority_liberation_cast"] = 1
            checkCombat()
        }
        if (statusEntered == PhoebeState.SUCCESS || judgeForte() > 0) {
            starflashCombo()
            // 第一次重击后检查大招（可插入），无论是否触发都继续打第二次重击
            _tryLiberationNow()
            if (attribute == 2 &&
                (state["starflash_combo"] ?: 0) < 2 &&
                getZaniState() != 1
            ) {
                logger.info("phoebe: try second starflash_combo")
                starflashCombo()
            }
        }
        _tryLiberationNow()
        if (resonanceAvailable()) {
            if (attribute == 2) {
                // 第一轮未完成时跳过共鸣点击，避免触发非蓝色重击打断普攻填协奏
                if (!confessionReady() && firstRotationDone) clickResonanceOnce()
            } else {
                clickResonance()
            }
            _ensureFirstRotationCon()
            switchNextChar()
            return
        }
        continuesNormalAttack(0.1)
        _ensureFirstRotationCon()
        switchNextChar()
    }

    /** 第一轮切人前确保协奏打满，之后不再限制。 */
    private fun _ensureFirstRotationCon() {
        if (!firstRotationDone) {
            firstRotationDone = true
            if (!isConFull()) {
                logger.info("phoebe: first rotation, wait for full con")
                continuesNormalAttack(5.0, untilConFull = true)
            }
        }
    }

    /** Python returns True or None. */
    fun zaniLinkage(): Boolean {
        logger.debug("zani linkage")
        val zani = charZani!!
        val result = getZaniState()
        if (zani.blazes >= 0.9) {
            logger.info("stop applying spectro frazzle")
            if (!resonanceAvailable()) {
                if (result == 0 || zani.liberationTimeLeft() > 3) continuesNormalAttack(1.0, interval = 0.15)
            } else {
                // 首轮跳过 E；之后 confession 已经就绪时也不要短按 E，避免打断协奏轴。
                if (firstRotationDone && !confessionReady()) clickResonance(sendClick = false)
            }
            return true
        }
        if (result == 1) {
            castRemainingSkills()
            return true
        }
        return false
    }

    fun checkAttributeMismatch(): Boolean {
        logger.debug("check attribute mismatch")
        val box = task.boxOfScreenScaled(3840, 2160, 1890, 2010, 1915, 2030, name = "phoebe_middle_star", hcenter = true)
        task.drawBoxes(box.name, box)
        val starLightPercent = task.calculateColorPercentage(phoebe_star_light_color, box)
        logger.debug("middle_star_light_percent $starLightPercent")
        val starBluePercent = task.calculateColorPercentage(phoebe_star_blue_color, box)
        logger.debug("middle_star_blue_percent $starBluePercent")
        val attribute: Int
        if (starLightPercent > 0.25 || starBluePercent > 0.25) {
            attribute = if (starLightPercent > starBluePercent) 1 else 2
        } else {
            starAvailable = false
            return false
        }
        if (this.attribute != attribute) {
            logger.info("attribute mismatch")
            val oldAttribute = this.attribute
            this.attribute = attribute
            castRemainingSkills(liber = false)
            this.attribute = oldAttribute
            return true
        }
        return false
    }

    fun castRemainingSkills(liber: Boolean = true): Double {
        var start = -1.0
        val skillCount = when (attribute) {
            1 -> 4
            2 -> 2
            else -> return start
        }
        logger.info("cast remaining skills")
        for (i in 0 until skillCount) {
            if (liber && (state["liberation"] ?: 0) < 1) {
                if (liberationAvailable() && clickLiberation(sendClick = false)) incState("liberation")
            }
            if (judgeForte() > 0) {
                starflashCombo()
                task.nextFrame()
                start = timeNow()
            }
        }
        return start
    }

    fun judgeForte(): Int {
        val box = task.boxOfScreenScaled(3840, 2160, 1633, 2004, 2160, 2014, name = "phoebe_forte1", hcenter = true)
        return if (attribute == 1) calculateForteNum(phoebe_forte_light_color, box, 4, 9, 11, 25.0)
        else calculateForteNum(phoebe_forte_blue_color, box, 2, 18, 20, 50.0)
    }

    fun starflashCombo() {
        logger.info("perform starflash_combo")
        val start = timeNow()
        var checkForte = start
        val condition = getPrayerCondition()
        if (!condition() && !heavyAttackReady()) {
            while (!heavyAttackReady()) {
                if (flying()) shorekeeperAutoDodge()
                click()
                if (timeNow() - start > 5) return
                if (timeNow() - checkForte > 1) {
                    if (condition() || judgeForte() == 0) return
                } else {
                    checkForte = timeNow()
                }
                checkCombat()
                task.nextFrame()
            }
            continuesRightClick(0.05)
        }
        if (performHeavyAttack()) incState("starflash_combo")
    }

    fun performHeavyAttack(): Boolean {
        if (absolutionOrConfession() == PhoebeState.UNAVAILABLE) {
            logger.info("perform heavy_attack")
            var flying = false
            var outerStart = timeNow()
            while (heavyAttackReady()) {
                if (timeNow() - outerStart > 2) return false
                task.mouseDown()
                val mouseHoldStart = timeNow()
                while (timeNow() - mouseHoldStart < 0.5) {
                    if (!heavyAttackReady()) {
                        task.mouseUp()
                        return true
                    }
                    flying = flying()
                    if (flying) break
                    task.nextFrame()
                }
                task.mouseUp()
                if (flying) {
                    logger.info("flying")
                    task.waitUntil({ !flying() }, postAction = { click(interval = 0.1, afterSleep = 0.1) }, timeOut = 2.0)
                    outerStart = timeNow()
                }
                checkCombat()
                task.nextFrame()
            }
            return true
        }
        return false
    }

    fun clickResonanceOnce(): Boolean {
        val start = timeNow()
        while (resonanceAvailable()) {
            checkCombat()
            if (timeNow() - start > 0.5) return true
            sendResonanceKey()
            task.nextFrame()
        }
        return false
    }

    fun confessionReady(): Boolean {
        val box = task.boxOfScreenScaled(2560, 1440, 2110, 1236, 2217, 1343, name = "phoebe_resonance", hcenter = false)
        task.drawBoxes(box.name, box)
        val bluePercent = calculateColorPercentageInMasked(phoebe_blue_color, box, 0.425, 0.490)
        logger.debug("blue_percent $bluePercent")
        return bluePercent > 0.15
    }

    fun heavyAttackReady(): Boolean = isForteFull()

    fun calculateColorPercentageInMasked(targetColor: ColorRange, box: Box, maskR1Ratio: Double = 0.0, maskR2Ratio: Double = 0.0): Double =
        ringMaskedColorPercentage(task.frame, box, targetColor, maskR1Ratio, maskR2Ratio)

    fun getPrayerCondition(): () -> Boolean =
        if (!checkMiddleStar()) ({ isForteFull() })
        else if (confessionReady()) ({ confessionReady() })
        else ({ false })

    fun absolutionOrConfession(): PhoebeState {
        task.waitInTeamAndWorld(timeOut = 3.0, raiseIfNotFound = false)
        val condition = getPrayerCondition()
        val keyDown: () -> Unit
        val keyUp: () -> Unit
        if (attribute == 2) {
            keyDown = { task.sendKeyDown(getResonanceKey()) }
            keyUp = { task.sendKeyUp(getResonanceKey()) }
        } else {
            keyDown = { task.mouseDown() }
            keyUp = { task.mouseUp() }
        }
        if (condition()) {
            var outerStart = timeNow()
            while (condition()) {
                if (timeNow() - outerStart > 2) return PhoebeState.TIMEOUT
                keyDown()
                val keyHoldStart = timeNow()
                while (condition() || timeNow() - keyHoldStart < 0.4) {
                    if (timeNow() - keyHoldStart > 1) break
                    task.nextFrame()
                }
                keyUp()
                if (flying()) {
                    logger.info("flying")
                    task.waitUntil({ !flying() }, postAction = { click(interval = 0.1, afterSleep = 0.1) }, timeOut = 2.0)
                    outerStart = timeNow()
                }
                task.nextFrame()
            }
            if (attribute == 2) logger.info("Enters confession status") else logger.info("Enters absolution status")
            continuesRightClick(0.05)
            starAvailable = true
            resetAction()
            incState("enter_status")
            return PhoebeState.SUCCESS
        }
        return PhoebeState.UNAVAILABLE
    }

    /** 每个主要动作前检查大招，可用就立即释放，返回True表示已释放 */
    private fun _tryLiberationNow(): Boolean {
        if (starAvailable && !flying() && liberationAvailable()) {
            if (clickLiberation(sendClick = true)) {
                incState("liberation")
                state["priority_liberation_cast"] = 1
                checkCombat()
                return true
            }
        }
        return false
    }

    private fun _tryCastLiberationBeforeSwitch(): Boolean {
        // 有大放大:flying / zani_linkage / 共鸣等提前切人的分支可能带着可用大招切走,
        // 在此切人前补放一次。加保护:仅辅助型、不在空中、每轮不重复放
        if (attribute != 2) return false
        if ((state["priority_liberation_cast"] ?: 0) != 0) return false
        if (!starAvailable || flying()) return false
        if (!liberationAvailable()) return false
        logger.info("cast available liberation before switch")
        if (clickLiberation(sendClick = true)) {
            state["priority_liberation_cast"] = 1
            incState("liberation")
            checkCombat()
            return true
        }
        return false
    }

    override fun switchNextChar(postAction: ((BaseChar, Boolean) -> Unit)?, freeIntro: Boolean, targetLowCon: Boolean) {
        _tryCastLiberationBeforeSwitch()
        if (attribute == 2 && isConFull()) {
            clickEcho()
            incState("outro")
        }
        super.switchNextChar(postAction, freeIntro, targetLowCon)
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (!hasIntro && lastOutroTime > 0 &&
            timeElapsedAccountingForFreeze(lastOutroTime, introMotionFreeze = true) < 4.5
        ) {
            logger.info("performing outro, switch priority no")
            return SwitchPriority.NO
        }
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    fun checkMiddleStar(): Boolean {
        if (starAvailable) return true
        val box = task.boxOfScreenScaled(3840, 2160, 1890, 2010, 1915, 2030, name = "phoebe_middle_star", hcenter = true)
        if (attribute == 1) {
            val fortePercent = task.calculateColorPercentage(phoebe_star_light_color, box)
            logger.debug("middle_star_light_percent $fortePercent")
            if (fortePercent > 0.25) {
                starAvailable = true
                return true
            }
        } else if (attribute == 2) {
            val fortePercent = task.calculateColorPercentage(phoebe_star_blue_color, box)
            logger.debug("middle_star_blue_percent $fortePercent")
            if (fortePercent > 0.25) {
                starAvailable = true
                return true
            }
        }
        return false
    }

    fun decideTeammate() {
        val char = task.hasChar(Zani::class.java)
        if (char != null) {
            charZani = char
            attribute = 2
        } else if (task.hasChar("Cartethyia") != null && task.hasChar(Rover::class.java) != null) {
            // Cartethyia is ported in another file set: isinstance by class name.
            attribute = 2
        } else {
            attribute = 1
        }
        logger.debug("set attribute: ${if (attribute == 2) "support" else "attacker"}")
    }

    /**
     * Python quirk kept: the frequency test compares the loop counter `i` (== slice width after the loop), not the
     * strongest frequency.
     */
    fun judgeFrequncyAndAmplitude(gray: Mat, minFreq: Int, maxFreq: Int, minAmp: Double): Boolean {
        val fft = forteFft(gray)
        if (!fft.valid) return false
        val i = fft.width
        return (i in minFreq..maxFreq) || fft.amplitude >= minAmp
    }

    fun calculateForteNum(
        forteColor: ColorRange, box: Box, num: Int = 1, minFreq: Int = 39, maxFreq: Int = 41, minAmp: Double = 50.0,
    ): Int {
        val image = cropInRange(task.frame, box, forteColor) ?: return 0
        var forte = 0
        val width = image.cols()
        val step = width / num
        var left = 0
        var failCount = 0
        var warning = false
        while (left + step < width) {
            val gray = sliceColumns(image, left, step)
            val score = judgeFrequncyAndAmplitude(gray, minFreq, maxFreq, minAmp)
            if (failCount == 0) {
                if (score) forte += 1 else failCount += 1
            } else {
                if (score) warning = true else failCount += 1
            }
            left += step
        }
        if (warning) logger.debug("Frequncy analysis error, return the forte before mistake.")
        logger.debug("Frequncy analysis with forte $forte")
        return forte
    }

    /** Python returns None unless attribute == 2 with a Zani. */
    fun getZaniState(): Int? {
        val zani = charZani
        if (attribute == 2 && zani != null) return zani.getState()
        return null
    }

    fun isActionComplete(): Boolean {
        if (attribute != 2) return false
        logger.debug("state_liberation ${state["liberation"]} state_starflash_combo ${state["starflash_combo"]}")
        return (state["liberation"] ?: 0) >= 1 && (state["starflash_combo"] ?: 0) >= 2
    }

    fun resetAction() {
        if (attribute == 2) {
            logger.info("reset action")
            state = newPhoebeActionState()
        }
    }

    override fun isForteFull(): Boolean {
        if (!starAvailable) return super.isForteFull()
        return isMouseForteFull()
    }

    fun shorekeeperAutoDodge(): Boolean? = shorekeeperAutoDodgeFor()
}
