package com.okww.engine.ww.task

import com.okww.engine.core.Box
import com.okww.engine.task.Config
import com.okww.engine.task.WaitFailedException
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.combat.CharRevivedException

/** Port of src/task/TacetTask.py. */
open class TacetTask : BaseCombatTask(), WWOneTimeTask {
    override val description = "Farms the selected Tacet Suppression, until no stamina. Must be able to teleport (F2)."
    override val name = "🌊 Tacet Suppression"
    override val icon: String? = "tacet"
    override val groupName: String? = "Daily Activities"
    override val supportScheduleTask = true
    val structure = listOf(4, 5, 5, 7)
    val totalNumber = structure.sum()
    /** starts with 0; unused in Python as well */
    val doorWalkMethod: Map<Int, List<Pair<String, Double>>> = mapOf(
        0 to listOf(), 1 to listOf(), 2 to listOf(), 3 to listOf(), 4 to listOf(), 5 to listOf(), 6 to listOf(),
        7 to listOf(), 8 to listOf(),
        9 to listOf("a" to 0.3),
        10 to listOf("d" to 0.6),
        11 to listOf("a" to 1.5, "w" to 3.0, "a" to 2.5),
    )
    val staminaOnce = 60

    init {
        defaultConfig["Which Tacet Suppression to Farm"] = 1 // starts with 1
        targetEnemyTimeOut = 10.0
        configDescription["Which Tacet Suppression to Farm"] = "The Tacet Suppression number in the F2 list."
    }

    override fun run(): Any? {
        startOneTimeTask()
        ensureMain(timeOut = 180.0)
        waitInTeamAndWorld(esc = true)
        farmTacet()
        return null
    }

    /**
     * Farm Tacet Suppression until stamina runs out.
     *
     * [openEntry]/[enterTacet] let other tasks reuse this loop from another page: openEntry() must show the
     * stamina bar, enterTacet() must open the team screen. Both default to the F2 Tacet list selected by config.
     */
    fun farmTacet(
        daily: Boolean = false, usedStamina: Int = 0, config: Config? = null, maxRecoveryRetries: Int = 3,
        openEntry: (() -> Unit)? = null, enterTacet: (() -> Unit)? = null,
    ): Int {
        val cfg = config ?: this.config
        var mustUse = if (daily) 180 - usedStamina else 0
        var staminaSpent = 0
        infoIncr("used stamina", 0)
        var recoveryRetries = 0
        realmEntryAtHealPoint = false
        while (true) {
            sleep(1.0)
            var stamina: Stamina
            if (openEntry == null) {
                openF2Book("gray_book_boss")
                stamina = getStamina()
                if (stamina.current == -1) {
                    clickRelative(0.04, 0.4, afterSleep = 1.0)
                    stamina = getStamina()
                }
            } else {
                openEntry()
                stamina = getStamina()
            }
            if (stamina.total < staminaOnce) {
                notEnoughStamina()
                return staminaSpent
            }

            if (enterTacet == null) {
                openBossBook("wuyin")
                val index = cfg.getInt("Which Tacet Suppression to Farm") - 1
                teleportToTacet(index)
            } else {
                enterTacet()
            }
            clickTeamChallenge()
            while (true) {
                waitInTeamAndWorld(timeOut = 120.0)
                try {
                    clearTacetAndReachReward()
                } catch (e: CharRevivedException) {
                    recoveryRetries += 1
                    if (recoveryRetries >= maxRecoveryRetries) {
                        logInfo(
                            tr("farm_tacet: exceeded recovery retries ({max_recovery_retries}), stop farming")
                                .pyFormat("max_recovery_retries" to maxRecoveryRetries),
                            notify = true
                        )
                        return staminaSpent
                    }
                    logInfo(tr("farm_tacet: death recovered, re-enter from F2 book"))
                    realmEntryAtHealPoint = true // standing on the beacon after recovery, enter from F2 directly
                    break
                }
                pickF(handleClaim = false)
                sleep(2.0)
                if (hasClaimStamina() == null) {
                    escCancel()
                    logInfo(tr("is not claim treasure, restart challenge"))
                    continue
                }
                val (canContinue, used) = useStamina(once = staminaOnce, mustUse0 = mustUse)
                staminaSpent += used
                infoIncr("used stamina", used)
                sleep(4.0)
                if (!canContinue) {
                    clickRelative(0.365, 0.853, hcenter = true)
                    waitInTeamAndWorld(timeOut = 120.0)
                    return staminaSpent
                }
                rechallengeTacet()
                mustUse -= used
            }
        }
    }

    fun clearTacetAndReachReward() {
        combatOnce(target = true)
        try {
            walkToTreasure()
        } catch (e: WaitFailedException) {
            if (!inRealm() || !waitCombat(target = true, timeOut = 5.0, raiseIfNotFound = false)) throw e
            logger.info("Tacet reward is unavailable and combat is still active. Resuming in the same arena.")
            combatOnce(target = true, waitCombatTime = 5.0)
            walkToTreasure()
        }
    }

    fun findRechallengeButton(): Box? {
        val buttons = ocr(0.54, 0.81, 0.72, 0.90, match = RECHALLENGE_TEXT)
        return buttons.firstOrNull()
    }

    fun rechallengeTacet() {
        val button = waitUntil({ findRechallengeButton() }, timeOut = 3.0, raiseIfNotFound = false)
        if (button != null) click(button, afterSleep = 0.2)
        else {
            // Keep the existing button position for game languages outside the OCR patterns.
            clickRelative(0.640, 0.851, hcenter = true, afterSleep = 0.2)
        }
        waitClickSkipDialogConfirm()
    }

    fun notEnoughStamina(back: Boolean = true) {
        logInfo(tr("used all stamina"))
        if (back) back(afterSleep = 1.0)
    }

    fun teleportToTacet(index: Int): Boolean {
        infoSet("Teleport to Tacet Suppression", index)
        if (index >= totalNumber) {
            throw IndexOutOfBoundsException(tr("Index out of range, max is {total_number}").pyFormat("total_number" to totalNumber))
        }
        val team = clickOnBookTarget(index + 1, totalNumber, structure)
        if (!team) requireDirectEntry("Tacet Suppression", index + 1)
        return team
    }
}
