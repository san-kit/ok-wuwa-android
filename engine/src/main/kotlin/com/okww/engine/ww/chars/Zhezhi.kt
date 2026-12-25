package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.core.ColorRange
import com.okww.engine.core.truthy
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.task.textWhiteColor
import com.okww.engine.ww.timeNow

private val zhezhi_forte_color = ColorRange.rgb(185, 215, 240, 255, 235, 255) // 198,255,249

@Suppress("unused")
private val zhezhi_blue_color = ColorRange.rgb(160, 180, 240, 255, 245, 255)

/** Port of src/char/Zhezhi.py. */
class Zhezhi(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    private var _resonanceBlue = false

    /**
     * Set by the Carlotta port (`char_zhezhi.char_carlotta = self`). Typed as BaseChar because Carlotta is ported in
     * another file set; [carlottaGetReady] calls its `getReady()`.
     */
    var charCarlotta: BaseChar? = null
    var forte = 0

    override fun resetState() {
        super.resetState()
        _resonanceBlue = false
        charCarlotta = null
        forte = 0
    }

    /** Python `self.char_carlotta.get_ready()` (Carlotta.getReady() through reflection, see [charCarlotta]). */
    private fun carlottaGetReady(): Boolean {
        val c = charCarlotta ?: throw NullPointerException("char_carlotta is None")
        return truthy(c.javaClass.getMethod("getReady").invoke(c))
    }

    override fun doPerform() {
        if (charCarlotta != null) {
            doPerformInterlock()
            return
        }
        if (hasIntro) continuesNormalAttack(1.5)
        clickLiberation()
        if ((_resonanceBlue || resonanceBlue()) && resonanceAvailable()) {
            _resonanceBlue = false
            resonanceUntilNotBlue()
            switchNextChar()
            return
        } else if (resonanceAvailable() && !isForteFull()) {
            // pass
        } else if (resonanceAvailable() && isForteFull()) {
            clickResonance()
            continuesNormalAttack(0.8)
            _resonanceBlue = true
            switchNextChar()
            return
        }
        if (!clickEcho()) continuesNormalAttack(0.1)
        switchNextChar()
    }

    fun resonanceUntilNotBlue() {
        val start = timeNow()
        while (!resonanceBlue()) {
            if (timeNow() - start > 0.3) break
            checkCombat()
            task.nextFrame()
        }
        var jumpIntval = timeNow() + 0.4
        task.mouseDown()
        while (resonanceAvailable() && resonanceBlue()) {
            sendResonanceKey()
            if (needFastPerform() && timeNow() - start > 1.1) break
            if (isConFull() && (charCarlotta == null || conLock())) break
            if (timeNow() - start > 4) break
            if (timeNow() > jumpIntval) {
                task.jump(afterSleep = 0.01)
                jumpIntval += 0.4
            }
            checkCombat()
            task.nextFrame()
        }
        task.mouseUp()
    }

    fun conLock(): Boolean =
        carlottaGetReady() || getCurrentCon() < 0.6 || (isConFull() && !carlottaGetReady())

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (charCarlotta != null && carlottaGetReady()) return SwitchPriority.MUST
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    fun doPerformInterlock() {
        if (hasIntro) continuesNormalAttack(1.3)
        if (flying()) {
            task.waitUntil({ !flying() }, postAction = { clickWithInterval() }, timeOut = 1.2)
            continuesRightClick(0.05)
        }
        if (!resonanceBlue() && judgeForte() < 3 && !(isConFull() && carlottaGetReady())) {
            continuesNormalAttack(1.4)
            if (!carlottaGetReady()) {
                switchNextChar()
                return
            }
        }
        if (!resonanceBlue() && resonanceAvailable() && judgeForte() > 1 && !(isConFull() && carlottaGetReady())) {
            if (conLock() && clickLiberation()) sleep(0.2)
            clickResonance()
            continuesNormalAttack(0.8)
        }
        if (conLock()) {
            if (resonanceBlue() && resonanceAvailable()) {
                resonanceUntilNotBlue()
                if (conLock() && clickLiberation(waitIfCdReady = 0.5)) {
                    sleep(0.2)
                } else if (echoAvailable()) {
                    continuesRightClick(0.05)
                }
            }
        }
        clickEcho(timeOut = 2.0)
        switchNextChar()
    }

    fun judgeForte(): Int {
        val box = task.boxOfScreenScaled(5120, 2880, 2164, 2675, 2900, 2685, name = "zhezhi_forte", hcenter = true)
        task.drawBoxes(box.name, box)
        forte = calculateForteNum(zhezhi_forte_color, box, 3, 12, 14, 100.0)
        return forte
    }

    fun resonanceBlue(): Boolean {
        val box = task.boxOfScreenScaled(5120, 2880, 2242, 2664, 2300, 2690, name = "zhezhi_kagane", hcenter = true)
        task.drawBoxes(box.name, box)
        val bluePercent = task.calculateColorPercentage(textWhiteColor, box)
        logger.debug("zhezhi_kagane percent: $bluePercent")
        return bluePercent > 0.3
    }

    fun judgeFrequncyAndAmplitude(gray: org.opencv.core.Mat, minFreq: Int, maxFreq: Int, minAmp: Double): Boolean {
        val fft = forteFft(gray)
        if (!fft.valid) return false
        logger.info("forte with freq ${fft.frequency} & amp ${fft.amplitude}")
        return (fft.frequency in minFreq..maxFreq) || fft.amplitude >= minAmp
    }

    fun calculateForteNum(
        forteColor: ColorRange, box: Box, num: Int = 1, minFreq: Int = 39, maxFreq: Int = 41, minAmp: Double = 50.0,
    ): Int {
        val image = cropInRange(task.frame, box, forteColor) ?: return 0
        val width = image.cols()
        val step = width / num

        var forte = num
        var left = step * (forte - 1)
        while (forte > 0) {
            val gray = sliceColumns(image, left, step)
            val score = judgeFrequncyAndAmplitude(gray, minFreq, maxFreq, minAmp)
            if (score) break
            left -= step
            forte -= 1
        }
        logger.info("Frequncy analysis with forte $forte")
        return forte
    }

    override fun resonanceAvailable(): Boolean {
        if (isCurrentChar && resonanceBlue()) return true
        return super.resonanceAvailable()
    }
}
