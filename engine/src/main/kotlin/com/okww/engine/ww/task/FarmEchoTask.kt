package com.okww.engine.ww.task

import com.okww.engine.core.Box
import com.okww.engine.core.ImageUtil
import com.okww.engine.core.findBoxesByName
import com.okww.engine.core.truthy
import com.okww.engine.task.ConfigType
import com.okww.engine.task.TaskDisabledException
import com.okww.engine.task.WaitFailedException
import com.okww.engine.ww.MobileInteraction
import com.okww.engine.ww.chars.BaseChar
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.combat.CharDeadException
import com.okww.engine.ww.combat.CharRevivedException
import com.okww.engine.ww.combat.whiteColor
import com.okww.engine.ww.rethrowIfControl
import com.okww.engine.ww.timeNow
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/** An unverified restart must bypass generic dialog and teleport recovery. */
class RealmRestartError(msg: String, cause: Throwable? = null) : WaitFailedException(msg) {
    init {
        if (cause != null) initCause(cause)
    }
}

/** Port of src/task/FarmEchoTask.py. */
open class FarmEchoTask : BaseCombatTask(), WWOneTimeTask {
    override val ownsSwitchHealerConfig: Boolean get() = true
    override val description = "Click Start after Entering Dungeon or Teleporting to The Boss"
    override val name = "🌀 Farm 4C Echo in Dungeon/World"
    override val icon: String? = "boss"
    override val groupName: String? = "Daily Activities"

    val findEchoMethod = listOf("Yolo", "Run in Circle", "Walk")
    val bossList = listOf(
        "Other", "Hyvatia", "Fallacy of No Return", "Sentry Construct", "Lorelei", "Lioness of Glory",
        "Nightmare: Hecate", "Fenrico", "Nameless Explorer",
    )
    val totalWeeklyNumber = 9
    val totalBossNumber = 20
    /** F2 Nightmare Purification list: nightmare nests, then special nightmares */
    val nightmareStructure = listOf(5, 10)
    var _hasTreasure = false
    var _inRealm = false
    var _farmStartTime = timeNow()
    var lastNightChange = 0.0
    var aimBoss: String? = null
    var combatWaitTime = 0.0
    var setNight = false
    var bypassEndWait = false
    var _teleportWalkResult: String? = null
    var _justEnteredBossRealm = false
    var yoloThreshold = 0.65
    var yoloTimeOut = 4.0
    val bossDict: Map<String, Map<String, Any>> = linkedMapOf(
        "伪作的神王" to mapOf("name" to "伪作的神王"),
        "异构武装" to mapOf("name" to "(异构武装|加尔古耶)", "set_combat_wait" to 5),
        "荣耀狮像" to mapOf("name" to "(狮像|亚狮诺索)", "set_combat_wait" to 5),
        "罗蕾莱" to mapOf("name" to "(罗蕾莱|夜之女皇)", "set_night" to true),
    )
    var isRevived = false

    companion object {
        /** Phone: seconds to wait (tapping lock-on) for the first fight after entering a boss arena. */
        const val REALM_START_WAIT = 20.0
    }

    init {
        defaultConfig["Teleport to Boss"] = "No"
        defaultConfig["Boss Level"] = "80"
        defaultConfig["Boss"] = "Other"
        defaultConfig["Repeat Farm Count"] = 10000
        defaultConfig["Combat Wait Time"] = 0
        defaultConfig["Echo Pickup Method"] = "Walk"
        defaultConfig["Use Liberation"] = true
        defaultConfig["Switch to Healer before and after Combat"] = true
        defaultConfig["Which Weekly Boss to Teleport"] = 1
        defaultConfig["Which Boss Challenge to Teleport"] = 1
        defaultConfig["Which Special Nightmare to Teleport"] = 1
        configDescription["Boss"] = "Select boss profile (includes Combat Wait Time)"
        configDescription["Teleport to Boss"] = "Teleport to Boss in F2 Menu"
        configDescription["Boss Level"] = "Choose the Lowest that Drop a Echo"
        configDescription["Combat Wait Time"] = "Wait time before each combat (seconds), overrides Boss profile if set"
        configDescription["Use Liberation"] = "Do not use Liberation to Save Time"
        configDescription["Switch to Healer before and after Combat"] = "Better Chance to Keep Character Alive"
        configDescription["Which Weekly Boss to Teleport"] = "From Top to Bottom, Starting with 1"
        configDescription["Which Boss Challenge to Teleport"] = "From Top to Bottom, Starting with 1"
        configDescription["Which Special Nightmare to Teleport"] = "From Top to Bottom, Starting with 1"
        configType["Teleport to Boss"] = ConfigType(
            "drop_down", listOf("No", "Weekly Challenge", "Boss Challenge", "Special Nightmare"),
            subConfigs = mapOf(
                "Weekly Challenge" to listOf("Which Weekly Boss to Teleport", "Boss Level"),
                "Boss Challenge" to listOf("Which Boss Challenge to Teleport", "Boss Level"),
                "Special Nightmare" to listOf("Which Special Nightmare to Teleport", "Boss Level"),
            ),
        )
        configType["Boss Level"] = ConfigType("drop_down", listOf("50", "60", "70", "80", "90"))
        configType["Echo Pickup Method"] = ConfigType("drop_down", findEchoMethod)
        configType["Boss"] = ConfigType("drop_down", bossList)
        combatEndCondition = { findEchos() }
        addExitAfterConfig()
    }

