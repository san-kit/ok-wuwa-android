package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow
import kotlin.math.min

/**
 * Port of src/char/Lucilla.py. Lucilla 自动战斗: 回路充能型 + 大招变身型角色。
 *
 * 机制: 长按 E 或蓄力重击各攒 1 格回路能量, 攒满 3 格大招可用; 放大招后变身进入特殊形态
 * (技能栏/大招图标消失, 视觉信号全失效), 固定时长输出后变回原建模, 再切人。
 */
class Lucilla(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val HOLD_TIME: Double = 1.4
        const val LIBERATION_ANIMATION_TIME: Double = 3.0
        const val LIBERATION_HEAVY_TIME: Double = 15.0
        const val HEAVY_PULSE_TIME: Double = 0.6
        const val CHARGE_TIME_OUT: Double = 7.2
        const val LIBERATION_CD_SKIP: Double = 1.5
        const val SWITCH_IN_SETTLE: Double = 0.5
    }

    override fun doPerform() {
        if (!performCombat()) switchNextChar()
    }

    /** 攒能量 -> 大招可用则放大招接输出. 放出了大招(并已在 try_liberation 内切人)返回 True, 否则 False. */
    fun performCombat(): Boolean {
        val start = timeNow()

        task.waitUntil({ task.inTeam().inTeam }, timeOut = 0.8)
        sleep(SWITCH_IN_SETTLE, checkCombat = false) // 等技能栏渲染稳定再判大招
        task.nextFrame()

        if (tryLiberation()) return true

        while (timeNow() - start < CHARGE_TIME_OUT) {
            // 能量满但放不出(短CD / 切回UI未渲染读假 / 任何原因) -> 别溢出空攒, 直接切人
            if (energyFull() && !liberationAvailable()) {
                logger.info("Lucilla energy full but liberation not castable, switch")
                break
            }

            // 能量没满且大招在较长 CD -> 没必要攒, 切人省时间
            if (!liberationAvailable() && task.getCd("liberation") > LIBERATION_CD_SKIP) {
                logger.info("Lucilla liberation on long cd, switch to save time")
                break
            }

            if (tryLiberation()) return true

            chargeOnce()
        }
        return false
    }

    /** 攒 1 格回路能量: E 可用优先长按 E、否则蓄力重击. */
    fun chargeOnce() {
        if (resonanceAvailable()) holdResonance(HOLD_TIME)
        else heavyAttack(HOLD_TIME)
        task.nextFrame()
    }

    /**
     * 大招就绪则放招(顺带先放声骸), 返回是否放出。
     * 仅在大招可用(能量满且无CD)时才放招; 未就绪只返回 False, 由外层(perform_combat 循环)统一处理攒能量/长CD切人。
     */
    fun tryLiberation(): Boolean {
        if (!liberationAvailable()) return false
        if (echoAvailable()) clickEcho(timeOut = 0.0)
        performLiberation()
        switchNextChar()
        return true
    }

    /** 回路能量是否已满(解放图标高亮, 忽略CD)。 */
    fun energyFull(): Boolean = available("liberation", checkColor = true, checkCd = false)

    /**
     * 放大招进入变身形态, 按住左键固定时长输出后切人. 不调用 BaseChar.click_liberation(): 它内部
     * `while not in_team()` 在变身形态下会因 in_team 误判卡死到超时抛异常. 这里用 liberation_available() 变 False
     * (大招图标消失 = 已进入形态) 作为放出信号.
     */
    fun performLiberation() {
        if (!task.useLiberation) return

        val start = timeNow()
        while (liberationAvailable() && timeNow() - start < 1.5) {
            sendLiberationKey()
            sleep(0.1, checkCombat = false)
        }
        recordLiberationUse()
        logger.info("Lucilla perform lib")

        sleep(LIBERATION_ANIMATION_TIME, checkCombat = false)

        // 恢复调用脉冲重击, con 归零会在内部自动提前 break
        pulseHeavyAttack(LIBERATION_HEAVY_TIME)
        logger.info("Lucilla perform lib end")
    }

    /**
     * 变身后脉冲式重击 total_time 秒: 反复 mouse_down/sleep/mouse_up. 每拍重新 mouse_down, 某拍被打断, 下一拍自动
     * 重按恢复. 全程 check_combat=False. 检测 con 归零以提前结束脉冲 (变身激活时 con 非零, 变身结束动画时 con 短暂归零);
     * 若未检测到归零, 则持续脉冲直到 total_time 兜底.
     */
    fun pulseHeavyAttack(totalTime: Double) {
        val end = timeNow() + totalTime
        var seenActive = false
        while (timeNow() < end) {
            task.mouseDown()
            try {
                sleep(min(HEAVY_PULSE_TIME, end - timeNow()), checkCombat = false)
            } finally {
                task.mouseUp()
            }

            val con = task.getCurrentCon()
            if (con > 0.1) seenActive = true
            else if (seenActive && con < 0.05) {
                logger.info("Lucilla transform ended, stop pulse heavy early")
                break
            }

            sleep(0.02, checkCombat = false)
        }
    }

    /** 长按共鸣技能键一段时间 (攒 1 格回路能量)。长按期间用 check_combat=False. */
    fun holdResonance(duration: Double) {
        task.sendKeyDown(getResonanceKey())
        try {
            sleep(duration, checkCombat = false)
        } finally {
            task.sendKeyUp(getResonanceKey())
        }
        recordResonanceUse()
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (hasIntro && currentChar != null && currentChar.charName in setOf("char_verina", "char_shorekeeper")) {
            return SwitchPriority.MUST
        }
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }
}
