package com.okww.engine.ww.combat

import com.okww.engine.core.Box
import com.okww.engine.core.ColorRange
import com.okww.engine.core.relativeBox
import com.okww.engine.core.truthy
import com.okww.engine.ww.chars.BaseChar
import com.okww.engine.ww.chars.CharFactory
import com.okww.engine.ww.chars.getCharByName
import com.okww.engine.ww.hud.MobileCombatHud
import com.okww.engine.ww.task.TeamState
import com.okww.engine.ww.monotonic
import com.okww.engine.ww.rethrowIfControl
import com.okww.engine.ww.task.AutoCombatTask
import com.okww.engine.ww.task.binarizeForMatching
import com.okww.engine.ww.task.isolateDimTextToBlack
import com.okww.engine.ww.task.isolateWhiteTextToBlack
import com.okww.engine.ww.task.textWhiteColor
import com.okww.engine.ww.task.walkToBox
import com.okww.engine.ww.task.sendKeyAndWaitF
import com.okww.engine.ww.timeNow
import org.opencv.core.Mat
import java.text.Normalizer

val cd_regex = Regex("\\d{1,2}\\.\\d")

/** Official names of characters whose class name differs (Python mismatched_names). */
val mismatchedNames = mapOf(
    "Douling" to "Buling",
    "Xigelika" to "Sigrika",
    "Linnai" to "Lynae",
    "Luhesi" to "Luuk Herssen",
    "Xiangliyao" to "Xiangli Yao",
    "ShoreKeeper" to "Shorekeeper",
    "Rover" to "Rover",
    "YangYangSp" to "Yangyang: Xuanling",
)

/** UI element available state: near pure white. */
val whiteColor = ColorRange.rgb(253, 255, 253, 255, 253, 255)

/** Concerto ring colour per element (index = Elements). */
val conColors = listOf(
    ColorRange.rgb(205, 235, 190, 222, 90, 130), // yellow spectro
    ColorRange.rgb(150, 190, 95, 140, 210, 249), // purple electric
    ColorRange.rgb(200, 230, 100, 130, 75, 105), // red fire
    ColorRange.rgb(60, 95, 150, 180, 210, 245), // blue ice
    ColorRange.rgb(70, 110, 215, 250, 155, 190), // green wind
    ColorRange.rgb(190, 220, 65, 105, 145, 175), // havoc
)

/** support-to-support switches without intro before returning to main DPS */
const val MAX_SUPPORT_CHAIN_WITHOUT_INTRO = 1

val conTemplates = listOf("con_spectro", "con_electric", "con_fire", "con_ice", "con_wind", "con_havoc")
/** Liberation-ready check mark right of the portraits. */
val libReadyTemplates = listOf(
    "lib_ready_spectro", "lib_ready_electric", "lib_ready_fire", "lib_ready_ice", "lib_ready_wind", "lib_ready_havoc",
)
/** Current character has full concerto (right of the portrait). */
val conFullTemplates = listOf(
    "con_full_spectro", "con_full_electric", "con_full_fire", "con_full_ice", "con_full_wind", "con_full_havoc",
)

/** First number in an OCR box: float(text) or the cd_regex match, else 1. */
fun convertCd(text: Box): Double {
    val name = text.name ?: return 1.0
    name.toDoubleOrNull()?.let { return it }
    return cd_regex.find(name)?.value?.toDouble() ?: 1.0
}

/** One recorded freeze (hit stop / animation): (start, duration, freeze_time). */
data class FreezeDuration(val start: Double, val duration: Double, val freezeTime: Double)

/**
 * Port of src/task/BaseCombatTask.py (on top of [CombatCheck]): team loading, switching, skills/CD, revive flows.
 * Concerto arc measurement is in ConArc.kt.
 */
open class BaseCombatTask : CombatCheck() {
    open val ownsSwitchHealerConfig: Boolean get() = false

    companion object {
        /** Phone: seconds in a fight with no current character (party unreadable) before attacking meanwhile. */
        const val NO_CHAR_ATTACK_AFTER = 1.0
        /** Phone: seconds of switch attempts with no portrait readable before the current character fights on. */
        const val SWITCH_UNREADABLE_GIVE_UP = 1.0
        const val CD_OCR_REFERENCE_ASPECT_RATIO = 16.0 / 9
        /** Cooldown readings are reused this long while the same buttons show digits. */
        const val CD_OCR_REUSE_SECONDS = 1.5

        /** Seconds without concerto gain (target locked) before walking toward the target. */
        const val APPROACH_IDLE_SECONDS = 4.0
        const val APPROACH_SECONDS = 1.2

        /** Seconds between party reads in a fight while a member is not identified (see identifyUnknownMember). */
        const val IDENTIFY_INTERVAL = 0.5

        val CD_OCR_SLOTS = listOf(
            Triple("resonance", 0.82, 0.86),
            Triple("echo", 0.86, 0.91),
            Triple("liberation", 0.91, 0.97),
        )

        fun charIdentity(chars: List<BaseChar?>): List<Pair<String?, String>?> = chars.map { c -> c?.let { it.charName to it.name } }

        /** Whether a newly identified character should replace [oldChar]. */
        fun shouldUpdate(theChar: BaseChar, oldChar: BaseChar?): Boolean =
            (theChar.javaClass == BaseChar::class.java && oldChar == null) ||
                (theChar.javaClass != BaseChar::class.java && oldChar != theChar)
    }

    var hotKeyVerified = false
    var freezeDurations: MutableList<FreezeDuration> = ArrayList()
    var chars: MutableList<BaseChar?> = mutableListOf(null, null, null)
    val charTexts = listOf("char_1_text", "char_2_text", "char_3_text")
    var mousePos: Pair<Int, Int>? = null
    var combatStart = 0.0
    var _abyssForceCombatUntil = 0.0
    var _abyssCombatActive = false
    var _abyssTimerCheckedAt = 0.0
    var _abyssTimerValue: Double? = null
    var useLiberation = true
    /** Maintained by the realm recovery loop: entered from a beacon, leaving heals automatically. */
    var realmEntryAtHealPoint = false
    var supportChainWithoutIntro = 0
    var _cdDimText = false

    override fun onCreate() {
        super.onCreate()
        addTextFix(mapOf("Ｅ" to "e"))
    }

    open fun resetCombatState(reason: String = "combat reset") {
        resetToFalse(reason)
        clearChars()
        freezeDurations = ArrayList()
    }

    /** Forgets the characters of the last fight; they are loaded from the party tracker again. */
    fun clearChars() {
        chars = mutableListOf(null, null, null)
        charsSynced = false
    }

    /** Records a freeze; [duration] -1 = until now. Only freezes longer than [freezeTime] count. */
    open fun addFreezeDuration(start: Double, duration0: Double = -1.0, freezeTime: Double = 0.1) {
        val duration = if (duration0 < 0) timeNow() - start else duration0
        if (start > 0 && duration > freezeTime) {
            val currentTime = timeNow()
            freezeDurations = freezeDurations.filter { it.start > currentTime - 60 }.toMutableList()
            freezeDurations.add(FreezeDuration(start, duration, freezeTime))
        }
    }

    /** Seconds since [start] minus recorded freezes (intro freezes, marked -100, only with [introMotionFreeze]). */
    open fun timeElapsedAccountingForFreeze(start: Double, introMotionFreeze: Boolean = false): Double {
        if (start < 0) return 10000.0
        var toMinus = 0.0
        for ((freezeStart, duration, freezeTime0) in freezeDurations) {
            var freezeTime = freezeTime0
            if (start < freezeStart) {
                if (introMotionFreeze) {
                    if (freezeTime == -100.0) freezeTime = 0.0
                } else if (freezeTime == -100.0) continue
                toMinus += duration - freezeTime
            }
        }
        if (toMinus != 0.0) logDebug("time_elapsed_accounting_for_freeze to_minus $toMinus")
        return timeNow() - start - toMinus
    }