    override fun onCombatCheck(): Boolean {
        if (!_inRealm) incrDrop(pickF(handleClaim = true))
        inRealmCheck(20.0)
        return true
    }

    override fun unbuffedNonMainTarget(currentChar: BaseChar, candidates: List<BaseChar>): BaseChar? {
        // Echo farming focuses on the main DPS: a healer without intro does not switch to another unbuffed healer.
        val c = if (currentChar.isHealer) candidates.filter { !it.isHealer } else candidates
        return super.unbuffedNonMainTarget(currentChar, c)
    }

    override fun reviveAction(): Boolean {
        if (_inRealm) {
            // In a realm only a teleport gets back to the boss: leave to heal first, do_run teleports again.
            if (!teleportToBossEnabled()) return false
            return super.reviveAction()
        }
        try {
            closeRevivePopup()
            teleportToHeal()
            runUntil({ false }, "s", 1.0, running = true)
            teleportToNearestBoss()
            sleep(0.5)
            runUntil({ inCombat() || findTreasureIcon() != null }, "w", timeOut = 12.0, running = true, target = true)
            executeTreasureHunt()
        } catch (e: TaskDisabledException) {
            throw e
        } catch (error: Exception) {
            error.rethrowIfControl()
            logger.error("Open-world boss recovery failed", error)
            return false
        }
        isRevived = true
        return true
    }

    override fun run(): Any? = run(3)

    fun run(retries: Int): Any? {
        // When DailyTask starts this through run_task_by_class the executor does not set start_time, so the echo
        // rate would count from 1970; retries after a claim/monthly card popup keep the existing clock.
        if (!truthy(infoGet("Echo Count"))) startTime = System.currentTimeMillis()
        startOneTimeTask()
        useLiberation = config.getBool("Use Liberation")
        try {
            return doRun()
        } catch (e: TaskDisabledException) {
            // Python: pass
        } catch (e: RealmRestartError) {
            throw e
        } catch (e: TargetAheadOfStoryException) {
            throw e // phone: the boss is ahead of the story, retrying shows the same dialog
        } catch (e: Exception) {
            e.rethrowIfControl()
            logger.error("farm 4c error, try handle monthly card", e)
            // Bounded: an unknown two-button dialog is closed like a claim popup, re-entering shows it again (#1649).
            // Python also tries handle_cloud_disconnect() (cloud game only, dropped in the base port).
            if (retries > 0 && (handleClaimButton() || handleMonthlyCard())) run(retries - 1)
            else throw e
        }
        return null
    }

