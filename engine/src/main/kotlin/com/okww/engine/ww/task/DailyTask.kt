package com.okww.engine.ww.task

import com.okww.engine.core.Box
import com.okww.engine.task.BaseTask
import com.okww.engine.task.ConfigType
import com.okww.engine.task.TaskDisabledException
import com.okww.engine.ww.Labels
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.rethrowIfControl

val BATTLE_PASS_TITLE = Regex("^(?:先[约約][电電][台臺]|Pioneer\\s*Podcast|先駆ラジオ)$", RegexOption.IGNORE_CASE)
val BATTLE_PASS_UNLOCK = Regex("^(?:立即解[锁鎖]|Unlock(?: Now)?)$", RegexOption.IGNORE_CASE)
val BATTLE_PASS_CONFIRM = Regex("^(?:确定|確定|Confirm|OK)$", RegexOption.IGNORE_CASE)
const val CHECK_WEEKLY_GARDEN = "Check Weekly Garden"
const val AUTO_FARM_NIGHTMARE_NEST = "Auto Farm all Nightmare Nest"
const val MERGE_ECHO_IF_DISCARDED_OVER_1000 = "Merge Echo If discarded > 1000"
const val TELEPORT_AND_FARM_4C_ECHO = "Teleport and Farm 4C Echo"
const val ADDITIONAL_TASKS = "Additional Tasks to Run After Daily Task"
const val USE_ECHO_BOX_FOR_DAILY = "Use Echo Box for Daily Echo"
const val CULTIVATION_TARGET = "Cultivation Target"
const val CLAIM_VERSION_REWARDS = "Claim Version Rewards"

val EVENTS_HEADER = Regex("^(推荐活动|推薦活動|Featured Events|Recommended Events|Events)$", RegexOption.IGNORE_CASE)
val GIFT_EVENT = Regex("赠礼|贈禮|签到|簽到|献礼|獻禮|\\b(?:gifts?|check[ -]?in|log[ -]?in)\\b", RegexOption.IGNORE_CASE)
val CLAIM_CARD = Regex("^(可[领領]取|Claimable|Claim)$", RegexOption.IGNORE_CASE)
val CHECK_IN_STATE = Regex("^(?:[待已](?:签到|簽到|[领領]取)|Claimed|Locked|Not Claimed)$", RegexOption.IGNORE_CASE)
val CLAIM_GIFT = Regex("^(?:(?:免费|免費|全部|可)?[领領]取(?:[奖獎][励勵])?|Claim(?: All| Rewards?)?)$", RegexOption.IGNORE_CASE)
val GIFT_RESTRICTIONS = Regex("购买|購買|消耗|充值|自选|自選|兑换|兌換|purchase|spend|select one|exchange", RegexOption.IGNORE_CASE)
val REWARD_POPUP = Regex("^(?:获得|獲得|获得物品|獲得物品|获得奖励|獲得獎勵|Items Obtained|Rewards Obtained)$", RegexOption.IGNORE_CASE)
val TAP_BLANK_TO_CONTINUE = Regex(
    "(?:tap|click)\\s+(?:the\\s+|any\\s+)?blank\\s+(?:area|space)|点击(?:任意)?空白处(?:继续|关闭)|點擊(?:任意)?空白處(?:繼續|關閉)",
    RegexOption.IGNORE_CASE,
)

/**
 * Phone: the popup a claim leaves when it has no buttons ("Items Obtained" ... "Tap the blank area to continue"). It
 * dims the whole page, so neither the reward dialog nor the page is recognised and the next claim tap would only close
 * it (on PC the level digits are still read through it and Esc closes it later). Returns the hint line to tap, null if
 * there is no such popup. [texts]: OCR boxes in frame pixels of a [width]x[height] frame.
 */