    /** Sends [key] until [checkFunction] turns false (animation started), then waits for it to end. */
    open fun sendKeyAndWaitAnimation(key: String, checkFunction: () -> Boolean, totalWait: Double = 7.0, enterAnimationWait: Double = 0.6) {
        val start = timeNow()
        var animationStart = 0.0
        while (timeNow() - start < totalWait) {
            if (checkFunction()) {
                if (animationStart > 0) {
                    _inLiberation = false
                    logger.debug("animation ended")
                    return
                } else {
                    if (timeNow() - start > enterAnimationWait) {
                        logger.info("send_key_and_wait_animation failed to enter animation")
                        return
                    }
                    logger.debug("animation not started send key $key")
                    sendKey(key, afterSleep = 0.1)
                }
            } else {
                if (animationStart == 0.0) {
                    animationStart = timeNow()
                    logger.debug("animation started: $animationStart")
                }
                _inLiberation = true
            }
            nextFrame()
        }
        logger.info("send_key_and_wait_animation timed out $key")
    }

    // ------------------------------------------------------------------ skill CD OCR (MOBILE-HUD)

    /** Python ocr(x1, y1, x2, y2) = relative_box on the raw frame (no 16:9 remapping; cd_x already adapts). */
    private fun ocrRaw(x1: Double, y1: Double, x2: Double, y2: Double, frameProcessor: (Mat) -> Mat, match: Any?): List<Box> =
        ocr(box = relativeBox(width, height, x1, y1, x2, y2), frameProcessor = frameProcessor, match = match)

    /**
     * OCRs the cooldown digits drawn on the phone's skill buttons (one pass over the button cluster) once per frame
     * and assigns each number to the nearest button (PC: digits under the skill icons, split by x boundaries).
     */
    open fun refreshCd() {
        if (scene.cdRefreshed) return
        val index = getCurrentChar()!!.index
        val cds = this.cds.getOrPut(index) { HashMap() }
        // OCR only the buttons that can be showing digits: a lit icon has no cooldown, an empty dim icon neither
        val withDigits = MobileCombatHud.skillButtons.filter { b ->
            MobileCombatHud.whiteRatio(this, b) in MobileCombatHud.DIGITS_MIN_RATIO..MobileCombatHud.LIT_RATIO
        }
        val digitsKey = withDigits.joinToString(",") { it.name }
        val last = cds["time"]
        if (last != null && cdDigitsKey[index] == digitsKey && timeNow() - last < CD_OCR_REUSE_SECONDS) {
            // the digits count down: keep the last reading (getCd subtracts the time since it)
            scene.cdRefreshed = true
            return
        }
        cdDigitsKey[index] = digitsKey
        cds["time"] = timeNow()
        cds["resonance"] = 0.0
        cds["liberation"] = 0.0
        cds["echo"] = 0.0
        if (withDigits.isNotEmpty()) {
            val boxes = withDigits.map { MobileCombatHud.buttonBox(this, it, 0.9) }
            val x1 = boxes.minOf { it.x }
            val y1 = boxes.minOf { it.y }
            val x2 = boxes.maxOf { it.x + it.width }
            val y2 = boxes.maxOf { it.y + it.height }
            for (text in ocr(box = Box(x1, y1, x2 - x1, y2 - y1, name = "cd_digits"), frameProcessor = ::isolateWhiteTextToBlack, match = cd_regex)) {
                val slot = MobileCombatHud.nearestSkill(this, text) ?: continue
                cds[slot] = convertCd(text)
            }
        }
        scene.cdRefreshed = true
        logDebug("cd refreshed: $cds ${timeNow() - cds["time"]!!}")
    }

    /** Buttons that showed cooldown digits at the last OCR, per character index. */
    private val cdDigitsKey = HashMap<Int, String>()

    /** [cdOcrText] on a frame box. */
    open fun cdOcrTextIn(box: Box): List<Box> {
        fun read(p: (Mat) -> Mat) = ocr(box = box, frameProcessor = p, match = cd_regex)
        if (_cdDimText) {
            val texts = read(::isolateDimTextToBlack)
            if (texts.isNotEmpty()) return texts
            _cdDimText = false
            return read(::isolateWhiteTextToBlack)
        }
        val texts = read(::isolateWhiteTextToBlack)
        if (texts.isNotEmpty()) return texts
        val dimTexts = read(::isolateDimTextToBlack)
        if (dimTexts.isNotEmpty()) _cdDimText = true
        return dimTexts
    }

    /**
     * MOBILE-HUD: reads CD digits with the near-white threshold, falling back to the dimmed threshold (cooling
     * icons darken the digits to ~137 gray); remembers the dim state.
     */
    open fun cdOcrText(x1: Double, y1: Double, x2: Double, y2: Double): List<Box> {
        if (_cdDimText) {
            val texts = ocrRaw(x1, y1, x2, y2, ::isolateDimTextToBlack, cd_regex)
            if (texts.isNotEmpty()) return texts
            _cdDimText = false
            return ocrRaw(x1, y1, x2, y2, ::isolateWhiteTextToBlack, cd_regex)
        }
        val texts = ocrRaw(x1, y1, x2, y2, ::isolateWhiteTextToBlack, cd_regex)
        if (texts.isNotEmpty()) return texts
        val dimTexts = ocrRaw(x1, y1, x2, y2, ::isolateDimTextToBlack, cd_regex)
        if (dimTexts.isNotEmpty()) _cdDimText = true
        return dimTexts
    }

    /** Translates a 16:9 HUD x to the current width (the skill row keeps its size relative to the height). */
    fun cdOcrRelativeX(x: Double): Double {
        val screenWidth = widthOfScreen(1.0).toDouble()
        val referenceWidth = minOf(screenWidth, heightOfScreen(1.0) * CD_OCR_REFERENCE_ASPECT_RATIO)
        return 1 - (1 - x) * referenceWidth / screenWidth
    }

    open fun getCd(boxName: String, charIndex: Int? = null): Double {
        refreshCd()
        val idx = charIndex ?: getCurrentChar()!!.index
        val cds = this.cds[idx]
        if (!cds.isNullOrEmpty()) {
            val timeElapsed = timeElapsedAccountingForFreeze(cds["time"]!!)
            return (cds[boxName] ?: 0.0) - timeElapsed
        }
        return 0.0
    }

    // ------------------------------------------------------------------ revive / heal

    /** Closes the death popup: cancel button, dialog close, ESC fallback. True if a button was clicked. */
    open fun closeRevivePopup(): Boolean {
        if (waitClickFeature(
                listOf("cancel_button_hcenter_vcenter", "cancel_button_highlight_hcenter_vcenter"),
                raiseIfNotFound = false, timeOut = 1.2, clickAfterDelay = 0.2, threshold = 0.7
            )
        ) return true
        val btnDialogClose = findOne("btn_dialog_close", threshold = 0.8)
        if (btnDialogClose != null) {
            click(btnDialogClose)
            return true
        }
        sendKey("esc", afterSleep = 2.0)
        sleep(1.0)
        return false
    }

    /** Death recovery: close the popup, then teleport to the nearest waypoint to heal. */
    open fun reviveAction(): Boolean {
        try {
            closeRevivePopup()
            if (realmEntryAtHealPoint && inRealm()) {
                ensureMain(timeOut = 120.0) // leave the realm at the beacon, the game heals
                logger.info("revive_action: left realm at heal point, skip teleport")
                return true
            }
            reviveAtTowerAndHeal()
            logger.info("revive_action success")
            return true
        } catch (e: Exception) {
            e.rethrowIfControl()
            logger.error("revive_action failed", e)
            return false
        }
    }