    fun doRun(maxRecoveryRetries: Int = 3) {
        var count = 0
        var recoveryRetries = 0
        realmEntryAtHealPoint = false
        _inRealm = inRealm()
        manageBossParameters()
        logInfo(tr("in_realm: {_in_realm}").pyFormat("_in_realm" to pyBool(_inRealm)))
        _farmStartTime = timeNow()
        _hasTreasure = false
        isRevived = false
        initParameters()
        if (teleportToBossEnabled()) teleportToConfiguredBossAndPrepare()
        while (count < config.getInt("Repeat Farm Count")) {
            val roundStartCount = count
            try {
                inRealmCheck(60.0)
                logDebug("start farming $count ${pyBool(_inRealm)}")
                if (!isRevived) manageBossInteractions() else isRevived = false
                val enteredBossRealm = _justEnteredBossRealm
                if (_justEnteredBossRealm) {
                    _justEnteredBossRealm = false
                } else if (!inCombat()) {
                    if (_inRealm && !inWorld()) {
                        restartInRealm()
                    } else {
                        if (_hasTreasure) {
                            waitUntil(
                                { findTreasureIcon() != null || inCombat(target = true) || findFWithText() != null },
                                timeOut = 5.0, raiseIfNotFound = false
                            )
                        }
                        if (!inCombat()) {
                            logInfo(tr("not in combat try click restart"))
                            if (walkToTreasureAndRestart()) handleBossRestartAfterTreasure()
                            else scrollAndClickButtons()
                        }
                    }
                }

                count += 1
                logInfo(tr("start wait in combat"))
                if (!_inRealm && !_hasTreasure && !inCombat()) {
                    goToBossMinimap()
                    executeTreasureHunt()
                }

                sleep(combatWaitTime)
                logInfo(tr("combat_wait_time: {combat_wait_time}").pyFormat("combat_wait_time" to formatG(combatWaitTime)))
                checkBossName()

                fightRound(enteredBossRealm)

                val dropped: Boolean
                if (pickEcho()) {
                    logger.info("farm echo on the face")
                    dropped = true
                } else {
                    middleClick(afterSleep = 0.2)
                    val method = config.getString("Echo Pickup Method")
                    if (method == "Yolo") {
                        dropped = yoloFindEcho(turn = _inRealm, useColor = false, timeOut = yoloTimeOut, threshold = yoloThreshold).first
                        logger.info("farm echo yolo find $dropped")
                    } else if (method == "Run in Circle") {
                        dropped = runInCircleToFindEcho(circleCount = 2) == true
                        logger.info("farm echo walk_circle_find_echo $dropped")
                    } else {
                        dropped = walkFindEcho()
                        logger.info("farm echo walk_find_echo $dropped")
                    }
                }
                incrDrop(dropped)
                if (!bypassEndWait) {
                    if (dropped && !_hasTreasure) waitUntil({ inCombat() }, raiseIfNotFound = false, timeOut = 5.0)
                    else waitUntil({ inCombat() }, raiseIfNotFound = false, timeOut = 1.0)
                }
            } catch (e: CharRevivedException) {
                if (!isRevived && !teleportToBossEnabled()) throw e
                recoveryRetries += 1
                if (recoveryRetries >= maxRecoveryRetries) {
                    logInfo(
                        tr("farm 4c: exceeded recovery retries ({max_recovery_retries}), stop farming")
                            .pyFormat("max_recovery_retries" to maxRecoveryRetries),
                        notify = true
                    )
                    return
                }
                count = roundStartCount // the round with the death does not count
                if (isRevived) continue
                logInfo(tr("farm 4c: death recovered, teleport to boss again"))
                realmEntryAtHealPoint = true // on the beacon after recovery; reset when entering a realm from the world
                teleportToConfiguredBossAndPrepare()
                continue
            } catch (e: TaskDisabledException) {
                throw e
            } catch (e: CharDeadException) {
                throw e
            } catch (e: RealmRestartError) {
                throw e
            } catch (e: Exception) {
                e.rethrowIfControl()
                if (shouldReteleportAfterFarmException()) {
                    logError(tr("Farm failed after walking into boss combat, teleporting again"), e)
                    isRevived = false
                    teleportToConfiguredBossAndPrepare()
                    continue
                }
                throw e
            }
        }
    }

    /** Returns null, the Rechallenge button Box, "world" or "realm". */
    fun realmRestartState(allowRealm: Boolean = true): Any? {
        if (ocr(0.25, 0.48, 0.75, 0.63, match = Regex("重新[连連]接|reconnecting|network error", RegexOption.IGNORE_CASE)).isNotEmpty()) {
            return null
        }
        if (findOne("claim_cancel_button_hcenter_vcenter") != null) {
            // The same button edge also appears in unrelated two-button dialogs.
            val buttons = ocr(0.22, 0.56, 0.45, 0.70, match = RECHALLENGE_TEXT)
            return if (buttons.size == 1) buttons[0] else null
        }
        if (inWorld()) return "world"
        if (allowRealm && inRealm() && inTeam().inTeam) return "realm"
        return null
    }

    fun restartInRealm() {
        var state = waitUntil({ realmRestartState() }, timeOut = 30.0)
        for (i in 0 until 2) {
            if (state != "realm") break
            sendKey("esc", afterSleep = 0.5) // in a realm: the leave dialog (BaseWWTask.sendKey taps the leave icon)
            state = waitUntil({ realmRestartState(allowRealm = false) }, timeOut = 10.0)
            if (!truthy(state)) {
                // Recheck a fresh frame after a missed prompt or reconnect.
                state = waitUntil({ realmRestartState() }, timeOut = 30.0)
            }
        }
        if (!truthy(state) || state == "world" || state == "realm") {
            throw RealmRestartError(tr("Could not verify the Rechallenge button. Stopped."))
        }
        click(state as Box, afterSleep = 1.0)
        try {
            waitInTeamAndWorld(timeOut = 120.0)
        } catch (exc: WaitFailedException) {
            throw RealmRestartError(tr("Rechallenge did not finish loading. Stopped."), exc)
        }
    }

    fun executeTreasureHunt() {
        if (!inCombat() && findTreasureIcon() != null && walkToTreasureAndRestart()) handleBossRestartAfterTreasure()
    }

    fun inRealmCheck(timeThreshold: Double) {
        if (!_inRealm && timeNow() - _farmStartTime < timeThreshold) {
            _inRealm = inRealm()
            if (_inRealm) {
                initParameters()
                logInfo(tr("in_realm: {_in_realm}").pyFormat("_in_realm" to pyBool(_inRealm)))
            }
        }
    }

    fun teleportToBossEnabled(): Boolean = config.getString("Teleport to Boss") != "No"

