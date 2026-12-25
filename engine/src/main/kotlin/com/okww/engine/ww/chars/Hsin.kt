package com.okww.engine.ww.chars

import com.okww.engine.core.truthy
import com.okww.engine.ww.Labels
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Python tuple repr of a click_resonance() result. */
private fun ResonanceResult.pyRepr(): String = "($clicked, $duration, $animated)"

/** Port of src/char/Hsin.py. */
class Hsin(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    var lib2CastThisTurn: Boolean = false
    var finisherStart: Double? = null
    var finisherESent: Boolean = false
    var h2Completed: Boolean = false
    var h2GuardUntil: Double = 0.0

    override fun skipCombatCheck(): Boolean {
        if (h2GuardUntil != 0.0 && timeNow() >= h2GuardUntil) {
            logger.info("Hsin H2 protection expired; resume combat checks")
            h2GuardUntil = 0.0
        }
        return h2GuardUntil > 0
    }

    override fun doPerform() {
        lib2CastThisTurn = false
        finisherStart = null
        finisherESent = false
        h2Completed = false
        h2GuardUntil = 0.0
        logger.debug("Hsin perform start: has_intro=$hasIntro")
        try {
            performEverything()
        } finally {
            h2GuardUntil = 0.0
        }
        logger.debug("Hsin switch_next_char start: lib2_cast=$lib2CastThisTurn")
        switchNextChar()
        logger.debug("Hsin switch_next_char end")
    }

    fun performEverything() {
        val start = timeNow()
        val duration = if (hasIntro) 12.0 else 6.0
        var lastEReady: Boolean? = null
        logger.debug("Hsin rotation start: duration=$duration")
        while (true) {
            val phaseStart = finisherStart ?: start
            val phaseDuration = if (finisherStart != null) 18.0 else duration
            if (timeElapsedAccountingForFreeze(phaseStart) >= phaseDuration) {
                logger.debug(
                    "Hsin rotation timeout: finisher=${finisherStart != null}, " +
                        "enhanced_e=$finisherESent, h2=$h2Completed"
                )
                if (!h2Completed) logger.debug("Hsin heavy end: duration reached")
                logger.debug("Hsin rotation end: duration reached")
                logger.info(
                    "Hsin rotation end: timeout, finisher=${finisherStart != null}, " +
                        "enhanced_e=$finisherESent, h2=$h2Completed"
                )
                return
            }
            cycleStart()
            logger.debug(
                "Hsin cycle: elapsed=${"%.2f".format(timeElapsedAccountingForFreeze(phaseStart))}, " +
                    "wall_elapsed=${"%.2f".format(timeNow() - start)}, finisher=${finisherStart != null}, " +
                    "duration=$phaseDuration"
            )
            // H2 completion survives a temporarily unavailable R2; do not resume E/Q.
            if (h2Completed) {
                if (lib(afterHeavy = true)) {
                    logger.debug("Hsin rotation end: lib2 cast")
                    return
                }
                logger.debug("Hsin cycle_sleep start")
                cycleSleep()
                logger.debug("Hsin cycle_sleep end")
                continue
            }
            if (task.findOne(Labels.hsin_lib2, threshold = 0.7) != null) {
                lib()
                if (lib2CastThisTurn) {
                    logger.debug("Hsin rotation end: lib2 cast")
                    return
                }
            }
            val heavyType = heavyAvailable()
            if (heavyType == 2) {
                val remaining = phaseDuration - timeElapsedAccountingForFreeze(phaseStart)
                val confirmed = handleHeavy(heavyType)
                logger.debug("Hsin heavy end: remaining_before_hold=${"%.2f".format(remaining)}")
                if (confirmed && waitForLib2(afterHeavy = true)) {
                    logger.debug("Hsin rotation end: lib2 cast")
                    return
                }
                logger.debug("Hsin cycle_sleep start")
                cycleSleep()
                logger.debug("Hsin cycle_sleep end")
                continue
            }
            // The live prompt controls E; a transient disappearance must not lock out retries.
            if (finisherStart != null) {
                val ready = enhancedEReady()
                if (ready != lastEReady) {
                    logger.info("Hsin enhanced E prompt: ready=$ready, previously_confirmed=$finisherESent")
                    lastEReady = ready
                }
                if (ready) {
                    if (finisherESent) logger.info("Hsin enhanced E prompt returned; retry E")
                    finisherESent = false
                    castEnhancedE()
                } else {
                    logger.debug("Hsin enhanced E skipped: consumed=$finisherESent")
                    logger.debug("Hsin normal attack start")
                    click()
                    logger.debug("Hsin normal attack end")
                }
                logger.debug("Hsin cycle_sleep start")
                cycleSleep()
                logger.debug("Hsin cycle_sleep end")
                continue
            }
            logger.debug("Hsin resonance start")
            val resonanceStart = timeNow()
            val resonance: ResonanceResult
            if (resonanceAvailable()) {
                resonance = clickResonance(hasAnimation = false, sendClick = true, timeOut = 0.0)
            } else {
                resonance = ResonanceResult(false, 0.0, false)
                logger.debug("Hsin resonance skipped: unavailable")
            }
            logger.debug("Hsin resonance check/cast duration=${"%.3f".format(timeNow() - resonanceStart)}s")
            logger.debug("Hsin resonance end: result=${resonance.pyRepr()}")
            if (resonance.clicked) {
                // pass
            } else if (lib()) {
                if (lib2CastThisTurn) {
                    logger.debug("Hsin rotation end: lib2 cast")
                    return
                }
            } else if (heavyType != 0) {
                val remaining = phaseDuration - timeElapsedAccountingForFreeze(phaseStart)
                handleHeavy(heavyType)
                logger.debug("Hsin heavy end: remaining_before_hold=${"%.2f".format(remaining)}")
            } else if (finisherStart != null) {
                logger.debug("Hsin normal attack start")
                click()
                logger.debug("Hsin normal attack end")
            } else {
                logger.debug("Hsin echo start")
                val echoed = clickEcho(timeOut = 0.0)
                logger.debug("Hsin echo end: cast=$echoed")
                if (!echoed) {
                    logger.debug("Hsin normal attack start")
                    click()
                    logger.debug("Hsin normal attack end")
                }
            }
            logger.debug("Hsin cycle_sleep start")
            cycleSleep()
            logger.debug("Hsin cycle_sleep end")
        }
    }

    fun enhancedEReady(): Boolean = isEForteFull()

    fun castEnhancedE(): Boolean {
        logger.debug("Hsin enhanced E start")
        logger.info("Hsin enhanced E start: generic prompt ready")
        val start = timeNow()
        var lastSend = -1.0
        var sends = 0
        var goneSince: Double? = null
        while (timeNow() - start < 1.5) {
            checkCombat()
            val now = timeNow()
            if (enhancedEReady()) {
                goneSince = null
                if (now - lastSend >= 0.25) {
                    sendResonanceKey()
                    lastSend = now
                    sends += 1
                    logger.info("Hsin enhanced E key: send=$sends, elapsed=${"%.3f".format(now - start)}s")
                }
            } else if (lastSend >= 0) {
                if (goneSince == null) goneSince = now
                else if (now - goneSince >= 0.25) {
                    finisherESent = true
                    recordResonanceUse()
                    logger.debug("Hsin enhanced E consumed; continue normal attacks")
                    logger.info(
                        "Hsin enhanced E result: confirmed=True, sends=$sends, " +
                            "elapsed=${"%.3f".format(timeNow() - start)}s"
                    )
                    return true
                }
            }
            task.nextFrame()
        }
        logger.debug("Hsin enhanced E not confirmed; retry when ready")
        logger.info("Hsin enhanced E result: confirmed=False, sends=$sends, elapsed=${"%.3f".format(timeNow() - start)}s")
        return false
    }

    fun lib(afterHeavy: Boolean = false): Boolean {
        logger.debug("Hsin liberation start")
        // A confirmed H2 allows the generic R icon; the helper still must confirm animation.
        val isLib2 = afterHeavy || task.findOne(Labels.hsin_lib2, threshold = 0.7) != null
        val hasFeature = isLib2 || task.findOne(Labels.hsin_lib1, threshold = 0.7) != null
        val available: Boolean? = if (hasFeature) liberationAvailable() else null
        logger.debug("Hsin liberation indicator: feature=$hasFeature, lib2=$isLib2, available=$available")
        if (!hasFeature || available != true) {
            logger.debug("Hsin liberation end: feature missing or unavailable")
            return false
        }
        val liberated = clickLiberation(waitIfCdReady = 0.0)
        logger.debug("Hsin liberation: lib2=$isLib2, cast=$liberated")
        if (liberated) {
            if (isLib2) {
                lib2CastThisTurn = true
                h2GuardUntil = 0.0
            } else if (finisherStart == null) {
                // Start the finishing budget after R1 animation, accounting for subsequent freezes.
                finisherStart = timeNow()
                logger.debug("Hsin finisher start: duration=18")
                logger.info("Hsin finisher start: R1 confirmed, duration=18")
            }
        }
        logger.debug("Hsin liberation end: cast=$liberated, lib2=$isLib2")
        return liberated
    }

    fun heavyAvailable(): Int {
        if (task.findOne(Labels.hsin_h2, threshold = 0.7) != null) return 2
        if (task.findOne(Labels.hsin_h1, threshold = 0.7) != null) return 1
        return 0
    }

    fun heavyWaitHighlightDown(timeOut: Double, protectAnimation: Boolean = false): Boolean {
        logger.debug("Hsin heavy hold start: timeout=${"%.2f".format(timeOut)}")
        checkCombat()
        task.mouseDown()
        if (protectAnimation) {
            // H2 hides the HUD; let R2 take over before retargeting interrupts the animation.
            h2GuardUntil = timeNow() + 4
            logger.info("Hsin H2 protection start: at most 4s through R2 transition")
        }
        val confirmed: Boolean
        try {
            confirmed = truthy(
                task.waitUntil({ heavyAvailable() == 0 }, timeOut = timeOut, settleTime = 0.25, preAction = { checkCombat() })
            )
        } catch (e: Throwable) {
            h2GuardUntil = 0.0
            throw e
        } finally {
            task.mouseUp()
            logger.debug("Hsin heavy hold: mouse released")
        }
        if (!confirmed) h2GuardUntil = 0.0
        sleep(0.01)
        logger.debug("Hsin heavy hold end: indicator_disappeared=$confirmed")
        return confirmed
    }

    fun handleHeavy(heavyType0: Int = 0): Boolean {
        logger.debug("Hsin heavy check start")
        val heavyType = if (heavyType0 != 0) heavyType0 else heavyAvailable()
        if (heavyType == 0) {
            logger.debug("Hsin heavy end: unavailable")
            return false
        }
        // An already-started hold gets its full window, even near the rotation deadline.
        val confirmed = heavyWaitHighlightDown(1.2, protectAnimation = heavyType == 2)
        logger.debug("Hsin heavy: type=$heavyType, confirmed=$confirmed")
        if (confirmed && heavyType == 2) h2Completed = true
        return confirmed
    }

    fun waitForLib2(afterHeavy: Boolean = false): Boolean {
        logger.debug("Hsin lib2 wait start: after_heavy=$afterHeavy")
        val confirmed = truthy(
            task.waitUntil({
                (afterHeavy || task.findOne(Labels.hsin_lib2, threshold = 0.7) != null) &&
                    lib(afterHeavy = afterHeavy) && lib2CastThisTurn
            }, timeOut = 1.5, preAction = { checkCombat() })
        )
        logger.debug("Hsin lib2 wait end: cast=$confirmed, pending=${h2Completed && !confirmed}")
        return confirmed
    }
}
