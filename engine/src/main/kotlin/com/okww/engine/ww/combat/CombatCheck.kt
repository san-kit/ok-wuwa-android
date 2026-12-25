package com.okww.engine.ww.combat

import com.okww.engine.core.Box
import com.okww.engine.core.ColorRange
import com.okww.engine.core.ColorUtil
import com.okww.engine.core.ImageUtil
import com.okww.engine.core.truthy
import com.okww.engine.ww.chars.BaseChar
import com.okww.engine.ww.rethrowIfControl
import com.okww.engine.ww.task.AutoCombatTask
import com.okww.engine.ww.task.BaseWWTask
import com.okww.engine.ww.task.textWhiteColor
import com.okww.engine.ww.timeNow
import org.opencv.core.Core
import org.opencv.core.Mat
import kotlin.math.ceil
import kotlin.math.min

/**
 * PC re-lock: middle click toggles lock-on. Judging on the frame before the click would click again and unlock, so
 * wait for the lock to apply and refresh the frame first.
 */
const val RETARGET_SETTLE = 0.2
const val RETARGET_CLICK_INTERVAL = 0.45

val count_down_re = Regex("\\d\\d")

val targetEnemyColorYellow = ColorRange.rgb(0x84, 0xAD, 0x84, 0xAF, 0x20, 0x6F)
val enemyHealthColorRed = ColorRange.rgb(174, 225, 55, 85, 55, 76)
val enemyHealthColorBlack = ColorRange.rgb(10, 55, 28, 50, 18, 70)
val bossWhiteTextColor = ColorRange.rgb(200, 255, 200, 255, 200, 255)
val bossOrangeTextColor = ColorRange.rgb(218, 218, 178, 178, 68, 68)
val bossRedTextColor = ColorRange.rgb(200, 230, 70, 90, 60, 80)
val bossHealthColor = ColorRange.rgb(245, 255, 30, 185, 4, 75)
val aimColor = ColorRange.rgb(150, 213, 148, 185, 22, 62)

/** frame[frame != 255] = 0 (in place). */
fun keepOnlyWhite(frame: Mat): Mat {
    val mask = Mat()
    Core.inRange(frame, org.opencv.core.Scalar.all(255.0), org.opencv.core.Scalar.all(255.0), mask)
    val out = Mat.zeros(frame.size(), frame.type())
    frame.copyTo(out, mask)
    out.copyTo(frame)
    mask.release(); out.release()
    return frame
}

/**
 * Port of src/combat/CombatCheck.py: combat-state detection. Cloud-game (browser) branches are dropped.
 * Every function that reads the in-combat HUD is marked MOBILE-HUD.
 */
open class CombatCheck : BaseWWTask() {
    var _inCombat = false
    var skipCombatCheck = false
    var bossLvTemplate: Mat? = null
    var bossLvMask: Mat? = null
    var _inLiberation = false
    var hasCountDown = false
    override var sleepCheckInterval: Double = 0.4
    var lastOutOfCombatTime = 0.0
    var bossLvBox: Box? = null
    var bossHealthBox: Box? = null
    var bossHealth: Mat? = null
    var lastBreakCheckTime = 0.0
    var outOfCombatReason = ""
    var lastInRealmNotCombat = 0.0
    var _lastLiberation = 0.0
    var targetEnemyTimeOut = 3.0
    var switchCharTimeOut = 5.0
    /** Truthy result ends combat (e.g. FarmEcho: an echo is visible). */
    var combatEndCondition: (() -> Any?)? = null
    var hasLavitator = false
    var targetEnemyErrorNotified = false
    /** char index -> {'time', 'resonance', 'echo', 'liberation'} */
    var cds: MutableMap<Int, MutableMap<String, Double>> = HashMap()
    var escCount = 0
    var canBreak = false

    var inLiberation: Boolean
        get() = _inLiberation
        set(value) {
            _inLiberation = value
            if (value) _lastLiberation = timeNow()
        }

    // Provided by BaseCombatTask.
    open fun getCurrentChar(raiseException: Boolean = false): BaseChar? = null
    open fun loadChars(): Boolean = false
    open fun hasChar(className: String): BaseChar? = null

    /** Hook called on every in-combat poll; false ends combat. */
    open fun onCombatCheck(): Boolean = true

    open fun resetToFalse(reason: String = ""): Boolean {
        outOfCombatReason = reason
        doResetToFalse()
        return false
    }