    fun shouldReteleportAfterFarmException(): Boolean = teleportToBossEnabled() && _teleportWalkResult == "combat"

    fun teleportToConfiguredBossAndPrepare() {
        _teleportWalkResult = null
        val walkResult: String
        try {
            val isTeam = teleportToConfiguredBoss()
            if (isTeam) {
                walkResult = "realm"
                _justEnteredBossRealm = true
            } else {
                walkResult = walkAfterBossTeleport()
            }
        } catch (e: TargetAheadOfStoryException) {
            throw e
        } catch (e: Exception) {
            e.rethrowIfControl()
            throw IllegalStateException(tr("Teleport to boss failed"), e)
        }

        _teleportWalkResult = walkResult
        _hasTreasure = false
        if (walkResult == "combat") {
            _inRealm = false
            treatAsNotInRealm = true
        } else if (walkResult == "realm") {
            _inRealm = true
            treatAsNotInRealm = false
        } else {
            throw IllegalStateException(tr("Teleport to boss failed"))
        }
        initParameters()
        logInfo(tr("teleport_to_boss prepared as {walk_result}").pyFormat("walk_result" to walkResult))
    }

    fun teleportToConfiguredBoss(): Boolean {
        val teleportToBoss = config.getString("Teleport to Boss")
        ensureMain(timeOut = 180.0)
        var structure: List<Int>? = null
        val feature: String
        val serialNumber: Int
        val totalNumber: Int
        when (teleportToBoss) {
            "Weekly Challenge" -> {
                feature = "zhange"
                serialNumber = config.getInt("Which Weekly Boss to Teleport")
                totalNumber = totalWeeklyNumber
            }
            "Boss Challenge" -> {
                feature = "qiangdi"
                serialNumber = config.getInt("Which Boss Challenge to Teleport")
                totalNumber = totalBossNumber
            }
            "Special Nightmare" -> {
                feature = "mengyan"
                serialNumber = config.getInt("Which Special Nightmare to Teleport")
                structure = nightmareStructure
                totalNumber = structure.sum()
            }
            else -> throw IllegalStateException(
                tr("Unknown Teleport to Boss config: {teleport_to_boss}").pyFormat("teleport_to_boss" to teleportToBoss)
            )
        }

        infoSet("Teleport to Boss", "$teleportToBoss ${serialNumber - 1}")
        openF2Book("gray_book_boss")
        openBossBook(feature)
        // special nightmares are listed after the nightmare nests
        val bookSerial = if (!structure.isNullOrEmpty()) serialNumber + structure.dropLast(1).sum() else serialNumber
        val isTeam = clickOnBookTarget(bookSerial, totalNumber, structure)
        if (isTeam) {
            if (teleportToBoss == "Weekly Challenge") {
                clickConfiguredBossLevel()
                clickSoloChallenge()
            }
            clickTeamChallenge()
        } else {
            realmEntryAtHealPoint = false // teleported next to the boss and walked in: leaving does not return to a beacon
            waitClickTravel()
        }
        waitInTeamAndWorld(timeOut = 120.0)
        sleep(2.0)
        return isTeam
    }

    /**
     * The round's fight (upstream: `combat_once(wait_combat_time=5, raise_if_not_found=False)`). Phone, first fight after
     * entering a boss arena: some bosses (Thundering Mephis) idle there until locked on or approached, so the 5 s wait
     * ended the round without a fight and the echo search took the idle boss for an echo. Wait longer and tap lock-on
     * meanwhile (waitCombat's target mode).
     */
    open fun fightRound(enteredBossRealm: Boolean) {
        if (enteredBossRealm && executor.interaction is MobileInteraction) {
            combatOnce(waitCombatTime = REALM_START_WAIT, raiseIfNotFound = false, target = true)
        } else {
            combatOnce(waitCombatTime = 5.0, raiseIfNotFound = false)
        }
    }

    fun walkAfterBossTeleport(): String {
        logInfo(tr("walk after boss teleport until combat or F"))
        val result = walkUntilFOrCombat(timeOut = 20.0)
        if (result == "combat") return "combat"
        if (result == "f") {
            enterConfiguredBossRealmFromF()
            return "realm"
        }
        throw IllegalStateException(tr("Teleport to boss failed"))
    }

    fun walkUntilFOrCombat(direction: String = "w", timeOut: Double = 20.0): String {
        if (waitUntil({ inCombat(target = true) || inCombat() || findFWithText() != null }, timeOut = 1.5, raiseIfNotFound = false) == true) {
            if (inCombat(target = true) || inCombat()) return "combat"
            return "f"
        }

        middleClick(afterSleep = 0.2)
        sendKeyDown(direction)
        sleep(0.1)
        mouseDown(key = "right")
        val start = timeNow()
        try {
            while (timeNow() - start < timeOut) {
                if (inCombat(target = true) || inCombat()) return "combat"
                if (findFWithText() != null) return "f"
                middleClick(interval = 0.5)
                sleep(0.02)
            }
        } finally {
            sendKeyUp(direction)
            sleep(0.1)
            mouseUp(key = "right")
        }
        throw IllegalStateException(tr("Teleport to boss failed: can not walk to combat or F"))
    }

