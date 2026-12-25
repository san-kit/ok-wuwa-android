package com.okww.engine.ww.task

import com.okww.engine.core.Box
import com.okww.engine.core.pyRound
import com.okww.engine.task.TaskDisabledException
import com.okww.engine.ww.rethrowIfControl

/** The confirmation may have been delivered: never use another box because recognition failed. */
class EchoBoxResultUncertain(msg: String, cause: Throwable? = null) : RuntimeException(msg, cause)

/**
 * Port of src/task/EchoBoxMixin.py: the Daily Task's echo box step, confirming at most one box per call.
 * A Kotlin interface with default methods; the implementing class must be a [BaseWWTask] (like [WWOneTimeTask]).
 */
interface EchoBoxMixin {
    companion object {
        val BOX_FEATURES: List<String> = (1..7).map { "echo_box_item_$it" } + "echo_box_item_1_selected"
        val SPECIAL_FEATURES = listOf("echo_box_special_normal", "echo_box_special_hover", "echo_box_special_selected")
        const val STEP_TIMEOUT = 10.0
        /** Game text is separate from the app language; zh_TW OCR may be converted to zh_CN by the framework. */
        val GAME_TEXT: Map<String, Map<String, String>> = mapOf(
            "zh_CN" to mapOf(
                "special" to "特殊", "use" to "使用", "confirm" to "确认", "cancel" to "取消",
                "quantity" to "使用数目", "reward" to "点击空白处继续",
            ),
            "zh_TW" to mapOf(
                "special" to "特殊", "use" to "使用", "confirm" to "確認|确认", "cancel" to "取消",
                "quantity" to "使用數目|使用数目", "reward" to "點擊空白處繼續|点击空白处继续",
            ),
            "en_US" to mapOf(
                "special" to "Special", "use" to "Use", "confirm" to "Confirm", "cancel" to "Cancel",
                "quantity" to "Quantity(?:\\s+to\\s+Use)?|Use\\s+(?:Amount|Quantity)|Amount",
                "reward" to "(?:Click|Tap)\\s+(?:anywhere|(?:the\\s+)?blank\\s+(?:area|space))" +
                    "\\s+to\\s+(?:continue|close)|Click\\s+to\\s+Continue",
            ),
        )

        /** Quantity OCR region under the item cell, from the icon match position and scale. */
        fun quantityRegion(target: Box): Box {
            // Reference 2048x1152; the icon crop is 130x115 at offset (10, 28) inside the 155x190 item cell; the
            // selected template uses the same layout.
            val sx = target.width / 130.0
            val sy = target.height / 115.0
            return Box(
                pyRound(target.x - 5 * sx), pyRound(target.y + 122 * sy), pyRound(150 * sx), pyRound(39 * sy),
                name = "echo_box_quantity"
            )
        }

        /** Removes whitespace so the same name does not differ by spaces or line breaks. */
        fun cleanText(text: String): String = text.replace(Regex("\\s+"), "")
    }

    private val echoBoxTask: BaseWWTask get() = this as BaseWWTask

    /** Reuses one status row; each step overwrites the previous one. */
    fun _echoBoxStep(text: String) = with(echoBoxTask) {
        infoSet("current task", text)
        logInfo(text)
    }

    fun _echoBoxPattern(key: String): Regex =
        Regex("^\\s*(?:" + GAME_TEXT[echoBoxTask.gameLang]!![key] + ")\\s*$", RegexOption.IGNORE_CASE)

    /**
     * True on success, false without boxes or for an unsupported game language; throws when uncertain.
     * The confirmation is sent once. Once the reward appears it only waits for the verification.
     */
    fun useOneEchoBox(): Boolean { with(echoBoxTask) {
        if (gameLang !in GAME_TEXT) {
            logInfo(tr("Echo box skipped: unsupported game language."))
            return false
        }
        openSpecialInventory()
        _echoBoxStep(tr("Looking for an Echo box on the current page"))
        // Only the current screen, the item list is not scrolled.
        var matches = findVisibleBoxes()
        if (matches.isEmpty()) {
            sleep(0.5)
            nextFrame()
            matches = findVisibleBoxes()
        }
        if (matches.isEmpty()) {
            logInfo(tr("No Echo boxes found on the current page."))
            return false
        }

        val target = matches[0]
        logDebug("Echo box template: ${target.name}, position: ${target.x}, ${target.y}")
        clickBox(target, downTime = 0.15, afterSleep = 0.5)
        val quantityBox = quantityRegion(target)
        val (originalName, originalCount) = readInventoryItem(quantityBox)
        logDebug("Echo box before use: $originalName ($originalCount)")
        screenshot("DailyEchoBox_before")

        useBoxOnce(originalCount!!)
        // Wait for the count to actually drop by one; two frames of the old count are not proof of no use.
        readInventoryItem(quantityBox, originalName = originalName, originalCount = originalCount)
        screenshot("DailyEchoBox_success")
        logInfo(tr("Used one Echo box and verified its consumption."))
        return true
    } }

