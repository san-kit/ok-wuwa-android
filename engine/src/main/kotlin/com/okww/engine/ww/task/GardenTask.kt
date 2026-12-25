package com.okww.engine.ww.task

import com.okww.engine.core.Box
import com.okww.engine.ww.Labels

/** Port of src/task/GardenTask.py. */
open class GardenTask : BaseWWTask(), WWOneTimeTask {
    companion object {
        val GARDEN_TARGET_POINTS = Regex("6000")
        val SAVE_AND_EXIT = Regex("Save ?& ?Exit|保存并退出|保存並退出", RegexOption.IGNORE_CASE)
        /** Text on the garden board and its popups (phone check for "started inside a run"). */
        val GARDEN_TEXT = Regex(
            "Dreamland|Phase|Next Day|Coupon|Revenue|Strange Encounter|not interested|Hide this interface|" +
                "Recruit|Weekly Activity|Highest Yield|of the Week|Save ?& ?Exit|Finalize|梦境|阶段|下一天",
            RegexOption.IGNORE_CASE,
        )
        /** `[label.value for label in Labels if label.value.startswith("garden_")]`, in Labels.py order. */
        val GARDEN_LABELS = listOf(
            Labels.garden_confirm, Labels.garden_continue_game, Labels.garden_get_confirm_gray, Labels.garden_get_gold,
            Labels.garden_get_purple, Labels.garden_get_skip, Labels.garden_new_stage, Labels.garden_next_day,
            Labels.garden_not_interested, Labels.garden_not_interested_confirm, Labels.garden_shop_buy,
            Labels.garden_shop_close, Labels.garden_start_game, Labels.garden_tip_close, Labels.garden_unpause,
        )
    }

    // ok-ww's "🎡 自动周常乐园" has no English catalog entry (es/ja/ko translate it as "auto weekly garden").
    override val name = "🎡 Auto Weekly Garden"
    override val icon: String? = "garden"
    override val groupName: String? = "Daily Activities"
    override val description = "Detect and click garden actions until the task is stopped."
    val gardenFeatures = GARDEN_LABELS
    val gardenPriorityFeatures = listOf("garden_get_skip", "garden_not_interested_confirm")

    /** The phone draws the garden pages up to ~10 px off the PC layout: widen the search a little there. */
    private val mobile get() = executor.interaction is com.okww.engine.ww.MobileInteraction
    private val hv get() = if (mobile) 0.006 else 0.0
    private val vv get() = if (mobile) 0.012 else 0.0
    private val STALL_MS = 120_000L

    override fun run(): Any? {
        startOneTimeTask()
        if (mobile && inGardenRun()) {
            // Started inside a run (e.g. after a stop): its popups ignore BACK, so ensureMain could not leave it.
            logInfo("already in the garden, continuing the run")
        } else {
            ensureMain()
            openGardenWeeklyPage()
            if (isWeeklyGardenCompleted()) {
                logInfo(tr("Garden task completed; limit reached"), notify = true)
                return null
            }
            click(0.246, 0.486, afterSleep = 1.0)
        }
        var lastKnown = System.currentTimeMillis()
        while (true) {
            sleep(0.1)
            // Phone: the small garden_next_day template can false-match the result page, so that page is checked first.
            val result = if (mobile) resultButtons() else null
            val target = if (result == null) findBestGardenFeature() else null
            sleep(0.2)
            // Never spin forever on a screen this task does not know (e.g. a layout change): DailyTask continues.
            if (target != null || result != null) lastKnown = System.currentTimeMillis()
            else if (System.currentTimeMillis() - lastKnown > STALL_MS) {
                screenshot("garden_stalled")
                throw IllegalStateException("Garden: no known garden screen for ${STALL_MS / 1000} s")
            }
            if (target != null) {
                handleTarget(target)
            } else {
                val buttons = result ?: resultButtons()
                if (buttons != null) {
                    val (gardenRestart, gardenBack) = buttons
                    lastKnown = System.currentTimeMillis()
                    // wait, a too fast click can miss [Back to Home] on the [Challenge Failed] page
                    sleep(2.0)
                    val texts = ocr(0.373, 0.346, 0.859, 0.615)
                    logInfo(tr("Garden finished: {texts}").pyFormat("texts" to texts))
                    if (isGardenDone(texts)) {
                        click(gardenBack, afterSleep = 1.0)
                        if (waitFeature("garden_start_game", horizontalVariance = hv, verticalVariance = vv, settleTime = 1.0, timeOut = 5.0) != null) {
                            // the phone garden ignores BACK: its X leads back to the Activity page
                            if (mobile) tapGardenClose() else back(afterSleep = 1.0)
                        }
                        if (waitBook("gray_book_quest", timeOut = 30.0) != null) {
                            click(0.927, 0.893, afterSleep = 2.0)
                            click(0.927, 0.893, afterSleep = 1.0)
                        }
                        break
                    } else {
                        click(gardenRestart, afterSleep = 1.0)
                    }
                }
                sleep(0.2)
            }
        }
        logInfo(tr("Garden task completed; limit reached"), notify = true)
        return null
    }