fun itemsObtainedHint(texts: List<Box>, width: Int, height: Int): Box? {
    val titleArea = Box(0.35 * width, 0.19 * height, 0.30 * width, 0.15 * height)
    if (texts.none { b -> b.name?.trim()?.let(REWARD_POPUP::matches) == true && titleArea.contains(b) }) return null
    return texts.filter { b -> b.name?.let(TAP_BLANK_TO_CONTINUE::containsMatchIn) == true && b.y > 0.6 * height }.singleOrNull()
}

/**
 * Port of src/task/DailyTask.py.
 *
 * CultivationTask is not ported (zh_CN only, registered in ok-ww only for zh_CN), so `get_task_by_class
 * (CultivationTask)` is always None here and the Cultivation Target option takes Python's "not registered" path
 * (log + farm Tacet Suppression instead). Cloud/browser branches (`is_browser()`) are dropped like in the base port.
 */
open class DailyTask : BaseCombatTask(), WWOneTimeTask, EchoBoxMixin {
    override val name = "📅 Daily Task"
    override val icon: String? = "daily"
    override val groupName: String? = "Daily Activities"
    override val description = "Login, claim monthly card, farm echo, and claim daily reward"
    override val supportScheduleTask = true
    val supportTasks = listOf("Tacet Suppression", "Forgery Challenge", "Simulation Challenge", CULTIVATION_TARGET)

    init {
        defaultConfig.clear()
        defaultConfig[CLAIM_VERSION_REWARDS] = true
        defaultConfig["Which to Farm"] = supportTasks[0]
        defaultConfig["Which Tacet Suppression to Farm"] = 1 // starts with 1
        defaultConfig["Which Forgery Challenge to Farm"] = 1 // starts with 1
        defaultConfig["Material Selection"] = "Shell Credit"
        defaultConfig["Farm Nightmare Nest for Daily Echo"] = true
        defaultConfig[USE_ECHO_BOX_FOR_DAILY] = false
        defaultConfig[ADDITIONAL_TASKS] = listOf(CHECK_WEEKLY_GARDEN)
        configDescription.clear()
        configDescription[CLAIM_VERSION_REWARDS] = "Check event gifts and collect all mail attachments at the start of each run."
        configDescription["Which Tacet Suppression to Farm"] = "The Tacet Suppression number in the F2 list."
        configDescription["Which Forgery Challenge to Farm"] = "The Forgery Challenge number in the F2 list."
        configDescription["Which to Farm"] = "Cultivation Target follows the Guidebook cultivation target and the " +
            "Cultivation Resource Farm task settings (Simplified Chinese, 16:9)."
        configDescription["Material Selection"] = "Resonator EXP / Weapon EXP / Shell Credit"
        configDescription["Farm Nightmare Nest for Daily Echo"] = "Farm 1 Echo from Nightmare Nest to complete Daily Task when needed."
        configDescription[USE_ECHO_BOX_FOR_DAILY] = "When needed, use an Echo box from the Bag to obtain an Echo and complete daily activities."
        configDescription[ADDITIONAL_TASKS] = "Nightmare Nest runs after stamina farming. If Tacet Suppression yielded rewards, " +
            "daily rewards are claimed before Nightmare Nest."
        val materialOptionList = listOf("Resonator EXP", "Weapon EXP", "Shell Credit")
        configType.clear()
        configType["Which to Farm"] = ConfigType(
            "drop_down", supportTasks,
            subConfigs = mapOf(
                "Tacet Suppression" to listOf("Which Tacet Suppression to Farm"),
                "Forgery Challenge" to listOf("Which Forgery Challenge to Farm"),
                "Simulation Challenge" to listOf("Material Selection"),
                CULTIVATION_TARGET to emptyList(),
            ),
        )
        configType["Material Selection"] = ConfigType("drop_down", materialOptionList)
        configType[ADDITIONAL_TASKS] = ConfigType(
            "multi_selection",
            listOf(CHECK_WEEKLY_GARDEN, AUTO_FARM_NIGHTMARE_NEST, MERGE_ECHO_IF_DISCARDED_OVER_1000, TELEPORT_AND_FARM_4C_ECHO)
        )
        addExitAfterConfig()
    }