    /** Locates the Special tab (normal, hover or selected icon), scrolling the category sidebar if needed. */
    fun openSpecialInventory(): Boolean { with(echoBoxTask) {
        _echoBoxStep(tr("Opening the Bag and locating the Special tab"))
        sendKey(keyConfig["Bag Key"] ?: "b", afterSleep = 1.0) // phone: Terminal -> Backpack (BaseWWTask.openBackpack)
        val sidebar = boxOfScreen(0.015, 0.10, 0.07, 0.95)

        fun locateSpecial(): Box? {
            for (feature in SPECIAL_FEATURES) {
                val box = findOne(feature, box = sidebar, threshold = 0.85, useGrayScale = true)
                if (box != null) return box
            }
            return null
        }

        var target = waitUntil({ locateSpecial() }, timeOut = 2.0, settleTime = 0.0)
        if (target == null) {
            val anchor = waitFeature(
                // The unselected resource category scores about 0.63 in gray; this anchor only locates the sidebar.
                "echo_box_sidebar_anchor", box = sidebar, threshold = 0.6, useGrayScale = true,
                timeOut = STEP_TIMEOUT, raiseIfNotFound = true,
            )!!
            val (anchorX, anchorY) = anchor.center()
            _echoBoxStep(tr("Scrolling the Bag category sidebar"))
            for (i in 0 until 10) {
                _echoBoxScrollSidebar(anchorX, anchorY)
                sleep(0.3)
                nextFrame()
                target = locateSpecial()
                if (target != null) break
            }
        }
        if (target == null) throw IllegalStateException(tr("Could not find the Special tab in the Bag."))
        clickBox(target, downTime = 0.15, afterSleep = 0.5)
        waitUntil({ isSpecialInventory() }, timeOut = STEP_TIMEOUT, settleTime = 0.3, raiseIfNotFound = true)
        return true
    } }

    /**
     * Python holds the background sidebar for PostMessage input and otherwise scrolls normally; on the phone
     * (neither PostMessage nor pynput) the plain scroll branch applies.
     */
    fun _echoBoxScrollSidebar(x: Int, y: Int) = with(echoBoxTask) {
        _echoBoxCheckScrollFocus()
        move(x, y)
        sleep(0.2)
        _echoBoxCheckScrollFocus()
        scroll(x, y, -1)
    }

    /** Python: pynput input needs the game in the foreground. Not applicable to the phone interaction. */
    fun _echoBoxCheckScrollFocus() {}

    /** Confirms the Bag page by the category title (not the quantity or reward popups). */
    fun isSpecialInventory(): Boolean { with(echoBoxTask) {
        // OCR reads the title and the capacity as one line, e.g. "特殊 62/1000".
        val title = Regex("^\\s*(?:" + GAME_TEXT[gameLang]!!["special"] + ")(?=\\s|[0-9]|$)", RegexOption.IGNORE_CASE)
        return ocr(0.05, 0.035, 0.22, 0.085, match = title).isNotEmpty()
    } }

    /** Echo boxes on the current screen, de-duplicated, top-to-bottom then left-to-right. */
    fun findVisibleBoxes(): List<Box> { with(echoBoxTask) {
        val area = boxOfScreen(0.085, 0.12, 0.63, 0.855)
        val matches = ArrayList<Box>()
        for (feature in BOX_FEATURES) matches.addAll(findFeature(feature, box = area, threshold = 0.88))
        // Similar templates can match the same cell: keep the highest confidence.
        val unique = ArrayList<Box>()
        for (box in matches.sortedByDescending { it.confidence }) {
            if (unique.none { other -> kotlin.math.abs(box.x - other.x) < box.width / 2.0 && kotlin.math.abs(box.y - other.y) < box.height / 2.0 }) {
                unique.add(box)
            }
        }
        // Group by item row first (small vertical jitter), then by x.
        return unique.sortedWith(compareBy<Box>({ pyRound(it.y / (height * 0.196)) }, { it.x }))
    } }

