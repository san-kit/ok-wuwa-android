package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Luhesi.py. */
class Luhesi(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    var lastIntro = -1.0

    override fun doPerform() {
        performEverything()
        switchNextChar()
    }

    /** Python returns True or None. */
    fun lib(): Boolean {
        if (luhesiLibAvailable() && clickLiberation(waitIfCdReady = 0.0)) {
            fBreak()
            return true
        }
        return false
    }

    fun luhesiLibAvailable(): Boolean = available("luhesi_lib", checkCd = false) && !hasCd("liberation")

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (timeNow() - lastIntro > 24 && hasIntro) return SwitchPriority.MUST
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    fun performEverything() {
        continuesNormalAttack(1.1)
        if (!hasSubDpsIntro) {
            sendResonanceKey(postSleep = 0.1)
            return
        } else lastIntro = timeNow()
        if (!flying()) task.waitUntil({ flying() }, postAction = { task.jump() }, timeOut = 0.2)
        logger.debug("detect ${available("echo", checkColor = true)}")
        val detectReady = echoAvailable()
        val start = timeNow()
        var resCount = 0
        var tryJump = false
        while (timeElapsedAccountingForFreeze(start) < 12) {
            if (detectElbowStrike(detectReady)) {
                logger.debug("Detected an elbow strike, attempting to reset.")
                task.waitUntil({ !detectElbowStrike(detectReady) }, postAction = { continuesRightClick(0.05) },
                    timeOut = 1.5)
            } else if (handleHeavy(resCount) && resCount > 2) {
                lib()
                return
            } else if (tryJump && checkRes() == null) {
                task.waitUntil({
                    task.findOne("luhesi_kick", threshold = 0.7) != null || detectElbowStrike(detectReady)
                }, postAction = { sendResonanceKey() }, timeOut = 1.0)
                if (detectElbowStrike(detectReady)) continue
                tryJump = false
                if (task.findOne("luhesi_kick", threshold = 0.7) != null) resCount += 1
                else {
                    if (resCount == 2) waitDown()
                    lib()
                    return
                }
            } else if (checkRes() != null) {
                task.jump()
                tryJump = true
            } else click()
            sleep(0.01)
        }
    }

    fun handleHeavy(resCount: Int): Boolean {
        val start = timeNow()
        var haveKick = false
        while (task.findOne("luhesi_kick", threshold = 0.7) != null && timeNow() - start < 3) {
            if (!haveKick) logger.debug("handle special attack")
            haveKick = true
            if (resCount < 3) fBreak()
            click(afterSleep = 0.1)
        }
        return haveKick
    }

    /** Python returns the best match (truthy Box) or False. */
    fun checkRes(): Box? {
        if (!task.inTeamAndWorld()) return null
        // PC: the skull in the "long2" slot (action layout); phone: the attack button shows an action icon
        val best = actionLayoutBox()
        logger.debug("check res $best")
        return best
    }

    fun detectElbowStrike(ready: Boolean): Boolean = ready && !available("echo", checkColor = true)
}
