package com.okww.engine.ww.task

import com.okww.engine.core.Box
import com.okww.engine.core.truthy
import com.okww.engine.task.CannotFindException
import com.okww.engine.ww.timeNow
import kotlin.math.abs
import kotlin.math.max

// Walking / echo-pickup helpers of src/task/BaseWWTask.py (extension functions, same names in camelCase).
// The F-prompt / combat checks they rely on are the overridable MOBILE-HUD members of BaseWWTask.

/** Walk towards the first YOLO echo until it can be picked (F) or combat starts. Python returns True/False/None. */
fun BaseWWTask.walkToYoloEcho(timeOut: Double = 8.0, updateFunction: (() -> Unit)? = null, echoThreshold: Double = 0.5): Boolean? {
    var lastDirection: String? = null
    val start = timeNow()
    var noEchoStart = 0.0
    while (timeNow() - start < timeOut) {
        nextFrame()
        if (pickF()) {
            logDebug("pick echo success")
            stopLastDirection(lastDirection)
            return true
        }
        if (inCombat()) {
            logDebug("pick echo has_target return fail")
            stopLastDirection(lastDirection)
            return false
        }
        val echos = findEchos(threshold = echoThreshold)
        val nextDirection: String
        if (echos.isEmpty()) {
            if (noEchoStart == 0.0) noEchoStart = timeNow()
            else if (timeNow() - noEchoStart > 3) {
                logDebug("walk front to_echo, no echos found, break")
                break
            }
            nextDirection = "w"
        } else {
            noEchoStart = 0.0
            val echo = echos[0]
            val centerDistance = echo.center().first - widthOfScreen(0.5)
            val threshold = if (lastDirection == null) 0.05 else 0.15
            nextDirection = if (abs(centerDistance) < heightOfScreen(threshold)) {
                if (echo.y + echo.height > heightOfScreen(0.65)) "s" else "w"
            } else if (centerDistance > 0) "d" else "a"
        }
        lastDirection = walkDirection(lastDirection, nextDirection)
        updateFunction?.invoke()
    }
    stopLastDirection(lastDirection)
    return null
}

fun BaseWWTask.walkDirection(lastDirection: String?, nextDirection: String?): String? {
    if (nextDirection != lastDirection) {
        stopLastDirection(lastDirection)
        if (nextDirection != null) sendKeyDown(nextDirection)
    }
    return nextDirection
}

fun BaseWWTask.stopLastDirection(lastDirection: String?): String? {
    if (lastDirection != null) {
        sendKeyUp(lastDirection)
        sleep(0.01)
    }
    return null
}

/** Visual servoing towards the box returned by [findFunction] until [endCondition] is truthy. */
fun BaseWWTask.walkToBox(
    findFunction: () -> Any?, timeOut: Double = 30.0, endCondition: (() -> Any?)? = null, yOffset: Double = 0.05,
    xThreshold: Double = 0.07, useHook: Boolean = false,
): Any? {
    val start = timeNow()
    while (timeNow() - start < timeOut) {
        val ended = doWalkToBox(findFunction, timeOut - (timeNow() - start), endCondition, yOffset, xThreshold, useHook)
        if (truthy(ended)) return ended
    }
    return null
}