    override fun run(): Any? {
        validateAdditionalTasks()

        startOneTimeTask()
        loggedIn = false
        ensureMain(timeOut = 180.0)
        leaveRealmAfterLogin()
        redeemCodesOnce()
        val versionRewards = config.getBool(CLAIM_VERSION_REWARDS)
        if (versionRewards) claimVersionRewards()

        val (usedStamina, dailyRewardReady) = openDaily()
        val needStamina = !dailyRewardReady && usedStamina < 180
        var target = config.getString("Which to Farm")
        val additionalTasks = config.getList(ADDITIONAL_TASKS)
        val farmAllNests = AUTO_FARM_NIGHTMARE_NEST in additionalTasks
        // CultivationTask is not ported, so it is never registered: same as ok-ww on a non-zh_CN client.
        val cultivationTask: BaseTask? = if (target == CULTIVATION_TARGET) executor.getTaskByName("CultivationTask") else null
        if (target == CULTIVATION_TARGET && cultivationTask == null) {
            // CultivationTask is only registered for zh_CN (supported_languages).
            logInfo(tr("Cultivation Target requires Simplified Chinese; farming Tacet Suppression instead."), notify = true)
            target = supportTasks[0]
        }
        val farmDailyEcho = config.getBool("Farm Nightmare Nest for Daily Echo") &&
            !dailyRewardReady &&
            target != supportTasks[0] &&
            // Python: `not (cultivation_task and need_stamina and cultivation_task.nightmare_enabled())`; the
            // cultivation target already clears its echo set Nightmare Nest. cultivation_task is always None here.
            cultivationTask == null

        var tacetFarmed = false
        if (needStamina) {
            if (target == supportTasks[0]) {
                val spent = getTaskByClass(TacetTask::class.java)!!.farmTacet(daily = true, usedStamina = usedStamina, config = config)
                tacetFarmed = spent > 0
            } else if (target == CULTIVATION_TARGET) {
                // Unreachable: without a registered CultivationTask the target was replaced by Tacet above.
                throw IllegalStateException("CultivationTask is not ported")
            } else if (target == supportTasks[1]) {
                getTaskByClass(ForgeryTask::class.java)!!.farmForgery(daily = true, usedStamina = usedStamina, config = config)
            } else {
                getTaskByClass(SimulationTask::class.java)!!.farmSimulation(daily = true, usedStamina = usedStamina, config = config)
            }
            sleep(4.0)
        }

        if (tacetFarmed) claimDaily()

        if (farmAllNests || farmDailyEcho) {
            val nightmareTask = getTaskByClass(NightmareNestTask::class.java)!!
            try {
                // Keep the guidebook open for the daily reward claim.
                if (!tacetFarmed) nightmareTask.ensureMainDisabled = true
                if (farmAllNests) {
                    logDebug("Auto Farm all Nightmare Nest")
                    runTaskByClass(NightmareNestTask::class.java)
                } else {
                    logDebug("Farm Nightmare Nest for Daily Echo")
                    nightmareTask.runCaptureMode()
                }
            } catch (e: TaskDisabledException) {
                throw e
            } catch (e: Exception) {
                e.rethrowIfControl()
                logError(tr("NightmareNestTask Failed"), e)
                screenshot("NightmareNestTask")
                ensureMain(timeOut = 180.0)
            } finally {
                if (!tacetFarmed) nightmareTask.ensureMainDisabled = false
            }
        }

        if (!tacetFarmed) claimDaily()

        if (!versionRewards) claimMail()
        sleep(1.0)
        val battlePassOpened = claimBattlePass()
        runAdditionalTasks()
        if (config.getBool(USE_ECHO_BOX_FOR_DAILY)) completeDailyWithEchoBox()
        if (battlePassOpened) logInfo(tr("Daily Task Completed"), notify = true)
        else logWarning(tr("Daily tasks finished. Battle Pass rewards skipped because the page was not detected."), notify = true)
        return null
    }

