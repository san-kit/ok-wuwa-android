package com.okww.engine.ww.task

import com.okww.engine.core.Box
import com.okww.engine.core.ColorUtil
import com.okww.engine.core.ImageUtil
import com.okww.engine.ww.MobileInteraction
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.min

// Menu navigation helpers of src/task/BaseWWTask.py (guidebook list, stamina dialog, time of day).
// Menus reuse the PC layout, so coordinates are kept as-is.

/** Top-right resource bar of the guidebook: (current, back_up, total), or (-1,-1,-1). */
fun BaseWWTask.getStamina(): Stamina {
    val boxes = waitOcr(0.49, 0.0, 0.92, 0.10, raiseIfNotFound = false, match = listOf(number_re, stamina_re))
    if (boxes.isNullOrEmpty()) {
        screenshot("stamina_error")
        return Stamina(-1, -1, -1)
    }
    var current = 0
    var backUp = 0
    for (box in boxes) {
        val name = box.name ?: continue
        val m = stamina_re.find(name)
        if (m != null) current = m.groupValues[1].toInt()
        else number_re.find(name)?.let { backUp = it.groupValues[1].toInt() }
    }
    infoSet("current_stamina", current)
    infoSet("back_up_stamina", backUp)
    return Stamina(current, backUp, current + backUp)
}

private val REFILL_CRYSTAL = Regex("Waveplate Crystal|结晶波片|結晶波片", RegexOption.IGNORE_CASE)
private val REFILL_FORBIDDEN = Regex("Astrite|Solvent|星声|星聲|溶剂|溶劑", RegexOption.IGNORE_CASE)

/**
 * Waveplate refill dialogs ("Replenish Waveplate" choice, then the amount): true only when the text names Waveplate
 * Crystals and nothing that costs Crystal Solvent or Astrite.
 */
fun BaseWWTask.refillUsesCrystals(step: String): Boolean {
    val texts = ocr(0.2, 0.15, 0.8, 0.8, threshold = 0.6, log = false).mapNotNull { it.name }
    // The choice dialog shows the three item counts; only the description line and the amount dialog matter.
    val lines = texts.filter { it.length > 6 }
    val crystal = lines.any { REFILL_CRYSTAL.containsMatchIn(it) }
    val forbidden = lines.firstOrNull { REFILL_FORBIDDEN.containsMatchIn(it) }
    if (crystal && forbidden == null) return true
    logWarning("Waveplate refill ($step) would not spend Waveplate Crystals (${forbidden ?: lines}), not confirming", notify = true)
    infoSet("Warning", "Waveplate refill skipped: only Waveplate Crystals are used")
    screenshot("refill_not_crystal")
    return false
}

/** Stamina dialog after a challenge. Returns (can_continue, used). */
fun BaseWWTask.useStamina(once: Int = 60, mustUse0: Int = 0): Pair<Boolean, Int> {
    var mustUse = mustUse0
    sleep(1.0)
    var (current, _, total) = getStamina()
    val used: Int
    val useDouble: Boolean
    if (current >= once * 2) {
        used = once * 2; useDouble = true
        logInfoQuiet("当前体力大于等于双倍, $current >= ${once * 2}")
    } else if (mustUse > once && total >= once * 2) {
        used = once * 2; useDouble = true
        logInfoQuiet("当前加备用大于日常剩余所需, 使用双倍, $mustUse >= $once and $total >= ${once * 2}")
    } else {
        used = once; useDouble = false
        logInfoQuiet("使用单倍体力")
    }
    val btn = if (useDouble) clickDialogRightButton() else clickDialogLeftButton()
    if (waitFeature("gem_add_stamina", horizontalVariance = 0.4, verticalVariance = 0.05, timeOut = 2.0, settleTime = 0.5) != null) {
        // Only Waveplate Crystals may be spent (like ok-ww, whose stamina maths counts them as back_up). The dialog
        // preselects another currency when crystals run out; never confirm Crystal Solvent or Astrite.
        if (!refillUsesCrystals("choose")) {
            back(afterSleep = 1.0)
            return false to 0
        }
        clickRelative(0.70, 0.71, hcenter = true, afterSleep = 1.0) // confirm
        if (!refillUsesCrystals("amount")) {
            back(afterSleep = 1.0)
            return false to 0
        }
        clickRelative(0.70, 0.71, hcenter = true, afterSleep = 1.0)
        back(afterSleep = 1.0)
        click(btn, afterSleep = 1.0)
    }
    current -= used
    mustUse -= used
    total -= used
    val canContinue = if (total < once) {
        logInfoQuiet("current stamina: $current not enough to continue")
        false
    } else if (mustUse <= 0 && current < once) {
        logInfoQuiet("current stamina: $current must_use completed, no need to use back_up")
        false
    } else true
    return canContinue to used
}