    open fun getReviveSearchBossName(): String = mapOf(
        "zh_CN" to "无冠者",
        "zh_TW" to "無冠者",
        "en_US" to "Crownless",
    )[gameLang] ?: "无冠者"

    private val DETECT_TEXT = Regex("^(?:Detect|探测|探測)$", RegexOption.IGNORE_CASE)

    /** Guidebook search for the Crownless -> "detect" opens the map at a fixed place -> nearest waypoint. */
    open fun reviveAtTowerAndHeal() {
        repeat(2) {
            // The party HUD can remain visible inside a timed instance during revival.
            ensureMain(timeOut = 120.0)
            if (waitUntil({ inWorld() && findOne("revive_confirm_hcenter_vcenter", threshold = 0.8) == null },
                    timeOut = 20.0, raiseIfNotFound = false) != true
            ) {
                logger.warning("Open world not detected after revival")
                return@repeat
            }
            val grayBook = openF2Book("gray_book_all_monsters", selectTab = false)
            // Both the HUD and the revive item dialog can match the guide tab (#1900).
            if (inTeamAndWorld() || findOne("revive_confirm_hcenter_vcenter", threshold = 0.8) != null) {
                logger.warning("Party HUD or revive prompt still visible after opening the guide")
                return@repeat
            }
            val mobile = executor.interaction is com.okww.engine.ww.MobileInteraction
            clickBox(grayBook, afterSleep = 1.5)
            click(0.13, 0.14, afterSleep = 0.5) // search icon
            inputText(getReviveSearchBossName())
            sleep(0.3)
            // Phone: the keyboard covers the game; a tap outside its input box would close it before Enter.
            if (!mobile) click(0.20, 0.14, afterSleep = 0.3) // focus the search box
            sendKey("enter", afterSleep = if (mobile) 1.5 else 0.5)
            click(0.13, 0.24, afterSleep = 0.5) // first result
            // Phone: the Detect button sits higher than on PC.
            val detect = if (mobile) ocr(0.7, 0.8, 1.0, 0.97, match = DETECT_TEXT, log = false).firstOrNull() else null
            if (detect != null) click(detect, afterSleep = 1.0) else click(0.89, if (mobile) 0.878 else 0.92, afterSleep = 1.0)
            if (waitUntil({
                    findBestMatchInBox(boxOfScreen(0.1, 0.1, 0.9, 0.9), listOf("map_way_point", "map_way_point_big"), 0.6) != null
                }, timeOut = 4.0, raiseIfNotFound = false) == true
            ) {
                travelToNearestWaypoint()
                return
            }
            logger.warning("No waypoint detected after opening the map from the guide")
        }
        throw IllegalStateException(tr("Can not find a teleport to heal"))
    }

    /** M map, nearest waypoint (FarmEchoTask at boss spots). */
    open fun teleportToHeal() {
        ensureMain(timeOut = 10.0)
        logInfo(tr("click m to open the map"))
        val start = timeNow()
        while (inTeamAndWorld() && timeNow() - start < 20) sendKey("m", afterSleep = 2.0)
        travelToNearestWaypoint()
    }

    /** On the open map, tries waypoints from nearest to farthest and waits for the world. */
    open fun travelToNearestWaypoint() {
        sleep(2.0)
        val area = boxOfScreen(0.1, 0.1, 0.9, 0.9)
        val teleports = ArrayList<Box>()
        for (scan in 0 until 3) {
            if (scan > 0) sleep(1.0)
            for (name in listOf("map_way_point", "map_way_point_big")) {
                for (box in findFeature(name, box = area, threshold = 0.6)) {
                    if (teleports.all { kotlin.math.abs(box.x - it.x) > 30 || kotlin.math.abs(box.y - it.y) > 30 }) teleports.add(box)
                }
            }
            if (teleports.isNotEmpty()) break
        }
        if (teleports.isEmpty()) throw IllegalStateException(tr("Can not find a teleport to heal"))
        val centerX = width / 2.0
        val centerY = height / 2.0
        teleports.sortBy {
            val dx = it.x + it.width / 2.0 - centerX
            val dy = it.y + it.height / 2.0 - centerY
            dx * dx + dy * dy
        }
        var travel: Box? = null
        for (teleport in teleports) {
            click(teleport, afterSleep = 1.0)
            travel = waitFeature("gray_teleport", raiseIfNotFound = false, timeOut = 3.0)
            if (travel != null) break
            // Overlapping icons open a chooser list first; click empty map to close it and try the next one.
            click(0.06, 0.5, afterSleep = 1.0)
        }
        if (travel == null) throw IllegalStateException(tr("Can not find the travel button"))
        clickBox(travel, relativeX = 1.5)
        waitInTeamAndWorld(timeOut = 120.0)
        sleep(2.0)
    }

    /** Raises NotInCombat / CharDead / CharRevived depending on the revive popup. */
    open fun raiseNotInCombat(message: String): Nothing {
        var exceptionType: ((String) -> NotInCombatException)? = null
        logger.info(message)
        if (waitFeature("revive_confirm_hcenter_vcenter", threshold = 0.8, timeOut = 2.0) != null) {
            logInfo(tr("raise_not_in_combat char dead"))
            if (resetToFalse(reason = message)) logger.error("reset to false failed: $message")
            if (this !is AutoCombatTask && reviveAction()) {
                exceptionType = ::CharRevivedException
                infoSet("Revive", "Success")
            } else {
                exceptionType = ::CharDeadException
                infoSet("Revive", "Failed")
            }
        } else if (resetToFalse(reason = message)) logger.error("reset to false failed: $message")
        if (exceptionType == null) exceptionType = ::NotInCombatException
        throw exceptionType(message)
    }

    override fun doResetToFalse(): Boolean {
        scene.resetAbyssStart()
        _abyssForceCombatUntil = 0.0
        _abyssCombatActive = false
        _abyssTimerCheckedAt = 0.0
        _abyssTimerValue = null
        return super.doResetToFalse()
    }

    override fun doCheckInCombat(target: Boolean): Boolean {
        if (monotonic() < _abyssForceCombatUntil) return true
        // A lost lock-on during an Abyss phase is not the end of the challenge; require the timer OCR.
        if (_abyssCombatActive && inTeam().inTeam) {
            val remaining = getAbyssRemainingTime()
            if (remaining != null && remaining > 0) return scene.setInCombat()
        }
        return super.doCheckInCombat(target)
    }

    /** MOBILE-HUD: Abyss timer OCR at the top centre (PC 3840x2160 box 1820,266-2100,340). Seconds or null. */
    open fun getAbyssRemainingTime(force: Boolean = false): Double? {
        val now = monotonic()
        if (!force && now - _abyssTimerCheckedAt < 0.4) return _abyssTimerValue
        _abyssTimerCheckedAt = now
        val box = boxOfScreenScaled(3840, 2160, 1820, 266, 2100, 340, name = "abyss_remaining_time", hcenter = true)
        _abyssTimerValue = null
        for (item in ocr(box = box)) {
            val text = Normalizer.normalize(item.name ?: "", Normalizer.Form.NFKC).trim()
            val m = Regex("(\\d{1,2}):([0-5]\\d)(?:[:.](\\d{1,2}))?").matchEntire(text) ?: continue
            val frac = m.groupValues[3]
            val fraction = if (frac.isNotEmpty()) frac.toInt() / Math.pow(10.0, frac.length.toDouble()) else 0.0
            _abyssTimerValue = m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt() + fraction
            break
        }
        return _abyssTimerValue
    }

    /** Abyss start marker in the world (excludes the identical quest icon at the HUD's left edge). */
    open fun findAbyssStartMarker(box: Box? = null): Box? {
        val b = box ?: boxOfScreen(0.15, 0.15, 0.85, 0.85)
        return findOne("abyss_start_marker", box = b, threshold = 0.75)
            ?: findOne("abyss_tower_start_marker", box = b, threshold = 0.75, frameProcessor = { binarizeForMatching(it) })
    }

