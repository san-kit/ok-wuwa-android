package com.okww.engine.ww.task

import com.okww.engine.core.Box
import com.okww.engine.core.pyRound
import com.okww.engine.task.ConfigType
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.combat.ChallengeFailedException
import com.okww.engine.ww.combat.CharRevivedException
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

val TRAVEL_FEATURES = listOf("fast_travel_custom", "gray_teleport", "remove_custom")
val CONFIRM_FEATURES = listOf("confirm_btn_hcenter_vcenter", "confirm_btn_highlight_hcenter_vcenter")

/** NightmareNestTask.py NestTarget dataclass. */
data class NestTarget(val box: Box, val cacheKey: String)

/** Port of src/task/NightmareNestTask.py. */
open class NightmareNestTask : BaseCombatTask(), WWOneTimeTask {
    companion object {
        const val maxNestDeaths = 3
        const val maxEntryInteractions = 5
        const val maxZeroProgressVisits = 3
        const val maxPickupTeleports = 3
        /** Allow a separate fight for every enemy in the largest supported nest. */
        const val maxCombatRounds = 48
    }

    override val name = "🌙 Nightmare Nest Task"
    override val icon: String? = "nightmare"
    override val groupName: String? = "Daily Activities"
    override val description = "Auto Farm all Nightmare Nest"
    override val supportScheduleTask = true
    val countRe = Regex("(\\d{1,2})/(\\d{1,2})")
    /** Python keeps bound methods; their `__name__` is used for the cache key and the re-teleport. */
    var queues: MutableList<Pair<String, () -> Unit>> = ArrayList()
    var _captureSuccess = false
    var _captureMode = false
    val _unreachableNests = HashSet<String>()
    val _nestDeaths = HashMap<String, Int>()
    var _nestTabOfCurrentNest = "go_nest"
    var _nestVisits = HashMap<String, Int>()
    /** Defeated count of each nest when it was last picked in this run (part-cleared nests must make progress). */
    val _nestDefeated = HashMap<String, Int>()

    /**
     * DailyTask replaces `nightmare_task.ensure_main` with a no-op (instance attribute) to keep the guidebook open;
     * this flag is the Kotlin equivalent and affects every ensure_main call made on this task.
     */
    var ensureMainDisabled = false

    init {
        defaultConfig.clear()
        defaultConfig["_enabled"] = true
        triggerInterval = 0.1
        targetEnemyTimeOut = 10.0
        defaultConfig["Which to Farm"] = listOf("Nightmare Purification", "Tacet Discord Nest")
        configType["Which to Farm"] = ConfigType("multi_selection", listOf("Nightmare Purification", "Tacet Discord Nest"))
    }

    override fun ensureMain(esc: Boolean, timeOut: Double) {
        if (ensureMainDisabled) return
        super.ensureMain(esc, timeOut)
    }

    override fun run(): Any? {
        _captureMode = false
        _captureSuccess = false
        _unreachableNests.clear()
        _nestDeaths.clear()
        _nestDefeated.clear()
        startOneTimeTask()
        ensureMain(timeOut = 30.0)
        _initQueue()
        logInfo(tr("opened gray_book_boss"))
        while (true) {
            val nest = getNestToGo() ?: break
            combatNest(nest)
        }
        ensureMain(timeOut = 30.0)
        return null
    }

    fun runCaptureMode() {
        _captureMode = true
        _captureSuccess = false
        _unreachableNests.clear()
        _nestDeaths.clear()
        _nestDefeated.clear()
        startOneTimeTask()
        ensureMain(timeOut = 30.0)
        _initQueue()
        logInfo(tr("opened gray_book_boss"))
        while (true) {
            val nest = getNestToGo() ?: break
            combatNest(nest)
            if (_captureSuccess) break
        }
        ensureMain(timeOut = 30.0)
    }

    override fun onCombatCheck(): Boolean {
        if (_captureMode) {
            pickF(handleClaim = false)
            if (hasEchoNotification()) return resetToFalse(reason = "echo captured")
        }
        return true
    }

    /** MOBILE-HUD: PC "echo captured" notification at the left edge of the world HUD (relative box, not remapped). */
    fun hasEchoNotification(): Boolean {
        if (findBestMatchInBox(
                boxOfScreen(0.078, 0.488, 0.094, 0.514), listOf("char_1_text", "char_3_text"), 0.6,
                frameProcessor = ::convertImageToNegative
            ) != null
        ) _captureSuccess = true
        return _captureSuccess
    }

