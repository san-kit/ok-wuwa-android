package com.okww.engine.ww.chars

import com.okww.engine.core.truthy
import com.okww.engine.ww.Labels
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Lily.py: finish the heavy channel and build Concerto before entering Slumberland. */
class Lily(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val FORTE_TIMEOUT = 10.0
        const val HEAVY_START_TIMEOUT = 2.0
        const val HEAVY_TIMEOUT = 6.0
        const val CONCERTO_TIMEOUT = 3.0
        // A hold that starts inside the animation of the skill that filled Dream
        // Perfume is swallowed. After a failed start, look this long for the forte
        // prompt, and press again after a short gap if it is still up.
        const val HEAVY_RETRY_CHECK = 0.3
        const val HEAVY_RETRY_GAP = 0.05
        // Lily alternates between two heavy forms that share Dream Perfume: only
        // the Nightmare form displays Labels.lily_heavy, while the Fairytale form
        // consumes the forte prompt without showing that icon. Confirming the
        // prompt disappeared while Lily stays on field detects the alternate form.
        const val HEAVY_PROMPT_GONE_SETTLE = 0.4
        const val HEAVY_ALT_HOLD = 4.6
        // Slumberland lasts 50s and hides her normal attack, Resonance Skill and
        // Echo, so on a plain switch-in she cannot act.
        const val SLUMBERLAND_DURATION = 50.0
        // The same cast grants Cradle Lullaby for 25s. Bringing Lily back in
        // removes it and its Dream Aroma stacks, so even an Intro is refused for
        // that long. Her Intro ends Slumberland, so after that an Intro is the
        // way back in. Set it to 0 to take Intros right after the cast.
        const val SLUMBERLAND_INTRO_LOCKOUT = 25.0
        // Finding her asleep does not tell how long she has been that way: it may
        // be the tail end of the state. A sighting therefore holds the selector
        // off only briefly instead of for the whole duration.
        const val SLUMBERLAND_SIGHTING_BLOCK = 10.0
    }

    var slumberlandStart = 0.0
    var slumberlandBlock = SLUMBERLAND_DURATION

    override fun skipCombatCheck(): Boolean {
        // Slumberland cannot lock on normally. Keep the short handoff alive
        // while its visible End control is present; switching restores checks.
        return inSlumberland()
    }

    override fun doPerform() {
        // Kit: https://ww.nanoka.cc/character/1512/ (E: 13s, Liberation: 25s).
        if (hasIntro) continuesNormalAttack(0.8)
        if (!inSlumberland()) {
            if (slumberlandBlockActive()) {
                // Seen awake on field: the state is over, so stop avoiding her.
                slumberlandStart = 0.0
                logger.info("Lily awake on field, Slumberland block cleared")
            }
            clickEcho(timeOut = 0.0)
            buildForte()
            if (isMouseForteFull() || isForteFull()) performHeavy()
            val canLiberate = task.useLiberation && liberationAvailable()
            if (!canLiberate) {
                // Tells a drained Liberation apart from one that was not read.
                logger.info("Lily Liberation is " + (if (!task.useLiberation) "off" else "not ready"))
            }
            fillConcerto(if (canLiberate) 0.8 else 1.0)
            // Slumberland hides E/echo/normal attacks. Enter it only after the
            // heavy finisher, then pass the healing and Outro buffs to the team.
            val liberated = clickLiberation(waitIfCdReady = 0.0, clickF = false)
            if (liberated) armSlumberlandBlock(SLUMBERLAND_DURATION)
            if (canLiberate && !liberated) fillConcerto()
        } else if (!slumberlandBlockActive()) {
            // Found asleep with no window running: this object never saw the
            // cast. Keep the selector off her briefly, then look again.
            armSlumberlandBlock(SLUMBERLAND_SIGHTING_BLOCK)
        }
        switchNextChar()
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        // The selector drops NO targets, so it stops visiting a Lily who
        // cannot act. Her Intro ends Slumberland, so an Intro is let through
        // once Cradle Lullaby has lapsed.
        if (slumberlandBlockActive() &&
            (!hasIntro || timeElapsedAccountingForFreeze(slumberlandStart) < SLUMBERLAND_INTRO_LOCKOUT)
        ) return SwitchPriority.NO
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    override fun switchNextChar(postAction: ((BaseChar, Boolean) -> Unit)?, freeIntro: Boolean, targetLowCon: Boolean) {
        // The End control is not on screen yet when the cast's animation ends,
        // so skip_combat_check() does not cover this hand-off. The combat check
        // before the switch key would find no lock and no health bar, then spend
        // its whole retarget timeout middle-clicking while she sleeps. She
        // cannot act either way: hand off first, and let the incoming
        // Resonator's own check decide whether the fight is over.
        if (!slumberlandBlockActive()) {
            return super.switchNextChar(postAction = postAction, freeIntro = freeIntro, targetLowCon = targetLowCon)
        }
        val previous = task.skipCombatCheck
        task.skipCombatCheck = true
        try {
            return super.switchNextChar(postAction = postAction, freeIntro = freeIntro, targetLowCon = targetLowCon)
        } finally {
            task.skipCombatCheck = previous
        }
    }

    override fun onCombatEnd(chars: List<BaseChar?>) {
        // If combat ends while Lily is still on field asleep (for example when
        // her Liberation killed the last enemy), switch to a teammate who can
        // walk to Echo drops instead of leaving her stuck on field.
        if (slumberlandBlockActive() || inSlumberland()) switchOtherChar()
    }

    fun slumberlandBlockActive(): Boolean =
        slumberlandStart > 0 && timeElapsedAccountingForFreeze(slumberlandStart) < slumberlandBlock

    fun armSlumberlandBlock(duration: Double) {
        // Time-stops must not use the window up, so it runs on the freeze-
        // adjusted clock.
        slumberlandStart = timeNow()
        slumberlandBlock = duration
        logger.info("Lily Slumberland: no switch-ins for ${duration}s")
    }

    fun fillConcerto(target: Double = 1.0): Boolean {
        // Liberation supplies the last 20 Concerto. Without it, finish the ring
        // with E/normals before Sillage's six-second Outro window expires.
        val start = timeNow()
        while (timeElapsedAccountingForFreeze(start) < CONCERTO_TIMEOUT) {
            cycleStart()
            if (getCurrentCon() >= target) return true
            if (!clickResonance(sendClick = false, timeOut = 0.8).clicked) click(interval = 0.1)
            cycleSleep()
        }
        logger.warning("Lily Concerto top-up timed out: target=$target")
        return false
    }

    fun buildForte(): Boolean {
        val start = timeNow()
        while (timeElapsedAccountingForFreeze(start) < FORTE_TIMEOUT) {
            cycleStart()
            if (isMouseForteFull() || isForteFull()) return true
            if (!clickResonance(sendClick = false, timeOut = 0.8).clicked) click(interval = 0.1)
            cycleSleep()
        }
        logger.warning("Lily Dream Perfume did not fill before timeout")
        return false
    }

    fun heavyInProgress(): Boolean {
        // Ready and channeling share the same inner flower. The generic full
        // gauge prompt disappears when Dream Perfume has actually been consumed.
        return !isMouseForteFull() && task.findOne(Labels.lily_heavy, threshold = 0.8) != null
    }

    fun inSlumberland(): Boolean = task.findOne(Labels.lily_slumberland, threshold = 0.8) != null

    override fun liberationAvailable(checkColor: Boolean): Boolean {
        // Slumberland's Liberation button ends the state instead of casting it.
        return !inSlumberland() &&
            task.findOne(Labels.lily_liberation, threshold = 0.8) != null &&
            super.liberationAvailable(checkColor = checkColor)
    }

    fun onField(): Boolean {
        val (inTeam, current, _) = task.inTeam()
        return inTeam && current == index
    }

    fun heavyStillReady(): Boolean {
        // Another Resonator's forte prompt looks the same, so also require the
        // party frame to show Lily as the active one.
        return isMouseForteFull() && onField()
    }

    fun performHeavy(): Boolean {
        checkCombat()
        var held = false
        var mode: String? = null
        var finished = false

        fun waitHeavyStart(): Pair<String?, Double?> {
            var goneSince: Double? = null

            fun detectStart(): Any {
                if (heavyInProgress()) return "flower"
                if (!isMouseForteFull() && onField()) {
                    val now = timeNow()
                    if (goneSince == null) goneSince = now
                    if (now - goneSince!! >= HEAVY_PROMPT_GONE_SETTLE) return "alt"
                } else goneSince = null
                return false
            }

            val res = task.waitUntil({ detectStart() }, timeOut = HEAVY_START_TIMEOUT, preAction = { checkCombat() })
            if (res == true) return "flower" to null
            if (res == "flower" || res == "alt") return (res as String) to goneSince
            return null to null
        }

        try {
            task.mouseDown()
            held = true
            var (m, consumedAt) = waitHeavyStart()
            mode = m
            if (mode == null && truthy(task.waitUntil({ heavyStillReady() }, timeOut = HEAVY_RETRY_CHECK))) {
                // Nothing was consumed, so the hold never reached the game.
                logger.info("Lily heavy channel did not start, pressing again")
                task.mouseUp()
                held = false
                sleep(HEAVY_RETRY_GAP)
                task.mouseDown()
                held = true
                waitHeavyStart().let { mode = it.first; consumedAt = it.second }
            }
            if (mode == null) {
                logger.warning("Lily heavy channel did not start")
                return false
            }
            if (mode == "alt") {
                val altStart = consumedAt ?: timeNow()
                val res = task.waitUntil<Any>({
                    if (heavyInProgress()) "flower"
                    else (if (timeNow() - altStart >= HEAVY_ALT_HOLD) "done" else false)
                }, timeOut = HEAVY_ALT_HOLD + 0.5, preAction = { checkCombat() })
                if (res == "flower") mode = "flower"
                else finished = truthy(res)
            }
            if (mode == "flower") {
                finished = truthy(
                    task.waitUntil({ !heavyInProgress() }, timeOut = HEAVY_TIMEOUT, settleTime = 0.15,
                        preAction = { checkCombat() })
                )
            }
        } finally {
            if (held) task.mouseUp()
        }
        if (finished) {
            // The prompt disappears at the start of the uninterruptible finisher.
            sleep(0.7)
            if (mode == "alt") logger.info("Lily heavy finisher completed (alternate form)")
            else logger.info("Lily heavy finisher completed")
        } else logger.warning("Lily heavy channel did not finish before timeout")
        return finished
    }
}
