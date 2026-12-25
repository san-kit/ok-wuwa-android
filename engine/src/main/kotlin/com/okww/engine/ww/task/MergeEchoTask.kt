package com.okww.engine.ww.task

import com.okww.engine.core.Box
import com.okww.engine.ww.Labels

val FULL_BATCH_PATTERN = Regex("100\\s*/\\s*100")

/** Port of src/task/MergeEchoTask.py. */
open class MergeEchoTask : BaseWWTask() {
    override val name = "♻️ Merge Discarded Echoes"
    override val icon: String? = "synthesis"
    override val groupName: String? = "Echo Management"
    override val description = "Must have 1000 discarded Echo to Run, Merge discarded Echoes in full batches of 100."
    var notifyIfNotEnough = true

    /** Dev test hooks (WWTasks.DevMergeTask): continue without the game's 1000-echo dialog; stop before merging. */
    protected open val requireDiscardDialog: Boolean get() = true
    protected open val dryRun: Boolean get() = false
    protected open val maxBatches: Int get() = Int.MAX_VALUE

    override fun run(): Any? {
        ensureMain()
        val hotkey = keyConfig["Bag Key"] ?: "b"
        sendKey(hotkey) // phone: Terminal -> Backpack (BaseWWTask.openBackpack)
        if (waitUntil({ !inTeamAndWorld() }, timeOut = 5.0, raiseIfNotFound = false) != true) {
            logError(tr("can not open bag with hotkey {hotkey}").pyFormat("hotkey" to hotkey), notify = true)
            return null
        }
        sleep(3.0)

        val dialog = hasDiscardMergeDialog()
        if (dialog || !requireDiscardDialog) {
            if (dialog) clickDialogLeftButton() else logInfo("dev: no 1000-echo dialog, continuing")
            sleep(2.0)
            clickRelative(0.034, 0.293, afterSleep = 1.0)
            clickRelative(0.580, 0.911, afterSleep = 4.0)
        } else {
            if (notifyIfNotEnough) logError(tr("Must have 1000 discarded Echo to Run"), notify = true)
            ensureMain()
            return null
        }

        mergeEchoes()
        return null
    }

    fun hasDiscardMergeDialog(): Boolean =
        findOne(listOf(Labels.cancel_button_hcenter_vcenter, Labels.cancel_button_highlight_hcenter_vcenter)) != null

    fun mergeEchoes() {
        openMergePage()
        var batches = 0
        while (batches < maxBatches && mergeFullBatch()) {
            batches++
        }
        ensureMain()
    }

    fun openMergePage() {
        clickRelative(0.602, 0.124, afterSleep = 0.5, hcenter = true)
        clickRelative(0.520, 0.904, afterSleep = 2.0, hcenter = true)
        clickRelative(0.041, 0.918, afterSleep = 1.0)
        clickRelative(0.826, 0.840, afterSleep = 0.5)
        clickRelative(0.717, 0.204, afterSleep = 0.5)
        clickRelative(0.041, 0.918, afterSleep = 0.5)
    }

    fun mergeFullBatch(): Boolean {
        if (executor.interaction is com.okww.engine.ww.MobileInteraction) {
            // Phone: (0.31, 0.915) is the Select All checkbox itself and a tap toggles it (the PC template, an empty
            // box, is not drawn there). Tap it only while no full batch is selected.
            if (ocr(0.670, 0.660, 0.895, 0.958, match = FULL_BATCH_PATTERN).isEmpty()) clickRelative(0.310, 0.915, afterSleep = 1.0)
        } else {
            clickRelative(0.310, 0.915, afterSleep = 0.5)
            waitClickFeature(Labels.echo_select_all, horizontalVariance = 0.3, afterSleep = 1.0)
        }
        val fullBatch: List<Box> = ocr(0.670, 0.660, 0.895, 0.958, match = FULL_BATCH_PATTERN)
        if (fullBatch.isEmpty()) {
            if (dryRun) screenshot("merge_dry_run_no_full_batch")
            logInfo(tr("All full batches of discarded Echoes have been merged."))
            return false
        }

        if (dryRun) {
            logInfo("dev dry run: a full batch of 100 is selected, not merging")
            screenshot("merge_dry_run")
            return false
        }
        clickRelative(0.782, 0.910)
        waitClickSkipDialogConfirm()
        sleep(3.0)
        clickRelative(0.496, 0.972, afterSleep = 1.0, hcenter = true)
        return true
    }
}