    fun combatNest(nest: Any) {
        val targetBox: Box = if (nest is NestTarget) nest.box else nest as Box
        click(targetBox, afterSleep = 2.0)
        val feature = waitFeature(
            listOf("fast_travel_custom", "gray_teleport", "remove_custom") + TEAM_SCREEN_FEATURES,
            timeOut = 10.0, settleTime = 0.5, raiseIfNotFound = true
        )!!
        val isTeam = feature.name in TEAM_SCREEN_FEATURES
        if (isTeam) {
            clickTeamChallenge()
            waitInTeamAndWorld(timeOut = 120.0)
        } else {
            if (!_travelToNestOrSkip(nest)) return
            sleep(1.0)
            var exhausted = true
            for (i in 0 until maxEntryInteractions) {
                if (findFWithText() == null) {
                    exhausted = false
                    break
                }
                sendKey("f", afterSleep = 1.0)
                waitInTeamAndWorld(timeOut = 40.0, raiseIfNotFound = false)
            }
            if (exhausted) { // for ... else
                if (findFWithText() != null) {
                    _skipStalledNest(nest)
                    return
                }
            }
            sleep(2.0)
            runUntil({ inCombat() }, "w", timeOut = 10.0, running = false, target = true)
        }
        var waitCombatTime = 10.0
        var pickupTeleports = 0
        var completed = true
        for (round in 0 until maxCombatRounds) {
            val needFind: Boolean?
            try {
                needFind = combatOnce(waitCombatTime = waitCombatTime, target = true, raiseIfNotFound = false)
            } catch (e: ChallengeFailedException) {
                // Phone: the team was defeated and the challenge left through Exit; not this nest again in this run.
                if (nest is NestTarget) _unreachableNests.add(nest.cacheKey)
                logInfo(tr("nightmare nest: challenge failed, skip this nest for this run"), notify = true)
                return
            } catch (e: CharRevivedException) {
                if (nest is NestTarget) {
                    val deaths = (_nestDeaths[nest.cacheKey] ?: 0) + 1
                    _nestDeaths[nest.cacheKey] = deaths
                    if (deaths >= maxNestDeaths) {
                        _unreachableNests.add(nest.cacheKey)
                        logInfo(
                            tr("nightmare nest: died {deaths} times, skip this run: {cache_key}")
                                .pyFormat("deaths" to deaths, "cache_key" to nest.cacheKey),
                            notify = true
                        )
                        return
                    }
                }
                logInfo(tr("nightmare nest: death recovered, re-enter from F2 book"))
                return
            }
            var capturedEarly = false
            if (_captureMode) {
                if (_captureSuccess || waitUntil({ hasEchoNotification() }, timeOut = 3.0) == true) {
                    logInfo(tr("Captured echo during combat, skipping search."))
                    capturedEarly = true
                }
            }
            if (!capturedEarly) {
                sleep(3.0)
                var dropped: Boolean
                if (needFind == true && !walkFindEcho(timeOut = 5.0, backwardTime = 2.5)) {
                    dropped = yoloFindEcho(turn = true, useColor = false, timeOut = 30.0).first
                    logger.info("farm echo yolo find $dropped")
                    if (!dropped && !isTeam) {
                        if (pickupTeleports >= maxPickupTeleports) {
                            _skipStalledNest(nest)
                            return
                        }
                        pickupTeleports += 1
                        // fallback: no echo collected, reopen the book and teleport back to the current nest (the
                        // waypoint faces the golden echo group), then search once more
                        logInfo(tr("no echo collected, re-teleport to current nest as fallback"))
                        ensureMain(timeOut = 30.0)
                        openF2Book("gray_book_boss")
                        nestTab(_nestTabOfCurrentNest)()
                        sleep(1.0)
                        click(targetBox, afterSleep = 2.0)
                        if (waitFeature(TRAVEL_FEATURES, timeOut = 5.0, settleTime = 0.5, raiseIfNotFound = false) != null &&
                            _travelToNestOrSkip(nest)
                        ) {
                            sleep(2.0)
                            runUntil({ false }, "w", timeOut = 2.0, running = true)
                            if (!walkFindEcho(timeOut = 5.0, backwardTime = 2.5)) {
                                dropped = yoloFindEcho(turn = true, useColor = false, timeOut = 30.0).first
                                logger.info("farm echo yolo find after re-teleport $dropped")
                            } else {
                                dropped = true
                                logInfo(tr("farm echo walk find true after re-teleport"))
                            }
                        }
                    }
                } else {
                    dropped = true
                    logInfo(tr("farm echo walk find true"))
                }
                _captureSuccess = dropped
            }
            if (!_shouldContinueCombatAfterPickup()) {
                completed = false
                break
            }
            logInfo(tr("nightmare nest: combat detected after pickup"))
            waitCombatTime = 1.0
        }
        if (completed) _skipStalledNest(nest) // for ... else
        // Same as farming everything: leave the nest before returning, so Daily does not open the book inside it.
        if (isTeam) escWorldConfirm()
        sleep(1.0)
    }

