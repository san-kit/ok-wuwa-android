package com.okww.engine.ww.task

import com.okww.engine.core.ColorRange
import com.okww.engine.core.ColorUtil
import com.okww.engine.core.ImageUtil
import com.okww.engine.task.Config
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/** ForgeryTask.py material_box_color */
val materialBoxColor = ColorRange.rgb(45, 75, 45, 75, 45, 75)

/** Port of src/task/ForgeryTask.py. */
open class ForgeryTask : DomainTask() {
    override val name = "⚒️ Forgery Challenge"
    override val icon: String? = "forgery"
    override val groupName: String? = "Daily Activities"
    override val description = "Farms the selected Forgery Challenge. Must be able to teleport (F2)."
    override val supportScheduleTask = true
    override var staminaOnce = 40
    val structure = listOf(5, 5, 5, 5)
    val totalNumber = structure.sum()
    var materialMat: Mat? = null

    init {
        defaultConfig.clear()
        defaultConfig["Which Forgery Challenge to Farm"] = 1 // starts with 1
        configDescription.clear()
        configDescription["Which Forgery Challenge to Farm"] = "The Forgery Challenge number in the F2 list."
    }

    override fun run(): Any? {
        super.run()
        makeSureInWorld()
        farmForgery()
        return null
    }

    fun farmForgery(daily: Boolean = false, usedStamina: Int = 0, config: Config? = null) {
        val mustUse = if (daily) 180 - usedStamina else 0
        val cfg = config ?: this.config
        val serial = cfg.getInt("Which Forgery Challenge to Farm")
        farmDomainWithRecoveryLoop(mustUse, { teleportIntoDomain(serial, daily) })
    }

    fun purificationMaterial() {
        sendKey("esc") // open world: the Terminal (BaseWWTask.sendKey maps Esc by context)
        sleep(1.0)
        clickRelative(0.62, 0.7)
        sleep(1.0)
        val box = boxOfScreen(243.0 / 2560, 162.0 / 1440, 928.0 / 2560, 559.0 / 1440, name = "ascension_materials")
        drawBoxes(box.name, box)
        waitBook()
        val mat = materialMat
        if (mat != null) {
            val target = waitUntil({ findOne(template = mat, box = box, threshold = 0.7) }, timeOut = 1.0)
            if (target != null) clickBox(target, afterSleep = 1.0)
        }
        clickRelative(0.75, 0.90, afterSleep = 1.0)
        ensureMain()
    }

    fun teleportIntoDomain(serialNumber: Int, @Suppress("UNUSED_PARAMETER") daily: Boolean = false) {
        openBossBook("ningsu")
        infoSet("Teleport to Forgery Challenge", serialNumber - 1)
        if (serialNumber > totalNumber) {
            throw IndexOutOfBoundsException(tr("Index out of range, max is {total_number}").pyFormat("total_number" to totalNumber))
        }
        if (!clickOnBookTarget(serialNumber, totalNumber, structure)) requireDirectEntry("Forgery Challenge", serialNumber)
        clickSoloChallenge(0.891, 0.910, relative = false)
        clickTeamChallenge()
        waitInTeamAndWorld(timeOut = teleportTimeout)
    }

    fun getMaterialMat() {
        val minWidth = widthOfScreen(80.0 / 2560)
        val minHeight = heightOfScreen(80.0 / 1440)
        val box = boxOfScreen(2205.0 / 2560, 566.0 / 1440, 2357.0 / 2560, 984.0 / 1440)
        drawBoxes(box.name, box)
        val f = frame ?: return
        val materialBoxes = ColorUtil.findColorRectangles(f, materialBoxColor, minWidth, minHeight, box = box, threshold = 0.6)
        if (materialBoxes.isNotEmpty()) {
            val boxStart = widthOfScreen(20.0 / 2560)
            val boxLen = widthOfScreen(90.0 / 2560)
            val target = materialBoxes.minBy { it.y }
            logger.info("Found ${materialBoxes.size} material boxes, selected target at y=${target.y}")
            val matBox = target.copy(boxStart, boxStart, boxLen - target.width, boxLen - target.height, "material_mat")
            drawBoxes(matBox.name, matBox)
            val resized = Mat()
            Imgproc.resize(ImageUtil.crop(f, matBox), resized, Size(0.0, 0.0), 1.1, 1.1, Imgproc.INTER_LINEAR)
            materialMat = resized
        }
    }
}

/** Port of src/task/SimulationTask.py. */
open class SimulationTask : DomainTask() {
    override val name = "🧪 Simulation Challenge"
    override val icon: String? = "simulation"
    override val groupName: String? = "Daily Activities"
    override val description = "Farms the selected Simulation Challenge. Must be able to teleport (F2)."
    override val supportScheduleTask = true
    override var staminaOnce = 40

    init {
        defaultConfig.clear()
        defaultConfig["Material Selection"] = "Shell Credit"
        val materialOptionList = listOf("Resonator EXP", "Weapon EXP", "Shell Credit")
        configType["Material Selection"] = com.okww.engine.task.ConfigType("drop_down", materialOptionList)
        configDescription.clear()
        configDescription["Material Selection"] = "Resonator EXP / Weapon EXP / Shell Credit"
    }

    override fun run(): Any? {
        super.run()
        makeSureInWorld()
        farmSimulation()
        return null
    }

    fun farmSimulation(daily: Boolean = false, usedStamina: Int = 0, config: Config? = null) {
        val mustUse = if (daily) 180 - usedStamina else 0
        val cfg = config ?: this.config
        val selection = cfg.getString("Material Selection")
        farmDomainWithRecoveryLoop(mustUse, { teleportIntoDomain(selection) })
    }

    fun teleportIntoDomain(selection: String) {
        openBossBook("moni")
        infoSet("Target Simulation Challenge", selection)
        val index = when (selection) {
            "Resonator EXP" -> 0
            "Weapon EXP" -> 1
            else -> 2 // 'Shell Credit'
        }
        if (executor.interaction is com.okww.engine.ww.MobileInteraction) {
            // Phone: tapping the scrollbar does not scroll; fling to the bottom, where the last region's three rows
            // (Resonator EXP, Weapon EXP, Shell Credit) are the last three buttons.
            flingBookListToBottom()
            val buttons = bookProceedButtons()
            if (buttons.size < 3) throw IllegalStateException(tr("can't find boss_proceed"))
            click(buttons[buttons.size - 3 + index], afterSleep = 1.0)
        } else {
            // go bottom
            click(0.9730, 0.8806, afterSleep = 1.0)
            // click target
            click(0.898, 0.533 + index * 0.14, afterSleep = 1.0)
        }
        clickSoloChallenge(0.93, 0.90, relative = true)
        clickTeamChallenge()
        waitInTeamAndWorld(timeOut = teleportTimeout)
    }
}
