package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/**
 * Port of src/char/Verina.py. Verina 自动战斗(辅助/治疗): 3A -> 大招 -> E -> 声骸 -> (重击) -> 跳跃 -> 2A;
 * 协奏满或超时则立即切人。
 */
class Verina(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val NORMAL_ATTACK_TIME: Double = 0.6
        const val JUMP_ATTACK_TIME: Double = 0.5
        const val HEAVY_ATTACK_TIME: Double = 0.7
        const val RECOVER_TIME: Double = 0.8
        const val FIELD_TIME: Double = 6.5
        const val HEAVY_ATTACK_INTERVAL: Double = 8.0
    }

    var lastHeavy = -1.0
    /** Python sets self.start dynamically in perform_combat. */
    var start = 0.0

    override fun doPerform() {
        performCombat()
        switchNextChar()
    }

    /** 3A -> 大招 -> E -> 声骸 -> (重击) -> 跳跃 -> 2A; 协奏满/超时则提前结束去切人。 */
    fun performCombat() {
        start = timeNow()

        continuesNormalAttack(NORMAL_ATTACK_TIME)

        // 依次放 大招 -> E -> 声骸; -> 每步前检查协奏满/超时, 命中则提前结束去切人.
        for (castSkill in listOf<() -> Unit>({ castLiberation() }, { castResonance() }, { castEcho() })) {
            if (shouldStop()) return
            castSkill()
        }

        if (shouldStop()) return

        task.waitUntil({ task.inTeam().inTeam }, timeOut = 2.0)
        sleep(RECOVER_TIME)

        if (isMouseForteFull() && canHeavyAttack()) {
            heavyAttack(HEAVY_ATTACK_TIME)
            lastHeavy = timeNow()
        }
        task.jump(afterSleep = 0.01)
        continuesNormalAttack(JUMP_ATTACK_TIME)
    }

    /** 共鸣(E)可用则放。 */
    fun castResonance() {
        if (resonanceAvailable()) clickResonance(sendClick = true, timeOut = 0.0)
    }

    /** 解放(大招)可用则放。 */
    fun castLiberation() {
        if (liberationAvailable()) clickLiberation()
    }

    /** 声骸可用则放。 */
    fun castEcho() {
        if (echoAvailable()) clickEcho(timeOut = 0.0)
    }

    /** 连招是否应提前结束去切人: 协奏满(攒够入场技) 或 在场超时。 */
    fun shouldStop(): Boolean = isConFull() || fieldTimeOut()

    /** 距上次重击是否已超过最小间隔(扣除冻结时间)。 */
    fun canHeavyAttack(): Boolean = timeElapsedAccountingForFreeze(lastHeavy) >= HEAVY_ATTACK_INTERVAL

    /** 在场时间是否已超过上限(扣除冻结时间)。 */
    fun fieldTimeOut(): Boolean = timeElapsedAccountingForFreeze(start) >= FIELD_TIME

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (hasIntro && currentChar != null && currentChar.charName in setOf("char_hiyuki")) return SwitchPriority.MUST
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }
}