fun BaseWWTask.findBookScrollTop(): Double {
    val box = boxOfScreen(0.969, 0.191, 0.978, 0.271, name = "bar")
    drawBoxes(boxes = box, color = "blue")
    val minWidth = widthOfScreen(5.0 / 2560)
    val minHeight = heightOfScreen(10.0 / 1440)
    val f = frame ?: return 424.0 / 2160
    val boxes = ColorUtil.findColorRectangles(f, bookBarColor, minWidth, minHeight, threshold = 0.8, box = box)
    if (boxes.isEmpty()) return 424.0 / 2160
    val bar = boxes[0]
    drawBoxes(boxes = bar, color = "red")
    return bar.y.toDouble() / height
}

fun BaseWWTask.bookProceedButtons(frame: Mat? = null): List<Box> {
    val buttons = findFeature("boss_proceed", box = boxOfScreen(0.9113, 0.229, 0.9613, 0.861), threshold = 0.8, frame = frame)
    return buttons.sortedBy { it.y }
}

private fun median(values: List<Int>): Double {
    val s = values.sorted()
    if (s.isEmpty()) return Double.NaN
    val n = s.size
    return if (n % 2 == 1) s[n / 2].toDouble() else (s[n / 2 - 1] + s[n / 2]) / 2.0
}

/**
 * The first scroll can leave row four at the bottom, or expose a row beyond the requested one.
 * Track the last visible title across frames.
 */
fun BaseWWTask.firstScrollTarget(serialNumber: Int, scrollY: Double, itemH: Double): Box? {
    var f = frame ?: return null
    var buttons = bookProceedButtons(f)
    if (buttons.size < BOOK_VISIBLE_ROWS) return null
    val centers = buttons.map { it.y + it.height / 2 }
    val gaps = centers.zipWithNext { a, b -> b - a }
    val pitch = median(gaps)
    if (pitch < f.rows() * 0.08 || gaps.any { abs(it - pitch) > pitch * 0.2 }) return null
    if (serialNumber <= buttons.size) return buttons[serialNumber - 1]

    val height = f.rows()
    val width = f.cols()
    val left = (width * 0.39).toInt()
    val right = (width * 0.68).toInt()
    val radius = (pitch * 0.32).toInt()
    val anchor = centers.last()
    val title = ImageUtil.crop(f, Box(left, anchor - radius, right - left, 2 * radius)).clone()
    if (title.empty()) return null
    for (adjustment in listOf(0.0, 0.55, 1.1)) {
        click(BOOK_SCROLL_X, min(scrollY + adjustment * itemH, BOOK_SCROLL_BOTTOM), afterSleep = 1.0)
        f = frame ?: return null
        if (f.rows() != height || f.cols() != width) return null
        val top = (height * 0.19).toInt()
        val strip = ImageUtil.crop(f, Box(left, top, right - left, anchor + radius - top))
        if (strip.empty() || strip.rows() < title.rows() || strip.cols() < title.cols()) return null
        val result = Mat()
        Imgproc.matchTemplate(strip, title, result, Imgproc.TM_CCOEFF_NORMED)
        val n = result.rows()
        val scores = DoubleArray(n) { result.get(it, 0)[0] }
        result.release()
        var peak = 0
        for (i in 1 until n) if (scores[i] > scores[peak]) peak = i
        val otherRowsTooHigh = (0 until n).any { abs(it - peak) > pitch / 2 && scores[it] > scores[peak] - 0.05 }
        if (scores[peak] < 0.8 || otherRowsTooHigh) return null
        val expected = top + peak + radius + (serialNumber - buttons.size) * pitch
        val matches = bookProceedButtons(f).filter { abs(it.y + it.height / 2 - expected) < pitch * 0.25 }
        if (matches.size == 1) return matches[0]
    }
    return null
}

