package com.okww.engine.ww.chars

import com.okww.engine.core.Logger
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/YangYangSp.py (Yangyang: Xuanling). */
class YangYangSp(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val INTRO_PERFORM_DURATION = 8.0
        const val PERFORM_DURATION = 3.2
        const val LONG_PRESS_RELEASE_DELAY = 0.1
        const val DISPLAY_NAME = "Yangyang: Xuanling"
    }

    /** Python: self.logger = Logger.get_logger(self.DISPLAY_NAME) */
    override val logger: Logger by lazy { Logger(DISPLAY_NAME) }

    override val displayName: String? get() = DISPLAY_NAME

    override fun toString(): String = DISPLAY_NAME

    override fun doPerform() {
        var duration = if (hasIntro) INTRO_PERFORM_DURATION else PERFORM_DURATION
        val start = timeNow()
        task.mouseDown()
        var resonanceAvailable = 0.0
        var echoUsed = false
        try {
            while (timeElapsedAccountingForFreeze(start) < duration) {
                if (liberationAvailable()) {
                    logger.debug("liberation_available")
                    if (!clickLiberation(sendClick = false, waitIfCdReady = 0.0)) {
                        // pass
                    } else {
                        duration += 2
                    }
                } else if (resonanceAvailable()) {
                    logger.debug("resonance_available")
                    if (resonanceAvailable == 0.0) resonanceAvailable = timeNow()
                    if (resonanceAvailable != 0.0 && timeNow() - resonanceAvailable > 0.2) {
                        logger.debug("resonance available for 0.2")
                        clickResonance(sendClick = false, timeOut = 1.0)
                    }
                } else if (!echoUsed) {
                    resonanceAvailable = 0.0
                    echoUsed = clickEcho(timeOut = 0.0)
                } else {
                    resonanceAvailable = 0.0
                }
                sleep(0.05)
            }
        } finally {
            task.mouseUp()
            // Let the released heavy attack settle before another character reads
            // the shared long-action indicator.
            sleep(LONG_PRESS_RELEASE_DELAY, checkCombat = false)
        }
        switchNextChar()
    }
}