    /** Called by AutoPickTask with whether an F prompt is visible; forces combat once the start prompt vanished. */
    open fun checkAbyssStart(hasF: Boolean): Boolean {
        val now = monotonic()
        val lastSeen = scene.abyssStartSeenAt
        if (!hasF) {
            if (lastSeen == null || now - lastSeen >= 5) {
                scene.resetAbyssStart()
                return false
            }
            val disappeared = scene.abyssFDisappearedAt
            if (disappeared == null) scene.abyssFDisappearedAt = now
            else if (now - disappeared > 0.5) {
                scene.resetAbyssStart()
                return false
            }
        }
        val marker = findAbyssStartMarker(box = if (hasF) null else scene.abyssStartMarkerBox)
        if (hasF) {
            scene.abyssStartSeenAt = if (marker != null) monotonic() else null
            scene.abyssFDisappearedAt = null
            // Keep some margin for the marker's motion while it fades out.
            scene.abyssStartMarkerBox = marker?.scale(1.5)
            return false
        }
        if (marker != null) return false // F can disappear slightly before the marker fades out.
        scene.resetAbyssStart()
        if (!inTeam().inTeam || !loadChars()) return false
        logInfo(tr("Abyss start prompt disappeared, force enter combat"))
        return forceAbyssCombat(startedAt = lastSeen)
    }

    open fun forceAbyssCombat(startedAt: Double? = null): Boolean {
        _inCombat = true
        _abyssCombatActive = true
        _abyssForceCombatUntil = (startedAt ?: monotonic()) + 5
        return scene.setInCombat()
    }

    /** Closes the optional character introduction shown by some Abyss arenas. */
    open fun dismissAbyssCharacterInfo(): Boolean {
        val header = ocr(
            box = boxOfScreen(0.38, 0.16, 0.85, 0.25),
            match = Regex("^\\s*(?:战斗特色|戰鬥特色|Combat\\s+(?:Features|Characteristics|Style))\\s*$", RegexOption.IGNORE_CASE)
        )
        if (header.isEmpty()) return false
        // This overlay's top-right close control skips all introduction pages.
        click(0.942, 0.058, afterSleep = 0.5)
        nextFrame()
        return true
    }

    /**
     * Restarts the current Abyss challenge and returns with combat active (forced for 5 s after pressing F).
     * Call from an Abyss arena, its pause/result screen, or its selected floor.
     */
    open fun restartCombatInAbyss(): Boolean {
        val rechallengeText = Regex("^\\s*(?:重新挑战|重新挑戰|再次挑战|再次挑戰|Rechallenge)\\s*$", RegexOption.IGNORE_CASE)
        val confirmText = Regex("^\\s*(?:确认|確認|确定|確定|Confirm)\\s*$", RegexOption.IGNORE_CASE)
        val startText = Regex("^\\s*(?:挑战开始|挑戰開始|开始挑战|開始挑戰|开启挑战|開啟挑戰|Start\\s*Challenge)\\s*$", RegexOption.IGNORE_CASE)

        fun dismissArenaDetails(): Boolean {
            if (dismissAbyssCharacterInfo()) return true
            if (ocr(box = boxOfScreen(0.02, 0.25, 0.35, 0.4),
                    match = Regex("^\\s*(?:环境特性|環境特性|Environment(?:al)?\\s*(?:Details|Features))\\s*$", RegexOption.IGNORE_CASE)).isNotEmpty()
            ) {
                sendKey("esc", afterSleep = 0.5)
                nextFrame()
                return true
            }
            return false
        }

        fun handleRestartDialog() {
            // Result screens ask whether to reuse the current team; a result can also replace the pause menu.
            if (dismissArenaDetails()) return
            var buttons = ocr(box = boxOfScreen(0.5, 0.5, 0.8, 0.75), match = confirmText)
            if (buttons.isNotEmpty()) {
                click(buttons[0], afterSleep = 1.0); return
            }
            buttons = ocr(match = rechallengeText)
            if (buttons.isNotEmpty()) {
                click(buttons[0], afterSleep = 1.0); return
            }
            buttons = ocr(box = boxOfScreen(0.55, 0.75, 0.98, 0.98), match = startText)
            if (buttons.isNotEmpty()) click(buttons[0], afterSleep = 1.0) // tower success returns to the floor/team
        }

        fun findStartForRestart(): Box? {
            // This help overlay may appear after the arena has already loaded.
            dismissArenaDetails()
            val marker = findAbyssStartMarker()
            if (marker == null) handleRestartDialog()
            return marker
        }

        val previousSkip = skipCombatCheck
        resetToFalse(reason = "restart Abyss challenge")
        skipCombatCheck = true
        try {
            dismissArenaDetails()
            val resultConfirmText = Regex("^\\s*(?:确认成绩|確認成績|Confirm\\s*Results?)\\s*$", RegexOption.IGNORE_CASE)
            var resultButton: List<Box>? = ocr(box = boxOfScreen(0.3, 0.7, 0.7, 0.95), match = resultConfirmText)
            if (resultButton.isNullOrEmpty() && ocr(box = boxOfScreen(0.3, 0.2, 0.7, 0.4),
                    match = Regex("挑战成功|挑戰成功|Challenge\\s*(?:Complete|Success)", RegexOption.IGNORE_CASE)).isNotEmpty()
            ) {
                resultButton = waitOcr(match = resultConfirmText, timeOut = 5.0)
            }
            if (!resultButton.isNullOrEmpty()) {
                click(resultButton[0], afterSleep = 1.0)
                if (ocr(box = boxOfScreen(0.2, 0.3, 0.8, 0.6), match = Regex("是否覆盖|是否覆蓋|overwrite", RegexOption.IGNORE_CASE)).isNotEmpty()) {
                    sendKey("esc", afterSleep = 0.5)
                }
            }
            var rechallenge: List<Box>? = ocr(match = rechallengeText)
            if (rechallenge.isNullOrEmpty() && findAbyssStartMarker() == null) {
                val startButtons = ocr(box = boxOfScreen(0.55, 0.75, 0.98, 0.98), match = startText)
                if (startButtons.isNotEmpty()) {
                    click(startButtons[0], afterSleep = 1.0)
                    waitUntil({ findAbyssStartMarker() }, timeOut = 30.0, raiseIfNotFound = true, postAction = { handleRestartDialog() })
                } else {
                    // Active combat and dead characters both use the pause menu.
                    sendKey("esc", afterSleep = 1.0)
                    rechallenge = waitOcr(match = rechallengeText, timeOut = 5.0)
                }
            }
            if (!rechallenge.isNullOrEmpty()) {
                click(rechallenge[0], afterSleep = 1.0)
                waitUntil({ findAbyssStartMarker() }, timeOut = 30.0, raiseIfNotFound = true, postAction = { handleRestartDialog() })
            }
            if (!truthy(walkToBox({ findStartForRestart() }, endCondition = { findFWithText() }, timeOut = 30.0))) {
                throw IllegalStateException(tr("Could not reach the Abyss challenge start"))
            }
            if (!loadChars()) throw IllegalStateException(tr("Could not load the Abyss team"))
            sendKey("f")
            return forceAbyssCombat()
        } finally {
            skipCombatCheck = previousSkip
        }
    }

    open fun waitCombat(target: Boolean = true, timeOut: Double = 10.0, raiseIfNotFound: Boolean = true): Boolean {
        val start = timeNow()
        var result = false
        while (timeNow() - start < timeOut) {
            result = inCombat()
            if (result) break
            if (target) middleClick(interval = 0.5)
            sleep(0.02)
        }
        if (raiseIfNotFound && !result) throw IllegalStateException(tr("wait condition failed while walking"))
        return result
    }