    fun _skipStalledNest(nest: Any) {
        if (nest is NestTarget) _unreachableNests.add(nest.cacheKey)
        logInfo(tr("Nightmare Nest retry limit reached. Skipping this nest for this run."), notify = true)
    }

    fun _shouldContinueCombatAfterPickup(): Boolean =
        !_captureMode && waitCombat(target = true, timeOut = 3.0, raiseIfNotFound = false)

    fun _travelToNestOrSkip(nest: Any): Boolean {
        when (mobileMapTravel()) {
            MapTravel.TRAVELLED -> if (waitInTeamAndWorld(timeOut = 120.0, raiseIfNotFound = false)) return true
            MapTravel.UNAVAILABLE -> {}
            MapTravel.NONE -> return _travelToNestPc(nest)
        }
        if (nest is NestTarget) {
            _unreachableNests.add(nest.cacheKey)
            logInfo(tr("nightmare nest unreachable, skip this run: {cache_key}").pyFormat("cache_key" to nest.cacheKey))
        } else {
            logInfo(tr("nightmare nest unreachable, skip this run"))
        }
        if (!inTeam().inTeam) back(afterSleep = 1.0)
        return false
    }

    fun _travelToNestPc(nest: Any): Boolean {
        val travel = waitUntil({ _findTravelButton() }, raiseIfNotFound = false, timeOut = 1.0)
        if (travel != null) {
            click(travel, afterSleep = 1.0)
            val confirm = _findFirstFeature(CONFIRM_FEATURES, threshold = 0.6)
            if (confirm != null) click(confirm, afterSleep = 1.0)
        }

        val buttonStillVisible = travel != null && findOne(travel.name, threshold = 0.7) != null
        if (travel != null && !buttonStillVisible && waitInTeamAndWorld(timeOut = 120.0, raiseIfNotFound = false)) {
            return true
        }

        if (nest is NestTarget) {
            _unreachableNests.add(nest.cacheKey)
            logInfo(tr("nightmare nest unreachable, skip this run: {cache_key}").pyFormat("cache_key" to nest.cacheKey))
        } else {
            logInfo(tr("nightmare nest unreachable, skip this run"))
        }
        back(afterSleep = 1.0)
        return false
    }

    fun _findTravelButton(): Box? = _findFirstFeature(TRAVEL_FEATURES, threshold = 0.7)

    fun _findFirstFeature(featureNames: List<String>, threshold: Double): Box? {
        for (featureName in featureNames) {
            val feature = findOne(featureName, threshold = threshold)
            if (feature != null) return feature
        }
        return null
    }

    fun getNestToGo(): NestTarget? {
        openF2Book("gray_book_boss")
        while (queues.isNotEmpty()) {
            queues[0].second()
            val nest = findNest()
            if (nest != null) {
                _nestTabOfCurrentNest = queues[0].first
                return nest
            }
            queues.removeAt(0)
        }
        return null
    }

    /** Python `getattr(self, name)` for the queue actions. */
    fun nestTab(name: String): () -> Unit = when (name) {
        "go_nest" -> ::goNest
        "go_nest_scroll" -> ::goNestScroll
        "go_nightmare" -> ::goNightmare
        "go_nightmare_scroll" -> ::goNightmareScroll
        else -> throw IllegalArgumentException("NightmareNestTask has no attribute $name")
    }

    fun _initQueue() {
        _nestVisits = HashMap()
        val quests = config.getList("Which to Farm").ifEmpty { listOf("Nightmare Purification", "Tacet Discord Nest") }
        val actions = ArrayList<Pair<String, () -> Unit>>()
        if ("Tacet Discord Nest" in quests) {
            actions.add("go_nest" to ::goNest)
            actions.add("go_nest_scroll" to ::goNestScroll)
        }
        if ("Nightmare Purification" in quests) {
            actions.add("go_nightmare" to ::goNightmare)
            actions.add("go_nightmare_scroll" to ::goNightmareScroll)
        }
        queues = actions
    }

