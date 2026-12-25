package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.imgproc.Imgproc

/**
 * Port of src/char/Cartethyia.py. Like Python's `__init__`, construction calls [initTemplate], which reads the
 * current frame and the `forte_cartethyia_sword3` template.
 */
class Cartethyia(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    var isCartethyia = true
    var buffs: Map<String, Boolean?> = linkedMapOf("sword1" to null, "sword2" to null, "sword3" to null)
    /** Python template_shape: frame.shape[:2] = (rows, cols). */
    var templateShape: Pair<Int, Int>? = null
    var tryMidAirAttackOnce = false
    var transform = false
    var resTime = -1.0
    var n4Time = -1.0
    var sword3HalfMat: Mat? = null
    var sword3HalfBox: Box? = null

    init {
        initTemplate()
    }

    /** Python property: 0.6 as Cartethyia, 0.78 as Fleurdelys; the setter is a no-op. */
    override var introMotionFreezeDuration: Double
        get() = if (isCartethyia) 0.6 else 0.78
        set(@Suppress("UNUSED_PARAMETER") value) {}

    fun initTemplate() {
        val frame = task.frame
        templateShape = frame?.let { it.rows() to it.cols() }
        val template = task.getFeatureByName("forte_cartethyia_sword3")
            ?: throw IllegalStateException("template forte_cartethyia_sword3 not found")
        val originalMat = template.mat
        val h = originalMat.rows()
        sword3HalfMat = originalMat.rowRange(0, (h * 0.5).toInt())
        val targetBox = task.getBoxByName("forte_cartethyia_sword3")
        targetBox.height = (h * 0.6).toInt()
        sword3HalfBox = targetBox
    }

    override fun onCombatEnd(chars: List<BaseChar?>) {
        if (!isCartethyia) {
            val nextChar = ((index + 1) % chars.size + 1).toString()
            logger.debug("on_combat_end $index switch next char: $nextChar")
            val start = timeNow()
            while (timeNow() - start < 6) {
                task.loadChars()
                val currentChar = task.getCurrentChar(raiseException = false)
                if (!javaClass.isInstance(currentChar)) {
                    break
                } else {
                    task.sendKey(nextChar)
                }
                sleep(0.2, false)
            }
            logger.debug("on_combat_end $index switch end")
        }
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (!isCartethyia) return SwitchPriority.MUST
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    override fun doPerform() {
        transform = false
        if (hasIntro) {
            continuesNormalAttack(1.2)
        } else {
            clickEcho(timeOut = 0.0)
        }
        if (isSmall()) {
            logger.info("is cartethyia")
            waitDown()
            if (acquireMissingBuffs()) return switchNextChar()
            checkCombat()
            tryMidAirAttack()
            checkCombat()
            if (clickLiberation()) {
                isCartethyia = false
                lastRes = -1.0
                transform = true
            } else if (!isSmall()) {
                transform = true
            }
        } else {
            logger.info("is fleurdelys")
        }
        if (clickResonanceWithLibBig()) {
            // pass
        } else {
            val timeOut = if (isSmall()) 1.1 else fleurdelysN4Duration()
            val start = timeNow()
            while (timeNow() - start < timeOut) {
                if (tryLibBig()) return switchNextChar()
                clickWithInterval()
                checkCombat()
                task.nextFrame()
            }
            n4Time = timeNow()
        }
        tryLibBig()
        switchNextChar()
    }

    fun fleurdelysN4Duration(): Double {
        val duration: Double
        if (!transform && hasIntro) {
            duration = 3.9 - (timeNow() - lastPerform)
        } else if (transform || isFirstEngage() ||
            timeElapsedAccountingForFreeze(n4Time, introMotionFreeze = true) < 1.5
        ) {
            duration = 3.25
        } else {
            val backswing = timeElapsedAccountingForFreeze(resTime, introMotionFreeze = true) // walrus
            duration = if (backswing < 2.5) 2 + maxOf(0.0, 1.6 - backswing) else 1.9 - (timeNow() - lastPerform)
        }
        n4Time = -1.0
        resTime = -1.0
        logger.debug("fleurdelys_n4_duration $duration")
        return duration
    }

    fun clickResonanceWithLibBig(): Boolean {
        if (hasCd("resonance")) return false
        var clicked = false
        logger.debug("click_resonance start")
        var lastClick = 0.0
        var resonanceClickTime = 0.0
        while (true) {
            if (resonanceClickTime != 0.0 && timeNow() - resonanceClickTime > 8) {
                task.inLiberation = false
                logger.error("click_resonance too long, breaking ${timeNow() - resonanceClickTime}")
                task.screenshot("click_resonance too long, breaking")
                break
            }
            checkCombat()
            val now = timeNow()
            val currentResonance = currentResonance()
            if (!resonanceAvailable()) {
                logger.debug("click_resonance not available break")
                break
            }
            logger.debug("click_resonance resonance_available click $currentResonance")

            if (now - lastClick > 0.1) {
                if (currentResonance > 0 && resonanceAvailable()) {
                    if (currentResonance < 0.17 && timeNow() - resonanceClickTime < 2.5) {
                        click()
                        continue
                    }
                    if (resonanceClickTime == 0.0) {
                        clicked = true
                        resonanceClickTime = now
                    }
                    sendResonanceKey()
                }
                lastClick = now
            }
            if (tryLibBig()) break
            task.nextFrame()
        }
        if (clicked) {
            recordResonanceUse()
            resTime = timeNow()
        }
        return clicked
    }

    /** Mean/contrast of the forte gauge's mid-air slot. Python returns True or None. */
    fun isMidAirAttackAvailable(): Boolean {
        if (isCartethyia) {
            val box = task.boxOfScreenScaled(3840, 2160, 2298, 1997, 2361, 2022, name = "inner_cartethyia_space", hcenter = true)
            task.drawBoxes(box.name, box)
            if (task.calculateColorPercentage(forteWhiteColor, box) > 0.15) {
                val cropped = cropFrame(task, box)
                val gray = Mat()
                Imgproc.cvtColor(cropped, gray, Imgproc.COLOR_BGR2GRAY)
                val mean = MatOfDouble()
                val std = MatOfDouble()
                Core.meanStdDev(gray, mean, std)
                val meanVal = mean.toArray()[0]
                val contrastVal = std.toArray()[0]
                logger.debug("cartethyia_space mean $meanVal contrast $contrastVal")
                return meanVal > 190 && contrastVal < 45
            }
        }
        return false
    }

    fun tryMidAirAttack(timeout: Double = 2.0) {
        getSwordBuffs()
        if (liberationAvailable() || buffs.values.all { it == true } || tryMidAirAttackOnce) {
            // pass
        } else {
            return
        }
        if (isMidAirAttackAvailable()) {
            logger.info("perform mid-air attack")
            val start = timeNow()
            while (true) {
                task.jump(afterSleep = 0.1)
                if (echoAvailable()) clickEcho(timeOut = 0.0)
                task.click(afterSleep = 0.1)
                if (!isMidAirAttackAvailable()) {
                    sleep(0.4)
                    break
                }
                if (timeNow() - start > timeout) break
                sleep(0.1)
            }
        } else if (tryMidAirAttackOnce) {
            val start = timeNow()
            while (timeNow() - start < 0.8) {
                task.jump(afterSleep = 0.1)
                if (echoAvailable()) clickEcho(timeOut = 0.0)
                task.click(afterSleep = 0.1)
            }
        }
        tryMidAirAttackOnce = false
    }

    fun isSmall(): Boolean {
        val frame = task.frame
        if (templateShape != frame?.let { it.rows() to it.cols() }) initTemplate()
        isCartethyia = task.findOne(template = sword3HalfMat, box = sword3HalfBox, threshold = 0.5) != null
        return isCartethyia
    }

    /** Python returns True or None. */
    fun tryLibBig(): Boolean {
        if (isLibBigAvailable()) {
            if (clickLiberation()) {
                isCartethyia = true
                clickResonance()
                return true
            }
        }
        return false
    }

    fun isLibBigAvailable(): Boolean {
        val big = task.findOne("lib_cartethyia_big")
        if (big != null) {
            logger.debug("lib cartethyia big available ${big.confidence}")
            _liberationAvailable = true
            return true
        }
        return false
    }

    fun getSwordBuffs(): Map<String, Boolean?> {
        buffs = linkedMapOf(
            "sword1" to (task.findOne("forte_cartethyia_sword1", threshold = 0.9) != null),
            "sword2" to (task.findOne("forte_cartethyia_sword2", threshold = 0.9) != null),
            "sword3" to (task.findOne("forte_cartethyia_sword3", threshold = 0.9) != null),
        )
        logger.debug("buffs ${pyDict(buffs)}")
        return buffs
    }

    fun acquireMissingBuffs(): Boolean {
        getSwordBuffs()
        if (buffs.values.all { it == true }) return false
        val hasPerformAction = !listOf("sword2", "sword3").all { buffs[it] == true }
        if (hasPerformAction) logger.info("acquire missing buffs")
        if (buffs["sword2"] != true) {
            val template = task.getFeatureByName("forte_cartethyia_sword2")
                ?: throw IllegalStateException("template forte_cartethyia_sword2 not found")
            val h = template.mat.rows()
            val halfMat = template.mat.rowRange(0, (h * 0.5).toInt())
            val halfBox = task.getBoxByName("forte_cartethyia_sword2")
            halfBox.height = (h * 0.6).toInt()
            var timeOut = 3.5
            val tryOnce = task.findOne(template = halfMat, box = halfBox, threshold = 0.85) != null
            if (tryOnce) timeOut = if (!isFirstEngage()) 2.0 else 2.5
            var start = timeNow()
            var interruptHandled = false
            while (timeNow() - start < timeOut) {
                if (!tryOnce && task.findOne(template = halfMat, box = halfBox, threshold = 0.85) != null) break
                if (!interruptHandled && flying()) {
                    timeOut = if (timeOut == 2.0) 2.5 else timeOut
                    interruptHandled = true
                    task.waitUntil({ !flying() }, timeOut = 3.0)
                    start = timeNow()
                }
                click(interval = 0.1, afterSleep = 0.01)
                checkCombat()
                task.nextFrame()
            }
            logger.debug("sword2: click duration ${timeNow() - start}")
        }
        var res = false
        if (buffs["sword3"] != true) {
            res = clickResonance().clicked
            checkCombat()
        }
        if (liberationAvailable()) {
            if (res) sleep(0.2)
        } else if (hasPerformAction) {
            return true
        }
        if (buffs["sword1"] != true) {
            if (!hasPerformAction) logger.info("acquire missing buffs")
            task.mouseDown()
            val start = timeNow()
            while (timeNow() - start < 1.5) {
                if (task.findOne("forte_cartethyia_sword1", threshold = 0.9) != null) break
                task.nextFrame()
            }
            task.mouseUp()
            checkCombat()
            logger.debug("sword1: heavy_att duration ${timeNow() - start}")
        }
        if (buffs.values.none { it == true }) tryMidAirAttackOnce = true
        return !liberationAvailable()
    }
}

/** Python dict repr of the sword buffs, e.g. `{'sword1': True, 'sword2': None}`. */
private fun pyDict(m: Map<String, Boolean?>): String =
    m.entries.joinToString(", ", "{", "}") { (k, v) -> "'$k': ${when (v) { true -> "True"; false -> "False"; null -> "None" }}" }
