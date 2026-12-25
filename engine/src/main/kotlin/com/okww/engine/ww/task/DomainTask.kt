package com.okww.engine.ww.task

import com.okww.engine.task.WaitFailedException
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.combat.NotInCombatException

/** Port of src/task/DomainTask.py: shared farming loop of the Forgery / Simulation challenges. */
open class DomainTask : BaseCombatTask(), WWOneTimeTask {
    var teleportTimeout = 100.0
    open var staminaOnce = 0

    override fun run(): Any? {
        startOneTimeTask()
        return null
    }

    /** Death recovery inside a domain: close the popup -> leave the domain -> nearest waypoint to heal. */
    override fun reviveAction(): Boolean {
        // 1. close the revive popup (button first, esc fallback; shared with BaseCombatTask)
        closeRevivePopup()

        // 2. open the leave menu
        sendKey("esc") // in a realm: the leave dialog (BaseWWTask.sendKey taps the leave icon)
        sleep(1.0)

        // 3. confirm leaving
        waitClickFeature(
            "gray_confirm_exit_button", relativeX = -1.0, raiseIfNotFound = false, timeOut = 3.0,
            clickAfterDelay = 0.5, threshold = 0.7
        )

        // 4. only continue with the F2 / teleport flow once back in the open world with the team
        if (!waitInTeamAndWorld(timeOut = maxOf(teleportTimeout, 120.0), raiseIfNotFound = false)) return false
        sleep(0.5)
        if (realmEntryAtHealPoint) {
            logger.info("revive_action: left realm at heal point, skip teleport")
            return true
        }
        reviveAtTowerAndHeal()
        return true
    }

    fun makeSureInWorld() {
        if (inRealm()) {
            sendKey("esc", afterSleep = 1.0) // in a realm: the leave dialog (BaseWWTask.sendKey taps the leave icon)
            waitClickFeature(
                "gray_confirm_exit_button", relativeX = -1.0, raiseIfNotFound = false, timeOut = 3.0,
                clickAfterDelay = 0.5, threshold = 0.7, afterSleep = 1.0
            )
            waitInTeamAndWorld(timeOut = teleportTimeout)
        } else {
            ensureMain()
        }
    }

    fun openF2BookAndGetStamina(): Stamina {
        openF2Book("gray_book_boss")
        return getStamina()
    }

    /** Re-enters from the F2 book after an interrupted run, with a limited number of retries. */
    fun farmDomainWithRecoveryLoop(mustUse0: Int, teleportIntoDomainOnce: () -> Unit, maxRecoveryRetries: Int = 3) {
        var mustUse = mustUse0
        var recoveryRetries = 0
        realmEntryAtHealPoint = false
        while (true) {
            val (current, _, total) = openF2BookAndGetStamina()
            if (total < staminaOnce || total < mustUse || (mustUse == 0 && current < staminaOnce)) {
                logInfo(tr("not enough stamina"), notify = true)
                back()
                return
            }
            teleportIntoDomainOnce()
            sleep(1.0)
            val (finished, remaining) = farmInDomain(mustUse = mustUse)
            mustUse = remaining
            if (finished) return
            recoveryRetries += 1
            if (recoveryRetries >= maxRecoveryRetries) {
                logInfo(
                    tr("farm_domain: exceeded recovery retries ({max_recovery_retries}), stop farming")
                        .pyFormat("max_recovery_retries" to maxRecoveryRetries),
                    notify = true
                )
                makeSureInWorld()
                return
            }
            if (realmEntryAtHealPoint) logInfo(tr("farm_domain: death recovered, re-enter from F2 book"))
            sleep(1.0)
        }
    }

    /**
     * Farming loop; returns (finished normally, remaining must_use). An early exit keeps the remaining stamina
     * quota for the outer recovery loop.
     */
    fun farmInDomain(mustUse: Int = 0): Pair<Boolean, Int> {
        var mustUseLeft = mustUse
        if (staminaOnce <= 0) throw IllegalStateException(tr("\"self.stamina_once\" must be override"))
        infoIncr("used stamina", 0)
        var rechallenging = false
        while (true) {
            if (!walkUntilF(timeOut = 4.0, raiseIfNotFound = !rechallenging)) return recoverDomainRechallenge(mustUseLeft)
            pickF()
            try {
                combatOnce()
                sleep(3.0)
                walkToTreasure()
                pickF(handleClaim = false)
            } catch (e: NotInCombatException) { // (NotInCombatException, CharDeadException): CharDead is a subclass
                logInfo(tr("farm_in_domain: death recovered, exiting domain"))
                makeSureInWorld()
                realmEntryAtHealPoint = true
                return false to mustUseLeft
            }
            val (canContinue, used) = useStamina(once = staminaOnce, mustUse0 = mustUseLeft)
            infoIncr("used stamina", used)
            mustUseLeft -= used
            sleep(4.0)
            if (!canContinue) {
                logInfo(tr("used all stamina"))
                break
            }
            try {
                rechallengeDomain()
            } catch (e: WaitFailedException) {
                return recoverDomainRechallenge(mustUseLeft)
            }
            rechallenging = true
        }
        click(0.42, 0.84, afterSleep = 2.0) // back to world
        makeSureInWorld()
        return true to mustUseLeft
    }

    fun rechallengeDomain() {
        val buttons = waitOcr(0.54, 0.79, 0.82, 0.92, match = RECHALLENGE_TEXT, timeOut = 2.0, raiseIfNotFound = false)
        if (!buttons.isNullOrEmpty()) click(buttons[0], afterSleep = 1.0)
        else click(0.68, 0.84, afterSleep = 1.0)
        val confirmFeatures = listOf("confirm_btn_hcenter_vcenter", "confirm_btn_highlight_hcenter_vcenter")
        val confirm = waitFeature(confirmFeatures, threshold = 0.6, timeOut = 2.0, raiseIfNotFound = false)
        if (confirm != null) {
            click(0.49, 0.55, afterSleep = 0.5) // "do not remind again"
            click(confirm, afterSleep = 0.5)
            waitClickFeature(confirmFeatures, relativeX = -1.0, raiseIfNotFound = false, threshold = 0.6, timeOut = 1.0)
        }
        waitInTeamAndWorld(timeOut = teleportTimeout)
        sleep(1.0)
    }

    fun recoverDomainRechallenge(mustUse: Int): Pair<Boolean, Int> {
        logger.warning("Domain rechallenge did not reach the next start prompt. Re-entering from the guidebook.")
        makeSureInWorld()
        realmEntryAtHealPoint = false
        return false to mustUse
    }
}
