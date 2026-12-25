package com.okww.engine.ww.chars

import com.okww.engine.core.truthy
import com.okww.engine.ww.Labels
import com.okww.engine.ww.timeNow
import com.okww.engine.ww.combat.BaseCombatTask

/** Port of src/char/Anna.py. Build Bloodthirst and pass Bloodbathed to the incoming Resonator. */
class Anna(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    fun pyreReady(): Boolean = task.findOne(Labels.anna_pyre, threshold = 0.75) != null

    fun eclipseReady(): Boolean = task.findOne(Labels.anna_eclipse, threshold = 0.75) != null

    fun inPhantom(): Boolean {
        // The rose stays in the centre of the gauge even under a skill cooldown.
        return task.findOne(Labels.anna_phantom, threshold = 0.58) != null
    }

    fun castEnhanced(ready: () -> Boolean): Boolean {
        // Both enhanced skills replace E even while the previous E is cooling
        // down. Retry a swallowed press only while that same icon is visible.
        val start = timeNow()
        var pressed = false
        while (ready()) {
            if (timeElapsedAccountingForFreeze(start) >= 2.5) return false
            checkCombat()
            sendResonanceKey(postSleep = 0.12)
            if (!pressed) {
                recordResonanceUse()
                pressed = true
            }
            task.nextFrame()
        }
        return pressed
    }

    fun enterPhantom(): Boolean {
        if (eclipseReady() || inPhantom()) return true
        if (!pyreReady()) {
            // Intro + one E replaces the skill immediately. Repeating E
            // here can queue Pyre before the extra basic attacks finish.
            if (resonanceAvailable()) {
                sendResonanceKey(postSleep = 0.15)
                recordResonanceUse()
            }
            if (!continuesClickUntil({ pyreReady() }, timeOut = 7.0)) return false
        }
        // With Liberation on cooldown an Intro can fill Gluttony at just
        // 20 Concerto. Build the missing energy before Waltz IV starts the
        // eight-second Outro window, while the normal chain is still available.
        if (pyreReady() && getCurrentCon() < 0.4) {
            continuesClickUntil({ getCurrentCon() >= 0.4 }, timeOut = 4.0)
        }
        if (pyreReady() && !castEnhanced { pyreReady() }) return false
        return truthy(task.waitUntil({ inPhantom() }, timeOut = 1.5, preAction = { checkCombat() }))
    }

    override fun doPerform() {
        // https://ww.nanoka.cc/character/1213/ — Intro resets the form and
        // supplies 70 Gluttony. Rosette Voracity supplies the remaining 30.
        if (hasIntro) {
            // The skill icons light up before the Intro accepts Liberation.
            continuesNormalAttack(1.2)
        }
        clickEcho(timeOut = 0.0)
        clickLiberation(waitIfCdReady = 0.0, clickF = false)
        if (enterPhantom()) {
            if (!eclipseReady()) {
                clickResonance(sendClick = false, timeOut = 1.0)
                // Short taps reach Waltz IV and spend up to 40 Bloodthirst
                // for the Outro buff. Holding can branch into Finale instead.
                continuesClickUntil({ eclipseReady() }, timeOut = 6.0)
            }
            if (eclipseReady() && castEnhanced { eclipseReady() }) {
                // Eclipse locks switching during its attack.
                sleep(1.5)
            }
            if (!isConFull()) {
                // Allow a final chain if Eclipse left the ring just short.
                continuesNormalAttack(4.0, untilConFull = true)
            }
        }
        switchNextChar()
    }
}