/**
 * After a guidebook "proceed" that should open a team screen (Tacet / Forgery / Simulation): entries the account has
 * not unlocked for direct entry (new regions, never visited) open the map with Track / Go instead. Stops the task
 * with an explanation instead of waiting for a team screen that never comes.
 */
fun BaseWWTask.requireDirectEntry(what: String, serialNumber: Int) {
    val texts = ocr(0.6, 0.8, 1.0, 1.0, log = false)
    if (texts.any { it.name == "Track" } && texts.any { it.name == "Go" }) {
        val title = ocr(0.65, 0.0, 1.0, 0.12, log = false).firstOrNull()?.name ?: "?"
        throw IllegalStateException(
            "$what #$serialNumber ($title) cannot be entered from the Guidebook yet (it opens the map). " +
                "Pick another entry in the task settings, or reach it once in the open world."
        )
    }
}

private fun normalizeTitle(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }

private fun titleSimilar(a: String, b: String): Boolean {
    if (a == b) return true
    if (a.isEmpty() || b.isEmpty()) return false
    val d = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        var prev = d[0]
        d[0] = i
        for (j in 1..b.length) {
            val cur = d[j]
            d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
    }
    return d[b.length] <= maxOf(1, maxOf(a.length, b.length) / 6)
}

/**
 * Phone: the guidebook list only scrolls by dragging (tapping the scrollbar track does nothing), and region headers
 * make the row pitch uneven. Walks the list from the top: every visible "proceed" button is a row, identified by the
 * title OCR'd to its left, so rows seen on two screens are counted once. Returns the button of row [serialNumber].
 */
