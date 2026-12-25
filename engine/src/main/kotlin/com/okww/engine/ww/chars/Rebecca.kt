package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.rethrowIfControl
import com.okww.engine.ww.timeNow

/** Port of src/char/Rebecca.py. */
class Rebecca(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val LIB_HOLD_DURATION = 5.2
        const val LIB_ENTER_DURATION = 0.8
        // 大招结束后的短时间内再次入场时，技能均在冷却，无可执行的完整连招，
        // 只做基础攻击并快速换人，避免空转耽误主C输出
        const val LIB_REENTER_WINDOW = 17.0
        const val NORMAL_ATTACK_DURATION = 0.5
        const val ATTACK_DURATION = 1.0
        const val ATTACK_TIMEOUT = 2.2
    }

    private var _lastLiberationAt = -999.0 // 初始值：首次入场不受窗口限制

    init {
        checkFOnSwitch = false // 切入时不自动处决，交由队友处理
    }

    private fun _inReenterWindow(): Boolean = timeNow() - _lastLiberationAt < LIB_REENTER_WINDOW

    override fun doPerform() {
        if (performCombat()) {
            // 窗口内：普攻攒协奏（最多 2.2s）后换出
            if (_inReenterWindow()) {
                val start = timeNow()
                while (!isConFull() && timeNow() - start < ATTACK_TIMEOUT) {
                    continuesNormalAttack(ATTACK_DURATION)
                    Thread.sleep(100) // Python time.sleep(0.1)
                }
            }
            switchNextChar()
        }
    }

    fun performCombat(): Boolean {
        // 窗口内再次入场：没有有效连招，快速让位
        if (_inReenterWindow()) {
            clickResonance()
            continuesNormalAttack(NORMAL_ATTACK_DURATION)
            return true
        }
        // 标准连招：不依赖大招/协奏状态，固定执行
        _buildForteSequence()
        return true
    }

    /** 变奏入场 2 次 E / 非变奏 3 次 E -> 末次 E 后普攻攒能量 -> 蓄力重击 -> 声骸 + 大招 */
    private fun _buildForteSequence() {
        if (hasIntro) continuesNormalAttack(1.3) else continuesNormalAttack(1.8)

        if (hasIntro) {
            task.waitUntil({ resonanceAvailable() }, 2.0)
            clickResonance(postSleep = 1.5)
            clickResonance(postSleep = 1.5)
        } else {
            task.waitUntil({ resonanceAvailable() }, 2.0)
            clickResonance(postSleep = 1.5)
            clickResonance(postSleep = 1.5)
            clickResonance(postSleep = 1.0)
        }

        // 末次 E 后能量未满：普攻攒能直到蓄力图标出现（最多 4s）
        sendResonanceKey()
        val waitStart = timeNow()
        while (!isMouseForteFull() && timeNow() - waitStart < 4.0) {
            task.click()
            sleep(0.1)
            try {
                task.nextFrame()
            } catch (e: Exception) {
                e.rethrowIfControl()
            }
        }
        // 图标亮后蓄力重击（长按 1.5s）
        if (isMouseForteFull()) heavyAttack(1.5)
        // 声骸 + 大招
        clickEcho()
        performHmgMode()
    }

    /** 蓄力图标亮起时执行强化重击 */
    fun performEnhancedHeavy() {
        if (isMouseForteFull()) heavyAttack(0.5)
    }

    fun performHmgMode() {
        val enterStart = timeNow()
        while (timeNow() - enterStart < LIB_ENTER_DURATION) {
            sendLiberationKey()
            sleep(0.1, checkCombat = false)
        }
        recordLiberationUse()
        val start = timeNow()
        var lastLiberation = timeNow()
        while (timeNow() - start < LIB_HOLD_DURATION) {
            click(interval = 0.08)
            val now = timeNow()
            if (now - lastLiberation > 0.9) {
                sendLiberationKey()
                lastLiberation = now
            }
            sleep(0.01, checkCombat = false)
        }
        // 大招完成，启动快速让位窗口
        _lastLiberationAt = timeNow()
    }
}