    fun goNightmare() {
        openBossBook("mengyan")
        logInfo(tr("go nightmare"))
    }

    private val mobile get() = executor.interaction is com.okww.engine.ww.MobileInteraction

    fun goNightmareScroll() {
        openBossBook("mengyan")
        // Phone: lists scroll only by dragging; 0.4 h brings the fifth nest (below the first screen) up.
        if (mobile) dragBookList(0.4) else click(3737.0 / 3840, 0.54, afterSleep = 1.0)
        logInfo(tr("go nightmare scroll"))
    }

    fun goNest() {
        openBossBook("canxiang")
    }

    fun goNestScroll() {
        openBossBook("canxiang")
        if (mobile) flingBookListToBottom() else click(0.9730, 0.8806, afterSleep = 1.0)
    }

    fun findNest(): NestTarget? {
        val counts = ocr(0.35, 0.25, 1.0, 0.96, match = countRe)
        for (countBox in counts) {
            for (match in countRe.findAll(countBox.name ?: "")) {
                val numerator = match.groupValues[1]
                val denominator = match.groupValues[2]
                val defeated = numerator.toIntOrNull() ?: continue
                // Upstream takes only untouched nests (0/N), so a visit cut short leaves the nest part-cleared for good:
                // after a death ("death recovered, re-enter from F2 book") the row is no longer 0/N and is never
                // re-entered (The Wastelands stayed at 15/36 after a member died there). The nests are team-challenge
                // instances, and re-entering one starts with the remaining enemies at the entrance (Three Heroes'
                // Crest at 15/36: the other 21 stood there and fell in 35 s). Part-cleared nests are farmed too, as
                // long as every visit raises their count.
                if (numerator != denominator && denominator in listOf("24", "36", "48", "41")) {
                    val cacheKey = _makeNestCacheKey(countBox, denominator)
                    if (cacheKey in _unreachableNests) {
                        logInfo(tr("skip cached unreachable nightmare nest: {cache_key}").pyFormat("cache_key" to cacheKey))
                        continue
                    }
                    val lastDefeated = _nestDefeated[cacheKey]
                    if (defeated > 0 && lastDefeated != null && defeated <= lastDefeated) {
                        _unreachableNests.add(cacheKey)
                        logInfo("nightmare nest: no progress at $numerator/$denominator, skip this run: $cacheKey")
                        continue
                    }
                    // A missed fight can return to the book with the same 0/N row still eligible and fresh
                    // combat/pickup retries.
                    val visits = _nestVisits[cacheKey] ?: 0
                    if (visits >= maxZeroProgressVisits) {
                        _skipStalledNest(NestTarget(countBox, cacheKey))
                        continue
                    }
                    _nestVisits[cacheKey] = visits + 1
                    _nestDefeated[cacheKey] = defeated
                    logInfo(tr("{count_box} is not complete").pyFormat("count_box" to countBox))
                    countBox.x = widthOfScreen(0.9)
                    countBox.y = pyRound(countBox.y - countBox.height * 0.9)
                    countBox.height = 1
                    countBox.width = 1
                    return NestTarget(countBox, cacheKey)
                }
            }
        }
        return null
    }

    fun _makeNestCacheKey(countBox: Box, denominator: String): String {
        val actionName = if (queues.isNotEmpty()) queues[0].first else "unknown"
        val screenHeight = maxOf(heightOfScreen(1.0), 1)
        val rowY = (countBox.y + countBox.height / 2.0) / screenHeight
        val rowSlot = pyRound(rowY / 0.02)
        // Coarse row slots, so small OCR jitter does not click the same target repeatedly.
        return "$actionName:$denominator:$rowSlot"
    }
}

/** NightmareNestTask.py convert_image_to_negative: threshold 80 then invert. */
fun convertImageToNegative(img: Mat): Mat {
    var toGray = false
    var mat = img
    if (mat.channels() == 3) {
        toGray = true
        val g = Mat()
        Imgproc.cvtColor(mat, g, Imgproc.COLOR_BGR2GRAY)
        mat = g
    }
    val th = Mat()
    Imgproc.threshold(mat, th, 80.0, 255.0, Imgproc.THRESH_BINARY)
    val inv = Mat()
    Core.bitwise_not(th, inv)
    if (toGray) {
        val c = Mat()
        Imgproc.cvtColor(inv, c, Imgproc.COLOR_GRAY2BGR)
        return c
    }
    return inv
}