fun BaseWWTask.doWalkToBox(
    findFunction: (() -> Any?)?, timeOut: Double = 30.0, endCondition: (() -> Any?)? = null, yOffset: Double = 0.05,
    xThreshold: Double = 0.07, useHook: Boolean = false,
): Any? {
    if (findFunction != null) {
        waitUntil({
            val e: Any? = if (endCondition == null) true else endCondition()
            if (truthy(e)) e else findFunction()
        }, raiseIfNotFound = true, timeOut = timeOut)
    }
    var lastDirection: String? = null
    val start = timeNow()
    var ended: Any? = false
    var running = false
    var lastTarget: Box? = null
    var centered = false
    while (timeNow() - start < timeOut) {
        nextFrame()
        if (endCondition != null) {
            ended = endCondition()
            if (truthy(ended)) {
                logInfoQuiet("do_walk_to_box ended $ended")
                break
            }
        }
        var treasureIcon: Any? = findFunction?.invoke()
        if (treasureIcon is List<*>) treasureIcon = treasureIcon.firstOrNull()
        if (treasureIcon is Box) lastTarget = treasureIcon
        val nextDirection: String
        if (lastTarget == null) {
            nextDirection = oppositeDirection(lastDirection)
            logInfo(tr("find_function not found, change to opposite direction"))
        } else {
            val (x, y0) = lastTarget.center()
            val y = max(0, y0 - heightOfScreen(yOffset))
            val xAbs = abs(x - widthOfScreen(0.5))
            val threshold = if (lastDirection == null) 0.04 else xThreshold
            centered = centered || xAbs <= widthOfScreen(threshold)
            nextDirection = if (!centered) {
                if (x > widthOfScreen(0.5)) "d" else "a"
            } else {
                val center = when (lastDirection) {
                    "s" -> 0.45
                    "w" -> 0.6
                    else -> 0.5
                }
                if (y > heightOfScreen(center)) "s" else "w"
            }
        }
        if (nextDirection != lastDirection) {
            if (lastDirection != null) {
                sendKeyUp(lastDirection)
                sleep(0.001)
            }
            lastDirection = nextDirection
            sendKeyDown(nextDirection)
        }
        if (running) {
            if (findOne("on_the_wall", threshold = 0.7) == null) {
                logInfo(tr("not on the wall, stop running"))
                mouseUp(key = "right")
            }
        } else {
            if (nextDirection == "w" && findOne("on_the_wall", threshold = 0.7) != null) {
                logInfo(tr("on the wall, start running"))
                running = true
                mouseDown(key = "right")
                sleep(0.1)
            }
        }
        if (useHook && nextDirection == "w") {
            // Python find_one('tool_teleport', 0.75): 0.75 is the positional horizontal_variance.
            if (findOne("tool_teleport", 0.75) != null) {
                sendKey(keyConfig["Tool Key"]!!)
                sleep(3.0)
                continue
            }
        }
    }
    if (lastDirection != null) {
        sendKeyUp(lastDirection)
        sleep(0.001)
    }
    if (running) sendKeyUp(keyConfig["Dodge Key"]!!)
    return if (endCondition == null) lastDirection != null else ended
}

fun oppositeDirection(direction: String?): String = when (direction) {
    "w" -> "s"
    "s" -> "w"
    "a" -> "d"
    "d" -> "a"
    else -> "w"
}

/** Direction ('w','a','s','d') that moves the point towards the screen centre. */
fun getDirection(
    locationX: Double, locationY: Double, screenWidth: Double, screenHeight: Double, centered: Boolean,
    currentDirection: String?,
): String {
    if (screenWidth <= 0 || screenHeight <= 0) return if (locationX < screenWidth / 2) "a" else "d"
    val centerX = screenWidth / 2
    val centerY = screenHeight / 2
    val deltaX = centerX - locationX
    val deltaY = centerY - locationY
    if (abs(deltaX) > abs(deltaY) || (currentDirection == null && abs(deltaX) > 0.05 * screenHeight) ||
        abs(deltaX) > 0.15 * screenHeight
    ) return if (deltaX > 0) "a" else "d"
    return if (deltaY > 0) "w" else "s"
}

fun BaseWWTask.walkUntilF(
    direction: String = "w", timeOut: Double = 1.0, raiseIfNotFound: Boolean = true, backwardTime: Double = 0.0,
    targetText: Any? = null, checkCombat: Boolean = false, running: Boolean = false,
): Boolean {
    logInfoQuiet("walk_until_f direction $direction target_text: $targetText")
    if (findFWithText(targetText = targetText) == null) {
        // camera forward
        middleClick(afterSleep = 0.2)
        if (backwardTime > 0) {
            if (truthy(sendKeyAndWaitF("s", raiseIfNotFound, backwardTime, targetText = targetText, running = running, checkCombat = checkCombat))) {
                logInfoQuiet("walk backward found f")
                return true
            }
        }
        if (truthy(sendKeyAndWaitF(direction, raiseIfNotFound, timeOut, targetText = targetText, running = running, checkCombat = checkCombat))) {
            logInfoQuiet("walk forward found f")
            return true
        }
        return false
    }
    return true
}

