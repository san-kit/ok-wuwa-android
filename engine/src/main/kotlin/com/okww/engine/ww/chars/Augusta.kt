package com.okww.engine.ww.chars

import com.okww.engine.core.truthy
import com.okww.engine.ww.timeNow
import com.okww.engine.ww.combat.BaseCombatTask

/**
 * 几个长派生帧动作的切人时间阈值,改小可以减少站场时间
 * 初始为 3
 */
private const val switch_time = 3.0

/** Port of src/char/Augusta.py. */
class Augusta(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    override fun doPerform() {
        var timeOut = switch_time
        if (hasIntro) {
            continuesNormalAttack(1.13)
            if (hasSubDpsIntro && checkOutro() in setOf("char_iuno")) timeOut = 14.0
        }
        if (flying()) waitDown()
        val start = timeNow()
        val timeout = { timeNow() - start < timeOut + 3 }
        while (timeout()) {
            cycleStart()
            if (checkMajesty()) {
                logger.debug("Augusta performs majesty")
                if (performMajesty()) {
                    sendEchoKey()
                    return switchNextChar()
                }
            }
            if (flying()) shorekeeperAutoDodge()
            if (checkProwess() && performProwess()) {
                if (timeNow() - start > timeOut) return switchNextChar()
            }
            if (resonanceAvailable()) {
                logger.debug("Augusta performs single resonance")
                val now = timeNow()
                clickResonance()
                logger.debug("time = ${timeNow() - now}")
                if (timeNow() - now < 1.4) {
                    if (flying()) continue
                    if (truthy(task.waitUntil({ checkProwess() }, timeOut = 1.0)) && performProwess()) {
                        if (timeNow() - start > timeOut && !flying()) return switchNextChar()
                    }
                } else {
                    if (checkMajesty()) {
                        waitDown()
                        if (performMajesty()) sendEchoKey()
                        return switchNextChar()
                    }
                }
            }
            if (liberationAvailable()) {
                logger.debug("Augusta performs single liberation")
                if (truthy(task.waitUntil({ !liberationAvailable() }, postAction = { sendLiberationKey() }, timeOut = 2.0))) {
                    recordLiberationUse()
                    if (timeOut < 14) return switchNextChar()
                }
            }
            click()
            cycleSleep()
        }
        sendEchoKey()
        switchNextChar()
    }

    fun performProwess(): Boolean {
        logger.debug("Augusta performs prowess")
        if (!truthy(heavyClickForte { checkProwess() })) return false
        continuesNormalAttack(0.3)
        return true
    }

    fun performMajesty(timeOut: Double = 0.6, waitDown: Boolean = false): Boolean {
        var theTimeOut = timeOut
        task.sendKeyDown(getLiberationKey())
        task.inLiberation = true
        if (waitDown) {
            theTimeOut = 0.2
            task.waitUntil({ !task.inTeam().inTeam || !flying() }, timeOut = 2.0)
        }
        task.waitUntil({ !task.inTeam().inTeam }, timeOut = theTimeOut)
        val start = timeNow()
        task.sendKeyUp(getLiberationKey())
        if (task.inTeam().inTeam) {
            logger.debug("Augusta performs majesty failed: not in animation")
            task.inLiberation = false
            return false
        }
        task.waitUntil({ task.inTeam().inTeam }, postAction = { click() }, timeOut = 10.0)
        addFreezeDuration(start, timeNow() - start)
        logger.info("click_liberation end ${timeNow() - start}")

        return true
    }

    fun checkAscendancy(): Boolean = false

    override fun liberationAvailable(checkColor: Boolean): Boolean =
        currentLiberation() > 0 && task.findOne("Augusta_lib1", threshold = 0.5) != null

    fun checkMajesty(): Boolean = currentLiberation() > 0 && task.findOne("Augusta_lib2", threshold = 0.5) != null

    fun checkProwess(): Boolean {
        val longInnerBox = "target_enemy_long_inner"
        if (task.findOne(longInnerBox, threshold = 0.8) != null) return true
        return false
    }

    override fun resonanceAvailable(): Boolean = !hasCd("resonance")

    fun shorekeeperAutoDodge(): Any? = shorekeeperAutoDodge { flying() }

    override fun onCombatEnd(chars: List<BaseChar?>) {
        val nextChar = ((index + 1) % chars.size + 1).toString()
        logger.debug("Augusta on_combat_end $index switch next char: $nextChar")
        task.sendKey(nextChar)
    }
}