fun BaseWWTask.mobileBookTarget(serialNumber: Int): Box {
    class Row(val title: String?, val button: Box) {
        val cy get() = button.y + button.height / 2
    }

    fun visibleRows(): List<Row> {
        val f = frame ?: return emptyList()
        val buttons = bookProceedButtons(f)
        if (buttons.isEmpty()) return emptyList()
        val texts = ocr(0.37, 0.19, 0.68, 0.88, threshold = 0.5, frame = f, log = false)
        return buttons.map { b ->
            val cy = b.y + b.height / 2
            // the title sits ~0.04 h above the button centre, the subtitle below it
            val title = texts.filter { t ->
                val ty = t.y + t.height / 2
                ty in (cy - height * 0.075).toInt()..(cy - height * 0.012).toInt()
            }.minByOrNull { t -> abs(t.y + t.height / 2 - (cy - height * 0.039)) }
            Row(title?.name?.let(::normalizeTitle)?.takeIf { it.length >= 3 }, b)
        }
    }

    // The list opens at the top; one fling down makes sure of it.
    swipe((width * 0.45).toInt(), (height * 0.3).toInt(), (width * 0.45).toInt(), (height * 0.85).toInt(), duration = 0.15, afterSleep = 1.2)
    val known = mutableListOf<Pair<String, Int>>()
    var lastSignature: List<String?>? = null
    var lastSerial = 0
    var lastDrag = 0
    var recovered = false
    for (step in 0 until 30) {
        val rows = visibleRows()
        if (rows.isEmpty()) throw IllegalStateException(tr("can't find boss_proceed"))
        val anchor: Int? = if (known.isEmpty()) 1 else rows.indices.firstNotNullOfOrNull { i ->
            val t = rows[i].title ?: return@firstNotNullOfOrNull null
            known.firstOrNull { titleSimilar(it.first, t) }?.let { it.second - i }
        }
        if (anchor == null) {
            // no row seen before is readable: drag back part of the way once and read again
            if (recovered || lastDrag <= 0) throw IllegalStateException("lost track of the guidebook list while scrolling (row $serialNumber)")
            recovered = true
            val x = (width * 0.45).toInt()
            swipe(x, (height * 0.4).toInt(), x, (height * 0.4).toInt() + lastDrag / 2, duration = 0.5, afterSleep = 1.0, settleTime = 0.35)
            continue
        }
        val base: Int = anchor
        rows.forEachIndexed { i, r ->
            val t = r.title ?: return@forEachIndexed
            if (known.none { titleSimilar(it.first, t) }) known.add(t to base + i)
        }
        lastSerial = base + rows.size - 1
        logDebug("book rows ${base}..$lastSerial: ${rows.map { it.title }}")
        if (serialNumber in base..lastSerial) return rows[serialNumber - base].button
        val signature = rows.map { it.title }
        if (signature == lastSignature) break
        lastSignature = signature
        // Drag a row near the bottom up to where the first one is, slowly and held so the list does not fling: with
        // four or more rows two stay on screen, with three the last one does.
        val from = when {
            rows.size >= 4 -> rows[rows.size - 2].cy
            rows.size == 3 -> rows[2].cy
            else -> (height * 0.75).toInt()
        }
        val to = if (rows.size >= 3) rows[0].cy else (height * 0.35).toInt()
        val x = (width * 0.45).toInt()
        lastDrag = from - to
        swipe(x, from, x, to, duration = 0.6, afterSleep = 1.0, settleTime = 0.35)
    }
    throw IndexOutOfBoundsException(tr("Index out of range, max is {total_number}").pyFormat("total_number" to lastSerial))
}

/** Phone: fling the guidebook list to its end (tapping the scrollbar track does nothing on the phone). */
fun BaseWWTask.flingBookListToBottom() {
    val x = (width * 0.45).toInt()
    repeat(2) { swipe(x, (height * 0.8).toInt(), x, (height * 0.25).toInt(), duration = 0.15, afterSleep = 0.8) }
    sleep(0.7)
}

/** Phone: drag the guidebook list up by [fraction] of the screen height, held at the end so it does not fling. */
fun BaseWWTask.dragBookList(fraction: Double) {
    val x = (width * 0.45).toInt()
    swipe(x, (height * 0.8).toInt(), x, (height * (0.8 - fraction)).toInt(), duration = 0.6, afterSleep = 1.0, settleTime = 0.35)
}

enum class MapTravel { UNAVAILABLE, TRAVELLED, NONE }

private val MAP_UNAVAILABLE = Regex("unavailable for Fast Travel|无法快速旅行|無法快速旅行", RegexOption.IGNORE_CASE)
private val MAP_FAST_TRAVEL = Regex("^(?:Fast Travel|快速旅行)$", RegexOption.IGNORE_CASE)
private val MAP_GO = Regex("^(?:Go|前往)$", RegexOption.IGNORE_CASE)
private val CONFIRM_TEXT = Regex("^(?:Confirm|确认|確認)$", RegexOption.IGNORE_CASE)

/**
 * Phone: the map side panel of a guidebook target. It has "Track" / "Go" ("Go" fast-travels to the nearest beacon
 * and tracks the target, after a confirmation) or "Fast Travel"; a target in a region without an unlocked beacon says
 * "Nearby Resonance Beacons unavailable for Fast Travel". The PC travel templates false-match this panel.
 */
