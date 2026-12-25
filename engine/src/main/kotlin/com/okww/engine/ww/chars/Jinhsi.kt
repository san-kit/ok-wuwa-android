package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Jinhsi.py. */
class Jinhsi(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    /** free intro every 25 sec */
    var lastFreeIntro = 0.0
    var hasFreeIntro = false
    var incarnation = false
    var incarnationCd = false
    var lastFlyETime = 0.0

    override fun doPerform() {
        if (incarnation) {
            handleIncarnation()
            return switchNextChar()
        } else if (hasIntro || incarnationCd) {
            handleIntro()
            return switchNextChar()
        }
        clickEcho()
        return switchNextChar()
    }

    override fun resetState() {
        super.resetState()
        incarnation = false
        hasFreeIntro = false
        incarnationCd = false
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (hasIntro || incarnation || incarnationCd) {
            logger.info(
                "switch priority max because has_intro $hasIntro incarnation $incarnation incarnation_cd " +
                    "$incarnationCd"
            )
            return SwitchPriority.MUST
        }
        return SwitchPriority.NO
    }

    /** Python `switch_next_char(self, **args)` ignores its arguments. */
    override fun switchNextChar(postAction: ((BaseChar, Boolean) -> Unit)?, freeIntro: Boolean, targetLowCon: Boolean) {
        super.switchNextChar(postAction = null, freeIntro = hasFreeIntro, targetLowCon = true)
        hasFreeIntro = false
    }

    fun handleIncarnation() {
        incarnation = false
        logger.info("handle_incarnation click_resonance start")
        val start = timeNow()
        var animationStart = 0.0
        var lastOp = "resonance"
        task.inLiberation = true
        while (true) {
            if (timeNow() - start > 6) {
                logger.info("handle incarnation too long")
                break
            }
            if (task.inTeam().inTeam) {
                if (lastOp == "resonance") {
                    task.click(interval = 0.1)
                    lastOp = "click"
                } else {
                    sendResonanceKey()
                    lastOp = "resonance"
                }
                if (animationStart != 0.0) {
                    logger.info("Jinhsi handle_incarnation done")
                    break
                }
            } else {
                if (animationStart == 0.0) {
                    logger.info("Jinhsi handle_incarnation start animation")
                    animationStart = timeNow()
                }
                task.inLiberation = true
            }
            checkCombat()
            task.nextFrame()
        }
        task.inLiberation = false

        if (!clickEcho()) task.click()

        addFreezeDuration(animationStart)
        logger.info("handle_incarnation  click_resonance end ${timeNow() - start}")
    }

    fun handleIntro() {
        logger.info("handle_intro start")
        val start = timeNow()
        while (true) {
            val elapsed = timeNow() - start
            if (hasCd("resonance")) {
                if (0.3 < elapsed && elapsed < 1.5) {
                    incarnationCd = true
                    if (!clickEcho()) click()
                    return
                } else if (elapsed > 1.5) {
                    break
                }
            } else sendResonanceKey(interval = 0.1)
            task.nextFrame()
            checkCombat()
        }

        lastFlyETime = start
        if (clickLiberation(sendClick = true)) continuesNormalAttack(0.3)
        else continuesNormalAttack(1.4)
        logger.info("handle_intro end ${timeNow() - start}")
        incarnation = true
        incarnationCd = false
    }

    fun waitResonance() {
        while (!resonanceAvailable()) sendResonanceKey(interval = 0.1)
    }
}