    /**
     * After the usual daily claim, checks the activity points and uses one box when needed, then reuses the
     * normal claim. Does not change the nightmare or stamina flow; unreadable points, no box or a failed box
     * continue with the rest of the daily.
     */
    fun completeDailyWithEchoBox(): Boolean {
        var completed = false
        try {
            _echoBoxStep(tr("Checking daily activity after claiming rewards"))
            openDaily()
            val points = _waitForDailyPoints()
            if (points == null) {
                logInfo(tr("Could not read daily activity. No Echo box was used."))
            } else if (points < 100) {
                ensureMain()
                if (useOneEchoBox()) {
                    ensureMain()
                    logInfo(tr("Claiming daily rewards after using one Echo box"))
                    claimDaily()
                    completed = true
                }
            }
        } catch (e: TaskDisabledException) {
            throw e
        } catch (error: Exception) {
            error.rethrowIfControl()
            logError(tr("Echo box daily completion failed; continuing daily tasks: {error}").pyFormat("error" to error.message))
            screenshot("DailyEcho_box_failed")
        }

        // Full score, unreadable points or no box can leave the list or the Bag open: return to the world.
        // Not in a finally block, so a manual stop does not touch the game any more.
        try {
            ensureMain()
        } catch (e: TaskDisabledException) {
            throw e
        } catch (error: Exception) {
            error.rethrowIfControl()
            logError(tr("Could not return to the open world after the Echo box step: {error}").pyFormat("error" to error.message))
            screenshot("DailyEcho_return_failed")
        }
        return completed
    }

    fun validateAdditionalTasks(): Boolean {
        val additionalTasks = config.getList(ADDITIONAL_TASKS)
        if (TELEPORT_AND_FARM_4C_ECHO in additionalTasks) {
            val farmEchoTask = getTaskByClass(FarmEchoTask::class.java)!!
            if (farmEchoTask.config.getString("Teleport to Boss") == "No") {
                throw IllegalStateException(
                    tr("Teleport and Farm 4C Echo requires \"Teleport to Boss\" to be enabled in Farm Echo Task.")
                )
            }
        }
        if (AUTO_FARM_NIGHTMARE_NEST in additionalTasks) {
            val nightmareTask = getTaskByClass(NightmareNestTask::class.java)!!
            if (nightmareTask.config.getList("Which to Farm").isEmpty()) {
                throw IllegalStateException(tr("Auto Farm all Nightmare Nest requires at least one \"Which to Farm\" option."))
            }
        }
        return true
    }

    /**
     * Leave a realm the game logged back into, so the daily starts in the open world.
     *
     * ensure_main() sends Esc while the game loads. In a realm that opens the "Leave now?" dialog, and right after a
     * login the team HUD is still drawn behind it, so is_main() returns True while in_realm() cannot see the realm.
     * The guidebook does not open there (#1802).
     */
    fun leaveRealmAfterLogin(timeOut: Double = 20.0) {
        fun inOpenWorld(): Boolean {
            if (inWorld()) return true
            if (inRealm()) {
                logInfo("Daily Task started inside a realm, leaving it first")
                escWorldConfirm()
            } else if (findOne(listOf(Labels.confirm_btn_hcenter_vcenter, Labels.confirm_btn_highlight_hcenter_vcenter)) != null) {
                logInfo("a dialog covers the HUD after login, closing it")
                back(afterSleep = 2.0)
            }
            return false
        }

        if (waitUntil({ inOpenWorld() }, timeOut = timeOut, raiseIfNotFound = false) != true && !inWorld()) {
            logInfo("world icon not found after login, continuing")
        }
    }

    fun runAdditionalTasks() {
        val additionalTasks = config.getList(ADDITIONAL_TASKS)
        if (CHECK_WEEKLY_GARDEN in additionalTasks) checkWeeklyGarden()
        if (MERGE_ECHO_IF_DISCARDED_OVER_1000 in additionalTasks) checkDiscardedEcho()
        if (TELEPORT_AND_FARM_4C_ECHO in additionalTasks) {
            logInfo(tr("Daily task completed, start teleport to farm 4C echo"), notify = true)
            runTaskByClass(FarmEchoTask::class.java)
        }
    }

