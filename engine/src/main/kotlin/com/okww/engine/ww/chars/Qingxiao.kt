package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.ww.Labels
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Qingxiao.py. */
class Qingxiao(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val HEAVY_TIMEOUT = 2.0
        // 图标连续"暗"满该时长才确认释放(去抖)
        const val HEAVY_CONFIRM = 0.25
    }

    var mustCastLibThisTurn = false

    override fun doPerform() {
        mustCastLibThisTurn = hasAllBuff() && hasIntro

        if (!mustCastLibThisTurn) {
            castEnhancedResonance()
            switchNextChar()
            return
        }

        val start = timeNow()
        var brokeOnH2 = false
        if (mustCastLibThisTurn) {
            while (timeElapsedAccountingForFreeze(start) < 18) {
                cycleStart()
                val heavy = handleHeavy()
                if (heavy != null) {
                    fBreak()
                    if (heavy == Labels.qingxiao_h2) {
                        // 第二次(强化)重击:图标已被 handle_heavy 确认灭(真释放)才回到这 → 开 R
                        if (!liberationAvailable()) {
                            // h2 多段命中的后半段会把 R 能量打满;等 R 图标亮(上限 1.5s)再开大
                            task.waitUntil({ liberationAvailable() }, timeOut = 1.5)
                        }
                        clickLiberation()
                        brokeOnH2 = true
                        break
                    }
                } else if (castEnhancedResonance()) {
                    // pass
                } else {
                    click()
                }
                cycleSleep()
            }
            if (!brokeOnH2) handleHeavy()
        }

        if (brokeOnH2) {
            // R 未放出时(按钮没亮),强化重击落地动画还没结束就切会撞 not_in_team ERROR;等切人判定稳定再切
            task.waitUntil({ task.inTeam().inTeam }, timeOut = 1.0)
        }
        switchNextChar()
    }

    fun enhancedResonanceAvailable(): Boolean = task.findOne(Labels.qingxiao_e, threshold = 0.7) != null

    fun castEnhancedResonance(): Boolean {
        if (!enhancedResonanceAvailable()) return false
        return clickResonance(hasAnimation = true, animationMinDuration = 0.5, timeOut = 1.5).clicked
    }

    fun heavyAvailable(): Box? =
        task.findOne(Labels.qingxiao_h1, threshold = 0.7) ?: task.findOne(Labels.qingxiao_h2, threshold = 0.7)

    /** Python returns heavy.name or False (here null). */
    fun handleHeavy(): String? {
        val heavy = heavyAvailable() ?: return null

        val start = timeNow()
        var darkSince: Double? = null
        var exitedConfirm = false
        task.mouseDown()
        try {
            // 去抖:图标暗掉后睡确认窗,复核仍暗才算真释放
            while (timeElapsedAccountingForFreeze(start) < HEAVY_TIMEOUT) {
                if (heavyAvailable() != null) {
                    darkSince = null
                    task.nextFrame()
                } else {
                    if (darkSince == null) darkSince = timeNow()
                    sleep(HEAVY_CONFIRM)
                    task.nextFrame()
                    if (heavyAvailable() == null) {
                        exitedConfirm = true
                        break
                    }
                    darkSince = null
                }
            }
        } finally {
            task.mouseUp()
        }
        sleep(0.01)
        if (exitedConfirm) return heavy.name
        return null
    }
}
