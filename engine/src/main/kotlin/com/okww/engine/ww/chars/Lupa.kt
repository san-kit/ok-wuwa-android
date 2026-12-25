package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.core.ColorRange
import com.okww.engine.core.ColorUtil
import com.okww.engine.core.ImageUtil
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Rect
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** 250,99,107 */
private val lupaRedColor = ColorRange.rgb(235, 255, 75, 105, 75, 105)

/** Port of src/char/Lupa.py. */
class Lupa(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    var wolf = false

    init {
        checkFOnSwitch = false
    }

    override fun resetState() {
        super.resetState()
        wolf = false
    }

    override fun doPerform() {
        var inOutro = false
        if (hasIntro) {
            continuesNormalAttack(1.0)
            if (checkOutro() == "chang_changli") inOutro = true
        }
        clickEcho(timeOut = 0.0)
        if (resWolf() && !inOutro) return switchNextChar()
        if (judgeForte() == 2 && task.findOne("lupa_wolf_icon2", threshold = 0.85) == null) {
            logger.debug("perform forte full")
            if (flying()) {
                task.waitUntil({ !isForteFull() }, postAction = { clickWithInterval() }, timeOut = 2.0)
            } else {
                heavyAttack()
                task.waitUntil({ !isForteFull() }, postAction = { clickWithInterval() }, timeOut = 1.4)
            }
            if (!isForteFull()) wolf = true
            if (inOutro) {
                task.waitUntil({ task.findOne("lupa_wolf_icon2", threshold = 0.85) }, postAction = null, timeOut = 0.5)
                resWolf()
            } else return switchNextChar()
        }
        logger.debug("resonance percent ${currentResonance()}")
        if (currentResonance() > 0.05 && clickResonance().clicked) {
            lastLiberation = -1.0
            if (liberationAvailable()) waitDown()
            else return switchNextChar()
        }
        fBreak()
        if ((inOutro || !needFastPerform()) && clickLiberation()) {
            continuesNormalAttack(0.3)
            if (inOutro) continuesNormalAttack(1.0)
            else return switchNextChar()
        }
        if (stillInLiberation()) {
            logger.debug("perform in liberation")
            clickJumpWithClick(4.0)
            if (flying()) {
                task.waitUntil({ !isForteFull() }, postAction = { clickWithInterval() }, timeOut = 2.0)
            } else {
                heavyAttack()
                task.waitUntil({ !isForteFull() }, postAction = { clickWithInterval() }, timeOut = 1.4)
            }
            if (!isForteFull()) wolf = true
            if (inOutro) {
                task.waitUntil({ task.findOne("lupa_wolf_icon2", threshold = 0.85) }, postAction = null, timeOut = 0.5)
                resWolf()
            }
            return switchNextChar()
        }
        continuesNormalAttack(0.1)
        switchNextChar()
    }

    fun stillInLiberation(): Boolean = timeElapsedAccountingForFreeze(lastLiberation) < 12

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (stillInLiberation()) return SwitchPriority.MUST
        if (hasIntro && currentChar != null && currentChar.charName in setOf("chang_changli")) return SwitchPriority.MUST
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    fun clickJumpWithClick(delay: Double = 0.1) {
        val start = timeNow()
        var clickState = 0 // Python local `click`
        while (true) {
            if (timeNow() - start > delay) break
            if (clickState == 0) task.jump(afterSleep = 0.01)
            else click()
            clickState = 1 - clickState
            if (judgeForte() == 2) return
            checkCombat()
            task.nextFrame()
        }
    }

    fun resWolf(timeout: Double = 1.0): Boolean {
        logger.debug("perform res wolf")
        val start = timeNow()
        var click = false
        while (true) {
            if (wolf && timeNow() - start < 0.2) {
                // pass
            } else if (task.findOne("lupa_wolf_icon2", threshold = 0.85) == null) break
            sendResonanceKey()
            click = true
            if (timeNow() - start > timeout) break
            checkCombat()
            task.nextFrame()
        }
        if (click) {
            lastLiberation = -1.0
            wolf = false
            sleep(1.2)
        }
        return click
    }

    fun judgeForte(): Int {
        if (!isForteFull()) return 0
        val box = task.boxOfScreenScaled(3840, 2160, 1633, 2004, 2160, 2016, name = "lupa_forte", hcenter = true)
        val forte = calculateForteNum(lupaRedColor, box, 2, 19, 21, 400.0)
        return forte
    }

    /**
     * Python: column profile of the 255 pixels, mean removed, |FFT|; the strongest bin among 1..width-1 is the
     * frequency. The magnitudes are computed with a direct DFT for bins up to width/2 and mirrored (real input), so
     * the first of two symmetric equal maxima wins like the exact transform.
     */
    fun judgeFrequncyAndAmplitude(gray: Mat, minFreq: Int, maxFreq: Int, minAmp: Double): Boolean {
        val height = gray.rows()
        val width = gray.cols()
        if (height == 0 || width < 64) return false
        // np.array_equal(np.unique(gray), [0, 255]): the inRange mask holds both values
        val total = height * width
        val nonZero = Core.countNonZero(gray)
        if (nonZero == 0 || nonZero == total) return false
        val m = gray.clone()
        val data = ByteArray(total)
        m.get(0, 0, data)
        m.release()
        val profile = DoubleArray(width)
        for (y in 0 until height) for (x in 0 until width) {
            if ((data[y * width + x].toInt() and 0xFF) == 255) profile[x] += 1.0
        }
        val mean = profile.average()
        for (x in 0 until width) profile[x] -= mean
        val n = DoubleArray(width)
        for (k in 0..width / 2) {
            var re = 0.0
            var im = 0.0
            for (j in 0 until width) {
                val a = -2.0 * PI * k * j / width
                re += profile[j] * cos(a)
                im += profile[j] * sin(a)
            }
            n[k] = hypot(re, im)
            if (k != 0) n[width - k] = n[k]
        }
        var amplitude = 0.0
        var frequncy = 0
        var i = 1
        while (i < width) {
            if (n[i] > amplitude) {
                amplitude = n[i]
                frequncy = i
            }
            i += 1
        }
        logger.info("forte with freq $frequncy & amp $amplitude")
        return (frequncy in minFreq..maxFreq) || amplitude >= minAmp
    }

    fun calculateForteNum(
        forteColor: ColorRange, box: Box, num: Int = 1, minFreq: Int = 39, maxFreq: Int = 41, minAmp: Double = 50.0,
    ): Int {
        val frame = task.frame ?: return 0
        val cropped = ImageUtil.crop(frame, box)
        val image = ColorUtil.maskInRange(cropped, forteColor)

        val width = image.cols()
        val height = image.rows()
        val step = (width.toDouble() / num).toInt()

        var forte = num
        var left = step * (forte - 1)
        while (forte > 0) {
            val gray = if (height == 0 || step == 0) Mat() else image.submat(Rect(left, 0, step, height))
            val score = judgeFrequncyAndAmplitude(gray, minFreq, maxFreq, minAmp)
            gray.release()
            if (score) break
            left -= step
            forte -= 1
        }
        logger.info("Frequncy analysis with forte $forte")
        image.release()
        return forte
    }
}
