package com.okww.engine.ww.chars

import com.okww.engine.core.truthy
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.monotonic
import com.okww.engine.ww.timeNow
import kotlin.math.abs
import kotlin.math.max

/** Port of src/char/Roccia.py. */
class Roccia(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    /** Called from BaseChar's constructor: only reads [task] (a constructor property), no subclass fields. */
    override fun getCharType(): CharType {
        if (truthy(task.charConfig["Roccia C6"])) return CharType.MAIN_DPS
        return super.getCharType()
    }

    var plungeCount = 0
    var lastE = 0.0
    var lastIntro = 0.0
    var canPlunge = false
    private var _airForteCharges = 0

    override fun doPerform() {
        if (hasIntro) {
            heavyAttack(1.6)
            sleep(0.1)
            lastIntro = timeNow()
            plunge()
            if (!liberationAvailable() && !resonanceAvailable()) {
                switchNextChar()
                return
            }
        }
        val liberated = clickLiberation()
        if (clickResonance().clicked || !liberated) {
            plunge()
            switchNextChar()
            return
        }
        clickEcho()
        switchNextChar()
    }

    override fun switchNextChar(postAction: ((BaseChar, Boolean) -> Unit)?, freeIntro: Boolean, targetLowCon: Boolean) {
        super.switchNextChar(postAction = ::updateToolBox, freeIntro = freeIntro, targetLowCon = targetLowCon)
    }

    fun updateToolBox(nextChar: BaseChar, hasIntro: Boolean) {
        if (hasIntro) nextChar.hasToolBox = true
    }

    fun plunge(): Boolean? {
        if (needFastPerform()) {
            normalAttackUntilCanSwitch()
            return null
        }
        val start = monotonic()
        var lastReady = start
        var enteredAir = false
        var lastAirSeen = start
        var pendingAirCharges = 0
        task.sendKeyDown("w")
        try {
            while (monotonic() - start < 8) {
                task.nextFrame()
                val visibleAir = airForteReady()
                var airborne = visibleAir
                val mouseReady = if (airborne) false else isMouseForteFull()
                val now = monotonic()
                if (visibleAir) {
                    lastAirSeen = now
                    // Reserve only charges left after the hold below consumes one.
                    pendingAirCharges = max(0, _airForteCharges - 1)
                } else if (pendingAirCharges != 0 && now - lastAirSeen < 0.9 && mouseReady) {
                    // A consumption flash can hide both faces. Bridge at most
                    // one hold per observed spare charge, with a separate prompt.
                    airborne = true
                    pendingAirCharges -= 1
                }
                val ready = airborne || mouseReady
                if (ready) {
                    lastReady = now
                } else if (now - lastReady > 0.45) {
                    if (pendingAirCharges == 0 || now - lastAirSeen >= 0.9) break
                }
                enteredAir = enteredAir || visibleAir
                if (!ready) {
                    sleep(0.05)
                    continue
                }
                // The same mouse hint exists before launch and in midair.
                // Hold to enter/consume the special heavy attack, rather than
                // relying on a 10 ms normal click to trigger every transition.
                task.mouseDown()
                try {
                    sleep(if (airborne) 0.4 else 1.6)
                } finally {
                    task.mouseUp()
                }
                sleep(0.08)
            }
            return enteredAir
        } finally {
            task.mouseUp()
            task.sendKeyUp("w")
        }
    }

    fun airForteReady(): Boolean {
        val box = task.boxOfScreenScaled(3840, 2160, 1580, 1930, 2190, 2040, name = "roccia_air_forte_area", hcenter = true)
        val first = task.findOne("roccia_air_forte", box = box, threshold = 0.7)
        val second = task.findOne("roccia_air_forte_second", box = box, threshold = 0.8)
        _airForteCharges = if (first != null || second != null) 1 else 0
        if (first != null && second != null && abs(first.x - second.x) > max(first.width, second.width)) {
            _airForteCharges = 2
        }
        return _airForteCharges != 0
    }
}