    fun enterConfiguredBossRealmFromF() {
        if (waitUntil({ findFWithText() }, timeOut = 2.0, raiseIfNotFound = false) == null) {
            throw IllegalStateException(tr("Teleport to boss failed: can not find F before entering realm"))
        }
        sendKey("f", afterSleep = 3.0)
        clickConfiguredBossLevel()
        sleep(1.0)
        clickSoloChallenge()
        click(0.908, 0.919, afterSleep = 5.0)
        waitInTeamAndWorld(timeOut = 120.0)
        _inRealm = true
        treatAsNotInRealm = false
        _hasTreasure = false
        _justEnteredBossRealm = true
        initParameters()
    }

    fun clickConfiguredBossLevel() {
        val bossLevel = config.getString("Boss Level")
        val levelBoxes = waitOcr(
            0.030, 0.113, 0.323, 0.660, match = Regex(Regex.escape(bossLevel)), raiseIfNotFound = true,
            timeOut = 10.0, settleTime = 1.0
        )
        val levelBox = levelBoxes?.firstOrNull()
            ?: throw IllegalStateException(tr("Can not find boss level {boss_level}").pyFormat("boss_level" to bossLevel))
        clickBox(levelBox)
    }

    fun clickSoloChallenge() {
        click(0.880, 0.911, afterSleep = 2.0)
        // Without enough waveplates (incl. backup) the game asks "rewards unavailable, continue?" before the team
        // screen; tick "do not remind this login" and confirm (echo farming needs no rewards). The dialog shows
        // right after the click, otherwise this waits 1 extra second.
        waitClickSkipDialogConfirm(timeOut = 1.0)
    }

    fun handleBossRestartAfterTreasure() {
        _hasTreasure = true
        logInfo(tr("_has_treasure = True"))
        if (teleportToBossEnabled() && _inRealm) enterConfiguredBossRealmFromF()
        else scrollAndClickButtons()
    }

    fun manageBossParameters() {
        val boss = config.getString("Boss")
        val configured = config.getDouble("Combat Wait Time")
        // Python `boss in ('X')` is a substring test on the string 'X' (no tuple); kept as is.
        combatWaitTime = if (boss in listOf("Sentry Construct", "Lioness of Glory", "Fallacy of No Return")) {
            if (configured != 0.0) configured else 5.0
        } else if ("Hyvatia".contains(boss)) {
            if (configured != 0.0) configured else 7.0
        } else {
            configured
        }
        if ("Lady of the Sea".contains(boss)) {
            logDebug("manage_boss_parameters Lady of the Sea")
            _inRealm = true
        }
        bypassEndWait = boss in listOf("Fenrico", "Fallacy of No Return", "Lady of the Sea", "Nameless Explorer")
        treatAsNotInRealm = "Nightmare: Hecate".contains(boss)
        logInfo(
            tr("profile: {boss} {settings}").pyFormat(
                "boss" to boss,
                "settings" to "{'combat_wait_time': ${formatG(combatWaitTime)}, 'bypass_end_wait': ${pyBool(bypassEndWait)}, " +
                    "'treat_as_not_in_realm': ${pyBool(treatAsNotInRealm)}}"
            )
        )
    }

