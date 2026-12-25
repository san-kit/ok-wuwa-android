package com.okww.engine.ww.task

import com.okww.engine.core.Box
import com.okww.engine.task.Config
import com.okww.engine.task.TaskDisabledException
import com.okww.engine.ww.Labels
import com.okww.engine.ww.rethrowIfControl
import com.okww.engine.ww.timeNow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

// ------------------------------------------------------------------ src/task/redeem_codes.py

/** Version 4.0 livestream codes (2026-12-11). They expire 2026-12-14 00:00 UTC+8 on every server. */
val CODES = listOf("NEWFEDERATION", "CHAPTEROFTHEYEAR", "MECHREADY")
val EXPIRE_AT: Instant = OffsetDateTime.of(2026, 12, 14, 0, 0, 0, 0, ZoneOffset.ofHours(8)).toInstant()
/** Python `configs/redeem_code_record.json`: stored next to the engine's task configs. */
const val RECORD_FILE_NAME = "redeem_code_record.json"

/**
 * The game server rate-limits consecutive redemptions: firing the codes back-to-back succeeds only for the first
 * one and the rest are silently rejected. Wait between codes.
 */
const val REDEEM_COOLDOWN_SECONDS = 3.0

/** True when a cooldown is needed before redeeming [index] (0-based). */
fun waitBeforeCode(index: Int): Boolean = index > 0

fun codesActive(now: Instant? = null): Boolean = (now ?: Instant.now()).isBefore(EXPIRE_AT)

fun recordFile(configFolder: File?): File? = configFolder?.let { File(it, RECORD_FILE_NAME) }

fun loadRecords(path: File?): Map<String, List<String>> {
    if (path == null) return emptyMap()
    return try {
        val obj = Json.parseToJsonElement(path.readText(Charsets.UTF_8)) as? JsonObject ?: return emptyMap()
        obj.mapValues { (_, v) -> (v as? JsonArray)?.map { (it as JsonPrimitive).content } ?: emptyList() }
    } catch (e: Exception) { // OSError, ValueError
        emptyMap()
    }
}

/** True when every current code was already run for this account (UID). */
fun isRecorded(uid: String, path: File?): Boolean = (loadRecords(path)[uid] ?: emptyList()).toSet().containsAll(CODES)

fun saveRecord(uid: String, path: File?) {
    if (path == null) return
    val records = LinkedHashMap(loadRecords(path))
    records[uid] = ((records[uid] ?: emptyList()).toSet() + CODES).sorted()
    path.parentFile?.mkdirs()
    val json = JsonObject(records.mapValues { (_, v) -> JsonArray(v.map { JsonPrimitive(it) }) as JsonElement })
    path.writeText(Config.prettyJson.encodeToString(JsonElement.serializer(), json), Charsets.UTF_8)
}

// ------------------------------------------------------------------ src/task/RedeemCodeTask.py

val UID_PATTERN = Regex("(\\d{6,})")
val CODE_ROW = Regex("^(兑换码|兌換碼|Redemption Code|Redeem Code)$", RegexOption.IGNORE_CASE)
private val DIALOG_CANCEL = Regex("^(取消|Cancel)$", RegexOption.IGNORE_CASE)
private val DIALOG_CONFIRM = Regex("^(确认|確認|Confirm)$", RegexOption.IGNORE_CASE)

/** BaseWWTask.redeem_codes_once: redeem the hard-coded livestream codes once per account (UID) while valid. */
fun BaseWWTask.redeemCodesOnce(claimMail: Boolean = false): Boolean {
    if (!codesActive()) return false
    val redeemTask = getTaskByClass(RedeemCodeTask::class.java)
    return redeemTask?.redeemIfNeeded(claimMail) ?: false
}

/** Redeem the hard-coded livestream codes in Terminal > Settings > Other Settings > Account. */
open class RedeemCodeTask : BaseWWTask(), WWOneTimeTask {
    override val name = "🎁 4.0 Livestream Code Redemption"
    override val icon: String? = "settings"
    override val groupName: String? = "Daily Activities"
    override val description = "Redeem the 4.0 livestream codes NEWFEDERATION, CHAPTEROFTHEYEAR and MECHREADY " +
        "and claim the mail rewards. The Daily Task also runs this once per account until the codes expire."
    /** Python `getattr(self, 'redeem_cooldown', REDEEM_COOLDOWN_SECONDS)`. */
    var redeemCooldown = REDEEM_COOLDOWN_SECONDS