    open fun doResetToFalse(): Boolean {
        cds = HashMap()
        _inCombat = false
        skipCombatCheck = false
        bossLvMask = null
        escCount = 0
        bossLvTemplate = null
        inLiberation = false
        hasCountDown = false
        lastOutOfCombatTime = 0.0
        bossLvBox = null
        bossHealth = null
        bossHealthBox = null
        lastInRealmNotCombat = 0.0
        hasLavitator = false
        canBreak = false
        scene.setNotInCombat()
        return false
    }

    /** MOBILE-HUD: break prompt (`f_break_full`, `f_break` near the centre). */
    open fun checkFBreak(): Boolean {
        if (canBreak) return true
        if (findOne(com.okww.engine.ww.Labels.f_break_full, threshold = 0.92) != null) {
            logger.debug("found f_break_full")
            canBreak = true
            return true
        }
        if (!canBreak && !_inLiberation && timeNow() - lastBreakCheckTime > 1) {
            lastBreakCheckTime = timeNow()
            if (findOne("f_break", box = boxOfScreen(0.2, 0.2, 0.75, 0.8, hcenter = true, vcenter = true), targetHeight = 720) != null) {
                if (!isPickF()) {
                    canBreak = true
                    return true
                }
            }
        }
        return false
    }

    open fun fBreak(): Boolean {
        if (canBreak || checkFBreak()) {
            val start = timeNow()
            while (timeNow() - start < 0.5 || (timeNow() - start < 5 && (canBreak || checkFBreak()))) {
                sendKey("f", afterSleep = 0.1)
                click(afterSleep = 0.1)
                canBreak = false
            }
            return true
        }
        return false
    }

    /** MOBILE-HUD: challenge countdown digits at the top centre (PC 3840x2160 box 1820,266-2100,340). */
    open fun checkCountDown(): Boolean {
        val countDownArea = boxOfScreenScaled(3840, 2160, 1820, 266, 2100, 340, name = "check_count_down", hcenter = true)
        val countDown = calculateColorPercentage(textWhiteColor, countDownArea)
        if (hasCountDown) {
            if (countDown < 0.03) {
                val numbers = ocr(box = countDownArea, match = count_down_re)
                if (debug) screenshot("count_down disappeared ${"%.2f".format(countDown)}%")
                logger.info("count_down disappeared $numbers ${"%.2f".format(countDown)}%")
                if (numbers.isEmpty()) {
                    hasCountDown = false
                    return false
                }
                return true
            }
            return true
        } else {
            if (countDown > 0.03) {
                val numbers = ocr(box = countDownArea, match = count_down_re)
                if (numbers.isNotEmpty()) hasCountDown = true
                logger.info("set count_down to $hasCountDown  $numbers ${"%.2f".format(countDown)}%")
            }
            return hasCountDown
        }
    }

    val targetAreaBox: Box get() = boxOfScreen(0.1, 0.10, 0.9, 0.9, hcenter = true, name = "target_area_box")

    /** MOBILE-HUD: boss shield / lock break bars. */
    open fun isBoss(): Box? = findOne("boss_break_shield") ?: findOne("boss_break_lock")

    open fun doCheckInCombat(target: Boolean): Boolean {
        if (inLiberation) return true
        if (_inCombat) {
            scene.inCombat()?.let { return it }
            checkFBreak()
            val currentChar = getCurrentChar()
            if (currentChar != null) {
                if (currentChar.skipCombatCheck()) return scene.setInCombat()
            }
            if (!onCombatCheck()) {
                logInfo(tr("on_combat_check failed"))
                return resetToFalse(reason = "on_combat_check failed")
            }
            if (hasTarget()) {
                lastInRealmNotCombat = 0.0
                return scene.setInCombat()
            }
            val hasHealth = checkHealthBar()
            val endCondition = combatEndCondition
            if (endCondition != null && truthy(endCondition())) return resetToFalse(reason = "end condition reached")
            val retargetTimeout = if (hasHealth) 30.0 else targetEnemyTimeOut
            if (targetEnemy(wait = true, timeOut = retargetTimeout, checkHealth = hasHealth) == true) {
                logger.debug("retarget enemy succeeded")
                return scene.setInCombat()
            }
            if (shouldCheckMonthlyCard() && handleMonthlyCard()) return scene.setInCombat()
            logger.info("target_enemy failed, try recheck break out of combat")
            return resetToFalse(reason = "target enemy failed")
        } else {
            val charsLoaded = loadChars()
            val hasTarget = hasTarget()
            if (!hasTarget && target) {
                logDebug("try target")
                middleClick(afterSleep = 0.1)
            }
            val inCombat = hasTarget || ((truthy(config["Auto Target"]) || this !is AutoCombatTask) && checkHealthBar())
            if (inCombat) {
                if (!hasTarget && targetEnemy(wait = true) != true) {
                    if (!targetEnemyErrorNotified) {
                        targetEnemyErrorNotified = true
                        logError(tr("Target enemy failed, please disable Nvidia/AMD Filter or Sharpening!"), notify = true)
                    }
                    return false
                }
                hasLavitator = findOne("edge_levitator", threshold = 0.65) != null
                logInfo("enter combat $hasLavitator")
                _inCombat = charsLoaded || loadChars()
                return _inCombat
            }
            return false
        }
    }

