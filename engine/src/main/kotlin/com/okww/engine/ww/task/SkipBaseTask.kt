package com.okww.engine.ww.task

import com.okww.engine.core.Box
import com.okww.engine.ww.combat.BaseCombatTask

/**
 * Port of src/task/WWOneTimeTask.py (a mixin in Python). One-time tasks implement this and call
 * [startOneTimeTask] at the start of run(). Mouse reset / window activation are PC-only and dropped.
 */
interface WWOneTimeTask {
    fun startOneTimeTask() {
        val task = this as BaseWWTask
        // Reset interrupted rotations on the executor before startup can sleep.
        if (task is BaseCombatTask) task.resetCombatState("onetime task start")
        task.sleep(0.5)
    }
}

/** Port of src/task/SkipBaseTask.py: dialog skipping shared by AutoDialogTask and quest tasks. */
open class SkipBaseTask : BaseWWTask() {
    var confirmDialogChecked = false
    var hasEyeTime = 0.0

    override fun run(): Any? = null

    /** Python returns True or None. */
    open fun skipConfirm(): Boolean {
        if (clickSkipDialogConfirm()) {
            confirmDialogChecked = true
            return true
        }
        findOne("skip_quest_confirm", threshold = 0.8)?.let { skipButton ->
            // sleep 0.2 to stable click skip button
            sleep(0.2)
            click(skipButton)
            return true
        }
        findOne("skip_quest_confirm_new", threshold = 0.8)?.let { skipButton ->
            sleep(0.2)
            click(skipButton)
            return true
        }
        if (inTeamAndWorld()) return true
        return false
    }

    open fun findSkip(): Box? =
        findOne("skip_dialog", horizontalVariance = 0.02, threshold = 0.85, useGrayScale = true)
            ?: findOne("skip_dialog_new", threshold = 0.75, frameProcessor = ::convertDialogIcon)

    open fun tryClickSkip(): Boolean {
        var skipped = false
        while (true) {
            val skip = findSkip() ?: break
            logInfoQuiet("Click Skip Dialog")
            clickBox(skip, afterSleep = 0.2)
            skipped = true
        }
        return skipped
    }

    open fun checkSkip(): Boolean {
        if (tryClickSkip()) return waitUntil({ skipConfirm() }, timeOut = 3.0, raiseIfNotFound = false) == true
        // Retry a confirmation left open after the initial wait timed out.
        return skipConfirm()
    }
}