    private val recordPath: File? get() = recordFile(executor.configFolder)

    override fun run(): Any? {
        startOneTimeTask()
        ensureMain(timeOut = 180.0)
        redeemAll(claimMail = true)
        return null
    }

    /** Daily and per-account multi-account runs: redeem once per account (UID), then record it. */
    fun redeemIfNeeded(claimMail: Boolean = false): Boolean {
        if (!codesActive()) return false
        val uid = readUid()
        if (uid != null && isRecorded(uid, recordPath)) {
            logInfo("redeem codes already run for UID $uid")
            return false
        }
        try {
            redeemAll(claimMail = claimMail)
        } catch (e: TaskDisabledException) {
            throw e
        } catch (e: Exception) {
            e.rethrowIfControl()
            logError(tr("Code redemption failed"), e)
            screenshot("redeem_code_failed")
            ensureMain(timeOut = 60.0)
            return false
        }
        if (uid != null) saveRecord(uid, recordPath)
        else logInfo("UID not readable, redemption not recorded")
        return true
    }

    fun readUid(): String? {
        ensureMain(timeOut = 60.0)
        val boxes = ocr(0.82, 0.95, 1.0, 1.0, match = UID_PATTERN)
        for (box in boxes) {
            val match = UID_PATTERN.find(box.name ?: "") ?: continue
            infoSet("UID", match.groupValues[1])
            return match.groupValues[1]
        }
        return null
    }

    /** [force]: dev test only (WWTasks.DevRedeemTask), runs the flow with expired codes (the game rejects them). */
    fun redeemAll(claimMail: Boolean = true, force: Boolean = false): Map<String, String> {
        infoSet("current task", "redeem codes")
        if (!force && !codesActive()) {
            logInfo(tr("Redemption codes have expired"), notify = true)
            return emptyMap()
        }
        openRedeemRow()
        val results = LinkedHashMap<String, String>()
        for ((index, code) in CODES.withIndex()) {
            // The server rate-limits back-to-back redemption: without a pause only the first code is accepted.
            // Cool down before every code after the first one.
            if (waitBeforeCode(index)) {
                val cooldown = redeemCooldown
                logInfo("waiting ${formatG(cooldown)}s before redeeming $code (server cooldown)")
                sleep(cooldown)
            }
            results[code] = redeem(code)
        }
        logInfo(
            tr("Redeem codes: {results}").pyFormat("results" to results.entries.joinToString(", ") { "${it.key} ${it.value}" }),
            notify = true
        )
        ensureMain(timeOut = 30.0)
        if (claimMail) claimMail()
        return results
    }

    fun openRedeemRow() {
        ensureMain()
        sendKey("esc", afterSleep = 1.0) // open world: the Terminal (BaseWWTask.sendKey maps Esc by context)
        // Settings gear in the Terminal bottom bar. Phone: the bar is laid out for the wider screen and the gear sits
        // a few px off the PC position (0.61 in the default search box, 0.97 with a little room).
        val v = if (executor.interaction is com.okww.engine.ww.MobileInteraction) 0.05 else 0.0
        waitClickFeature(
            Labels.esc_setting, horizontalVariance = v, verticalVariance = v, timeOut = 10.0, raiseIfNotFound = true,
            settleTime = 0.5, afterSleep = 2.0,
        )
        // The Other Settings tab (wrench) moves with the tab list scroll: try its top and bottom positions.
        for (tabY in listOf(0.8019, 0.7000)) {
            click(0.0396, tabY, afterSleep = 1.5)
            // The game scrolls the panel under its last mouse position, which is still the tab list.
            move((width * 0.5).toInt(), (height * 0.6).toInt())
            sleep(0.2)
            repeat(3) { // Account > Redemption Code is the second last row
                scrollRelative(0.5, 0.6, -10)
                sleep(0.8)
            }
            if (findRedeemRow() != null) return
        }
        if (mobile()) {
            // the PC fallback position is the "Download Resources" row on the phone: never tap blind
            screenshot("redeem_row_not_found")
            throw IllegalStateException(tr("Redemption Code row not found"))
        }
        logInfo("Redemption Code row not found by text, using its position")
    }

    private fun mobile() = executor.interaction is com.okww.engine.ww.MobileInteraction