    fun manageBossInteractions() {
        if (inCombat()) return
        val boss = config.getString("Boss")
        if (boss != "Other") {
            if ("Lorelei".contains(boss)) {
                val nightElapsed = timeNow() - lastNightChange
                logInfo(tr("Night elapsed: {night_elapsed:.1f}s").replace("{night_elapsed:.1f}", "%.1f".format(nightElapsed)))
                if (nightElapsed > 660) {
                    changeTimeToNight()
                    lastNightChange = timeNow()
                }
            }
            if ("Fallacy of No Return".contains(boss)) {
                if (findFWithText() == null) {
                    teleportToNearestBoss()
                    sendKey("d", downTime = 0.25, afterSleep = 0.5)
                    sendKey("w", afterSleep = 0.5)
                }
                if (walkUntilF(timeOut = 20.0, checkCombat = true, running = true)) scrollAndClickButtons()
                waitUntil({ inCombat() }, raiseIfNotFound = false, timeOut = 300.0)
            }
            if ("Fenrico".contains(boss) && !_inRealm) {
                while (findFWithText() != null) {
                    sleep(1.0)
                    incrDrop(pickEcho())
                }
                try {
                    teleportToNearestBoss()
                    sleep(2.0)
                } catch (e: Exception) {
                    e.rethrowIfControl()
                    logInfo(tr("Fenrico teleport_to_nearest_boss failed"))
                    ensureMain()
                }
                runUntil({ findTreasureIcon() != null || inCombat() || findFWithText() != null }, "w", timeOut = 5.0, target = true)
                executeTreasureHunt()
                waitUntil({ inCombat() }, raiseIfNotFound = false, timeOut = 300.0)
            }
            if ("Lady of the Sea".contains(boss)) {
                logDebug("manage_boss_interactions Lady of the Sea")
                _inRealm = true
                if (!inWorld()) {
                    logDebug("manage_boss_interactions Lady of the Sea not self.in_world()")
                    sendKey("esc", afterSleep = 0.5) // in a realm: the leave dialog (BaseWWTask.sendKey taps the leave icon)
                    waitClickFeature(
                        listOf("confirm_btn_hcenter_vcenter", "confirm_btn_highlight_hcenter_vcenter"),
                        relativeX = -1.0, raiseIfNotFound = true,
                        postAction = { sendKey("esc", afterSleep = 1.0) }, // in a realm: the leave dialog
                        settleTime = 1.0
                    )
                    sleep(2.0)
                    waitInTeamAndWorld(timeOut = 120.0)
                    sleep(2.0)
                }
                if (inWorld()) {
                    logDebug("manage_boss_interactions Lady of the Sea self.in_world()")
                    pickF()
                    sleep(2.0)
                    waitInTeamAndWorld(timeOut = 120.0)
                    sleep(2.0)
                    waitUntil({ inCombat() }, raiseIfNotFound = false, timeOut = 10.0)
                }
            }
            if (boss == "Nameless Explorer") {
                // The Nameless Explorer is passive: after a rechallenge it must be approached to start combat.
                _handleUnnamedExplorer()
            }
            if (boss !in bossList) logger.warning("unknown boss profile $boss, run as Other")
        }
    }

    /**
     * MOBILE-HUD: reads the PC quest tracker (left, relative box 0,0.22-0.30,0.32) and the boss name bar (top centre)
     * of the world HUD; these relative boxes are not remapped centrally.
     */
    fun _explorerState(afterRestart: Boolean = false): String? {
        if (inCombat()) return "combat"
        if (!inTeam().inTeam) return null
        // The reward objective can remain visible after the F prompt disappears.
        if (findTreasureIcon() != null || ocr(
                0.0, 0.22, 0.30, 0.32, match = Regex("领取奖励|領取獎勵|Claim Rewards?", RegexOption.IGNORE_CASE)
            ).isNotEmpty()
        ) return if (afterRestart) null else "reward"
        if (isBoss() != null || ocr(
                0.28, 0.0, 0.72, 0.085,
                match = Regex("无铭探索者|無銘探索者|Nameless Explorer|名もない探索者|이름없는 탐색자", RegexOption.IGNORE_CASE)
            ).isNotEmpty()
        ) return "spawn"
        return null
    }

    fun _handleUnnamedExplorer() {
        // The same profile also has an overworld encounter. Keep its map navigation separate from the F2 arena,
        // including during loading.
        if (!_inRealm && inWorld()) {
            _approachOverworldExplorer()
            return
        }
        // Reaching a chest or pressing F does not restart the F2 challenge.
        var state = _explorerState() ?: waitUntil({ _explorerState() }, timeOut = 15.0)
        if (state == "reward") {
            restartInRealm()
            state = waitUntil({ _explorerState(afterRestart = true) }, timeOut = 30.0)
        }
        if (state == "combat") return
        // This boss can stay passive until approached. Never navigate the overworld map from the arena, even if
        // the approach fails.
        if (state != "spawn" || !truthy(runUntil({ inCombat() }, "w", timeOut = 8.0, running = true, target = true))) {
            throw RealmRestartError(tr("boss not found"))
        }
    }

    fun _approachOverworldExplorer() {
        // try to walk to the treasure icon and click rechallenge
        if (findTreasureIcon() != null || findFWithText() != null) {
            if (walkToTreasureAndRestart()) _hasTreasure = true
            scrollAndClickButtons()
        }
        // wait 1 s after the rechallenge for the scene to load
        sleep(1.0)
        if (!inCombat()) {
            if (!_hasTreasure) {
                teleportToNearestBoss()
                runUntil({ inCombat() || findTreasureIcon() != null }, "w", timeOut = 12.0, running = true, target = true)
            } else {
                // After a rechallenge the boss respawns some distance ahead: run forward to trigger combat.
                runUntil({ inCombat() }, "w", timeOut = 8.0, running = true, target = true)
                if (!inCombat()) {
                    // still no combat: fall back to minimap navigation
                    goToBossMinimap(timeOut = 10.0)
                }
            }
            executeTreasureHunt()
        }
        // wait for combat; the Nameless Explorer can take longer
        waitUntil({ inCombat() }, raiseIfNotFound = false, timeOut = 10.0)
    }

    fun initParameters() {
        targetEnemyTimeOut = if (_inRealm) 3.0 else 1.2
        switchCharTimeOut = if (_inRealm) 5.0 else 3.0
        yoloThreshold = if (_inRealm) 0.25 else 0.65
        yoloTimeOut = if (_inRealm) 12.0 else 4.0
    }

