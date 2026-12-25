package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.core.ColorRange
import com.okww.engine.core.ColorUtil
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/** Python float 0.01 compared exactly against Decimal values. */
private val F001 = BigDecimal(0.01)

/**
 * Port of src/char/Camellya.py. Forte values are [BigDecimal] like Python's `Decimal` (quantized to 0.001), so the
 * `0 <= diff <= 0.01` comparisons behave identically.
 */
class Camellya(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    var lastHeavy = 0.0
    var waitingForForteDrop = false
    var forteDropTimestamp = 0.0
    var forteDiffBuffer: MutableList<BigDecimal> = ArrayList()
    var lastForte: BigDecimal = BigDecimal.ZERO

    override fun resetState() {
        super.resetState()
        waitingForForteDrop = false
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (hasIntro) return SwitchPriority.MUST
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    fun waitResonanceNotGray(timeout: Double = 5.0) {
        val start = timeNow()
        while (currentResonance() == 0.0) {
            click()
            sleep(0.1)
            if (timeNow() - start > timeout) logger.error("wait wait_resonance_not_gray timed out")
        }
    }

    override fun onCombatEnd(chars: List<BaseChar?>) {
        switchOtherChar()
    }

    override fun doPerform() {
        if (hasIntro) {
            continuesNormalAttack(1.2)
            sleep(0.1)
            heavyAttack(4.6, untilConFull = true)
        }
        if (liberationAvailable()) clickLiberation(conLessThan = 0.82)
        val startCon = getCurrentCon()
        var loopTime: Double
        if (startCon < 0.82) {
            loopTime = 1.1
            if (resonanceAvailable()) clickResonance()
        } else {
            loopTime = 4.6
        }
        var buddingStartTime = timeNow()
        var budding = false
        var heavyAtt = false
        var freezeForteCheck = false
        var freezeForteTime = 0.0
        lastForte = BigDecimal.ZERO
        while (timeNow() - buddingStartTime < loopTime || task.findOne("camellya_budding", threshold = 0.7) != null) {
            if (!budding) {
                if (ephemeralReady() && isConFull()) {
                    ephemeralCast()
                    budding = true
                } else {
                    click(interval = 0.1)
                    val currentCon = getCurrentCon()
                    if (currentCon < 0.82) {
                        if (!isConFull()) {
                            clickEcho()
                            return switchNextChar()
                        } else if (loopTime < 3.1) {
                            loopTime += 1
                        }
                    }
                }
                if (budding) {
                    logger.info("start budding")
                    checkTarget()
                    buddingStartTime = timeNow()
                    loopTime = 5.1
                }
            }
            if (budding) {
                if (!heavyAtt) {
                    heavyAtt = true
                    task.mouseDown()
                }
                if (timeNow() - buddingStartTime < 1.5 && liberationAvailable()) {
                    if (clickLiberation() && heavyAtt) {
                        logger.info("liberation retry heavy att")
                        task.mouseUp()
                        sleep(0.2, false)
                        task.mouseDown()
                    }
                }
            }
            checkTarget(heavyAtt)
            task.nextFrame()
            if (freezeForteCheck && timeNow() - freezeForteTime >= 0.2) freezeForteCheck = false
            if (!freezeForteCheck && heavyAtt) {
                if (shouldRetryHeavyAttack(budding) < 0) {
                    freezeForteCheck = true
                    freezeForteTime = timeNow()
                }
            }
        }
        waitingForForteDrop = false
        if (heavyAtt) {
            task.mouseUp()
            sleep(0.1)
        }
        if (budding) {
            clickResonance()
            sleep(0.1)
        }
        clickEcho()
        switchNextChar()
    }

    /** Python `click_echo(*args, **kwargs)`: single press when available (returns True or None). */
    override fun clickEcho(duration: Double, sleepTime: Double, timeOut: Double): Boolean {
        if (echoAvailable()) {
            sendEchoKey()
            return true
        }
        return false
    }

    fun ephemeralReady(): Boolean {
        val box = task.boxOfScreenScaled(2560, 1440, 2110, 1236, 2217, 1343, name = "camellya_resonance", hcenter = true)
        val redPercent = calculateColorPercentageInMasked(camellyaRedColor, box, 0.395, 0.496)
        logger.debug("red_percent $redPercent")
        return redPercent > 0.1
    }

    fun calculateColorPercentageInMasked(targetColor: ColorRange, box: Box, maskR1Ratio: Double = 0.0, maskR2Ratio: Double = 0.0): Double {
        val cropped = ColorUtil.bgr(cropFrame(task, box)).clone()
        if (cropped.empty()) return 0.0
        val h = cropped.rows()
        val w = cropped.cols()

        val center = Point((w / 2).toDouble(), (h / 2).toDouble())
        // Decimal(str(r)).quantize(Decimal('0'), rounding=ROUND_DOWN / ROUND_UP); the radii are non-negative
        val r1 = floor(h * maskR1Ratio)
        val r2 = ceil(h * maskR2Ratio)

        val ringMask = Mat.zeros(h, w, CvType.CV_8UC1)
        if (r2 > 0) Imgproc.circle(ringMask, center, r2.toInt(), Scalar(255.0), -1)
        if (r1 > 0) Imgproc.circle(ringMask, center, r1.toInt(), Scalar(0.0), -1)
        val maskedImage = Mat()
        Core.bitwise_and(cropped, cropped, maskedImage, ringMask)

        if (maskedImage.channels() < 3) return 0.0 // masked_image.ndim != 3
        val nonBlackMask = Mat()
        Core.inRange(maskedImage, Scalar(1.0, 1.0, 1.0), Scalar(255.0, 255.0, 255.0), nonBlackMask) // np.all(!= 0, axis=2)

        val freeSpace = Core.countNonZero(nonBlackMask)
        if (freeSpace == 0) return 0.0

        val gray = ColorUtil.maskInRange(maskedImage, targetColor)
        val coloredPixels = Core.countNonZero(gray)

        val colorPercent = coloredPixels.toDouble() / freeSpace
        return colorPercent
    }

    fun ephemeralCast() {
        checkCombat()
        while (ephemeralReady()) {
            sendResonanceKey()
            sleep(0.1)
        }
        sleep(1.1)
    }

    fun getForte(budding: Boolean = false): BigDecimal {
        val box = task.boxOfScreenScaled(3840, 2160, 1630, 2002, 2176, 2004, name = "camellya_forte", hcenter = true)
        val raw = if (!budding) calculateFortePercent(camellyaForteColor, box)
        else calculateFortePercent(camellyaBuddingForteColor, box)
        val fortePercent = BigDecimal(raw.toString()).setScale(3, RoundingMode.HALF_UP)
        if (fortePercent.signum() >= 0) {
            logger.debug("forte_percent ${"%.2f".format(fortePercent.multiply(BigDecimal(100)))}% budding ${if (budding) "True" else "False"}")
        }
        return fortePercent
    }

    /** Port of detect_stripe_region; [gray] is a 0/255 mask. Returns (start_x, end_x), -1/-2 sentinels as Python. */
    fun detectStripeRegion(
        grayMat: Mat, whiteRatioRange: Pair<Double, Double> = 0.05 to 0.75, fftThreshRatio: Double = 0.45,
        maxFailCount: Int = 1,
    ): Pair<Int, Int> {
        val height = grayMat.rows()
        val width = grayMat.cols()
        if (height == 0 || width < 64) return -1 to -1 // `not np.any((gray == 0) | (gray == 255))` is false for a mask
        val src = matBytes(grayMat)
        var gray = IntArray(height * width) { src[it].toInt() and 0xff }
        if (gray.none { it == 255 }) return 0 to 0

        fun removeShortStripes(g: IntArray, threshold: Int = 3): IntArray {
            if (threshold < 1) return g
            val result = g.copyOf()
            for (y in 0 until height) {
                var x = 0
                while (x < width) {
                    if (g[y * width + x] == 255) {
                        val start = x
                        while (x < width && g[y * width + x] == 255) x += 1
                        val length = x - start
                        if (length < threshold) for (i in start until x) result[y * width + i] = 0
                    } else {
                        x += 1
                    }
                }
            }
            return result
        }

        fun whiteRatio(a: Int, b: Int): Double {
            var n = 0
            for (y in 0 until height) for (x in a until b) if (gray[y * width + x] == 255) n++
            return n.toDouble() / (height * (b - a))
        }

        val winW = max(8, (width * 0.045).toInt())
        val step = max(1, (width * 0.012).toInt())
        gray = removeShortStripes(gray, (width * 0.009).toInt())

        val scores = ArrayList<Double>()
        val positions = ArrayList<Pair<Int, Int>>()
        var x = 0
        while (x + winW <= width) {
            val whiteRatio = whiteRatio(x, x + winW)
            val score: Double
            if (!(whiteRatioRange.first <= whiteRatio && whiteRatio <= whiteRatioRange.second)) {
                score = 0.0
            } else {
                val profile = DoubleArray(winW)
                for (y in 0 until height) for (i in 0 until winW) if (gray[y * width + x + i] == 255) profile[i] += 1.0
                val mean = profile.sum() / winW
                for (i in 0 until winW) profile[i] -= mean
                val spectrum = fftAbs(profile).copyOfRange(0, winW / 2)
                score = spectrum.copyOfRange(1, spectrum.size).max()
            }
            scores.add(score)
            positions.add(x to x + winW)
            x += step
        }

        if (scores.isEmpty()) return -1 to -1

        val maxScore = scores.max()
        val fftThresh = max(1.5, maxScore * fftThreshRatio)

        if (maxScore < 1e-3) return 0 to 0

        val keep = scores.map { it >= fftThresh }

        var failCount = 0
        var endIdx = 0
        for (i in keep.indices) {
            if (keep[i]) {
                endIdx = i
                failCount = 0
            } else {
                val (a, b) = positions[i]
                val whiteRatio = whiteRatio(a, b)
                if (whiteRatio < 0.375) {
                    if (scores.subList(i + 1, scores.size).any { it > fftThresh }) return -2 to -2
                    failCount += 1
                    if (failCount >= maxFailCount) break
                }
            }
        }

        val startX = 0
        val endX = if (endIdx == 0) {
            0
        } else {
            if (positions[endIdx].second + step >= width) width else positions[endIdx].first
        }
        return startX to endX
    }

    fun calculateFortePercent(forteColor: ColorRange, box: Box): Double {
        val gray = colorMaskOfBox(task, box, forteColor)
        val (startX, endX) = detectStripeRegion(gray)
        if (startX == -2) {
            logger.debug("calculate_forte_percent failed due to interference")
            return -1.0
        }
        val ratio: Double
        if (startX != -1) {
            val whitePixels = gray.rows().toLong() * max(0, endX - startX) // stripe_area.size
            val totalPixels = gray.total()
            ratio = if (totalPixels > 0) whitePixels.toDouble() / totalPixels else 0.0
        } else {
            logger.debug("using calculate_color_percentage")
            val r = task.calculateColorPercentage(forteColor, box) * 2
            ratio = if (r <= 1) r else 1.0
        }
        return ratio
    }

    /** BaseChar callers get Python's `heavy_attack(duration)` defaults. */
    override fun heavyAttack(duration: Double) = heavyAttack(duration, true, false)

    fun heavyAttack(duration: Double, checkCombat: Boolean = true, untilConFull: Boolean = false) {
        logger.info("start heavy_attack")
        lastForte = BigDecimal.ZERO
        var freezeForteCheck = false
        var freezeForteTime = 0.0
        task.mouseDown()
        val start = timeNow()
        while (timeNow() - start < duration) {
            if (untilConFull && isConFull() || getForte().let { it.signum() >= 0 && it <= F001 }) break
            if (checkCombat) checkTarget(true)
            task.nextFrame()
            if (freezeForteCheck && timeNow() - freezeForteTime >= 0.2) freezeForteCheck = false
            if (!freezeForteCheck) {
                if (shouldRetryHeavyAttack() < 0) {
                    freezeForteCheck = true
                    freezeForteTime = timeNow()
                }
            }
        }
        sleep(0.1, false)
        task.mouseUp()
        waitingForForteDrop = false
    }

    fun shouldRetryHeavyAttack(budding: Boolean = false): Int {
        val currentForte = getForte(budding)
        if (currentForte.signum() < 0) return -1
        val diff = lastForte.subtract(currentForte)
        logger.debug("diff $diff")
        if (!waitingForForteDrop && diff.signum() >= 0 && diff <= F001) {
            waitingForForteDrop = true
            forteDropTimestamp = timeNow()
            forteDiffBuffer = ArrayList()
        }
        if (waitingForForteDrop) {
            forteDiffBuffer.add(diff)
            if (forteDiffBuffer.fold(BigDecimal.ZERO, BigDecimal::add) > F001) {
                waitingForForteDrop = false
                logger.debug("diff $diff")
            }
        }
        if (waitingForForteDrop && timeElapsedAccountingForFreeze(forteDropTimestamp) > 0.6) {
            waitingForForteDrop = false
            logger.info("retry heavy attack")
            task.mouseUp()
            sleep(0.1, false)
            task.mouseDown()
            sleep(0.1, false)
        }
        lastForte = currentForte
        return 0
    }

    fun checkTarget(isHeavyAtt: Boolean = false) {
        if (!task.hasTarget()) {
            if (isHeavyAtt) {
                logger.info("check_target Release")
                task.mouseUp()
            }
            logger.info("check_combat")
            checkCombat()
            task.nextFrame()
            if (isHeavyAtt) {
                logger.info("check_target Retry")
                task.mouseDown()
            }
        }
    }
}

private val camellyaRedColor = ColorRange.rgb(234, 245, 71, 82, 168, 179)

private val camellyaForteColor = ColorRange.rgb(193, 255, 46, 93, 127, 163)

private val camellyaBuddingForteColor = ColorRange.rgb(220, 255, 161, 213, 168, 225)