fun BaseWWTask.mobileMapTravel(): MapTravel {
    if (executor.interaction !is MobileInteraction) return MapTravel.NONE
    val texts = ocr(0.6, 0.75, 1.0, 1.0, log = false)
    if (texts.any { it.name?.let { n -> MAP_UNAVAILABLE.containsMatchIn(n) } == true }) {
        logInfo("map: no unlocked Resonance Beacon near the target")
        return MapTravel.UNAVAILABLE
    }
    val target = texts.firstOrNull { it.name?.trim()?.let { n -> MAP_FAST_TRAVEL.matches(n) } == true }
        ?: texts.firstOrNull { it.name?.trim()?.let { n -> MAP_GO.matches(n) } == true }
        ?: return MapTravel.NONE
    click(target, afterSleep = 1.5)
    val confirm = waitOcr(0.3, 0.55, 0.8, 0.85, match = CONFIRM_TEXT, timeOut = 3.0)
    if (!confirm.isNullOrEmpty()) click(confirm[0], afterSleep = 1.0)
    return MapTravel.TRAVELLED
}

private val SOLO_CHALLENGE = Regex("^(?:Solo Challenge|单人挑战|單人挑戰)$", RegexOption.IGNORE_CASE)

/**
 * The challenge detail screen (Match / Solo Challenge) after a guidebook row. Phone: it loads slower than on PC, so
 * wait for the Solo Challenge button before tapping it (falls back to the PC position).
 */
fun BaseWWTask.clickSoloChallenge(x: Double, y: Double, relative: Boolean) {
    if (executor.interaction is MobileInteraction) {
        val solo = waitOcr(0.6, 0.82, 1.0, 0.97, match = SOLO_CHALLENGE, timeOut = 10.0, settleTime = 0.5)
        if (!solo.isNullOrEmpty()) {
            click(solo[0], afterSleep = 1.0)
            return
        }
    }
    if (relative) clickRelative(x, y, afterSleep = 1.0) else click(x, y, afterSleep = 1.0)
}

/**
 * "Arriving at the destination in advance may influence your story experience. Proceed anyway?": the game asks this
 * for a guidebook target in a region the story has not reached yet (e.g. the "Limited-Time Early Access" bosses).
 */
private val AHEAD_OF_STORY = Regex("in advance|story experience|Proceed anyway|提前抵达|提前到达|剧情体验|劇情體驗", RegexOption.IGNORE_CASE)
private val CANCEL_TEXT = Regex("^(?:Cancel|取消)$", RegexOption.IGNORE_CASE)

/** A guidebook target the story has not reached yet: a configuration problem, retrying does not help. */
class TargetAheadOfStoryException(message: String) : IllegalStateException(message)