    /** MOBILE-HUD (minimap navigation via BaseWWTask.getMiniMapTurnAngle / navigateBasedOnAngle). */
    fun goToBossMinimap(threshold: Double = 0.5, timeOut: Double = 15.0) {
        val startTime = timeNow()
        var currentDirection: String? = null
        var currentAdjust: String? = null
        centerCamera()
        while (timeNow() - startTime < timeOut) {
            sleep(0.01)
            if (inCombat(target = true)) break
            val angle = getMiniMapTurnAngle("boss_check_mark_minimap", threshold = threshold, xOffset = -1.0, yOffset = 1.0) ?: 0.0
            val step = navigateBasedOnAngle(angle, currentDirection, currentAdjust)
            currentDirection = step.direction
            currentAdjust = step.adjust
            if (step.shouldContinue) continue
        }

        stopMovement(currentDirection)
        if (!inCombat(target = true)) {
            teleportToNearestBoss()
            sleep(0.5)
            runUntil({ inCombat() || findTreasureIcon() != null }, "w", timeOut = 12.0, running = true, target = true)
        }
    }

    fun findBossCheckMark(): Box {
        var box = findBestMatchInBox(boxOfScreen(0.3, 0.3, 0.7, 0.7), listOf("boss_check_mark"), threshold = 0.8)
        if (box == null) {
            val bossTemplate = getFeatureByName("boss_no_check_mark")
                ?: throw IllegalStateException("No feature boss_no_check_mark")
            val originalMat = bossTemplate.mat
            val h = originalMat.rows()
            val w = originalMat.cols()
            val center = Point((w / 2).toDouble(), (h / 2).toDouble())
            val targets = ArrayList<Box>()
            for (angle in 0 until 270 step 90) {
                // Rotate the template image
                val rotationMatrix = Imgproc.getRotationMatrix2D(center, -angle.toDouble(), 1.0)
                val template = Mat()
                Imgproc.warpAffine(originalMat, template, rotationMatrix, Size(w.toDouble(), h.toDouble()))
                val boxes = findFeature(box = boxOfScreen(0.3, 0.3, 0.7, 0.7), template = template, threshold = 0.7)
                targets.addAll(boxes)
                box = targets.maxByOrNull { it.confidence }
            }
            if (box == null) throw IllegalStateException(tr("boss not found"))
        }
        return box
    }

    fun teleportToNearestBoss() {
        val aim = aimBoss
        if (aim != null) {
            logInfo(tr("teleport_to_nearest_boss {aim_boss}").pyFormat("aim_boss" to aim))
            ensureMain(timeOut = 180.0)
            openF2Book("gray_book_all_monsters")
            click(0.13, 0.14, afterSleep = 0.5)
            inputText(aim)
            click(0.39, 0.13, afterSleep = 0.5)
            click(0.13, 0.24, afterSleep = 0.5)
            click(0.89, 0.92, afterSleep = 1.0)
            click(0.89, 0.92)
            waitInTeamAndWorld(timeOut = 30.0, raiseIfNotFound = false)
            return
        }
        sendKey("m", afterSleep = 2.0)

        val boss = config.getString("Boss")
        if (boss == "Nameless Explorer") {
            click(0.06, 0.50, afterSleep = 0.5) // the Nameless Explorer icon is on the upper map layer
        }

        val box = findBossCheckMark()

        logInfo(tr("teleport_to_nearest_boss {box}").pyFormat("box" to box))
        clickBox(box)
        waitClickTravel()
        waitInTeamAndWorld(timeOut = 30.0)
    }