    /** MOBILE-HUD (icon lit + CD): whether skill [name] can be used. Python returns True or None. */
    open fun available(name: String, checkColor: Boolean = true, checkCd: Boolean = true): Boolean {
        val current = if (checkColor) boxHighlighted(name) else 1
        return current > 0 && (!checkCd || !hasCd(name))
    }

    /**
     * 1 when the skill icon is lit, else 0. PC: any near-white pixel in `box_<name>` (greyed icons have none). The
     * phone's dimmed icons and bright scenery do produce some, so the share of white pixels inside the round button
     * is used (cooldown digits alone give 0.03-0.066, lit icons 0.09+).
     */
    open fun boxHighlighted(name: String): Int {
        val button = MobileCombatHud.skillButtons.firstOrNull { it.name == name }
        if (button != null) return if (MobileCombatHud.whiteRatio(this, button) > MobileCombatHud.LIT_RATIO) 1 else 0
        val current = calculateColorPercentage(textWhiteColor, getBoxByName("box_$name"))
        return if (current > 0) 1 else 0
    }

    /** One full fight: wait for combat, rotate the current character until combat ends. */
    open fun combatOnce(waitCombatTime: Double = 200.0, raiseIfNotFound: Boolean = true, target: Boolean = false): Boolean? {
        var result: Boolean? = null
        if (waitCombatTime > 0) result = waitCombat(target = target, timeOut = waitCombatTime, raiseIfNotFound = raiseIfNotFound)
        if (switchHealerEnabled()) {
            loadChars()
            switchHealer()
        }
        infoSet("Combat Count", ((infoGet("Combat Count") as? Number)?.toInt() ?: 0) + 1)
        var noCharSince = 0.0
        var noCharAttacking = false
        try {
            while (inCombat()) {
                logger.debug("combat_once loop $chars")
                val current = getCurrentChar()
                if (current == null) {
                    // phone: the party HUD can be unreadable for a frame (as in AutoCombatTask); upstream throws here.
                    // For longer, attack meanwhile: standing still in a team challenge gets the team defeated.
                    val now = timeNow()
                    if (noCharSince == 0.0) noCharSince = now
                    else if (now - noCharSince > NO_CHAR_ATTACK_AFTER) {
                        if (!noCharAttacking) logger.info("combat_once: no current character, attacking until the party is read again")
                        noCharAttacking = true
                        click(interval = 0.2)
                    }
                    nextFrame()
                    continue
                }
                noCharSince = 0.0
                noCharAttacking = false
                current.perform()
            }
            val revivePopup = "revive_confirm_hcenter_vcenter"
            if (findOne(revivePopup, threshold = 0.8) != null && !inTeam().inTeam) {
                nextFrame()
                if (findOne(revivePopup, threshold = 0.8) != null && !inTeam().inTeam) {
                    raiseNotInCombat("combat_once ended with revive popup")
                }
            }
        } catch (e: CharDeadException) {
            throw e
        } catch (e: NotInCombatException) {
            logger.info("combat_once out of combat break $e")
        }
        combatEnd()
        leaveIfChallengeFailed()
        if (switchHealerEnabled()) switchHealer()
        waitInTeamAndWorld(timeOut = 10.0, raiseIfNotFound = false)
        return result
    }

    /**
     * Phone: a fight that ended on "Challenge Failed" (the whole team down in a team challenge). That screen ignores
     * BACK: leaves through Exit (never Restart) and raises [ChallengeFailedException].
     */
    open fun leaveIfChallengeFailed() {
        if (!leaveChallengeFailed()) return
        waitInTeamAndWorld(timeOut = 60.0, raiseIfNotFound = false)
        throw ChallengeFailedException(tr("Challenge failed: the team was defeated."))
    }

    /** Runs in growing circles trying to pick an echo. */
    open fun runInCircleToFindEcho(circleCount: Int = 3): Boolean? {
        val directions = listOf("w", "a", "s", "d")
        val step = 0.8
        var duration = 0.8
        var totalIndex = 0
        for (count in 0 until circleCount) {
            logger.debug("running first circle_count$circleCount circle $totalIndex duration:$duration")
            for (direction in directions) {
                if (totalIndex > 2 && (totalIndex + 1) % 2 == 0) {
                    if (!(count == circleCount - 1 && direction == directions.last())) duration += step
                }
                if (truthy(sendKeyAndWaitF(direction, false, timeOut = duration, running = true, targetText = absorbEchoText()))) {
                    if (pickF()) return true
                }
                totalIndex++
            }
        }
        return null
    }

    // ------------------------------------------------------------------ switch target selection

    open fun oldestSwitchTarget(chars: List<BaseChar?>): BaseChar? =
        chars.filterNotNull().minWithOrNull(compareBy<BaseChar>({ it.lastSwitchInTime }, { it.index }))

    private fun roleOf(char: BaseChar, role: String): Boolean = when (role) {
        "is_healer" -> char.isHealer
        "is_sub_dps" -> char.isSubDps
        "is_main_dps" -> char.isMainDps
        else -> false
    }

    open fun unbuffedSupportTarget(candidates: List<BaseChar>, allowHealer: Boolean = true): BaseChar? {
        val roleOrder = if (allowHealer) listOf("is_healer", "is_sub_dps") else listOf("is_sub_dps")
        for (role in roleOrder) {
            val target = oldestSwitchTarget(candidates.filter { roleOf(it, role) && it.buffTime > 0 && !it.hasBuff() })
            if (target != null) return target
        }
        return null
    }

    open fun switchRule3Target(candidates: List<BaseChar>, allowHealer: Boolean = true): BaseChar? {
        unbuffedSupportTarget(candidates, allowHealer)?.let { return it }
        val mainDps = candidates.filter { it.isMainDps }
        if (mainDps.isNotEmpty()) return oldestSwitchTarget(mainDps)
        return oldestSwitchTarget(candidates)
    }

    open fun targetHasSwitchCd(char: BaseChar): Boolean = char.timeElapsedAccountingForFreeze(char.lastSwitchTime) <= 1

    open fun logSwitchCandidate(char: BaseChar, priority: Int) {
        val buffActive = char.hasBuff()
        val buffRemaining = if (buffActive) buffRemaining(char) else 0.0
        val switchCd = char.lastSwitchTime >= 0 && targetHasSwitchCd(char)
        logger.debug(
            "switch selection candidate=$char index=${char.index} role=${char.charType} priority=$priority " +
                "buff_active=$buffActive buff_remaining=${"%.2f".format(buffRemaining)} buff_time=${char.buffTime} " +
                "last_buff_time=${"%.3f".format(char.lastBuffTime)} switch_cd=$switchCd " +
                "last_switch_time=${"%.3f".format(char.lastSwitchTime)}"
        )
    }

    open fun logSwitchChoice(currentChar: BaseChar, target: BaseChar, hasIntro: Boolean, reason: String): BaseChar {
        logger.info(
            "switch selection result current=$currentChar(${currentChar.charType}) target=$target(${target.charType}) " +
                "has_intro=$hasIntro reason=$reason"
        )
        return target
    }

    open fun buffRemaining(char: BaseChar): Double {
        if (char.buffTime <= 0 || !char.hasBuff()) return 0.0
        return maxOf(0.0, char.buffTime - char.timeElapsedAccountingForFreeze(char.lastBuffTime))
    }

    open fun lowestBuffRemainingTarget(candidates: List<BaseChar>): BaseChar? {
        val buffers = candidates.filter { !it.isMainDps && it.buffTime > 0 }
        if (buffers.isEmpty()) return null
        return buffers.minWithOrNull(compareBy<BaseChar>({ buffRemaining(it) }, { it.lastSwitchInTime }, { it.index }))
    }