    fun findRedeemRow(): Box? = ocr(0.08, 0.1, 0.5, 1.0, match = CODE_ROW).firstOrNull()

    fun findRedeemButtonY(): Double {
        val row = findRedeemRow() ?: if (mobile()) {
            // the dialog of the previous code may still be closing
            sleep(1.0)
            findRedeemRow() ?: run {
                screenshot("redeem_row_not_found")
                throw IllegalStateException(tr("Redemption Code row not found"))
            }
        } else null
        return if (row != null) row.center().second.toDouble() / height else 0.7407
    }

    /** (cancel, confirm) presence for the centred dialog, by button text position. */
    fun dialogButtons(): Pair<Boolean, Boolean> {
        val texts = ocr(0.25, 0.57, 0.75, 0.68)
        val cancel = texts.any { it.center().first < width * 0.45 }
        val confirm = texts.any { it.center().first > width * 0.55 }
        return cancel to confirm
    }

    fun redeem(code: String): String {
        click(0.7198, findRedeemButtonY(), afterSleep = 1.0) // Redeem button opens the dialog
        if (waitUntil({ dialogButtons() == (true to true) }, timeOut = 5.0) != true) {
            screenshot("redeem_dialog_not_open")
            throw IllegalStateException(tr("Redemption code dialog did not open"))
        }
        // The dialog is centred: hcenter maps its points on wider-than-16:9 screens (no change on PC), else Cancel
        // and Confirm are anchored to the screen edges and Cancel misses its button on the phone.
        click(0.45, 0.4722, afterSleep = 0.8, hcenter = true) // input field
        inputText(code) // phone: also commits the text and closes the full-screen keyboard
        sleep(0.5)
        val mobile = mobile()
        click(0.6563, 0.6287, afterSleep = if (mobile) 0.0 else 0.5, hcenter = true) // Confirm

        var result = "no response"
        val start = timeNow()
        while (timeNow() - start < 8) {
            if (mobile) {
                // Phone: a rejected code shows a toast over the dialog ("The redemption code has been used") that is
                // gone after ~0.6 s, so look for it first and often. The field (the code itself) starts at 0.445.
                val toast = ocr(0.25, 0.36, 0.75, 0.44).mapNotNull { it.name?.trim() }
                    .firstOrNull { it.length > 3 && !it.equals(code, ignoreCase = true) }
                if (toast != null) {
                    result = toast
                    break
                }
            }
            val (cancel, confirm) = dialogButtons()
            if (cancel) {
                // A rejected code keeps the input dialog open with an error line above the field (phone: the toast
                // above; this region also reads the code in the field there).
                val errors = if (mobile) emptyList() else ocr(0.25, 0.36, 0.75, 0.455)
                if (errors.isNotEmpty()) {
                    result = errors[0].name ?: ""
                    break
                }
            } else if (confirm) {
                // The result popup replaced the input dialog: only a Confirm button.
                result = "success"
                break
            }
            sleep(if (mobile) 0.1 else 0.5)
        }
        logInfo("redeem $code: $result")
        if (result == "success") click(0.6375, 0.6046, afterSleep = 1.0, hcenter = true) // Confirm on the result popup
        else if (mobile) closeInputDialog()
        else click(0.3167, 0.6046, afterSleep = 1.0, hcenter = true) // Cancel the input dialog
        return result
    }

    /**
     * Phone: Cancel the input dialog and make sure it is gone. A tap while the rejection toast is up can be ignored;
     * the next code then found the dialog's own "Redemption Code" title instead of the settings row. ([dialogButtons]
     * cannot tell: the settings page behind has text in the same band.)
     */
    private fun closeInputDialog() {
        sleep(1.0) // the toast fades out
        repeat(3) {
            if (!inputDialogOpen()) return
            click(0.3167, 0.6046, afterSleep = 1.0, hcenter = true) // Cancel the input dialog
        }
        if (inputDialogOpen()) logWarning("the redemption code dialog did not close")
    }

    /** The input dialog's own Cancel and Confirm buttons are on screen. */
    private fun inputDialogOpen(): Boolean {
        val texts = ocr(0.25, 0.57, 0.75, 0.68, log = false).mapNotNull { it.name?.trim() }
        return texts.any { DIALOG_CANCEL.matches(it) } && texts.any { DIALOG_CONFIRM.matches(it) }
    }
}
