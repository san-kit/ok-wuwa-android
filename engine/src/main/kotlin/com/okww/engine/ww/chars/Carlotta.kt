package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.core.ColorRange
import com.okww.engine.core.truthy
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow
import org.opencv.core.Mat

/**
 * Port of src/char/Carlotta.py. Zhezhi and ShoreKeeper are ported in other modules: Zhezhi's `char_carlotta` /
 * `forte` fields and ShoreKeeper's `auto_dodge` are accessed by name (see CharUtil1.kt).
 */
class Carlotta(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    var switchLock = -1.0
    var pressW = -1
    /** Python char_zhezhi (a Zhezhi instance). */
    var charZhezhi: BaseChar? = null
    @get:JvmName("forteValue")
    var forte = 0
    var continueLiberation = false
    var liberationReady = false
    /** Python sets self.bullet dynamically in do_perform. */
    var bullet = 0

    override fun resetState() {
        super.resetState()
        switchLock = -1.0
        pressW = -1
        charZhezhi = null
        forte = 0
        continueLiberation = false
        liberationReady = false
    }

    override fun doPerform() {
        if (pressW == -1) decideTeammate()
        if (charZhezhi != null) return doPerformInterlock()
        bullet = 0
        if (hasIntro) {
            logger.debug("has_intro wait click 1.3 sec")
            bullet = 1
            continuesNormalAttack(1.3)
        }
        if (truthy(heavyClickForte { isMouseForteFull() })) return switchNextChar()
        if (liberationAvailable() && !needFastPerform()) {
            var autoDodge = -1.0
            while (liberationAvailable()) {
                if (autoDodge != -1.0 && timeNow() - autoDodge > 0.5 && flying()) shorekeeperAutoDodge()
                if (clickLiberation1()) autoDodge = timeNow()
                checkCombat()
            }
            clickEcho()
            switchLock = timeNow()
            return switchNextChar()
        }
        if (resonanceAvailable()) {
            if (bullet == 0) heavyAttack()
            if (clickResonance().clicked) return switchNextChar()
        }
        if (clickEcho()) return switchNextChar()
        continuesNormalAttack(0.31)
        switchNextChar()
    }

    fun clickLiberation1(): Boolean {
        if (pressW == 1) {
            task.sendKeyDown("w")
            val click = clickLiberation()
            task.sendKeyUp("w")
            return click
        } else {
            return clickLiberation()
        }
    }

    override fun clickLiberation(
        conLessThan: Double, sendClick: Boolean, waitIfCdReady: Double, animationMinDuration: Double, clickF: Boolean,
    ): Boolean {
        logger.debug("click_liberation start")
        var start = timeNow()
        var lastClick = 0.0
        var clicked = false
        while (liberationAvailable()) { // clicked and still in team wait for animation
            logger.debug("click_liberation liberation_available click")
            val now = timeNow()
            if (now - lastClick > 0.1) {
                sendLiberationKey()
                if (!clicked) clicked = true
                lastClick = now
            }
            if (timeNow() - start > 0.4) return false
            task.nextFrame()
        }
        if (clicked) {
            if (truthy(task.waitUntil({ !task.inTeam().inTeam }, timeOut = 0.4, postAction = { clickWithInterval() }))) {
                task.inLiberation = true
                logger.debug("not in_team successfully casted liberation")
            } else {
                task.inLiberation = false
                logger.warning("clicked liberation but no effect")
                return false
            }
        } else {
            return clicked
        }
        start = timeNow()
        var lastFClick = 0.0
        while (!task.inTeam().inTeam) {
            task.inLiberation = true
            val now = timeNow()
            if (clickF && now - start >= animationMinDuration && now - lastFClick >= 0.1) {
                task.sendKey("f")
                lastFClick = now
            }
            if (now - start > 7) {
                task.inLiberation = false
                task.raiseNotInCombat("too long a liberation, the boss was killed by the liberation")
            }
            task.nextFrame()
        }
        val duration = timeNow() - start
        addFreezeDuration(start, duration)
        recordLiberationUse()
        task.inLiberation = false
        _liberationAvailable = false
        logger.info("click_liberation end $duration")
        return true
    }

    /** Python's override has no click_f parameter; it is accepted and ignored here. */
    override fun clickResonance(
        postSleep: Double, hasAnimation: Boolean, sendClick: Boolean, animationMinDuration: Double, checkCd: Boolean,
        timeOut: Double, clickF: Boolean,
    ): ResonanceResult {
        var clicked = false
        logger.debug("click_resonance start")
        var lastClick = 0.0
        var lastOp = "click"
        var resonanceClickTime = 0.0
        val animated = false
        val start = timeNow()
        while (true) {
            if (timeNow() - start > (if (timeOut != 0.0) timeOut else 10.0)) {
                task.inLiberation = false
                alertSkillFailed()
                break
            }
            checkCombat()
            val now = timeNow()
            val currentResonance = currentResonance()
            logger.debug("click_resonance break percent $currentResonance")
            if (hasCd("resonance")) {
                logger.debug("click_resonance not available break")
                break
            }
            logger.debug("click_resonance resonance_available click $currentResonance")

            if (now - lastClick > 0.1) {
                if (sendClick && (currentResonance == 0.0 || lastOp == "resonance")) {
                    task.click()
                    lastOp = "click"
                    continue
                }
                if (currentResonance > 0 && resonanceAvailable()) {
                    if (resonanceClickTime == 0.0) {
                        clicked = true
                        resonanceClickTime = now
                        recordResonanceUse()
                    }
                    lastOp = "resonance"
                    sendResonanceKey()
                    if (hasAnimation) sleep(0.2, checkCombat = false) // sleep if there will be an animation like Jinhsi
                }
                lastClick = now
            }
            task.nextFrame()
        }
        task.inLiberation = false
        if (clicked) sleep(postSleep)
        val duration = if (resonanceClickTime != 0.0) timeNow() - resonanceClickTime else 0.0
        logger.debug("click_resonance end clicked $clicked duration $duration animated $animated")
        return ResonanceResult(clicked, duration, animated)
    }

    override fun echoAvailable(): Boolean {
        return if (isCurrentChar) !hasCd("echo") else !task.hasCd("echo", index)
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (pressW == -1) decideTeammate()
        if (hasIntro && currentChar != null && currentChar.charName in setOf("char_zhezhi")) return SwitchPriority.MUST
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    fun decideTeammate() {
        pressW = 0
        if (task.name.isNotEmpty() && task.name == "🌀 Farm 4C Echo in Dungeon/World") {
            pressW = 1
        } else {
            val char = task.hasChar("Zhezhi")
            if (char != null) {
                charZhezhi = char
                setCharField(char, "charCarlotta", this) // self.char_zhezhi.char_carlotta = self
            }
        }
    }

    fun getForte(): Int {
        if (isMouseForteFull()) return 4
        val box = task.boxOfScreenScaled(5120, 2880, 2164, 2670, 2900, 2680, name = "carlotta_forte", hcenter = true)
        forte = calculateForteNum(carlottaForteColor, box, 4, 9, 11, 100.0)
        return forte
    }

    fun getReady(): Boolean {
        logger.debug("carlotta_state :$forte,${if (resonanceAvailable()) "True" else "False"}")
        return (forte > 2) || (resonanceAvailable() && forte > 0) || liberationReady
    }

    fun doPerformInterlock() {
        bullet = 0
        if (hasIntro) {
            bullet = 1
            continuesNormalAttack(1.3)
            if (checkOutro() in setOf("char_zhezhi")) {
                doPerformOutro()
                return switchNextChar()
            }
        }
        if (getForte() < 4 && resonanceAvailable() && !liberationReady) {
            if (bullet == 0) heavyAttack()
            if (clickResonance().clicked) {
                forte += 2
                switchLock = timeNow()
                return switchNextChar()
            }
        }
        if (getReady()) continueLiberation = false
        if (truthy(heavyClickForte { isMouseForteFull() })) {
            liberationReady = true
            return switchNextChar()
        }
        if (liberationAvailable() && continueLiberation) {
            var autoDodge = -1.0
            while (liberationAvailable()) {
                if (autoDodge != -1.0 && timeNow() - autoDodge > 0.5 && flying()) shorekeeperAutoDodge()
                if (clickLiberation()) {
                    autoDodge = timeNow()
                    continueLiberation = false
                    liberationReady = false
                }
                checkCombat()
            }
        }
        if (echoAvailable()) clickEcho()
        continuesNormalAttack(0.31)
        switchNextChar()
    }

    fun doPerformOutro() {
        // Python: res = True (unused)
        setCharField(charZhezhi!!, "forte", 0) // self.char_zhezhi.forte = 0
        getForte()
        if (!liberationReady) {
            while (!isMouseForteFull()) {
                if (resonanceAvailable()) clickResonance() else clickWithInterval()
                if (timeElapsedAccountingForFreeze(lastPerform) > 6) break
                checkCombat()
            }
        }
        if (truthy(heavyClickForte { isMouseForteFull() })) {
            liberationReady = true
            forte = 0
        }
        checkCombat()
        // Python: `self._liberation_available == False` / `self._resonance_available == False` (comparisons, no effect)
        var click = false
        var liber = false
        if (liberationReady) {
            while (timeElapsedAccountingForFreeze(lastPerform) < 14) {
                if (liberationAvailable() && !liber) {
                    var autoDodge = -1.0
                    while (liberationAvailable()) {
                        if (autoDodge != -1.0 && timeNow() - autoDodge > 0.5 && flying()) shorekeeperAutoDodge()
                        if (clickLiberation()) {
                            liberationReady = false
                            liber = true
                            forte = 0
                            autoDodge = timeNow()
                        }
                        checkCombat()
                    }
                    if (liber) sleep(0.2)
                }
                if (clickResonance().clicked) {
                    continuesNormalAttack(0.8)
                    forte += 1
                    click = true
                }
                clickWithInterval(0.1)
                if (!liberationAvailable() && !resonanceAvailable() && click) break
                checkCombat()
            }
        }
        if (clickEcho(timeOut = 2.0)) switchLock = timeNow()
        continueLiberation = !liber
    }

    override fun waitSwitch(): Boolean {
        if (hasIntro && timeElapsedAccountingForFreeze(switchLock, true) < 2.5) return true
        return false
    }

    fun judgeFrequncyAndAmplitude(gray: Mat, minFreq: Int, maxFreq: Int, minAmp: Double): Boolean {
        val (frequncy, amplitude) = forteFrequencyAmplitude(gray) ?: return false
        logger.info("forte with freq $frequncy & amp $amplitude")
        return (frequncy in minFreq..maxFreq) || amplitude >= minAmp
    }

    fun calculateForteNum(
        forteColor: ColorRange, box: Box, num: Int = 1, minFreq: Int = 39, maxFreq: Int = 41, minAmp: Double = 50.0,
    ): Int {
        val image = colorMaskOfBox(task, box, forteColor)
        val forte = forteNumByColumns(image, num) { judgeFrequncyAndAmplitude(it, minFreq, maxFreq, minAmp) }
        logger.info("Frequncy analysis with forte $forte")
        return forte
    }

    fun shorekeeperAutoDodge(): Any? = shorekeeperAutoDodge { flying() }
}

/** 85,209,251 */
private val carlottaForteColor = ColorRange.rgb(70, 100, 195, 225, 235, 255)