    open fun unbuffedNonMainTarget(currentChar: BaseChar, candidates: List<BaseChar>): BaseChar? {
        if (currentChar.isMainDps || currentChar.buffTime <= 0) return null
        return oldestSwitchTarget(candidates.filter { !it.isMainDps && it.buffTime > 0 && !it.hasBuff() })
    }

    open fun chooseIntroSwitchTarget(candidates: List<BaseChar>): BaseChar? {
        unbuffedSupportTarget(candidates)?.let { return it }
        for (charType in listOf("is_main_dps", "is_sub_dps", "is_healer")) {
            val target = oldestSwitchTarget(candidates.filter { roleOf(it, charType) })
            if (target != null) return target
        }
        return null
    }

    open fun chooseSwitchTargetByBuffTime(currentChar: BaseChar, candidates: List<BaseChar>): BaseChar {
        if (candidates.isEmpty()) return currentChar
        if (currentChar.isMainDps) lowestBuffRemainingTarget(candidates)?.let { return it }
        if (supportChainLimitReached(currentChar)) {
            val mainDps = candidates.filter { it.isMainDps }
            if (mainDps.isNotEmpty()) return oldestSwitchTarget(mainDps)!!
        }
        unbuffedNonMainTarget(currentChar, candidates)?.let { return it }
        if (currentChar.isSubDps || currentChar.isHealer) {
            val mainDps = candidates.filter { it.isMainDps }
            if (mainDps.isNotEmpty()) return oldestSwitchTarget(mainDps)!!
        }
        return switchRule3Target(candidates)!!
    }

    /**
     * True when a support was itself reached by a support-to-support switch without intro (allow one such
     * hand-off, then return to the main DPS).
     */
    open fun supportChainLimitReached(currentChar: BaseChar): Boolean =
        !currentChar.isMainDps && supportChainWithoutIntro >= MAX_SUPPORT_CHAIN_WITHOUT_INTRO

    open fun recordSwitchChain(currentChar: BaseChar, switchTo: BaseChar, hasIntro: Boolean) {
        if (hasIntro || currentChar.isMainDps || switchTo.isMainDps) supportChainWithoutIntro = 0
        else supportChainWithoutIntro += 1
    }

    open fun chooseSwitchTarget(currentChar: BaseChar, hasIntro: Boolean, targetLowCon: Boolean = false): BaseChar {
        var candidates = chars.filter { it != null && it != currentChar }.map { it!! }
        if (candidates.isEmpty()) return currentChar
        val prioritized = ArrayList<Pair<Int, BaseChar>>()
        val lockedHealers = ArrayList<BaseChar>()
        for (char in candidates) {
            var switchPriority = char.getSwitchPriority(currentChar = currentChar, hasIntro = hasIntro, targetLowCon = targetLowCon)
            if (char.healerFullConSwitchLocked()) {
                if (switchPriority > com.okww.engine.ww.chars.SwitchPriority.NO) lockedHealers.add(char)
                switchPriority = com.okww.engine.ww.chars.SwitchPriority.NO
            }
            logSwitchCandidate(char, switchPriority)
            if (switchPriority > com.okww.engine.ww.chars.SwitchPriority.NO) prioritized.add(switchPriority to char)
        }
        if (prioritized.isEmpty()) {
            if (lockedHealers.isNotEmpty() && (!currentChar.isHealer || hasIntro)) {
                val target = lockedHealers.minWithOrNull(compareBy<BaseChar>(
                    { BaseChar.HEALER_FULL_CON_SWITCH_LOCKOUT - it.timeElapsedAccountingForFreeze(it.lastFullConSwitchTime) },
                    { it.lastSwitchInTime }, { it.index }
                ))!!
                return logSwitchChoice(currentChar, target, hasIntro, "healer_lockout_fallback")
            }
            return logSwitchChoice(currentChar, currentChar, hasIntro, "no_candidate_above_no_priority")
        }
        val highestPriority = prioritized.maxOf { it.first }
        candidates = prioritized.filter { it.first == highestPriority }.map { it.second }

        if (hasIntro) {
            if (highestPriority >= com.okww.engine.ww.chars.SwitchPriority.MUST) {
                val target = oldestSwitchTarget(candidates) ?: currentChar
                return logSwitchChoice(currentChar, target, hasIntro, "priority_$highestPriority")
            }
            val target = chooseIntroSwitchTarget(candidates) ?: currentChar
            val reason = if (target != currentChar && !target.isMainDps && !target.hasBuff())
                "intro_unbuffed_${target.charType.value.lowercase()}" else "intro_role_order_main_sub_healer"
            return logSwitchChoice(currentChar, target, hasIntro, reason)
        }

        val withoutSwitchCd = candidates.filter { !targetHasSwitchCd(it) }
        if (withoutSwitchCd.isNotEmpty()) candidates = withoutSwitchCd

        val chainLimited = supportChainLimitReached(currentChar)
        val target = chooseSwitchTargetByBuffTime(currentChar, candidates)
        val reason = when {
            chainLimited && target.isMainDps -> "support_chain_limit_return_to_main_dps"
            target != currentChar && !target.isMainDps && !target.hasBuff() -> "unbuffed_${target.charType.value.lowercase()}"
            currentChar.isMainDps && !target.isMainDps -> "lowest_support_buff_remaining"
            !currentChar.isMainDps && target.isMainDps -> "support_buffs_active_return_to_main_dps"
            else -> "fallback_role_order"
        }
        return logSwitchChoice(currentChar, target, hasIntro, reason)
    }

    open fun applyIntroFlags(currentChar: BaseChar, switchTo: BaseChar, hasIntro: Boolean) {
        switchTo.hasIntro = hasIntro
        switchTo.hasSubDpsIntro = hasIntro && currentChar.isSubDps
    }