    fun checkWeeklyGarden() {
        infoSet("current task", "check weekly garden")
        logInfo(tr("check weekly garden"))
        try {
            val gardenTask = getTaskByClass(GardenTask::class.java)!!
            gardenTask.openGardenWeeklyPage()
            if (gardenTask.isWeeklyGardenCompleted()) {
                logInfo(tr("weekly garden already completed"))
                return
            }
            logInfo(tr("weekly garden not completed, run GardenTask"))
            runTaskByClass(GardenTask::class.java)
        } catch (e: TaskDisabledException) {
            throw e
        } catch (e: Exception) {
            e.rethrowIfControl()
            logError(tr("GardenTask Failed"), e)
            screenshot("GardenTask")
            ensureMain(timeOut = 180.0)
        }
    }

    fun checkDiscardedEcho() {
        infoSet("current task", "check discarded echo")
        logInfo(tr("check discarded echo"))
        val mergeEchoTask = getTaskByClass(MergeEchoTask::class.java)!!
        val oldNotifyIfNotEnough = mergeEchoTask.notifyIfNotEnough
        try {
            mergeEchoTask.notifyIfNotEnough = false
            runTaskByClass(MergeEchoTask::class.java)
        } catch (e: TaskDisabledException) {
            throw e
        } catch (e: Exception) {
            e.rethrowIfControl()
            logError(tr("MergeEchoTask Failed"), e)
            screenshot("MergeEchoTask")
            ensureMain(timeOut = 180.0)
        } finally {
            mergeEchoTask.notifyIfNotEnough = oldNotifyIfNotEnough
        }
    }

    fun battlePassOpen(): Boolean {
        // A number alone can also appear over the world HUD.
        if (inTeam().inTeam || inWorld()) return false
        // Phone: the page title at the top left (as in Python's is_browser() branch); the PC level badge box does
        // not land on the phone's badge.
        if (ocr(0.02, 0.02, 0.3, 0.1, match = BATTLE_PASS_TITLE).size == 1) return true
        return ocr(0.2, 0.13, 0.32, 0.22, match = Regex("\\d+")).isNotEmpty()
    }

    /** Terminal entry of the battle pass (used by Python's browser branch only). */
    fun _terminalBattlePass(): Box? {
        if (findOne(Labels.esc_setting) == null) return null
        val entries = ocr(0.40, 0.20, 0.94, 0.36, match = BATTLE_PASS_TITLE)
        return if (entries.size == 1) entries[0] else null
    }

    fun _openBattlePass(): Boolean {
        // (Python's is_browser() branch, Esc + Terminal entry, is cloud-only and dropped.)
        // PC alt + click on the battle pass icon of the world HUD top bar (0.86, 0.05); phone: the Podcast icon
        val mi = executor.interaction as? com.okww.engine.ww.MobileInteraction
        if (mi != null) {
            executor.resetScene()
            mi.tapHudPoint(mi.hud.podcast)
        } else try {
            sendKeyDown("alt")
            sleep(0.05)
            clickRelative(0.86, 0.05)
        } finally {
            sendKeyUp("alt")
        }
        return waitUntil({ battlePassOpen() }, timeOut = 10.0, settleTime = 1.0) == true
    }

    fun _battlePassRewardConfirm(texts: List<Box> = ocr(0.16, 0.18, 0.84, 0.96, threshold = 0.8)): Box? {
        // Read a single frame. The paid unlock and free dismissal share a row.
        if (findBoxes(texts, REWARD_POPUP, boxOfScreen(0.35, 0.19, 0.65, 0.34)).isEmpty()) return null
        if (findBoxes(texts, GIFT_RESTRICTIONS).isNotEmpty()) return null
        val unlock = findBoxes(texts, BATTLE_PASS_UNLOCK)
        val confirm = findBoxes(texts, BATTLE_PASS_CONFIRM)
        if (unlock.size != 1 || confirm.size != 1) return null
        if (findBoxes(unlock, boundary = boxOfScreen(0.21, 0.85, 0.46, 0.96)).isEmpty()) return null
        if (findBoxes(confirm, boundary = boxOfScreen(0.54, 0.85, 0.79, 0.96)).isNotEmpty()) return confirm[0]
        return null
    }