/** Clicks the "proceed" button of row [serialNumber] in the guidebook list. True if a team screen opened. */
fun BaseWWTask.clickOnBookTarget(serialNumber: Int, totalNumber: Int, structure: List<Int>? = null): Boolean {
    if (executor.interaction is MobileInteraction) {
        sleep(0.5)
        val target = mobileBookTarget(serialNumber)
        drawBoxes(boxes = target, color = "red")
        click(target, afterSleep = 1.0)
        val features = listOf("fast_travel_custom", "gray_teleport", "remove_custom") + TEAM_SCREEN_FEATURES
        var aheadOfStory = false
        val feature = waitUntil({
            findOne(features) ?: if (ocr(0.2, 0.25, 0.8, 0.6, match = AHEAD_OF_STORY, log = false).isNotEmpty()) {
                aheadOfStory = true
                Box(0, 0, 1, 1, name = "ahead_of_story")
            } else null
        }, timeOut = 10.0, settleTime = 0.5, raiseIfNotFound = true)!!
        if (aheadOfStory) {
            // Upstream has no answer for this dialog (it times out and retries). Do not travel ahead of the story on
            // the player's behalf: close it and say which entry to change.
            screenshot("book_target_ahead_of_story")
            val cancel = ocr(0.2, 0.5, 0.6, 0.8, match = CANCEL_TEXT, log = false).firstOrNull()
            if (cancel != null) click(cancel, afterSleep = 1.0) else back(afterSleep = 1.0)
            val msg = "Guidebook entry $serialNumber is ahead of your story progress (the game asks to confirm arriving " +
                "early). Choose an earlier entry in the task settings."
            logError(msg, notify = true)
            throw TargetAheadOfStoryException(msg)
        }
        return feature.name in TEAM_SCREEN_FEATURES
    }
    fun getCrossCount(structure: List<Int>, sn: Int): Int {
        var currentSum = 0
        var crossCount = 0
        for (s in structure) {
            currentSum += s
            if (sn > currentSum) crossCount++ else break
        }
        return crossCount
    }

    sleep(0.5)
    if (serialNumber !in 1..totalNumber) throw IndexOutOfBoundsException("Index out of range, max is $totalNumber")
    val headerH = 0.028 // calibrated header height (~40px @1440), replaces separator=0.01
    val barTop = findBookScrollTop()
    val cross = if (!structure.isNullOrEmpty()) getCrossCount(structure, serialNumber) else 0
    val headers = if (!structure.isNullOrEmpty()) structure.size - 1 else 0
    val itemH = (BOOK_SCROLL_BOTTOM - barTop - headers * headerH) / totalNumber
    val scrollY = min(barTop + itemH * serialNumber + cross * headerH, BOOK_SCROLL_BOTTOM)
    var target: Box? = null
    if (serialNumber <= BOOK_VISIBLE_ROWS) {
        val buttons = bookProceedButtons()
        if (serialNumber <= buttons.size) target = buttons[serialNumber - 1]
    } else if (serialNumber <= BOOK_VISIBLE_ROWS + 2 && cross == 0) {
        // Only the first two off-screen rows in a continuous section have predictable spacing.
        target = firstScrollTarget(serialNumber, scrollY, itemH)
            ?: throw IllegalStateException(tr("can't find boss_proceed after scroll"))
    }
    if (target == null) {
        click(BOOK_SCROLL_X, scrollY, afterSleep = 1.0)
        var buttons = bookProceedButtons()
        if (serialNumber > BOOK_VISIBLE_ROWS && !structure.isNullOrEmpty() && buttons.size in 3..4 &&
            buttons.last().y.toDouble() / height < 0.73
        ) {
            click(BOOK_SCROLL_X, min(scrollY + itemH * 0.55, BOOK_SCROLL_BOTTOM), afterSleep = 1.0)
            buttons = bookProceedButtons()
        }
        if (buttons.isEmpty()) throw IllegalStateException(tr("can't find boss_proceed"))
        target = buttons.last()
    }
    drawBoxes(boxes = target, color = "red")
    click(target, afterSleep = 1.0)
    val feature = waitFeature(
        listOf("fast_travel_custom", "gray_teleport", "remove_custom") + TEAM_SCREEN_FEATURES,
        timeOut = 10.0, settleTime = 0.5, raiseIfNotFound = true
    )!!
    return feature.name in TEAM_SCREEN_FEATURES
}

fun BaseWWTask.changeTimeToNight() {
    logInfoQuiet("change time to night")
    sendKey("esc")
    sleep(1.0)
    clickRelative(0.71, 0.96)
    sleep(2.0)
    clickRelative(0.19, 0.14)
    sleep(1.0)
    // move the time dial to the night
    repeat(3) {
        clickRelative(0.82, 0.53)
        sleep(1.0)
    }
    clickRelative(0.52, 0.90)
    sleep(6.0)
    sendKey("esc")
    sleep(1.0)
    sendKey("esc")
    sleep(1.0)
}