    /** Python in_combat: errors other than stop/shutdown are logged and read as "not in combat". */
    override fun inCombat(target: Boolean): Boolean {
        inSleepCheck = true
        try {
            return doCheckInCombat(target)
        } catch (e: Exception) {
            e.rethrowIfControl()
            logger.error("do_check_in_combat:", e)
            return false
        } finally {
            inSleepCheck = false
        }
    }

    /** Currently unused in Python. PC cursor positioning on the tool wheel is replaced by a tap on the icon. */
    open fun ensureLevitator(): Boolean {
        if (config["Check Levitator"] == false) return true
        findOne("edge_levitator", threshold = 0.6)?.let {
            logDebug("edge levitator found $it"); return true
        }
        if (hasChar("Roccia") != null) {
            if (findOne("levitator_roccia", threshold = 0.6) != null) return true
        }
        if (isOpenWorldAutoCombat()) return false
        val start = timeNow()
        sleep(0.2)
        findOne("edge_levitator", threshold = 0.6)?.let {
            logDebug("recheck edge levitator found $it"); return true
        }
        while (timeNow() - start < 1 && inTeam().inTeam) {
            sendKeyDown(keyConfig["Wheel Key"]!!)
            sleep(0.4)
        }
        if (inTeam().inTeam) {
            logInfo(tr("can not open wheel"))
            sendKeyUp(keyConfig["Wheel Key"]!!)
            sleep(0.1)
            return false
        }
        val levitator = waitFeature("wheel_levitator", threshold = 0.65, box = boxOfScreen(0.27, 0.16, 0.68, 0.76))
        sleep(0.1)
        if (levitator == null) {
            sendKeyUp(keyConfig["Wheel Key"]!!)
            throw IllegalStateException("no levitator tool in the tab wheel!")
        }
        executor.interaction.move(levitator.x, levitator.y)
        sleep(0.1)
        sendKeyUp(keyConfig["Wheel Key"]!!)
        sleep(0.2)
        if (waitFeature("edge_levitator", threshold = 0.6, timeOut = 1.0) == null) {
            if (hasChar("Roccia") != null) {
                if (findOne("levitator_roccia", threshold = 0.6) != null) return true
            }
        }
        logDebug("ensuring leviator succees $levitator")
        return targetEnemy() == true
    }

    fun logTime(start: Double, name: String): Boolean {
        logger.debug("check cost $name ${timeNow() - start}")
        return true
    }

    open fun ocrLvText(): List<Box> =
        ocr(box = targetAreaBox, match = Regex("lv\\.\\d{1,3}", RegexOption.IGNORE_CASE), targetHeight = 540, name = "lv_text")

    /** MOBILE-HUD: lock-on indicator template names (has/no target; `_169` variants at 1600 px width). */
    open fun getTargetNames(): Pair<String, String> {
        var hasName = "has_target"
        var noName = "no_target"
        if (width == 1600) {
            hasName += "_169"
            noName += "_169"
        }
        return hasName to noName
    }

    open fun allowTargetBoxShortCombatCheck(): Boolean =
        getCurrentChar(raiseException = false)?.targetBoxShortCombatCheck ?: false

    /**
     * Lock-on indicator (`has_target` vs `no_target`). PC moves it to the "long"/"long2"/"short" slots when a
     * character has action icons; the phone's skull button never moves, so only its box is checked (remapped).
     */
    override fun hasTarget(doubleCheck: Boolean): Boolean {
        val threshold = 0.6
        val (hasName, noName) = getTargetNames()
        var best = findBestMatchInBox(getBoxByName(hasName).scale(1.1), listOf(hasName, noName), threshold = threshold)
        if (best == null) {
            // PC "bear echo" fix pressed ESC twice when the icon only matched in a taller box; on the phone ESC is
            // BACK (exit dialog in the world), and the skull button does not move, so the taller box is just accepted.
            best = findBestMatchInBox(getBoxByName(hasName).scale(1.1, 2.0), listOf(hasName, noName), threshold = threshold)
        }
        return best != null && best.name == hasName
    }