    fun _waitForBattlePassRewards(): Boolean {
        var confirmed = false

        fun pageReady(): Boolean {
            val texts = ocr(0.16, 0.18, 0.84, 0.96, threshold = 0.8)
            val button = _battlePassRewardConfirm(texts)
            if (button != null) {
                if (!confirmed) {
                    click(button, afterSleep = 0.5)
                    confirmed = true
                }
                return false
            }
            if (executor.interaction is com.okww.engine.ww.MobileInteraction) {
                val hint = itemsObtainedHint(texts, width, height)
                if (hint != null) {
                    logInfo("closing Items Obtained")
                    click(hint, afterSleep = 1.0)
                    return false
                }
            }
            return battlePassOpen()
        }

        return waitUntil({ pageReady() }, timeOut = 10.0, settleTime = 1.0) == true
    }

    fun claimBattlePass(): Boolean {
        logInfo(tr("battle pass"))
        var opened = _openBattlePass()
        if (opened) {
            clickRelative(0.04, 0.3, afterSleep = 1.0)
            clickRelative(0.68, 0.91, hcenter = true, afterSleep = 3.0)
            clickRelative(0.04, 0.17, afterSleep = 2.0)
            // Never send the claim coordinate through a dialog left by the first tab.
            opened = _waitForBattlePassRewards()
            if (opened) {
                clickRelative(0.68, 0.91, hcenter = true, afterSleep = 2.0)
                opened = _waitForBattlePassRewards()
            }
        }
        if (!opened) {
            logWarning(tr("Battle Pass page not detected. Skipping rewards."), screenshot = true)
        }
        ensureMain()
        return opened
    }

    /** Returns (used stamina from the "x/180" task, total daily points >= 100). */
    fun openDaily(): Pair<Int, Boolean> {
        logInfo(tr("open_daily"))
        openF2Book("gray_book_quest")
        click(0.17, 0.12, afterSleep = 1.0)
        val re180 = Regex("^(\\d+)/180$")
        var progress = ocr(0.1, 0.1, 0.5, 0.75, match = re180)
        if (progress.isEmpty()) {
            click(0.974, 0.6, afterSleep = 1.0)
            progress = ocr(0.1, 0.1, 0.5, 0.75, match = re180)
        }
        val current = if (progress.isNotEmpty()) progress[0].name!!.split("/")[0].toInt() else 0
        infoSet("current daily progress", current)
        return current to (getTotalDailyPoints() >= 100)
        // Note: if the "consume 180 waveplates" task is complete, current can also be 0 because the used stamina
        // may not be recognised after the page scroll.
    }

    fun getTotalDailyPoints(): Int {
        // Keeps the integer interface; the echo box step uses the strict reader to tell a valid 0 from a failure.
        val points = _readDailyPoints() ?: 0
        infoSet("total daily points", points)
        return points
    }

    /** Reads only the activity number (not the title or milestones below); null when unreadable. */
    fun _readDailyPoints(): Int? {
        val boxes = ocr(0.175, 0.82, 0.285, 0.885, match = Regex("^\\s*[0-9]{1,3}\\s*$"), threshold = 0.8)
        if (boxes.size == 1 && Regex("\\s*[0-9]{1,3}\\s*").matches(boxes[0].name ?: "")) return boxes[0].name!!.trim().toInt()
        return null
    }

    /** Waits for two equal frames; a one-element list keeps a valid 0. */
    fun _waitForDailyPoints(): Int? {
        var previous: Int? = null

        fun readStable(): List<Int>? {
            val points = _readDailyPoints()
            val result = if (points != null && points == previous) listOf(points) else null
            previous = points
            return result
        }

        val result = waitUntil({ readStable() }, timeOut = 5.0, settleTime = 0.0)
        if (result != null) {
            infoSet("total daily points", result[0])
            return result[0]
        }
        return null
    }

