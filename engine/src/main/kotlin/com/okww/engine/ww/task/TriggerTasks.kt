package com.okww.engine.ww.task

import com.okww.engine.core.Box
import com.okww.engine.ww.timeNow

/** Port of src/task/AutoPickTask.py: presses F on pick-ups in the open world (white/black lists for dialogs). */
open class AutoPickTask : BaseWWTask() {
    override val isTrigger: Boolean get() = true
    override val name = "🌸 Auto Pick"
    override val description = "Auto Pick Flowers in Game World"
    override val icon: String? = "pickup"

    init {
        defaultConfig["_enabled"] = true
        defaultConfig["Pick Up White List"] = listOf("吸收", "Absorb")
        defaultConfig["Pick Up Black List"] = listOf("开始合成", "领取奖励", "Claim", "合成台", "开始烹饪")
    }

    fun sendFs() {
        scene.resetAbyssStart()
        sendKey("f")
        sleep(0.2)
        sendKey("f")
        sleep(0.2)
        sendKey("f")
        sleep(0.2)
    }

    /** Interaction list (PC F prompt, see BaseWWTask.findInteractIcon). Python returns True/False/None. */
    override fun run(): Any? {
        // Phone: the interaction entry is searched in a large area (PC: the F glyph in a small box). Checked on every
        // captured frame (up to 120 a second) that cost three CPU cores; ten checks a second, Auto Combat's pace,
        // still catch every pick-up (a found entry is handled within this run).
        if (triggerInterval == 0.0 && executor.interaction is com.okww.engine.ww.MobileInteraction) triggerInterval = PHONE_TRIGGER_INTERVAL
        if (!scene.inTeam { inTeamAndWorld() }) {
            scene.resetAbyssStart()
            return null
        }
        val combat = getTaskByClass(AutoCombatTask::class.java)!!
        val start = timeNow()
        while (timeNow() - start < 1) {
            // phone: the first interaction entry's icon (PC: the F glyph, white when selected)
            var f: Box? = findInteractIcon() ?: return combat.checkAbyssStart(false)
            // Match only the selected interaction's icon, independent of its text.
            val iconSearch = f!!.copy(xOffset = -f.width * 0.5, widthOffset = f.width * 1.0, heightOffset = f.height * 1.0, yOffset = -f.height * 0.5)
            if (findOne("pick_up_xinyao_icon", box = iconSearch, threshold = 0.8) != null) {
                combat.checkAbyssStart(true)
                return false
            }
            val dialogSearch = iconSearch.copy(name = "search_dialog")
            @Suppress("UNUSED_VARIABLE")
            val textArea = dialogSearch.copy(xOffset = dialogSearch.width, widthOffset = f.width * 6, heightOffset = 0, yOffset = 0)
            val dialog3Dots = findFeature("dialog_3_dots", box = dialogSearch, threshold = 0.6)
            if (dialog3Dots.isNotEmpty()) {
                val whiteList = config.getList("Pick Up White List")
                if (whiteList.isNotEmpty()) {
                    f = findFWithText(whiteList)
                    if (f != null) {
                        logInfoQuiet("found Pick Up White List $f")
                        sendFs()
                        return true
                    }
                }
            } else {
                val blackList = config.getList("Pick Up Black List")
                if (blackList.isNotEmpty()) {
                    f = findFWithText(blackList)
                    if (f != null) {
                        logInfoQuiet("found Pick Up Black List: $f")
                        combat.checkAbyssStart(true)
                        return false
                    }
                }
                sendFs()
                return true
            }
            combat.checkAbyssStart(true)
            nextFrame()
        }
        return null
    }
}

/** Seconds between Auto Pick checks on the phone. */
const val PHONE_TRIGGER_INTERVAL = 0.1

/** Port of src/task/AutoLoginTask.py. */
open class AutoLoginTask : BaseWWTask() {
    override val isTrigger: Boolean get() = true
    override val name = "🔑 Auto Login"
    override val description = "Auto Login After Game Starts"
    override val icon: String? = "login"

    init {
        defaultConfig.clear()
        defaultConfig["_enabled"] = true
        triggerInterval = 5.0
    }

    override fun run(): Any? {
        if (loggedIn) return null
        if (scene.inTeam { inTeamAndWorld() }) {
            loggedIn = true
            return null
        }
        return waitLogin()
    }
}

/** Port of src/task/SkipDialogTask.py (class AutoDialogTask): skips quest dialogs. */
open class AutoDialogTask : SkipBaseTask() {
    override val isTrigger: Boolean get() = true
    override val name = "⏭️ Skip Dialog during Quests"
    override val icon: String? = "skip-dialog"
    var skip: Box? = null

    init {
        defaultConfig.clear()
        defaultConfig["_enabled"] = true
        triggerInterval = 0.5
    }

    override fun run(): Any? {
        if (scene.inTeam { inTeamAndWorld() }) return null
        if (findOne("revive_confirm_hcenter_vcenter", threshold = 0.8) != null) return null
        if (checkSkip()) return null
        skipMessage()
        return null
    }

    fun skipMessage() {
        if (findOne("message", horizontalVariance = 0.15) != null) {
            val messageDialog = findOne("message_dialog", verticalVariance = 0.4, horizontalVariance = 0.2) ?: return
            val target = messageDialog.copy(yOffset = 2.5 * messageDialog.height)
            target.width = widthOfScreen(0.63)
            click(target, afterSleep = 0.2)
            logInfo("click $target")
        }
    }
}

/** Port of src/task/FastTravelTask.py: clicks Fast Travel on the map. */
open class FastTravelTask : BaseWWTask() {
    override val isTrigger: Boolean get() = true
    override val name = "✈️ Fast Travel"
    override val description = "Auto Click Fast Travel in Map"
    override val icon: String? = "fast-travel"
    val match: List<Any> = listOf(Regex("Travel"), "快速旅行", "前往", "Proceed")

    init {
        defaultConfig.clear()
        defaultConfig["_enabled"] = false
    }

    override fun run(): Any? {
        val travel = findOne("gray_teleport")
        if (travel != null) {
            val results = ocr(box = boxOfScreen(0.7, 0.89, 1.0, 1.0), match = match)
            if (results.isNotEmpty()) {
                logDebug("has result")
                clickTravalButton()
                return true
            }
        }
        return null
    }
}
