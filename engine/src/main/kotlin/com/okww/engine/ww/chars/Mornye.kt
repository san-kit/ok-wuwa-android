package com.okww.engine.ww.chars

import com.okww.engine.core.truthy
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Mornye.py. */
class Mornye(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    var lastHeavy = 0.0
    var echoLitOnAir = false

    override fun doPerform() {
        if (hasIntro) continuesNormalAttack(1.33)
        checkFOnSwitch = true
        if (!onAir()) {
            if (comboLimit()) {
                logger.debug("perform quick actions")
                if (clickEcho()) {
                    return switchNextChar()
                } else if (clickResonance().clicked) {
                    // 地面奶一下，防止主C死亡
                    return switchNextChar()
                } else {
                    continuesNormalAttack(0.1)
                    return switchNextChar()
                }
            }
            notOnAirActions()
        }
        if (onAir()) onAirActions()
        switchNextChar()
    }

    fun onAir(): Boolean = hasLongAction2()

    fun onAirActions() {
        echoLitOnAir = false
        logger.debug("on_air start attacking")
        val start = timeNow()
        while (timeNow() - start < 10 && onAir()) {
            if (detectElbowStrike()) {
                logger.debug("Detected an elbow strike, attempting to reset.")
                task.waitUntil({ !detectElbowStrike() }, postAction = { continuesRightClick(0.05) }, timeOut = 1.5)
            }
            clickLiberation()
            if (onAir() && isMouseForteFull()) {
                logger.debug("mouse forte full, heavy attack")
                if (truthy(heavyClickForte(checkFun = { isMouseForteFull() && !detectElbowStrike() }))) {
                    if (detectElbowStrike()) continue
                    // 协奏未满则先普攻补满（最多 2s），仍不满再放声骸
                    if (!truthy(task.waitUntil({ isConFull() }, timeOut = 1.5))) {
                        val fillStart = timeNow()
                        while (!isConFull() && timeNow() - fillStart < 2 && onAir()) {
                            continuesNormalAttack(0.5)
                            if (detectElbowStrike()) break
                        }
                        if (!isConFull()) clickEcho(duration = 0.2)
                    }
                    lastHeavy = timeNow()
                    checkFOnSwitch = false
                    break
                }
            }
            clickResonance()
            click()
            sleep(0.01)
        }
        logger.debug("finished attacking on_air")
    }

    fun notOnAirActions() {
        logger.debug("not on_air start attacking")
        val start = timeNow()
        var tryDouge = true
        while (timeNow() - start < 10 && !onAir()) {
            click()
            clickResonance()
            checkCombat()
            sleep(0.1)
            if (isMouseForteFull()) {
                if (tryDouge) {
                    task.click(key = "right")
                    tryDouge = false
                }
                heavyAttack()
                sleep(0.3)
            }
        }
    }

    override fun onCombatEnd(chars: List<BaseChar?>) {
        switchOtherChar()
    }

    fun comboLimit(): Boolean = timeElapsedAccountingForFreeze(lastHeavy) < 23

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (hasIntro && currentChar != null && currentChar.charName in setOf("char_aemeath", "char_qingxiao")) {
            return SwitchPriority.MUST
        }
        if (hasIntro && currentChar != null && task.hasChar(Linnai::class.java) != null && currentChar.charName != "char_linnai") {
            return SwitchPriority.MUST
        }
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    fun detectElbowStrike(): Boolean {
        // 声骸图标在空中亮过再变暗才算被击飞，起飞过渡中或空中不能放的声骸图标本来就是暗的
        if (available("echo", checkColor = true)) {
            echoLitOnAir = true
            return false
        }
        return echoLitOnAir
    }
}