    /**
     * Switches to the best next character. [freeIntro]: treat as having an intro (full concerto);
     * [targetLowCon]: prefer low-concerto targets. [postAction] gets (switch_to, has_intro).
     */
    open fun switchNextChar(
        currentChar: BaseChar, postAction: ((BaseChar, Boolean) -> Unit)? = null, freeIntro: Boolean = false,
        targetLowCon: Boolean = false,
    ) {
        var hasIntro = freeIntro
        var currentCon = 0.0
        updateLibPortraitIcon()
        if (!hasIntro) {
            currentCon = currentChar.getCurrentCon()
            if (currentCon > 0.8 && currentCon != 1.0) {
                logger.info("switch_next_char current_con ${"%.2f".format(currentCon)} almost full, sleep and check again")
                sleep(0.05)
                nextFrame()
                currentCon = currentChar.getCurrentCon()
            }
            if (currentCon == 1.0) hasIntro = true
        }
        var switchTo: BaseChar = chooseSwitchTarget(currentChar, hasIntro, targetLowCon = targetLowCon)
        if (switchTo == currentChar) {
            logger.warning("$currentChar can't find next char to switch to, performing too fast add a normal attack")
            currentChar.continuesNormalAttack(0.2)
            return
        }
        applyIntroFlags(currentChar, switchTo, hasIntro)
        logger.info(
            "switch_next_char $currentChar(${currentChar.charType}) -> $switchTo(${switchTo.charType}) " +
                "has_intro ${switchTo.hasIntro} has_sub_dps_intro ${switchTo.hasSubDpsIntro} current_con $currentCon"
        )
        var lastClick = 0.0
        var tappedPortrait = false
        var unreadableSince = 0.0
        val start = timeNow()
        while (true) {
            var (inTeam, currentIndex, _) = inTeam()
            val alreadySwitched = inTeam && currentIndex == switchTo.index
            if (!alreadySwitched && !(switchTo.isInstanceOfName("ShoreKeeper") && hasIntro)) checkCombat()
            val now = timeNow()
            if (inTeam && currentIndex == currentChar.index) {
                updateLibPortraitIcon()
                if (!hasIntro && currentChar.isConFull()) {
                    sleep(0.02)
                    if (currentChar.isConFull()) {
                        hasIntro = true
                        switchTo = chooseSwitchTarget(currentChar, hasIntro, targetLowCon = targetLowCon)
                        if (switchTo == currentChar) {
                            logger.warning("$currentChar can't find next char to switch to after intro refresh, performing too fast add a normal attack")
                            currentChar.continuesNormalAttack(0.2)
                            return
                        }
                        logger.info("switch_next_char refreshed target after intro became available: $switchTo")
                    }
                }
                applyIntroFlags(currentChar, switchTo, hasIntro)
                if (hasIntro) currentChar.fBreak(checkFOnSwitch = true)
            }
            if (!alreadySwitched) {
                if (switchTo.waitSwitch()) {
                    click()
                    sleep(0.1)
                    continue
                }
                if (now - lastClick > 0.1) {
                    if (sendKey("${switchTo.index + 1}")) tappedPortrait = true
                    sleep(0.001)
                    lastClick = now
                    logDebug("switch not detected, send click")
                    click()
                    sleep(0.001)
                    // Phone: no member's portrait readable and nothing tapped yet. After Augusta's majesty the portraits
                    // stay unreadable for ~8-11 s; the current character fights on and switches later (as upstream does
                    // when it finds no one to switch to).
                    if (!tappedPortrait && inTeam && !scene.team.anyMemberVisible(this)) {
                        if (unreadableSince == 0.0) unreadableSince = now
                        else if (now - unreadableSince > SWITCH_UNREADABLE_GIVE_UP) {
                            logger.info("switch: no portrait readable for ${"%.1f".format(now - start)}s, $currentChar fights on")
                            // what the HUD shows then (kept on the phone like the error screenshots, one per 5 min)
                            if (now - lastUnreadableShot > 300) {
                                lastUnreadableShot = now
                                screenshot("switch_portraits_unreadable_$currentChar")
                            }
                            switchTo.hasIntro = false
                            switchTo.hasSubDpsIntro = false
                            currentChar.continuesNormalAttack(0.2)
                            return
                        }
                    } else unreadableSince = 0.0
                }
                val t = inTeam()
                inTeam = t.inTeam
                currentIndex = t.current
            }
            if (!inTeam) {
                logger.info("not in team while switching chars_${currentChar}_to_$switchTo ${now - start}")
                // Intro animations can briefly hide the whole party HUD; wait before deciding combat ended.
                if (now - start > switchCharTimeOut) {
                    raiseNotInCombat("switch too long failed chars_${currentChar}_to_$switchTo, ${now - start}")
                }
                nextFrame()
                continue
            }
            if (currentIndex != switchTo.index) {
                if (now - start > 10) {
                    if (debug) screenshot("switch_not_detected_${currentChar}_to_$switchTo")
                    raiseNotInCombat("failed switch chars")
                }
            } else {
                inLiberation = false
                if (!hasIntro) currentChar.fBreak(checkFOnSwitch = true)
                currentChar.switchOut(conFull = hasIntro)
                switchTo.isCurrentChar = true
                switchTo.lastSwitchInTime = timeNow()
                recordSwitchChain(currentChar, switchTo, hasIntro)
                if (hasIntro) {
                    val currentTime = timeNow()
                    addFreezeDuration(currentTime, switchTo.introMotionFreezeDuration, -100.0)
                    currentChar.lastOutroTime = currentTime
                }
                break
            }
            nextFrame()
        }
        if (postAction != null) {
            logger.debug("post_action $postAction")
            postAction(switchTo, hasIntro)
        }
        logger.info("switch_next_char end ${"%.3f".format(currentChar.lastSwitchTime - start)}s")
    }

    // ------------------------------------------------------------------ forte / keys

    /** MOBILE-HUD: heavy-attack forte full icon (`mouse_forte`, binarized). */
    open fun findMouseForte(): Box? = findOne(
        "mouse_forte", horizontalVariance = 0.025, verticalVariance = 0.015, threshold = 0.6,
        frameProcessor = { binarizeForMatching(it) }
    )

    /** MOBILE-HUD: resonance forte full icon (`e_forte`, binarized at 220). */
    open fun findEForte(): Box? = findOne(
        "e_forte", horizontalVariance = 0.025, threshold = 0.6, frameProcessor = { binarizeForMatching(it, 220.0) }
    )

    open fun getLiberationKey(): String = keyConfig["Liberation Key"]!!
    open fun getEchoKey(): String = keyConfig["Echo Key"]!!
    open fun getResonanceKey(): String = keyConfig["Resonance Key"]!!

    fun hasResonanceCd(): Boolean = hasCd("resonance")

    open fun hasCd(boxName: String, charIndex: Int? = null): Boolean = getCd(boxName, charIndex) > 0.2

    override fun getCurrentChar(raiseException: Boolean): BaseChar? {
        for (char in chars) if (char != null && char.isCurrentChar) return char
        // mobile: the party tracker may only learn who is on the field after the chars were loaded
        val t = inTeam()
        if (t.inTeam && t.current >= 0) chars.getOrNull(t.current)?.let { c ->
            for (other in chars) other?.isCurrentChar = false
            c.isCurrentChar = true
            return c
        }
        if (raiseException && !t.inTeam) raiseNotInCombat("can find current char!!")
        return null
    }

    /** Cleanup at the end of combat. */
    open fun combatEnd() {
        getCurrentChar(raiseException = false)?.onCombatEnd(chars)
        for (char in chars) char?.resetState()
    }

    open fun switchHealer() {
        if (switchHealerEnabled()) {
            val currentChar = getCurrentChar()
            val hasHealer = chars.any {
                it != null && it.isHealer &&
                    it.getSwitchPriority(currentChar = currentChar, hasIntro = false) > com.okww.engine.ww.chars.SwitchPriority.NO
            }
            if (currentChar != null && !currentChar.isHealer && hasHealer) currentChar.switchOtherChar(allowAutoCombat = true)
        }
    }

    open fun switchHealerEnabled(): Boolean {
        val configTask: BaseCombatTask? = if (ownsSwitchHealerConfig) this else getTaskByClass(AutoCombatTask::class.java)
        return configTask != null && truthy(configTask.config["Switch to Healer before and after Combat"])
    }

    /** Framework sleep check (every 0.4 s during sleeps): leaves the rotation when combat ended. */
    override fun sleepCheck() {
        if (skipCombatCheck) return
        if (_inCombat) {
            nextFrame()
            if (!inCombat()) raiseNotInCombat("sleep check not in combat")
            identifyUnknownMember()
            approachTargetIfIdle()
        }
    }

    private var identifyCheckTime = 0.0

    /**
     * Phone: the member on the field when the fight began has no portrait until it is switched out, and the rotations
     * read the party only now and then (at a switch, after a liberation). While a member is unknown, read the portraits
     * twice a second: a member identified here is re-created as its own character by [inTeam].
     */
    open fun identifyUnknownMember() {
        val members = scene.team.members
        if (members.size < 3 || members.none { it.name == null }) return
        val now = timeNow()
        if (now - identifyCheckTime < IDENTIFY_INTERVAL) return
        identifyCheckTime = now
        inTeam()
    }

    /** Raises NotInCombatException when combat ended. */
    open fun checkCombat() {
        if (skipCombatCheck) return
        if (_inCombat && !inCombat()) raiseNotInCombat("combat check not in combat")
        if (_inCombat) approachTargetIfIdle()
    }

    private var approachCon = -1.0
    private var approachConTime = 0.0
    private var approachChar = -1
    private var approachCheckTime = 0.0
    private var approaching = false