/** Python returns None (time_out <= 0), the F box / True when found, or False. */
fun BaseWWTask.sendKeyAndWaitF(
    direction: String, raiseIfNotFound: Boolean, timeOut: Double, running: Boolean = false, targetText: Any? = null,
    checkCombat: Boolean = false,
): Any? {
    if (timeOut <= 0) return null
    sendKeyDown(direction)
    if (running) {
        sleep(0.1)
        mouseDown(key = "right")
    }
    val fFound: Any? = waitUntil({
        findFWithText(targetText = targetText) ?: (checkCombat && inCombat()).takeIf { it }
    }, timeOut = timeOut, raiseIfNotFound = false)
    sendKeyUp(direction)
    if (running) {
        sleep(0.1)
        mouseUp(key = "right")
    }
    if (!truthy(fFound)) {
        if (raiseIfNotFound) throw CannotFindException(tr("cant find the f to enter"))
        logWarning("can't find the f to enter")
        return false
    }
    return fFound
}

fun BaseWWTask.runUntil(
    condiction: () -> Any?, direction: String, timeOut: Double, raiseIfNotFound: Boolean = false,
    running: Boolean = false, target: Boolean = false, postWalk: Double = 0.0,
): Any? {
    if (timeOut <= 0) return null
    sendKeyDown(direction)
    if (running) {
        sleep(0.1)
        logDebug("run_until condiction $condiction direction $direction")
        mouseDown(key = "right")
    }
    val start = timeNow()
    var result: Any? = null
    while (timeNow() - start < timeOut) {
        result = condiction()
        if (truthy(result)) break
        if (target) middleClick(interval = 0.5)
        sleep(0.02)
    }
    if (truthy(result) && postWalk > 0) sleep(postWalk)
    sendKeyUp(direction)
    if (running) {
        sleep(0.1)
        mouseUp(key = "right")
    }
    if (raiseIfNotFound && !truthy(result)) throw IllegalStateException(tr("wait condition failed while walking"))
    return result
}

fun BaseWWTask.walkToTreasure(sendF: Boolean = true, raiseIfNotFound: Boolean = true) {
    logInfo(tr("start walk_to_treasure"))
    if (!truthy(walkToBox({ findTreasureIcon() }, endCondition = { findFWithClaimText() }))) {
        if (!truthy(walkToBox({ findTreasureIcon() }, endCondition = { findFWithText() }))) {
            throw IllegalStateException(tr("can not walk to treasure!"))
        }
    }
    if (sendF) walkUntilF(timeOut = 2.0, backwardTime = 0.0, raiseIfNotFound = raiseIfNotFound)
    sleep(1.0)
}

/** Python returns (picked, max_echo_count > 1). */
fun BaseWWTask.yoloFindEcho(
    useColor: Boolean = false, turn: Boolean = true, updateFunction: (() -> Unit)? = null, timeOut: Double = 8.0,
    threshold: Double = 0.5,
): Pair<Boolean, Boolean> {
    var maxEchoCount = 0
    if (pickEcho()) {
        sleep(0.5)
        return true to true
    }
    val frontBox = boxOfScreen(0.35, 0.35, 0.65, 0.53, hcenter = true)
    val colorThreshold = 0.02
    for (i in 0 until 4) {
        if (turn) centerCamera()
        val echos = findEchos(threshold = threshold)
        maxEchoCount = max(maxEchoCount, echos.size)
        logDebug("max_echo_count $maxEchoCount")
        if (echos.isNotEmpty()) {
            logInfo("yolo found echo $echos")
            return (walkToYoloEcho(updateFunction = updateFunction, timeOut = timeOut) == true) to (maxEchoCount > 1)
        }
        if (useColor) {
            val colorPercent = calculateColorPercentage(echoColor, frontBox)
            logDebug("pick_echo color_percent:$colorPercent")
            if (colorPercent > colorThreshold) {
                logDebug("found color_percent $colorPercent > $colorThreshold, walk now")
                return (walkToYoloEcho(updateFunction = updateFunction) == true) to (maxEchoCount > 1)
            }
        }
        if (!turn && i == 0) return false to (maxEchoCount > 1)
        sendKey("a", downTime = 0.05)
        sleep(0.5)
    }
    centerCamera()
    return false to (maxEchoCount > 1)
}

fun BaseWWTask.walkFindEcho(backwardTime: Double = 1.0, timeOut: Double = 3.0): Boolean {
    if (walkUntilF(timeOut = timeOut, backwardTime = backwardTime, targetText = absorbEchoText(), raiseIfNotFound = false, checkCombat = true)) {
        logDebug("farm echo found echo move forward walk_until_f to find echo")
        return pickF()
    }
    return false
}
