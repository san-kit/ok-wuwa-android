package com.okww.engine.ww.chars

import com.okww.engine.core.Logger
import com.okww.engine.core.truthy
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

private val _ROVER_FORM_NAMES = mapOf(
    Elements.SPECTRO to "Rover: Spectro",
    Elements.ELECTRIC to "Rover: Electro",
    Elements.WIND to "Rover: Aero",
    Elements.HAVOC to "Rover: Havoc",
)

/** Port of src/char/Rover.py: dispatches on the concerto ring element (form). */
class Rover(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    /**
     * Python sets `_last_known_form = -1` *before* super().__init__ because get_char_type() runs from the base
     * constructor. Kotlin initialises subclass fields after the base constructor, so the -1 default lives in the
     * getter (the backing field is still null while BaseChar's init calls [getCharType]).
     */
    private var _lastKnownFormBacking: Int? = null
    var _lastKnownForm: Int
        get() = _lastKnownFormBacking ?: -1
        set(value) {
            _lastKnownFormBacking = value
        }

    var useSkyfallSeverance = false

    private var _formLogger: Logger? = null

    /** Python rebinds self.logger to the form display name (_bind_form_logger). */
    override val logger: Logger
        get() = _formLogger ?: Logger(displayName ?: "Rover").also { _formLogger = it }

    init {
        _bindFormLogger()
    }

    override fun resetState() {
        if (ringIndex >= 0) _lastKnownForm = ringIndex
        ringIndex = -1
        super.resetState()
        _bindFormLogger()
    }

    override val displayName: String? get() = _ROVER_FORM_NAMES[ringIndex] ?: "Rover"

    override fun getCharType(): CharType {
        val form = if (ringIndex >= 0) ringIndex else _lastKnownForm
        // 首次识别前按辅助调度，上场仍重新确认形态。
        return if (form == -1 || form == Elements.ELECTRIC) CharType.SUB_DPS else super.getCharType()
    }

    override fun toString(): String = displayName ?: "Rover"

    private fun _bindFormLogger() {
        _formLogger = Logger(displayName ?: "Rover")
    }

    /** Python: task.get_known_ring_index(self) if the task has it (the Kotlin task does not), else ring_index. */
    private fun _knownForm(): Int = ringIndex

    fun isHavocForm(): Boolean = _knownForm() == Elements.HAVOC

    fun ensureDisplayForm() {
        if (ringIndex >= 0) return
        if (!isCurrentChar) return
        task.ensureRingIndex()
        _bindFormLogger()
    }

    override fun doPerform() {
        init()
        if (!hasIntro) sleep(0.01)
        if (ringIndex == Elements.HAVOC) {
            introMotionFreezeDuration = 0.64
            logger.info("rover: form-dispatch ring=HAVOC routine=havoc")
            if (performHavocRoutine()) return
        } else if (ringIndex == Elements.SPECTRO) {
            introMotionFreezeDuration = 0.92
            logger.info("rover: form-dispatch ring=SPECTRO routine=spectro")
            performSpectroRoutine()
        } else if (ringIndex == Elements.WIND) {
            introMotionFreezeDuration = 0.52
            logger.info("rover: form-dispatch ring=WIND routine=wind")
            performWindRoutine()
        } else if (ringIndex == Elements.ELECTRIC) {
            logger.info("rover: form-dispatch ring=ELECTRIC routine=electric")
            performElectricRoutine()
        } else {
            logger.info("rover: form-dispatch ring=UNKNOWN routine=basic")
            performBasicRoutine()
        }
        switchNextChar()
    }

    fun init() {
        val previousForm = ringIndex
        task.ensureRingIndex()
        if (ringIndex != previousForm) {
            _bindFormLogger()
            logger.info("rover: form-corrected previous=$previousForm current=$ringIndex")
            val names = ArrayList<String>()
            for (char in task.chars) {
                if (char == null) continue
                val name = char.displayName ?: char.name
                names.add(task.tr(name))
            }
            task.infoSet("Chars", names.joinToString(", "))
        }
        if (ringIndex == Elements.WIND) initWind()
    }

    fun electricSkillReady(): Boolean {
        // 小E提示可能误匹配，须同时确认回路满格标记。
        return isForteFull() && isEForteFull()
    }

    fun performElectricRoutine() {
        waitDown(click = false)
        clickEcho()
        // Q后图标可能暂时变暗，让helper处理就绪重试，避免单帧判断漏放R。
        clickLiberation(clickF = false)
        if (!electricSkillReady() && resonanceAvailable()) {
            if (clickResonance(sendClick = false, timeOut = 1.0).clicked) sleep(0.1)
        }
        val start = timeNow()
        val duration = if (hasIntro) 8.0 else 12.0
        while (!electricSkillReady() && timeElapsedAccountingForFreeze(start) < duration) {
            click()
            sleep(0.1)
        }
        if (!electricSkillReady()) {
            logger.info("rover: electric forte not ready before rotation timeout")
            return
        }
        if (!shortElectricSkill()) {
            logger.info("rover: electric enhanced resonance not confirmed, switch out")
            return
        }
        if (!isConFull()) clickLiberation(clickF = false)
        if (!isConFull()) continuesNormalAttack(2.0, untilConFull = true)
    }

    fun shortElectricSkill(): Boolean {
        // 强化E能在普通E冷却期间触发，不能用普通冷却拦截。
        for (attempt in 0 until 2) {
            if (!electricSkillReady()) return false
            val start = timeNow()
            sendResonanceKey(downTime = 0.05)
            // 回路在尾段消耗；过滤瞬间变暗，同时保留必要的动作保护。
            val consumed = truthy(task.waitUntil({
                timeElapsedAccountingForFreeze(start) >= 1.5 && !isForteFull() && !isEForteFull()
            }, timeOut = 2.6, settleTime = 0.2, preAction = { checkCombat() }))
            if (consumed) {
                recordResonanceUse()
                return true
            }
            logger.info("rover: electric enhanced resonance attempt ${attempt + 1} not confirmed")
        }
        return false
    }

    fun performSpectroRoutine() {
        if (hasIntro) continuesNormalAttack(1.0)
        waitDown()
        spectroRoutineAftertuneCombo()
        clickEcho(timeOut = 0.0)
        if (isForteFull()) {
            checkCombat()
            if (resonanceAvailable() && clickResonance().clicked) {
                continuesNormalAttack(1.4)
                sleep(0.1)
            }
        }
        checkCombat()
        if (!clickLiberation(sendClick = true)) clickResonance()
    }

    fun spectroRoutineAftertuneCombo() {
        heavyAttack()
        sleep(0.4)
        continuesNormalAttack(0.7)
    }

    /** Python returns True only through `return` after a clicked resonance (None otherwise). */
    fun performHavocRoutine(): Boolean {
        waitDown()
        heavyClickForte { isMouseForteFull() }
        clickLiberation(sendClick = true)
        // Python `return` (None) here: do_perform then still switches.
        if (clickResonance(sendClick = true).clicked) return false
        if (!clickEcho()) click()
        continuesNormalAttack(1.1 - timeElapsedAccountingForFreeze(lastSwitchTime))
        return false
    }

    fun initWind() {
        useSkyfallSeverance = task.hasChar("Cartethyia") != null && task.hasChar(Phoebe::class.java) != null
    }

    fun performWindRoutine() {
        if (!(hasIntro && windRoutineClickWhileFlying(2.0))) {
            windRoutineWaitDown(checkForteFull = false)
            if (resonanceAvailable() && !isForteFull()) {
                clickEcho(timeOut = 0.0)
                val start = timeNow()
                var flying = false
                while (timeNow() - start < 1) {
                    sendResonanceKey(interval = 0.1)
                    task.nextFrame()
                    click(interval = 0.1)
                    flying = windRoutineFlying()
                    if (flying) break
                }
                val useSkyfallSeverance = useSkyfallSeverance
                if (flying) windRoutineClickWhileFlying(if (useSkyfallSeverance) 1.6 else 1.74)
                if (useSkyfallSeverance && clickResonance(sendClick = false).clicked) windRoutineClickWhileFlying(1.0)
            }
        }
        clickLiberation(sendClick = true)
        windRoutineWaitDown()
    }

    fun windRoutineClickWhileFlying(duration: Double, interval: Double = 0.1): Boolean {
        val start = timeNow()
        while (timeNow() - start < duration) {
            if (!windRoutineFlying()) return false
            click(interval = 0.1)
            sleep(interval)
        }
        return true
    }

    fun windRoutineFlying(): Boolean {
        if (task.hasLavitator) return flying()
        else if (currentResonance() > 0.15) return true
        return false
    }

    fun windRoutineWaitDown(checkForteFull: Boolean = true): Boolean {
        if (windRoutineFlying()) {
            if (task.hasLavitator) {
                waitDown()
            } else {
                task.waitUntil({ currentResonance() < 0.15 }, postAction = { click(interval = 0.1, afterSleep = 0.01) }, timeOut = 2.5)
            }
        }
        if (checkForteFull) {
            sleep(0.03)
            if (isForteFull()) sendResonanceKey()
        } else {
            sleep(0.01)
        }
        return true
    }

    fun performBasicRoutine() {
        if (hasIntro) continuesNormalAttack(introMotionFreezeDuration + 0.2)
        waitDown()
        clickEcho()
        val liber = clickLiberation(sendClick = true)
        val res = clickResonance(sendClick = true).clicked
        if (!(liber || res)) continuesNormalAttack(1.0)
    }
}