    /**
     * Phone: basic attacks do not close in on a far locked enemy (the lock-on skull stays gold at any distance), so a
     * character can keep attacking the air. When the concerto gauge has not grown for a while although a target is
     * locked, walk toward it (lock-on keeps the camera on the target, so "forward" is toward it).
     */
    open fun approachTargetIfIdle() {
        if (approaching || inLiberation) return
        val now = timeNow()
        if (now - approachCheckTime < 0.5) return
        approachCheckTime = now
        val char = getCurrentChar(raiseException = false) ?: return
        val con = getCurrentCon()
        if (char.index != approachChar || kotlin.math.abs(con - approachCon) > 0.01 || con >= 1.0) {
            approachChar = char.index; approachCon = con; approachConTime = now
            return
        }
        if (now - approachConTime < APPROACH_IDLE_SECONDS || !hasTarget()) return
        approaching = true
        try {
            logger.info("no concerto gained for ${"%.1f".format(now - approachConTime)}s, moving toward the target")
            sendKeyDown("w")
            sleep(APPROACH_SECONDS)
        } finally {
            sendKeyUp("w")
            approaching = false
            approachConTime = timeNow()
        }
    }

    /** PC: the skull in the "short" slot (a shorter skill bar); the phone's skull button never moves. */
    open fun hasShortAction(): Box? = null

    /**
     * Python load_hotkey read the on-screen key glyphs to auto-correct the Echo/Liberation keys. Mobile keys are
     * fixed ([com.okww.engine.ww.WWKeys]), so only the info panel is updated.
     */
    open fun loadHotkey(force: Boolean = false): Map<String, String> {
        if (!hotKeyVerified || force) {
            hotKeyVerified = true
            infoSet("Liberation Key", getLiberationKey())
            infoSet("Echo Key", getEchoKey())
        }
        return keyConfig
    }

    fun <T : BaseChar> hasChar(charCls: Class<T>): T? {
        for (char in chars) if (charCls.isInstance(char)) return charCls.cast(char)
        return null
    }

    override fun hasChar(className: String): BaseChar? = chars.firstOrNull { it != null && it.isInstanceOfName(className) }

    /**
     * Loads the team from the mobile party tracker (PC: portraits next to the slot digits). Python returns True or
     * None. Members not identified yet (the one on the field before the first switch) are generic [BaseChar]s and are
     * replaced as soon as the tracker identifies them (see [inTeam]).
     */
    override fun loadChars(): Boolean {
        loadHotkey()
        val (inTeam, currentIndex, _) = inTeam()
        if (!inTeam || currentIndex < 0) return false
        val previousCharIdentity = charIdentity(chars)
        syncCharsWithTeam(currentIndex)
        combatStart = timeNow()
        supportChainWithoutIntro = 0
        if (chars.size >= 2) {
            if (charIdentity(chars) != previousCharIdentity) {
                val translatedNames = ArrayList<String>()
                for (c in chars) {
                    if (c != null) {
                        (c as? com.okww.engine.ww.chars.Rover)?.ensureDisplayForm()
                        val officialName = c.displayName ?: mismatchedNames[c.name] ?: c.name
                        translatedNames.add(tr(officialName))
                    }
                }
                infoSet("Chars", translatedNames.joinToString(", "))
                for (c in chars) logInfo("loaded chars success $c ${c?.confidence}")
            }
            return true
        }
        return false
    }

    private var syncedTeamVersion = -1

    /** [chars] were built from the tracker in this fight, also when no member was known ([null, null]). */
    private var charsSynced = false

    /** Last screenshot of a switch given up because no portrait was readable. */
    private var lastUnreadableShot = 0.0

    /** Rebuilds [chars] from the tracker members (same objects for unchanged members). */
    open fun syncCharsWithTeam(currentIndex: Int, reset: Boolean = true) {
        val team = scene.team
        val n = team.members.size.coerceIn(0, 3)
        val newChars = ArrayList<BaseChar?>()
        for (i in 0 until n) {
            val m = team.members[i]
            newChars += CharFactory.getCharByName(this, m.name, i, chars.getOrNull(i), m.confidence)
        }
        if (newChars.size < 2) while (newChars.size < 2) newChars += null
        if (newChars.size == 2 && chars.size == 3) logger.info("team size changed to 2")
        chars = newChars
        for (char in chars) {
            if (char != null) {
                if (reset) char.resetState()
                char.isCurrentChar = char.index == currentIndex
            }
        }
        syncedTeamVersion = team.version
        charsSynced = true
    }

    /**
     * Keeps [chars] in step with the tracker while fighting (a member is identified after the first switch). Also when
     * every char is null: a tracker reset mid-fight rebuilds them from the empty team, and the members it names again
     * must still be loaded, or no one fights until the team is defeated.
     */
    override fun inTeam(): TeamState {
        val t = super.inTeam()
        if (t.inTeam && scene.team.version != syncedTeamVersion && charsSynced) {
            logger.info("party changed ${scene.team.members}, updating chars")
            syncCharsWithTeam(t.current, reset = false)
        }
        return t
    }

    /** MOBILE-HUD: resonance CD box white ratio. */
    open fun boxResonance(): Box = getBoxByName("box_resonance_cd")

    open fun getResonanceCdPercentage(): Double = calculateColorPercentage(whiteColor, getBoxByName("box_resonance_cd"))

    open fun getResonancePercentage(): Double = calculateColorPercentage(whiteColor, getBoxByName("box_resonance"))

    /** MOBILE-HUD (concerto ring). */
    open fun isConFull(): Boolean = getCurrentCon() == 1.0

    /** MOBILE-HUD: identifies the element colour of the current character's concerto ring once. */
    open fun ensureRingIndex(): Int {
        val cur = getCurrentChar()!!
        if (cur.ringIndex < 0) {
            val box = getConBox()
            var bestIndex = 0
            var bestPercentage = 0.0
            for (i in conColors.indices) {
                val percent = calculateColorPercentage(conColors[i], box)
                if (percent > bestPercentage) {
                    bestPercentage = percent
                    bestIndex = i
                }
            }
            cur.ringIndex = bestIndex
            logDebug("_ensure_ring_index $cur to ${cur.ringIndex} ${conTemplates[bestIndex]}")
        }
        return cur.ringIndex
    }

    /** MOBILE-HUD: concerto ring box (PC 3840x2160 1431,1942-1557,2068). */
    open fun getConBox(): Box = boxOfScreenScaled(3840, 2160, 1431, 1942, 1557, 2068, name = "con_full", hcenter = true)

    /** MOBILE-HUD: concerto fraction (0..1, 1 only when the whole ring is covered). */
    open fun getCurrentCon(): Double {
        val box = getConBox()
        val targetIndex = ensureRingIndex()
        val f = frame ?: return 0.0
        val percent = ConArc.measureConArc(com.okww.engine.core.ImageUtil.crop(f, box), targetIndex)
        box.confidence = percent
        drawBoxes("is_con_full_$this", box)
        return percent
    }

    fun measureConArc(image: Mat?, ringIndex: Int): Double = ConArc.measureConArc(image, ringIndex)

    /**
     * Liberation-ready marks next to the off-field portraits (PC `lib_mark_char_N`): on the phone the mark is drawn
     * at the top-right of each of the two portraits.
     */
    open fun updateLibPortraitIcon() {
        for (i in chars.indices) {
            val char = chars[i] ?: continue
            if (!char.isCurrentChar && char.ringIndex >= 0 && !char._liberationAvailable) {
                val k = scene.team.portraitIndexOf(this, i)
                if (k < 0) continue
                val box = com.okww.engine.ww.hud.MobileHud.libMarkBox(this, k)
                val match = findOne(libReadyTemplates[char.ringIndex], box = box, threshold = 0.8)
                if (match != null) {
                    char._liberationAvailable = true
                    logDebug("checking liberation_available by template $char $match")
                }
            }
        }
    }
}