    open fun targetVisible(): Boolean = hasTarget()

    /**
     * MOBILE-HUD (lock-on via middle click): re-lock the target. Python returns None when [wait] is false.
     */
    open fun targetEnemy(wait: Boolean = true, timeOut: Double? = null, checkHealth: Boolean = false): Boolean? {
        if (!wait) {
            middleClick()
            return null
        }
        if (targetVisible()) return true
        val timeout = timeOut ?: targetEnemyTimeOut
        logger.info("target lost try retarget $timeout")
        val start = timeNow()
        var healthLostStart: Double? = null
        val interval = RETARGET_CLICK_INTERVAL
        val settle = RETARGET_SETTLE
        while (timeNow() - start < timeout) {
            // click lock -> wait for the game to apply it -> refresh frame -> judge (clicking again would unlock).
            // BaseTask.sleep avoids re-entering in_combat through the monthly-card check.
            if (middleClick(interval = interval)) {
                val remaining = timeout - (timeNow() - start)
                if (remaining > 0) baseSleep(min(settle, remaining))
            }
            nextFrame()
            if (targetVisible()) return true
            if (checkHealth) {
                if (!checkHealthBar()) {
                    if (healthLostStart == null) healthLostStart = timeNow()
                    else if (timeNow() - healthLostStart > 1.2) {
                        logger.info("health bar disappeared during retarget")
                        return false
                    }
                } else healthLostStart = null
            }
        }
        return false
    }

    /** MOBILE-HUD: red enemy health bars anywhere, or the boss health bar at the top centre. */
    open fun hasHealthBar(): Boolean {
        val minHeight = heightOfScreen(9.0 / 2160)
        val maxHeight = minHeight * 3
        val minWidth = if (_inCombat) widthOfScreen(12.0 / 3840) else widthOfScreen(100.0 / 3840)
        val f = frame ?: return false
        var boxes = ColorUtil.findColorRectangles(f, enemyHealthColorRed, minWidth, minHeight, maxHeight = maxHeight, threshold = 0.95)
        if (boxes.isNotEmpty()) {
            drawBoxes("enemy_health_bar_red", boxes, color = "blue")
            return true
        }
        boxes = ColorUtil.findColorRectangles(
            f, bossHealthColor, minWidth, ceil(minHeight * 1.3).toInt(),
            box = boxOfScreen(1269.0 / 3840, 58.0 / 2160, 2533.0 / 3840, 200.0 / 2160, hcenter = true, vcenter = true),
            threshold = 0.95
        )
        if (boxes.size == 1) {
            val b = boxes[0]
            b.width = 10
            b.x += 6
            bossHealthBox = b
            bossHealth = ImageUtil.crop(f, b).clone()
            drawBoxes("boss_health", boxes, color = "blue")
            return true
        }
        return false
    }

    /** MOBILE-HUD: health bar or boss bars. */
    open fun checkHealthBar(): Boolean = hasHealthBar() || isBoss() != null

    /** Python returns (cropped, mask) or (None, 0). */
    fun keepBossTextWhite(): Pair<Mat?, Mat?> {
        val f = frame ?: return null to null
        val lv = bossLvBox ?: return null to null
        val cropped = ImageUtil.crop(f, lv)
        fun maskOf(c: ColorRange): Pair<Mat, Int> {
            val m = ColorUtil.maskInRange(cropped, c)
            return m to Core.countNonZero(m)
        }
        // Python: area / mask.shape[0] * mask.shape[1] (sic)
        fun small(m: Mat, area: Int) = area.toDouble() / m.rows() * m.cols() < 0.05
        var (mask, area) = maskOf(bossWhiteTextColor)
        if (small(mask, area)) {
            maskOf(bossOrangeTextColor).let { mask = it.first; area = it.second }
            if (small(mask, area)) {
                maskOf(bossRedTextColor).let { mask = it.first; area = it.second }
                if (small(mask, area)) {
                    logger.error("keep_boss_text_white cant find text with the correct color")
                    return null to null
                }
            }
        }
        return cropped to mask
    }
}
