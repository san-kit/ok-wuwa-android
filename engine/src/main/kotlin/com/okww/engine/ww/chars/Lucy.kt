package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.rethrowIfControl
import com.okww.engine.ww.timeNow

/** Port of src/char/Lucy.py. */
class Lucy(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val FORTE_TIMEOUT = 8.5
        const val LIB_CD_WAIT = 1.5
        const val NORMAL_ATTACK_DURATION = 0.1
        const val HEAVY_ATTACK_DURATION = 0.4
        const val CLICK_INTERVAL = 0.1
        const val ENHANCED_HEAVY_INTERVAL = 0.2
        /** 包含冗余点击 */
        const val LIB_CLICK_COUNT = 11
    }

    /** Python time.sleep (no combat/monthly-card checks). */
    private fun rawSleep(sec: Double) = Thread.sleep((sec * 1000).toLong())

    /** Python: `if hasattr(task, 'next_frame'): try: task.next_frame() except Exception: pass`. */
    private fun nextFrameQuiet() {
        try {
            task.nextFrame()
        } catch (e: Exception) {
            e.rethrowIfControl()
        }
    }

    override fun doPerform() {
        // 切入时立即执行处决（协同角色已关闭自动处决）
        try {
            if (task.checkFBreak()) task.fBreak()
            else if (task.canBreak) task.fBreak()
        } catch (e: Exception) {
            e.rethrowIfControl()
        }
        if (!isForteFull()) performStandard()
        performLiberation()
        return switchNextChar()
    }

    /** 标准攒能量流程 */
    fun performStandard(): Boolean {
        if (isForteFull()) {
            logger.info("Lucy forte is already full, skip standard build-up.")
            return false
        }

        val startTime = timeNow()
        while (!isForteFull()) {
            // 防卡死超时机制
            if (timeNow() - startTime > FORTE_TIMEOUT) {
                logger.warning("Lucy failed to fill forte, timeout reached.")
                break
            }
            if (resonanceAvailable()) clickResonance()
            heavyAttack(HEAVY_ATTACK_DURATION)
            if (resonanceAvailable()) clickResonance()
        }
        continuesNormalAttack(NORMAL_ATTACK_DURATION)
        return true
    }

    /** 大招释放及后续连击流程 */
    fun performLiberation(): Boolean {
        if (resonanceAvailable()) clickResonance()
        fBreak()
        performEnhancedHeavy()

        // 若重击后仍未亮，边普攻边等最多 6s
        if (!isMouseForteFull()) {
            val fillStart = timeNow()
            while (!isMouseForteFull() && timeNow() - fillStart < 6.0) {
                task.click()
                sleep(0.1)
                nextFrameQuiet()
            }
        }

        if (isMouseForteFull()) {
            task.mouseDown()
            val pressStart = timeNow()
            while (timeNow() - pressStart < 2.5) {
                rawSleep(0.05)
                nextFrameQuiet()
            }
            task.mouseUp()
            sleep(0.1)
            // 等黄条变红（最多2s）
            val waitLiberStart = timeNow()
            var liberAfter = liberationAvailable()
            while (timeNow() - waitLiberStart < 2.0 && !liberAfter) {
                rawSleep(0.1)
                liberAfter = liberationAvailable()
                nextFrameQuiet()
            }
            if (echoAvailable()) clickEcho(timeOut = 0.0)
        } else {
            // 仍未亮，Q后再 R
            if (echoAvailable()) clickEcho(timeOut = 0.0)
        }

        if (liberationAvailable()) {
            clickLiberation(sendClick = true, waitIfCdReady = LIB_CD_WAIT)
            recordLiberationUse()
            logger.info("Lucy perform lib: Started")
            repeat(LIB_CLICK_COUNT) {
                click()
                sleep(CLICK_INTERVAL, checkCombat = false)
            }
            logger.info("Lucy perform lib: Ended")
        } else logger.debug("Liberation not available, skipping.")

        return true
    }

    /** 强化重击执行逻辑 */
    fun performEnhancedHeavy() {
        if (isMouseForteFull()) {
            heavyAttack(HEAVY_ATTACK_DURATION)
            logger.info("Lucy perform enhanced heavy attack 1")
            sleep(ENHANCED_HEAVY_INTERVAL, checkCombat = false)

            heavyAttack(HEAVY_ATTACK_DURATION)
            logger.info("Lucy perform enhanced heavy attack 2")
        }
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (hasIntro && currentChar != null && currentChar.charName in setOf("char_rebecca")) return SwitchPriority.MUST
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }
}
