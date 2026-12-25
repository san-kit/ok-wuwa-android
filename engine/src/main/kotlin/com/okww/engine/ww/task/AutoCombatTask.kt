package com.okww.engine.ww.task

import com.okww.engine.task.TaskDisabledException
import com.okww.engine.ww.chars.CharFactory
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.combat.CharDeadException
import com.okww.engine.ww.combat.NotInCombatException
import com.okww.engine.ww.rethrowIfControl
import com.okww.engine.ww.timeNow

/** Port of src/task/AutoCombatTask.py: auto combat in the Abyss, the open world, etc. */
open class AutoCombatTask : BaseCombatTask() {
    override val isTrigger: Boolean get() = true
    override val ownsSwitchHealerConfig: Boolean get() = true
    override val name = "⚔️ Auto Combat"
    override val description = "Enable auto combat in Abyss, Game World etc"
    override val icon: String? = "combat"

    @Volatile
    private var resetCombatOnRun = false
    var lastIsClick = false
    var opIndex = 0
    var charFeaturesWarmedUp = false

    init {
        defaultConfig.clear()
        defaultConfig["_enabled"] = true
        triggerInterval = 0.1
        defaultConfig["Auto Target"] = true
        defaultConfig["Use Liberation"] = true
        defaultConfig["Check Levitator"] = true
        defaultConfig["Switch to Healer before and after Combat"] = true
        configDescription["Auto Target"] = "Turn off to enable auto combat only when manually target enemy using middle click"
        configDescription["Use Liberation"] = "Do not use Liberation in Open World to Save Time"
        configDescription["Check Levitator"] = "Toggle the levitator and verify if the character is floating"
        configDescription["Switch to Healer before and after Combat"] = "Better Chance to Keep Character Alive"
    }

    override fun disable() {
        // The UI thread only invalidates state; the executor performs the reset.
        resetCombatOnRun = true
        super.disable()
    }

    fun resetAutoCombat(reason: String) {
        resetCombatOnRun = false
        resetToFalse(reason)
        chars = mutableListOf(null, null, null)
        freezeDurations = ArrayList()
    }

    fun warmUpCharFeatures() {
        if (charFeaturesWarmedUp) return
        try {
            for (charName in CharFactory.charNames) getFeatureByName(charName)
        } catch (e: Exception) {
            e.rethrowIfControl()
            logWarning("warm_up_char_features failed: $e")
            return
        }
        charFeaturesWarmedUp = true
        logInfoQuiet("warm_up_char_features loaded ${CharFactory.charNames.size} character templates")
    }

    override fun run(): Any? {
        if (resetCombatOnRun) resetAutoCombat("auto combat restarted")
        try {
            return runAutoCombat()
        } catch (e: TaskDisabledException) {
            resetAutoCombat("auto combat disabled")
            throw e
        }
    }

    fun runAutoCombat(): Boolean {
        warmUpCharFeatures()
        var ret = false
        if (!scene.inTeam { inTeamAndWorld() }) {
            resetAutoCombat("not in team and world")
            return ret
        }
        useLiberation = config.getBool("Use Liberation")
        if (!useLiberation && !inWorld()) useLiberation = true // open world only
        val combatStart = timeNow()
        var switchedToHealer = false
        while (inCombat()) {
            ret = true
            try {
                if (!switchedToHealer) {
                    switchHealer()
                    switchedToHealer = true
                }
                val current = getCurrentChar()
                if (current == null) {
                    // phone: the party HUD can be unreadable for a frame (effects over the portraits)
                    nextFrame()
                    continue
                }
                current.perform()
            } catch (e: CharDeadException) {
                logError(tr("Characters dead"), notify = true)
                break
            } catch (e: NotInCombatException) {
                logInfoQuiet("auto_combat_task_out_of_combat ${(timeNow() - combatStart).toInt()} $e")
                break
            }
        }
        if (ret) {
            combatEnd()
            switchHealer()
        }
        return ret
    }

    fun realmPerform() {
        if (!lastIsClick) {
            if (opIndex % 10 == 0) sendKeyAndWaitAnimation("4", { inIllusiveRealm() }, enterAnimationWait = 0.2)
            else click()
        } else {
            if (available("liberation")) sendKeyAndWaitAnimation(getLiberationKey(), { inIllusiveRealm() })
            else if (available("echo")) sendKey(getEchoKey())
            else if (available("resonance")) sendKey(getResonanceKey())
            else if (isConFull() && inTeam().inTeam) sendKeyAndWaitAnimation("2", { inIllusiveRealm() })
        }
        lastIsClick = !lastIsClick
        opIndex += 1
        sleep(0.02)
    }
}
