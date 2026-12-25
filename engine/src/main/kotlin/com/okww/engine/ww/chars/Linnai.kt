package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.core.truthy
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.rethrowIfControl

/** Port of src/char/Linnai.py. */
class Linnai(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val RES_CHECK_THRESHOLD = 0.6
        const val INTRO_RES_WAIT = 1.0
        const val AEMEATH_INTRO_RES_WAIT = 1.6
    }

    var lastHeavy = 0.0

    override fun doPerform() {
        if (hasIntro && checkRes() != null) continuesNormalAttack(1.33)
        else chargeHeavy()
        if (liberationAvailable()) clickLiberation()
        return switchNextChar()
    }

    /**
     * 攒满回路后蓄力重击; 攒满即放, 放完接 perform_under_intro。
     * 无论是否协奏入场都执行: Mornye 不满协奏切来时(has_intro=False)也要蓄力, 故不再用 has_intro 门控.
     */
    fun chargeHeavy() {
        continuesNormalAttack(1.0)
        clickEcho(timeOut = 0.0)
        if (!isConFull()) clickLiberation()
        if (!isMouseForteFull()) clickResonance()
        task.waitUntil({ isMouseForteFull() }, postAction = { click() }, timeOut = 2.0)
        task.mouseDown()
        if (truthy(task.waitUntil({ !isMouseForteFull() }, timeOut = 5.0))) {
            task.mouseUp()
            sleep(0.4)
            performUnderIntro()
        } else task.mouseUp()
    }

    fun performUnderIntro(): Boolean {
        if (!waitForAccelerateReady()) {
            logger.debug("Linnai fails entering accelerate mode!")
            return false
        }
        task.waitUntil({ isColorFull() || isConFull() }, postAction = { click() }, timeOut = 1.0)
        if (truthy(task.waitUntil({ !isForteFull() }, postAction = { task.jump() }, timeOut = 3.0))) {
            if (truthy(task.waitUntil({ clickResonance().clicked }, postAction = { click() }, timeOut = 2.0))) {
                waitAfterResonanceKick()
                var secondKick = false

                fun clickSecondResonance(): Boolean {
                    if (isConFull()) return true
                    secondKick = clickResonance().clicked
                    return secondKick
                }

                task.waitUntil({ clickSecondResonance() }, postAction = { click() }, timeOut = 3.0)
                if (secondKick) waitAfterResonanceKick()
            }
        }
        if (!isConFull() && clickLiberation()) {
            task.waitUntil({ isConFull() }, postAction = { clickWithInterval() }, timeOut = 1.2)
        }
        return true
    }

    fun waitAfterResonanceKick() {
        sleep(0.3)
        waitDown()
    }

    /** 等待琳奈入场后的目标状态稳定，避免特效遮挡导致一帧误判。 */
    fun waitForAccelerateReady(): Boolean {
        if (checkRes() != null) return true
        var timeOut = INTRO_RES_WAIT
        if (hasIntro && checkOutro() in setOf("char_aemeath")) timeOut = AEMEATH_INTRO_RES_WAIT
        return truthy(task.waitUntil({ checkRes() }, postAction = { clickWithInterval() }, timeOut = timeOut))
    }

    /** Python falls back to ('has_target', 'no_target') when the task has no get_target_names (BaseCombatTask has). */
    fun getTargetNames(): Pair<String, String> = task.getTargetNames()

    fun findTargetStatusInBox(boxName: String): Box? {
        try {
            val box = task.getBoxByName(boxName)
            return task.findBestMatchInBox(box, getTargetNames().toList(), threshold = RES_CHECK_THRESHOLD)
        } catch (e: Exception) {
            e.rethrowIfControl()
            logger.debug("Linnai check res skipped $boxName: $e")
            return null
        }
    }

    /** Python returns the match (truthy Box), None or False. */
    fun checkRes(): Box? {
        if (!task.inTeamAndWorld()) return null

        // PC: the skull in the "long2"/"long"/"short" slots; phone: the attack button shows an action icon
        val best = actionLayoutBox()
        logger.debug("check res $best")
        return best
    }

    fun isColorFull(): Boolean {
        val box = task.boxOfScreenScaled(5120, 2880, 2846, 2602, 2889, 2690, name = "color_full", hcenter = true)
        val whitePercent = task.calculateColorPercentage(forteWhiteColor, box)
        logger.debug("forte_color_percent $whitePercent")
        return whitePercent > 0.06
    }

    override fun onCombatEnd(chars: List<BaseChar?>) {
        switchOtherChar()
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        // Mornye 离场就强制切 Linnai
        if (currentChar != null && currentChar.charName == "char_moning") return SwitchPriority.MUST
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }
}
