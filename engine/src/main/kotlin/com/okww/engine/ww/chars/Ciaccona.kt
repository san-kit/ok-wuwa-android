package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.core.ColorRange
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow
import org.opencv.core.Mat

/** Port of src/char/Ciaccona.py. */
class Ciaccona(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    var attribute = 0
    var inLiberation = false
    var cartethyia: Cartethyia? = null
    var outrotime = -1.0
    /** 按过大招键后夏空留场演奏, 直到切下场为止 */
    var recitalOnField = false

    init {
        introMotionFreezeDuration = 0.73
    }

    override fun skipCombatCheck(): Boolean = timeElapsedAccountingForFreeze(lastLiberation) < 2

    override fun resetState() {
        super.resetState()
        attribute = 0
        cartethyia = null
        recitalOnField = false
    }

    override fun doPerform() {
        inLiberation = false
        var wait = false
        var jump = true
        if (attribute == 0) decideTeammate()
        if (hasIntro) {
            continuesNormalAttack(0.8)
            if (!needFastPerform()) continuesNormalAttack(0.7)
        }
        if (currentEcho() < 0.22) clickEcho(timeOut = 0.0)
        if (!hasIntro && !needFastPerform() && !isMouseForteFull()) {
            clickJumpWithClick(0.4)
            task.waitUntil({ !flying() }, postAction = { clickWithInterval() }, timeOut = 1.2)
            continuesNormalAttack(0.2)
        }
        if (clickResonance().clicked) {
            jump = false
            wait = true
        }
        if (judgeForte() >= 3) {
            if (jump) {
                val start = timeNow()
                while (!flying()) {
                    task.jump(afterSleep = 0.01)
                    if (timeNow() - start > 0.3) break
                    task.nextFrame()
                }
            }
            heavyClickForte { isMouseForteFull() }
            wait = true
        }
        if (liberationAvailable()) {
            if (wait) sleep(0.4)
            if (clickLiberation()) {
                inLiberation = true
                if (attribute == 2) continuesClickA(0.6)
            }
        }
        if (!inLiberation && currentEcho() > 0.25) clickEcho()
        switchNextChar()
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (attribute == 2 && inLiberation && timeElapsedAccountingForFreeze(lastLiberation) < 20) {
            return SwitchPriority.NO
        }
        if (attribute == 3) {
            logger.debug("ciaccona cond: ${if (cartethyia!!.isCartethyia) "True" else "False"}")
        }
        if (attribute == 3 && inLiberation &&
            (timeElapsedAccountingForFreeze(lastLiberation) < 8 || !cartethyia!!.isCartethyia)
        ) {
            return SwitchPriority.NO
        }
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    fun clickJumpWithClick(delay: Double = 0.1) {
        val start = timeNow()
        var clickFlag = 1
        while (true) {
            if (timeNow() - start > delay) break
            if (clickFlag == 0) task.jump(afterSleep = 0.01) else click()
            clickFlag = 1 - clickFlag
            checkCombat()
            task.nextFrame()
        }
    }

    fun continuesClickA(duration: Double = 0.6) {
        val start = timeNow()
        while (timeNow() - start < duration) task.sendKey("a")
    }

    fun judgeForte(): Int {
        if (isMouseForteFull()) return 3
        val box = task.boxOfScreenScaled(3840, 2160, 1612, 1987, 2188, 2008, name = "ciaccona_forte", hcenter = true)
        val forte = calculateForteNum(ciacconaForteColor, box, 3, 12, 14, 100.0)
        return forte
    }

    fun decideTeammate() {
        for (char in task.chars) {
            logger.debug("ciaccona teammate char: ${char?.charName}")
            if (char is Cartethyia) {
                logger.debug("ciaccona set attribute: wind dot")
                cartethyia = char
                attribute = 3
                return
            }
            if (char != null && char.isInstanceOfName("Phoebe", "Zani")) {
                logger.debug("ciaccona set attribute: light dot")
                attribute = 2
                return
            }
        }
        logger.debug("ciaccona set attribute: wind dot")
        attribute = 1
        return
    }

    fun judgeFrequncyAndAmplitude(gray: Mat, minFreq: Int, maxFreq: Int, minAmp: Double): Boolean {
        val (frequncy, amplitude) = forteFrequencyAmplitude(gray) ?: return false
        logger.debug("forte with freq $frequncy & amp $amplitude")
        return (frequncy in minFreq..maxFreq) || amplitude >= minAmp
    }

    fun calculateForteNum(
        forteColor: ColorRange, box: Box, num: Int = 1, minFreq: Int = 39, maxFreq: Int = 41, minAmp: Double = 50.0,
    ): Int {
        val image = colorMaskOfBox(task, box, forteColor)
        val forte = forteNumByColumns(image, num) { judgeFrequncyAndAmplitude(it, minFreq, maxFreq, minAmp) }
        logger.info("Frequncy analysis with forte $forte")
        return forte
    }

    override fun switchNextChar(postAction: ((BaseChar, Boolean) -> Unit)?, freeIntro: Boolean, targetLowCon: Boolean) {
        if (isConFull()) outrotime = timeNow()
        return super.switchNextChar(postAction, freeIntro, targetLowCon)
    }

    override fun sendLiberationKey(afterSleep: Double, interval: Double, downTime: Double) {
        // click_liberation 可能因动画检测超时返回 False 但大招已放出, 所以按键即标记
        recitalOnField = true
        super.sendLiberationKey(afterSleep, interval, downTime)
    }

    override fun switchOut(conFull: Boolean) {
        recitalOnField = false
        super.switchOut(conFull = conFull)
    }

    override fun onCombatEnd(chars: List<BaseChar?>) {
        // 大招击杀 boss 时战斗在切人前结束, 夏空留场演奏没有锁定 UI, 后续进战锁不上目标, 这里补切一次
        if (recitalOnField) {
            logger.info("ciaccona: combat ended while still on field after liberation, switch out")
            recitalOnField = false
            switchOtherChar()
        }
    }

    fun inOutro(): Boolean = timeElapsedAccountingForFreeze(outrotime) < 30

    override fun needFastPerform(): Boolean {
        // Python: `if self.task.has_char(Cartethyia) and hasattr(Cartethyia, 'is_cartethyia'): return
        // Cartethyia.is_cartethyia`. is_cartethyia is an instance attribute, so the class never has it and this
        // always returns False (kept as is).
        task.hasChar(Cartethyia::class.java)
        return false
    }
}

private val ciacconaForteColor = ColorRange.rgb(70, 100, 240, 255, 180, 210)