    /** One garden screen element of the run loop (port of the loop body of GardenTask.run). */
    private fun handleTarget(target: Box) {
        infoSet("current task", target.name)
        if (target.name == "garden_get_skip") {
            sleep(1.0)
            logInfo(tr("click garden_get_confirm"))
            val gold = findOne("garden_get_gold", horizontalVariance = 0.9)
            if (gold != null) click(gold, afterSleep = 1.0)
            else {
                val purple = findOne("garden_get_purple", horizontalVariance = 0.9)
                if (purple != null) click(purple, afterSleep = 1.0)
                else click(0.5, 0.2, afterSleep = 1.0)
            }
            click(getBoxByName("garden_get_confirm_gray"), afterSleep = 1.0)
            return
        } else if (target.name == "garden_not_interested") {
            val notInterested = findFeature("garden_not_interested", verticalVariance = 0.4)
            click(notInterested.last(), afterSleep = 1.0)
            click(getBoxByName("garden_not_interested_confirm"), afterSleep = 1.0)
            return
        } else if (target.name == "garden_start_game") {
            // At Garden Entrance, choose blessing1
            _chooseFirstBlessing()
        }
        logInfo(tr("click {name} {confidence:.3f}").replace("{name}", target.name.toString())
            .replace("{confidence:.3f}", "%.3f".format(target.confidence)))
        click(target, afterSleep = 1.0)
    }

    /**
     * Phone: one step out of the garden. BACK does nothing on its pages, so ensureMain alone cannot leave it.
     * Popups are answered as the run loop would (never "Proceed to Next Day" or a purchase), the pause menu takes
     * "Save & Exit" (the run is kept and continued next time), the result page "Return", and the board and the
     * entrance their X at the top right. Acts only on a garden screen (template and garden text); true when it did.
     */
    fun leaveStep(): Boolean {
        if (!mobile || !inGardenRun()) return false
        val unpause = findOne("garden_unpause", horizontalVariance = hv, verticalVariance = vv)
        if (unpause != null) {
            // pause menu: Save & Exit / Finalize / Restart / Resume, Save & Exit leftmost
            val save = ocr(0.0, 0.4, 0.75, 0.75, match = SAVE_AND_EXIT, log = false).firstOrNull()
            logInfo("leaving the garden: save & exit")
            if (save != null) click(save, afterSleep = 2.0)
            else {
                val s = height / 1080.0
                tapFrame(unpause.x + unpause.width / 2.0 - 862 * s, unpause.y + unpause.height / 2.0 + 40 * s)
                sleep(2.0)
            }
            return true
        }
        resultButtons()?.let { (_, gardenBack) ->
            logInfo("leaving the garden: result page, return")
            click(gardenBack, afterSleep = 2.0)
            return true
        }
        val target = findBestGardenFeature() ?: return false
        when (target.name) {
            "garden_start_game" -> {
                logInfo("leaving the garden: entrance")
                tapGardenClose()
            }
            "garden_next_day" -> {
                if (target.confidence < 0.9) return false
                logInfo("leaving the garden: board, pause menu")
                tapGardenClose()
            }
            "garden_shop_buy", "garden_shop_close" -> {
                val close = findOne("garden_shop_close", horizontalVariance = hv, verticalVariance = vv)
                click(close ?: getBoxByName("garden_shop_close"), afterSleep = 1.0)
            }
            else -> handleTarget(target)
        }
        return true
    }