    fun claimVersionRewards() {
        infoSet("current task", "check version rewards")
        try {
            sendKey("f1", afterSleep = 1.5) // phone: the Events icon of the top bar
            checkEventGifts()
        } catch (e: TaskDisabledException) {
            throw e
        } catch (e: Exception) {
            e.rethrowIfControl()
            logWarning("Skipping event gifts: ${e.message}")
        }
        ensureMain(timeOut = 20.0)

        // Version launch gifts and maintenance compensation arrive by mail. Move the usual daily mail collection
        // here on enabled runs.
        try {
            claimMail(onlyIfNew = true)
        } catch (e: TaskDisabledException) {
            throw e
        } catch (e: Exception) {
            e.rethrowIfControl()
            logWarning("Skipping version mail: ${e.message}")
            ensureMain(timeOut = 20.0)
        }
    }

    fun checkEventGifts() {
        // F1 opens the recommended list. Pages overlap, and claiming a gift can remove its notification without
        // removing the event.
        val visited = HashSet<String?>()
        repeat(3) {
            val texts = ocr(log = false)
            if (findBoxes(texts, EVENTS_HEADER, boxOfScreen(0.0, 0.0, 0.3, 0.12)).isEmpty()) return
            val sidebar = boxOfScreen(0.078, 0.12, 0.21, 0.95)
            for (event in findBoxes(texts, GIFT_EVENT, sidebar)) {
                if (event.name in visited) continue
                visited.add(event.name)
                click(event, afterSleep = 1.2)
                if (!claimEventGift(event.name)) return
            }
            // The red overflow arrow jumps to the next group of notifications.
            val arrow = boxOfScreen(0.135, 0.925, 0.153, 0.945)
            if (calculateColorPercentage(NOTIFICATION_RED, arrow) < 0.25) return
            click(arrow, afterSleep = 1.0)
        }
    }

    fun claimEventGift(name: String?): Boolean {
        val texts = ocr(log = false)
        val title = boxOfScreen(0.5, 0.09, 1.0, 0.25)
        if (findBoxes(texts, boundary = title).none { it.name == name }) return true
        if (findBoxes(texts, GIFT_RESTRICTIONS, boxOfScreen(0.22, 0.1, 1.0, 0.96)).isNotEmpty()) return true
        // A check-in card must have sibling day states. A one-off gift has a standalone claim button at the bottom.
        // Never follow previews or links.
        val cards = boxOfScreen(0.5, 0.3, 1.0, 0.86)
        val targets = if (findBoxes(texts, CHECK_IN_STATE, cards).isNotEmpty()) findBoxes(texts, CLAIM_CARD, cards)
        else findBoxes(texts, CLAIM_GIFT, boxOfScreen(0.74, 0.87, 0.98, 0.96))
        if (targets.size != 1) return true
        logInfo("Claiming event gift: $name")
        click(targets[0], afterSleep = 1.5)
        if (ocr(0.3, 0.15, 0.7, 0.35, match = REWARD_POPUP, log = false).isEmpty()) {
            // Stop on an unexpected dialog. Returning to the world will cancel it.
            return false
        }
        back(afterSleep = 1.0)
        return true
    }

    fun claimDaily() {
        infoSet("current task", "claim daily")
        openF2Book("gray_book_quest")
        if (findOne("boss_proceed", box = boxOfScreen(0.803, 0.189, 0.960, 0.312)) == null) {
            logInfo(tr("no_boss_proceed, click claim"))
            // Click [Guidebook] in [Terminal] interface
            click(0.885, 0.250, afterSleep = 2.0)
        }
        logInfo(tr("claim daily reward via  coordinate"))
        click(0.930, 0.882, afterSleep = 1.0)
        ensureMain(timeOut = 10.0)
    }
}