    /**
     * The first read requires two equal frames; after use it waits for two equal frames that show exactly one box
     * consumed. With an original count of 1 a stable name change confirms the box is gone. No change keeps waiting,
     * an unexpected change stops immediately without sending another use.
     */
    fun readInventoryItem(quantityBox: Box, originalName: String? = null, originalCount: Int? = null): Pair<String, Int?> {
        with(echoBoxTask) {
            _echoBoxStep(tr("Reading the item name and quantity"))
            var previous: Pair<String, Int?>? = null
            var repeats = 0

            fun readStable(): Pair<String, Int?>? {
                var value: Pair<String, Int?>? = null
                if (isSpecialInventory()) {
                    val titles = ocr(0.69, 0.10, 0.98, 0.17, threshold = 0.8)
                    val title = titles.sortedWith(compareBy<Box>({ it.y }, { it.x })).joinToString("") { cleanText(it.name ?: "") }
                    if (title.isNotEmpty() && title.any { it.isLetter() }) {
                        if (originalCount == 1 && title != originalName) {
                            value = title to null
                        } else {
                            val counts = ocr(box = quantityBox, match = Regex("^\\s*[0-9]+\\s*$"), threshold = 0.8)
                            if (counts.size == 1 && Regex("\\s*[0-9]+\\s*").matches(counts[0].name ?: "")) {
                                val count = counts[0].name!!.trim().toInt()
                                if (count > 0) value = title to count
                            }
                        }
                    }
                }
                repeats = if (value != null && value == previous) repeats + 1 else 1
                previous = value
                if (value == null || repeats < 2) return null
                if (originalCount != null && !verifyConsumption(originalName, originalCount, value.first, value.second)) return null
                return value
            }

            val value = waitUntil({ readStable() }, timeOut = STEP_TIMEOUT, settleTime = 0.0)
            if (value == null) {
                if (originalCount != null) {
                    throw EchoBoxResultUncertain(
                        tr("Echo box result is uncertain. Check the Bag before running again; no retry was sent.")
                    )
                }
                throw IllegalStateException(tr("Could not reliably read the item name and quantity. No box was used."))
            }
            logDebug("Echo box inventory reading: $value")
            return value
        }
    }

    /** Waits for the unique game button; the pattern follows the game language, not the app language. */
    fun clickText(key: String, region: List<Double>) = with(echoBoxTask) {
        val boxes = waitOcr(
            region[0], region[1], region[2], region[3], match = _echoBoxPattern(key), timeOut = STEP_TIMEOUT,
            settleTime = 0.2, raiseIfNotFound = true
        )!!
        if (boxes.size != 1) throw IllegalStateException(tr("Could not uniquely locate an Echo box button."))
        clickBox(boxes[0], downTime = 0.15, afterSleep = 0.3)
    }

    /** Checks the quantity is 1, then confirms once; any recognition error after that is uncertain. */
    fun useBoxOnce(originalCount: Int) = with(echoBoxTask) {
        _echoBoxStep(tr("Using one Echo box"))
        clickText("use", listOf(0.76, 0.87, 0.98, 0.96))
        val quantityPattern = Regex(
            "^\\s*(?:" + GAME_TEXT[gameLang]!!["quantity"] + ")\\s*[:：]\\s*1\\s*$", RegexOption.IGNORE_CASE
        )
        waitOcr(0.35, 0.53, 0.65, 0.59, match = quantityPattern, timeOut = STEP_TIMEOUT, settleTime = 0.2, raiseIfNotFound = true)
        try {
            clickText("confirm", listOf(0.60, 0.69, 0.79, 0.76))
            clickText("reward", listOf(0.22, 0.85, 0.78, 0.93))
            if (originalCount > 1) clickText("cancel", listOf(0.20, 0.69, 0.40, 0.76))
        } catch (e: TaskDisabledException) {
            throw e
        } catch (error: Exception) {
            error.rethrowIfControl()
            throw EchoBoxResultUncertain(
                tr("Echo box result is uncertain. Check the Bag before running again; no retry was sent."), error
            )
        }
    }

    /** False = unchanged (keep waiting for the refresh); an unexpected result forbids any retry. */
    fun verifyConsumption(originalName: String?, originalCount: Int, currentName: String, currentCount: Int?): Boolean {
        if (originalCount == 1) {
            if (currentName != originalName) return true
            if (currentCount == 1) return false
        } else if (currentName == originalName) {
            if (currentCount == originalCount - 1) return true
            if (currentCount == originalCount) return false
        }
        throw EchoBoxResultUncertain(
            echoBoxTask.tr("Echo box result is uncertain. Check the Bag before running again; no retry was sent.")
        )
    }
}