    fun clickBossOctagon() {
        val f = frame ?: throw IllegalStateException(tr("Can not find the boss octagon on map"))
        // 1. read the image
        val img = ImageUtil.crop(f, boxOfScreen(0.3, 0.3, 0.7, 0.7))

        // 2. extract the white border
        val mask = Mat()
        Core.inRange(img, whiteColor.lower, whiteColor.upper, mask)
        val closed = Mat()
        Imgproc.morphologyEx(mask, closed, Imgproc.MORPH_CLOSE, Mat.ones(3, 3, CvType.CV_8U))

        // contours
        val contours = ArrayList<MatOfPoint>()
        Imgproc.findContours(closed, contours, Mat(), Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)

        // 3. the ideal trapezoid contour (shape comparison)
        val h = f.rows()
        val w = f.cols()
        val scaleX = w / 2560.0
        val scaleY = h / 1440.0
        val trapezoid = listOf(35 to 0, 0 to 35, 92 to 36, 56 to 0)
        val trapezoidScaled = trapezoid.map { (x, y) -> (x * scaleX).toInt() to (y * scaleY).toInt() }
        val trapezoidArea = Imgproc.contourArea(MatOfPoint(*trapezoidScaled.map { Point(it.first.toDouble(), it.second.toDouble()) }.toTypedArray()))

        var bestMatch: MatOfPoint? = null
        var bestRatio = 0.0
        for (cnt0 in contours) {
            val hullIdx = MatOfInt()
            Imgproc.convexHull(cnt0, hullIdx)
            val pts = cnt0.toArray()
            val cnt = MatOfPoint(*hullIdx.toArray().map { pts[it] }.toTypedArray())
            val rect = Imgproc.boundingRect(cnt)
            val cntF = MatOfPoint2f(*cnt.toArray())
            for (dx in -10..10 step 2) {
                for (dy in -10..10 step 2) {
                    val shifted = MatOfPoint2f(*trapezoidScaled.map {
                        Point((it.first + rect.x + dx).toDouble(), (it.second + rect.y + dy).toDouble())
                    }.toTypedArray())
                    val areaI = Imgproc.intersectConvexConvex(cntF, shifted, Mat(), true).toDouble()
                    val ratio = areaI / trapezoidArea
                    if (ratio > bestRatio) {
                        bestRatio = ratio
                        bestMatch = cnt
                    }
                }
            }
        }

        // click the contour centre
        val best = bestMatch ?: throw IllegalStateException(tr("Can not find the boss octagon on map"))
        val x0 = widthOfScreen(0.3)
        val y0 = heightOfScreen(0.3)
        val r = Imgproc.boundingRect(best)
        val cx = x0 + r.x + r.width / 2
        val cy = y0 + r.y + r.height / 2
        click(cx.toDouble(), cy.toDouble(), afterSleep = 1.0)
    }

    /** Teleport to the octagon boss icon. */
    fun teleportToOctagonBoss() {
        logInfo(tr("click m to open the map"))
        sendKey("m", afterSleep = 2.0)

        clickBossOctagon()
        var travel = waitFeature("gray_teleport", raiseIfNotFound = true, timeOut = 3.0)
        if (travel == null) {
            val popUp = findFeature("map_way_point", box = "map_way_point_pop_up_box")
            if (popUp.isNotEmpty()) {
                click(popUp, afterSleep = 1.0)
                travel = waitFeature("gray_teleport", raiseIfNotFound = true, timeOut = 3.0)
            }
        }
        if (travel == null) throw IllegalStateException(tr("Can not find the travel button"))
        clickBox(travel, relativeX = 1.5)
        waitInTeamAndWorld(timeOut = 20.0)
        sleep(2.0)
    }

    fun scrollAndClickButtons() {
        sleep(0.2)
        val start = timeNow()
        if (_hasTreasure && findFWithText() == null) {
            scrollRelative(0.5, 0.5, 1)
            sleep(0.2)
        }
        while (findFWithText() != null && !inCombat() && timeNow() - start < 5) {
            logInfo(tr("scroll_and_click_buttons"))
            scrollRelative(0.5, 0.5, 1)
            sleep(0.2)
            sendKey("f")
            if (handleClaimButton()) _hasTreasure = true
        }
    }

    /** Python returns True or None. */
    fun walkToTreasureAndRestart(): Boolean {
        if (findTreasureIcon() != null) {
            walkToBox({ findTreasureIcon() }, endCondition = { findFWithText() }, yOffset = 0.1)
            return true
        }
        return false
    }

    fun chooseLevel(start: Int) {
        val y = 0.17
        val x = 0.15
        val distance = 0.08

        logger.info("choose level $start")
        clickRelative(x, y + (start - 1) * distance)
        sleep(0.5)

        waitClickFeature("gray_button_challenge", raiseIfNotFound = true, clickAfterDelay = 0.5)
        waitClickFeature(
            "gray_confirm_exit_button", relativeX = -1.0, raiseIfNotFound = false, timeOut = 3.0,
            clickAfterDelay = 0.5, threshold = 0.8
        )
        waitClickFeature("gray_start_battle", relativeX = -1.0, raiseIfNotFound = true, clickAfterDelay = 0.5, threshold = 0.8)
    }

    /** MOBILE-HUD: boss name OCR at the top centre of the world HUD (zh_CN only, returns early otherwise). */
    fun checkBossName() {
        if (gameLang != "zh_CN") return
        val texts = ocr(
            box = boxOfScreen(1269.0 / 3840, 10.0 / 2160, 2533.0 / 3840, 140.0 / 2160, hcenter = true),
            targetHeight = 540, name = "boss_lv_text"
        )
        for ((key, value) in bossDict) {
            val s = value["name"] as String
            val fpsText = findBoxesByName(texts, Regex(s, RegexOption.IGNORE_CASE))
            if (fpsText.isNotEmpty()) {
                aimBoss = key
                break
            }
        }
        if (aimBoss != null) logger.info("combat with $aimBoss")
        else logger.info("boss_string is ${findBoxesByName(texts, listOf(Regex("(?i)^L[Vv].*")))}")
    }
}

/** Python str(bool). */
internal fun pyBool(b: Boolean) = if (b) "True" else "False"
