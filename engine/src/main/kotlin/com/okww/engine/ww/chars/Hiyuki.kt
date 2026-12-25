package com.okww.engine.ww.chars

import com.okww.engine.core.truthy
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Hiyuki.py. */
class Hiyuki(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        /** 在场/阶段总超时 (秒) */
        const val FIELD_TIME_OUT: Double = 16.0
        /** Linnai BUFF 时长 (秒) */
        const val LINNAI_FIELD_TIME_OUT: Double = 18.0
        /** hold_liberation 长按的总超时 (秒) */
        const val HOLD_LIB_TIME_OUT: Double = 8.0
        /** lib1 CD ≤ 此值 (秒) 才进 perform_standard */
        const val STANDARD_LIB_CD_MAX: Double = 3.5
        /** 入场起手普攻时长 (秒) */
        const val INTRO_NORMAL_ATTACK_TIME: Double = 1.0
        /** 共鸣后接的普攻时长 (秒) */
        const val POST_RES_NORMAL_ATTACK_TIME: Double = 0.3
        /** 放完大招后、切人前的 settle (秒) */
        const val POST_LIB_SETTLE: Double = 0.5
        /** 居合计数达此值才放 lib2 二命以下改为3 */
        const val LIB2_KENDO_COUNT: Int = 4
        /** lib2 CD 等待时间 (秒) */
        const val HOLD_LIB_CD_WAIT: Double = 1.5
        /** 重击/大招前等"重新锁定敌人(has_long_action2)"的最长等待 (秒): 超时仍未锁上则跳过本次, 不空招 */
        const val WAIT_LOCK_TIME_OUT: Double = 2.0
    }

    /**
     * Phone: Hiyuki's idle attack glyph (the sword) is her PC "long" layout (one action icon); in the liberation
     * stance the attack button shows the stance icons (PC "long2", two action icons). Both need a locked target.
     */
    override fun hasLongAction(): Boolean = actionIconChanged() != true && task.hasTarget()

    override fun hasLongAction2(): Boolean = actionIconChanged() == true && task.hasTarget()

    var libPermission = true
    /** 记录 Lib2 居合判定的次数 */
    var lib2Count = 0

    /** 角色切出时重置状态 */
    override fun switchOut(conFull: Boolean) {
        super.switchOut(conFull)
        lib2Count = 0
    }

    override fun doPerform() {
        if (hasIntro) continuesNormalAttack(INTRO_NORMAL_ATTACK_TIME)

        if (hasLongAction() && task.getCd("liberation") <= STANDARD_LIB_CD_MAX) performStandard()

        if (hasLongAction2()) {
            val libSuccess = performLib()
            if (libSuccess) {
                sleep(POST_LIB_SETTLE)
                switchNextChar()
                return
            } else if (libPermission && liberationAvailable()) {
                if (holdLiberation()) {
                    sleep(POST_LIB_SETTLE)
                    switchNextChar()
                    return
                }
            }
        }
        switchNextChar()
    }

    fun performStandard() {
        var timeout = FIELD_TIME_OUT
        if (hasIntro && checkOutro() == "char_linnai") timeout = LINNAI_FIELD_TIME_OUT

        while (hasLongAction() && timeElapsedAccountingForFreeze(lastPerform) < timeout) {
            clickEcho(timeOut = 0.0)
            clickResonance(sendClick = false, timeOut = 0.0)

            if (liberationAvailable()) {
                if (clickLiberation()) {
                    logger.debug("hiyuki perform lib1")
                    return
                }
            }

            if (isMouseForteFull()) {
                task.click(key = "right")
                heavyClickForte(checkFun = { isMouseForteFull() })
                task.waitUntil({ liberationAvailable() }, postAction = { clickWithInterval() }, timeOut = FIELD_TIME_OUT)
                if (clickLiberation()) {
                    logger.debug("hiyuki perform lib1")
                    return
                }
            } else click(interval = 0.1)
            sleep(0.05)
        }
    }

    fun performLib(): Boolean {
        val start = timeNow()
        var timeout = FIELD_TIME_OUT
        if (hasIntro && checkOutro() == "char_linnai") timeout = LINNAI_FIELD_TIME_OUT

        var isTimeout: Boolean

        while (hasLongAction2() && timeElapsedAccountingForFreeze(start) < timeout) {
            fBreak()
            clickEcho(timeOut = 0.0)

            // 优化图像识别日志和复用
            val libHeavyAvail = libHeavyAvailable()
            logger.debug("hiyuki find mouse_forte: $libHeavyAvail")

            isTimeout = timeElapsedAccountingForFreeze(start) >= timeout - 0.5
            if (libPermission && liberationAvailable() && (lib2Count >= LIB2_KENDO_COUNT || isTimeout)) {
                if (holdLiberation()) {
                    logger.info("hiyuki perform lib2 after heavy (count: $lib2Count, timeout: $isTimeout)")
                    lib2Count = 0
                    return true
                }
            }

            // 注意确认 click_resonance 的返回值类型，防止 TypeError
            val resResonance = clickResonance(sendClick = false, timeOut = 0.0)
            if (resResonance.clicked) {
                if (isTimeout) break
                continuesNormalAttack(POST_RES_NORMAL_ATTACK_TIME)
            } else if (libHeavyAvailable()) {
                if (isTimeout) break
                if (waitLocked(WAIT_LOCK_TIME_OUT)) heavyClickForte(checkFun = { libHeavyAvailable() })
                if (truthy(task.waitUntil({ liberationAvailable() }, postAction = { click() }, timeOut = 0.5))) {
                    if (waitLocked(WAIT_LOCK_TIME_OUT) && holdLiberation()) {
                        logger.debug("hiyuki perform lib2 (after heavy)")
                        lib2Count = 0
                        return true
                    }
                }
                lib2Count += 1
                sleep(0.1)
                logger.debug("hiyuki heavy  count: $lib2Count")
            } else if (task.findOne("hiyuki_left", threshold = 0.5) != null) {
                task.waitUntil({ task.findOne("hiyuki_left", threshold = 0.5) == null }, postAction = { click() }, timeOut = 3.0)
                if (isTimeout) break
                sleep(0.1)
            } else if (task.findOne("hiyuki_right", threshold = 0.5) != null) {
                task.click(key = "right", interval = 1.0)
                sleep(0.1)
            } else click()

            sleep(0.05)
        }

        // 循环外的兜底判定
        if (libPermission && liberationAvailable()) {
            if (holdLiberation()) {
                logger.warning("hiyuki perform lib2 (final fallback)")
                lib2Count = 0
                return true
            }
        }
        return false
    }

    fun libHeavyAvailable(): Boolean = task.findOne("hiyuki_lib_forte", threshold = 0.7) != null

    /**
     * 等到重新锁定敌人(has_long_action2 为真)再返回 True; 等满 time_out 仍未锁上返回 False。
     * 期间用 post_action=self.click 持续普攻——既维持/重新锁定敌人, 又不空转。
     * 用于重击/大招前: 避免在"敌人刚死、新敌未锁"的窗口里空放。
     */
    fun waitLocked(timeOut: Double): Boolean =
        truthy(task.waitUntil({ hasLongAction2() }, postAction = { click() }, timeOut = timeOut))

    fun holdLiberation(): Boolean {
        if (!task.useLiberation) return false
        var lastClick = 0.0
        logger.debug("hold_liberation start")
        val start = timeNow()
        while (task.inTeam().inTeam && (liberationAvailable() || task.getCd("liberation") <= HOLD_LIB_CD_WAIT) &&
            timeNow() - start < HOLD_LIB_TIME_OUT
        ) {
            if (timeNow() - start > lastClick) {
                task.sendKeyDown(getLiberationKey())
                lastClick += 0.2
            }
            sleep(0.05)
        }
        task.inLiberation = true
        task.sendKeyUp(getLiberationKey())
        task.waitUntil({ task.inTeam().inTeam }, timeOut = 3.0)
        task.inLiberation = false
        addFreezeDuration(start, timeNow() - start)
        logger.info("hold_liberation end ${timeNow() - start}")
        return true
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (hasIntro && currentChar != null && currentChar.charName in setOf("char_linnai", "char_lucilla")) {
            return SwitchPriority.MUST
        }
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }
}