    /** Phone: the X at the top right of the garden board (opens the pause menu) and entrance (back to Activity). */
    private fun tapGardenClose() {
        val s = height / 1080.0
        val right = width - executor.featureSet.uiInsetRight * width
        tapFrame(right - 112 * s, 64 * s)
        sleep(2.0)
    }

    /** "Try Again" and "Return" of the run result page (a_garden_restart, a_garden_back), or null. */
    private fun resultButtons(): Pair<Box, Box>? {
        val gardenRestart = findOne("a_garden_restart", horizontalVariance = hv, verticalVariance = vv)
        val gardenBack = findOne("a_garden_back", horizontalVariance = hv, verticalVariance = vv)
        return if (gardenRestart != null && gardenBack != null) gardenRestart to gardenBack else null
    }

    /** A garden screen (template) with garden text on it (OCR), so a stray template match in the world never counts. */
    private fun inGardenRun(): Boolean {
        val result = resultButtons()
        // the small "next day" template alone is not enough (it can match unrelated screens weakly)
        val best = if (result == null) findBestGardenFeature()?.takeIf { it.name != "garden_next_day" || it.confidence >= 0.9 } else null
        if (result == null && best == null) return false
        val text = ocr(match = GARDEN_TEXT, log = false)
        logDebug("garden check: result=${result != null} best=${best?.name} text=${text.map { it.name }}")
        return text.isNotEmpty()
    }

    fun openGardenWeeklyPage() {
        openF2Book("gray_book_quest")
        sleep(1.0)
        click(0.343, 0.129, afterSleep = 1.0)
        click(0.927, 0.893, afterSleep = 3.0)
        click(0.927, 0.893, afterSleep = 2.0)
    }

    fun isWeeklyGardenCompleted(): Boolean {
        val current = ocr(0.102, 0.793, 0.284, 0.956, match = GARDEN_TARGET_POINTS)
        logInfo(tr("Garden current: {current}").pyFormat("current" to current))
        return current.isNotEmpty()
    }

    fun isGardenDone(texts: List<Box>): Boolean {
        val text = texts.joinToString(" ") { it.name.toString() }
        val pattern = GARDEN_TARGET_POINTS.pattern
        var count = 0
        var idx = text.indexOf(pattern)
        while (idx >= 0) {
            count++
            idx = text.indexOf(pattern, idx + pattern.length)
        }
        return count != 1
    }

    fun findBestGardenFeature(): Box? {
        val matches = ArrayList<Box>()
        for (featureName in gardenFeatures) {
            if (!featureExists(featureName)) continue
            if (featureName == "garden_get_confirm_gray" || featureName == "garden_not_interested_confirm") continue
            if (featureName == "garden_not_interested") matches.addAll(findFeature(featureName, horizontalVariance = hv, verticalVariance = 0.4))
            else matches.addAll(findFeature(featureName, horizontalVariance = hv, verticalVariance = vv))
        }
        for (priorityFeature in gardenPriorityFeatures) {
            val priorityMatches = matches.filter { it.name == priorityFeature }
            if (priorityMatches.isNotEmpty()) return priorityMatches.maxBy { it.confidence }
        }
        return matches.maxByOrNull { it.confidence }
    }

    /** At Garden Entrance, choose first blessing */
    fun _chooseFirstBlessing() {
        // click blessing button
        click(965.0 / 1920, 860.0 / 1080, afterSleep = 2.0)
        // choose blessing1 (Add-on)
        click(700.0 / 1920, 666.0 / 1080, afterSleep = 2.0)
        // confirm
        click(1600.0 / 1920, 900.0 / 1080, afterSleep = 2.0)
    }
}
