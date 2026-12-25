package com.okww.engine.ww.task

import com.okww.engine.core.Box
import com.okww.engine.core.FeatureSet
import com.okww.engine.core.pyRound
import com.okww.engine.core.truthy
import com.okww.engine.task.BaseTask
import com.okww.engine.task.CannotFindException
import com.okww.engine.task.Config
import com.okww.engine.ww.Labels
import com.okww.engine.ww.MobileInteraction
import com.okww.engine.ww.WWGame
import com.okww.engine.ww.WWGlobals
import com.okww.engine.ww.WWKeys
import com.okww.engine.ww.WWScene
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.hud.MobileActionIcon
import com.okww.engine.ww.hud.MobileCombatHud
import com.okww.engine.ww.hud.MobileHud
import com.okww.engine.ww.timeNow
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.time.LocalDateTime
import java.time.ZoneId

val number_re = Regex("(\\d+)")
val stamina_re = Regex("(\\d+)/(\\d+)")
val LOGIN_TEXTS: List<Any> = listOf("登录", Regex("Log|点击连接|Click to Connect", RegexOption.IGNORE_CASE), "登入")
/** OCR auto_simplify can turn 連線 and 連接 into 联线 and 联接. */
val TAP_TO_LAND = Regex("Tap to land|Tap to Start|点击.{0,4}索拉里斯|點擊.{0,4}索拉里斯", RegexOption.IGNORE_CASE)
val CONNECT_TEXT = Regex("點擊連線|點擊連接|点击连接|点击联[线接]|Click\\s+to\\s+Connect", RegexOption.IGNORE_CASE)
/** seconds; keep below AutoLoginTask trigger_interval (5) so triggers don't overlap */
const val LOGIN_CLICK_SETTLE_TIME = 4.0
const val LOGIN_TIMEOUT = 600.0
val UPDATE_PROGRESS = Regex(
    "正在(?:下[载載]|校[验驗]|[验驗][证證]|解[压壓]|更新|编译着色器|編譯著色器)|" +
        "Downloading|Verifying (?:game files|resources)|Updating resources|Compiling shaders", RegexOption.IGNORE_CASE
)
val UPDATE_ERROR = Regex(
    "(?:下[载載]|更新|校[验驗]|[验驗][证證]|网络|網路).{0,12}(?:失[败敗]|错误|錯誤|异常|異常|超[时時])|" +
        "(?:download|update|verification|network|connection).{0,20}(?:failed|error|timed out)|" +
        "failed to (?:download|update|verify)", RegexOption.IGNORE_CASE
)
val UPDATE_RESTART = Regex("游戏即将重启|遊戲即將重啟|game (?:will|is about to) restart", RegexOption.IGNORE_CASE)
val UPDATE_CONFIRM = Regex("^(确认|確認|确定|確定|Confirm|OK)$", RegexOption.IGNORE_CASE)
val RECHALLENGE_TEXT = Regex("^\\s*(?:重新挑战|重新挑戰|再次挑战|再次挑戰|Rechallenge)\\s*$", RegexOption.IGNORE_CASE)

/** Title of the result screen of a team challenge the team lost. */
val CHALLENGE_FAILED_TEXT = Regex("(?:挑战失败|挑戰失敗|Challenge\\s*Failed)", RegexOption.IGNORE_CASE)

/** Its Exit button (the other one is Restart). */
val CHALLENGE_EXIT_TEXT = Regex("^\\s*(?:退出|退出副本|退出挑战|退出挑戰|離開|离开|Exit)\\s*$", RegexOption.IGNORE_CASE)

/** Team screen criteria (team_close scales on hover, team_start_challenge does not). */
val TEAM_SCREEN_FEATURES = listOf("team_start_challenge", "team_close")
const val BOOK_SCROLL_X = 0.973
val NIGHTMARE_TAB = Regex("Nightmare Purification|梦魇净化|夢魘淨化", RegexOption.IGNORE_CASE)
const val BOOK_SCROLL_BOTTOM = 0.8806
const val BOOK_VISIBLE_ROWS = 4

/** Python in_team() tuple: (in_team, current_index, team_size). */
data class TeamState(val inTeam: Boolean, val current: Int, val count: Int)

/** Python get_stamina() tuple: (current, back_up, total); all -1 on failure. */
data class Stamina(val current: Int, val backUp: Int, val total: Int)

/** Python _navigate_based_on_angle() tuple. */
data class NavigationStep(val direction: String?, val adjust: String?, val shouldContinue: Boolean)

/**
 * Port of src/task/BaseWWTask.py: shared helpers of every Wuthering Waves task.
 *
 * PC-only parts dropped: cloud-game (browser) branches, window/hwnd update-restart tracking, redeem codes.
 * Functions that look at the in-world HUD are isolated and marked `MOBILE-HUD`.
 * Navigation/book helpers live in BaseWWTaskNavigation.kt and walking helpers in BaseWWTaskWalk.kt
 * (extension functions, same names).
 */
open class BaseWWTask : BaseTask() {
    override val supportedRatio: Double? = 16.0 / 9

    var mapZoomed = false
    val monthlyCardConfig: Config by lazy { getGlobalConfig(WWGame.MONTHLY_OPTION) }
    val charConfig: Config by lazy { getGlobalConfig(WWGame.CHAR_OPTION) }
    /** Fixed mobile key bindings in the PC `Game Hotkey` shape (see [WWKeys]). */
    val keyConfig: MutableMap<String, String> = WWKeys.defaultKeyConfig()
    var nextMonthlyCardStart = 0.0
    var loginScreenVisible = false
    /** FarmEchoTask sets this for bosses whose arena looks like a realm. */
    open var treatAsNotInRealm = false
    protected var updateSeen = false
    private var nextUpdateLog = 0.0

    override fun run(): Any? = null

    override fun onCreate() {
        super.onCreate()
        if (executor.scene !is WWScene) executor.scene = WWScene()
    }

    val scene: WWScene
        get() = (executor.scene as? WWScene) ?: WWScene().also { executor.scene = it }

    val debug: Boolean get() = executor.debugMode

    var loggedIn: Boolean
        get() = WWGlobals.loggedIn
        set(value) {
            WWGlobals.loggedIn = value
        }

    /** BaseTask.sleep without the monthly-card check (Python `super(BaseWWTask, self).sleep`). */
    fun baseSleep(timeout: Double): Boolean = super.sleep(timeout)

    fun inputText(text: String) = executor.interaction.inputText(text)

    /** isinstance check by class name for tasks that are not ported yet (TacetTask, DailyTask, ...). */
    fun isInstanceOfName(vararg names: String): Boolean {
        var c: Class<*>? = javaClass
        while (c != null) {
            if (c.simpleName in names) return true
            c = c.superclass
        }
        return false
    }

    open fun isOpenWorldAutoCombat(): Boolean {
        if (this is AutoCombatTask) {
            if (!inRealm()) return true
        } else if (isInstanceOfName("TacetTask", "DailyTask")) {
            return true
        }
        return false
    }

    open fun zoomMap(esc: Boolean = true) {
        if (!mapZoomed) {
            logInfo(tr("zoom map to max"))
            mapZoomed = true
            sendKey("m", afterSleep = 1.0)
            clickRelative(0.94, 0.33, afterSleep = 0.5)
            if (esc) sendKey("esc", afterSleep = 1.0)
        }
    }

    fun validate(key: String, value: Any?): Pair<Boolean, String?> {
        val message = validateConfig(key, value)
        return if (message != null) false to message else true to null
    }

    open fun absorbEchoText(ignoreConfig: Boolean = false): Regex? =
        if (gameLang == "zh_CN" || gameLang == "en_US" || gameLang == "zh_TW") Regex("(吸收|Absorb)") else null

    val absorbEchoFeature: String? get() = getFeatureByLang("absorb")

    fun getFeatureByLang(feature: String): String? {
        val langFeature = feature + "_" + gameLang
        return if (featureExists(langFeature)) langFeature else null
    }

    fun setCheckMonthlyCard(nextDay: Boolean = false) {
        if (monthlyCardConfig.getBool("Check Monthly Card")) {
            val now = LocalDateTime.now()
            // Decimal hours are accepted for half-hour time zones (servers reset at hh:30 local there, 1.5 = 01:30);
            // whole hours behave like the original. 24 means midnight (Python's replace(hour=24) would raise).
            val minutes = Math.round(monthlyCardConfig.getDouble("Monthly Card Time") * 60).toInt().coerceIn(0, 24 * 60)
            val hour = (minutes / 60) % 24
            var nextFourAm = now.withHour(hour).withMinute(minutes % 60).withSecond(0).withNano(0)
            if (!now.isBefore(nextFourAm) || nextDay) nextFourAm = nextFourAm.plusDays(1)
            val start = nextFourAm.minusSeconds(30)
            nextMonthlyCardStart = start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() / 1000.0
            logger.info("set next monthly card start time to $start")
        } else {
            nextMonthlyCardStart = 0.0
        }
    }

    // ------------------------------------------------------------------ F prompt (MOBILE-HUD)

    /**
     * Interaction list (PC: the "F" prompt). The phone shows the entries right of the screen centre, each with a type
     * icon and its text, and an entry is used by tapping it (see [sendKey] "f").
     */
    open val fSearchBox: Box
        get() = MobileCombatHud.interactRegion(this)

    /** The icon of the first interaction entry (PC: the F key glyph `pick_up_f_hcenter_vcenter`). */
    open fun findInteractIcon(): Box? = MobileCombatHud.findInteract(this, 0.7)

    /** Tappable area of the entry whose icon is [icon]. */
    open fun interactEntryBox(icon: Box): Box =
        Box(icon.x, icon.y, pyRound(icon.width * 8.0), icon.height, name = "interact_entry")

    /** F prompt whose entry reads "Claim". */
    open fun findFWithClaimText(): Box? =
        findFWithText(targetText = listOf(Regex("领取|領取|Claim", RegexOption.IGNORE_CASE)))

    /**
     * Finds the interaction list; with [targetText] one of its entries must match (String exact / Regex search /
     * list). PC scrolled the list when the match was below the selected entry; on the phone the matching entry is
     * remembered and the next "f" taps it directly.
     */
    open fun findFWithText(targetText: Any? = null): Box? {
        val f = findInteractIcon() ?: return null
        if (!truthy(targetText)) return f
        val list = Box(
            f.x + f.width, maxOf(0, f.y - f.height / 4), pyRound(f.width * 7.5), pyRound(f.height * 4.5),
            name = "search_text_box"
        )
        val text = ocr(box = list, match = targetText)
        logger.debug("found f with text $text, target_text $targetText")
        if (text.isEmpty()) return null
        val t = text[0]
        chosenInteract = Box(f.x, t.y + t.height / 2 - f.height / 2, pyRound(f.width * 8.0), f.height, name = "interact_choice")
        chosenInteractTime = timeNow()
        return f
    }

    /** Overridden by CombatCheck (lock-on indicator). */
    open fun hasTarget(doubleCheck: Boolean = false): Boolean = false

    /** Overridden by CombatCheck. Python BaseWWTask has no in_combat; non-combat tasks are never in combat. */
    open fun inCombat(target: Boolean = false): Boolean = false

    // ------------------------------------------------------------------ input

    /**
     * Python BaseWWTask.click: without coordinates clicks the screen centre (down 0.01 s); with coordinates the
     * press lasts 0.2 s.
     */
    override fun click(
        x: Double, y: Double, moveBack: Boolean, name: String?, interval: Double, move: Boolean, downTime: Double,
        afterSleep: Double, key: String, hcenter: Boolean, vcenter: Boolean,
    ): Boolean {
        var cx = x
        var cy = y
        var mv = move
        val dt: Double
        if (x == -1.0 && y == -1.0) {
            // MOBILE-HUD: on PC a left click anywhere in the game is a normal attack, hence the centre; the phone
            // ignores taps on the empty screen. (-1, -1) goes through: MobileInteraction taps the attack button.
            if (executor.interaction !is MobileInteraction) {
                cx = widthOfScreen(0.5).toDouble()
                cy = heightOfScreen(0.5).toDouble()
            }
            mv = false
            dt = 0.01
        } else {
            dt = 0.2
        }
        return super.click(cx, cy, moveBack, name, interval, mv, dt, afterSleep, key, hcenter, vcenter)
    }

    /** MOBILE-HUD: PC middle mouse = recentre camera / toggle enemy lock-on; MobileInteraction taps the lock-on button. */
    override fun middleClick(x: Double, y: Double, downTime: Double, afterSleep: Double, interval: Double): Boolean =
        super.middleClick(x, y, downTime, afterSleep, interval)

    fun middleClickRelative(x: Double, y: Double, moveBack: Boolean = false, downTime: Double = 0.01) =
        click((width * x).toInt().toDouble(), (height * y).toInt().toDouble(), moveBack, name = "relative($x, $y)",
            downTime = downTime, key = "middle")

    /** ok-script box_of_screen_scaled: a box given in [originalScreenWidth]x[originalScreenHeight] reference pixels. */
    fun boxOfScreenScaled(
        originalScreenWidth: Int, originalScreenHeight: Int, xOriginal: Double, yOriginal: Double,
        toX: Double = 0.0, toY: Double = 0.0, widthOriginal: Double = 0.0, heightOriginal: Double = 0.0,
        name: String? = null, hcenter: Boolean = false, vcenter: Boolean = false, confidence: Double = 1.0,
    ): Box {
        val w = if (widthOriginal == 0.0) toX - xOriginal else widthOriginal
        val h = if (heightOriginal == 0.0) toY - yOriginal else heightOriginal
        if (FeatureSet.isPcRatio(originalScreenWidth, originalScreenHeight)) {
            // in-world HUD regions (forte bar, skill icons, ...) are laid out differently on the phone
            val f = 3840.0 / originalScreenWidth
            executor.featureSet.hudRemap?.mapBox(null, xOriginal * f, yOriginal * f, w * f, h * f, screenWidth, screenHeight)
                ?.let { return Box(it.x, it.y, it.width, it.height, confidence, name) }
        }
        val (il, ir) = executor.featureSet.insetsFor(originalScreenWidth, originalScreenHeight, screenWidth)
        val a = com.okww.engine.core.Anchor.adjust(
            xOriginal, yOriginal, w, h, screenWidth, screenHeight, originalScreenWidth, originalScreenHeight,
            hcenter, vcenter, il, ir
        )
        return Box(a.x, a.y, a.w, a.h, confidence, name)
    }

    fun boxOfScreenScaled(
        originalScreenWidth: Int, originalScreenHeight: Int, xOriginal: Int, yOriginal: Int, toX: Int, toY: Int,
        name: String? = null, hcenter: Boolean = false, vcenter: Boolean = false,
    ): Box = boxOfScreenScaled(
        originalScreenWidth, originalScreenHeight, xOriginal.toDouble(), yOriginal.toDouble(), toX.toDouble(),
        toY.toDouble(), name = name, hcenter = hcenter, vcenter = vcenter
    )

    // ------------------------------------------------------------------ monthly card / sleep

    open fun checkForMonthlyCard(): Double {
        if (!inSleepCheck && shouldCheckMonthlyCard()) {
            val start = timeNow()
            logger.info("check_for_monthly_card start check")
            if (inCombat()) {
                logger.info("check_for_monthly_card in combat return")
                return timeNow() - start
            }
            if (inTeamAndWorld()) {
                logger.info("check_for_monthly_card in team send sleep until monthly card popup")
                val monthlyCard = waitUntil({ handleMonthlyCard() }, timeOut = 120.0, raiseIfNotFound = false)
                logger.info("wait monthly card end $monthlyCard")
                return timeNow() - start
            }
        }
        return 0.0
    }

    fun shouldCheckMonthlyCard(): Boolean {
        if (nextMonthlyCardStart > 0) {
            val d = timeNow() - nextMonthlyCardStart
            if (d > 0 && d < 120) return true
        }
        return false
    }

    override fun sleep(timeout: Double): Boolean = super.sleep(timeout - checkForMonthlyCard())

    open fun findMonthlyCard(): Box? =
        // Mail screens can match this template at scores up to 0.72 (issue #1890).
        findOne("monthly_card", threshold = 0.75, horizontalVariance = 0.05, verticalVariance = 0.05)

    open fun handleMonthlyCard(): Boolean {
        val monthlyCard = findMonthlyCard()
        if (monthlyCard != null) {
            logInfo(tr("monthly_card found click"))
            clickRelative(0.50, 0.89)
            sleep(2.0)
            clickRelative(0.50, 0.89)
            sleep(2.0)
            waitUntil({ inTeamAndWorld() }, timeOut = 10.0, postAction = { clickRelative(0.50, 0.89, afterSleep = 1.0) })
            setCheckMonthlyCard(nextDay = true)
        }
        return monthlyCard != null
    }

    // ------------------------------------------------------------------ world state (MOBILE-HUD)

    /**
     * Mobile party HUD (PC: slot digits `char_1_text`..`char_3_text`). The world HUD is visible when the jump/dodge
     * buttons are; the member on the field is the one whose portrait is missing (see [MobileTeam]). The index is the
     * tracker slot, which is also the index into `BaseCombatTask.chars`.
     */
    open fun inTeam(): TeamState {
        val (visible, current, count) = scene.team.update(this)
        if (!visible) return TeamState(false, -1, count)
        loggedIn = true
        (executor.interaction as? MobileInteraction)?.currentSlot = current
        if (current >= 0) {
            val name = scene.team.members.getOrNull(current)?.name
            if (name != null && !MobileActionIcon.hasIdle(this, name)) {
                MobileActionIcon.observe(this, name) { !MobileCombatHud.hasHealthBar(this, true) && !hasTarget() }
            }
        }
        return TeamState(true, current, count)
    }

    /** Taps a point given in frame pixels (short HUD tap, no camera side effects). */
    fun tapFrame(x: Double, y: Double, downTime: Double = 0.06) {
        executor.interaction.click(pyRound(x), pyRound(y), maxOf(downTime, 0.06), "left")
    }

    /**
     * PC number keys switch characters; on the phone the portrait of the wanted member is tapped. "f" taps the
     * interaction entry (see [interactTapPoint]).
     */
    override fun sendKey(key: String, downTime: Double, interval: Double, afterSleep: Double): Boolean {
        if (key == "1" || key == "2" || key == "3") {
            if (!checkInterval(interval)) {
                executor.resetScene(); return false
            }
            val slot = key.toInt() - 1
            if (scene.team.switchInFlight(slot)) {
                if (afterSleep > 0) sleep(afterSleep)
                return true
            }
            val box = scene.team.portraitOf(this, slot)
            executor.resetScene()
            if (box != null) {
                tapFrame(box.x + box.width / 2.0, box.y + box.height / 2.0, downTime)
                scene.team.expectSwitch(slot)
            }
            else {
                logger.debug("switch: no visible portrait for slot $key ${scene.team.members}")
                scene.team.portraitMissing(this, slot)
            }
            if (afterSleep > 0) sleep(afterSleep)
            return box != null
        }
        val mi = executor.interaction as? MobileInteraction
        if (mi != null && (key == "esc" || key == "escape" || key == "b")) {
            if (!checkInterval(interval)) {
                executor.resetScene(); return false
            }
            val world = MobileHud.hudVisible(this)
            when {
                // PC Esc: Terminal in the open world, the leave dialog inside a realm, back in menus
                key != "b" && world -> mi.tapHudPoint(if (MobileCombatHud.inRealmIcon(this)) mi.hud.realmExit else mi.hud.terminal)
                key != "b" -> mi.back()
                // PC B: the Backpack is on the second page of the Terminal
                else -> openBackpack()
            }
            executor.resetScene()
            if (afterSleep > 0) sleep(afterSleep)
            return true
        }
        if (key == "f") {
            if (!checkInterval(interval)) {
                executor.resetScene(); return false
            }
            val p = interactTapPoint()
            executor.resetScene()
            if (p != null) tapFrame(p.first, p.second, downTime) else executor.interaction.sendKey(key, downTime)
            if (afterSleep > 0) sleep(afterSleep)
            return true
        }
        return super.sendKey(key, downTime, interval, afterSleep)
    }

    /** Where "F" taps: the entry chosen by the last [findFWithText] (if recent), else the first interaction entry. */
    open fun interactTapPoint(): Pair<Double, Double>? {
        val chosen = chosenInteract
        if (chosen != null && timeNow() - chosenInteractTime < 2.0) {
            chosenInteract = null
            return chosen.x + chosen.width / 2.0 to chosen.y + chosen.height / 2.0
        }
        val icon = findInteractIcon() ?: return null
        val entry = interactEntryBox(icon)
        return entry.x + entry.width / 2.0 to entry.y + entry.height / 2.0
    }

    protected var chosenInteract: Box? = null
    protected var chosenInteractTime = 0.0

    open fun inTeamAndWorld(): Boolean = inTeam().inTeam

    /**
     * MOBILE-HUD: realm exit icon (`illusive_realm_exit`) visible and world/earth icon (`world_earth_icon`) not.
     * Python also evaluates in_team(), whose tuple is always truthy (kept for its logged_in side effect).
     */
    open fun inRealm(): Boolean {
        if (treatAsNotInRealm) return false
        if (findOne("illusive_realm_exit", threshold = 0.7, frameProcessor = ::convertBw) == null) return false
        inTeam()
        return findOne("world_earth_icon", threshold = 0.55, frameProcessor = ::convertBw) == null
    }

    /** MOBILE-HUD: world/earth icon visible, realm exit icon not (in_team() tuple is always truthy, see [inRealm]). */
    open fun inWorld(): Boolean {
        if (findOne("world_earth_icon", threshold = 0.55, frameProcessor = ::convertBw) == null) return false
        inTeam()
        return findOne("illusive_realm_exit", threshold = 0.7, frameProcessor = ::convertBw) == null
    }

    /** MOBILE-HUD: illusive realm (`new_realm_4` + realm + `illusive_realm_menu`). */
    open fun inIllusiveRealm(): Boolean =
        findOne("new_realm_4") != null && inRealm() && findOne("illusive_realm_menu", threshold = 0.6) != null

    open fun isMoving(): Boolean = false

    // ------------------------------------------------------------------ claim / pick (MOBILE-HUD parts)

    open fun handleClaimButton(): Boolean {
        while (truthy(waitUntil({ hasClaim() }, raiseIfNotFound = false, timeOut = 1.5))) {
            sleep(0.5)
            sendKey("esc")
            sleep(0.5)
            logger.info("handle_claim_button found a claim reward")
            return true
        }
        return false
    }

    open fun hasClaimStamina(): Box? = if (!inTeam().inTeam) findOne("claim_stamina_sign") else null

    open fun hasClaim(): Box? = if (!inTeam().inTeam) findOne(
        "claim_cancel_button_hcenter_vcenter", horizontalVariance = 0.05, verticalVariance = 0.1, threshold = 0.8
    ) else null

    /** YOLO echo detection (label 0), boxes moved down a third with height 1. */
    open fun findEchos(threshold: Double = 0.3): List<Box> {
        val f = frame ?: return emptyList()
        val det = executor.detector ?: run {
            logWarning("YOLO detector not available"); return emptyList()
        }
        val ret = det.detect(f, threshold, 0)
        for (box in ret) {
            box.y = pyRound(box.y + box.height * 1 / 3.0)
            box.height = 1
        }
        drawBoxes("echo", ret)
        return ret
    }

    open fun yoloFindAll(threshold: Double = 0.3): List<Box> {
        val f = frame ?: return emptyList()
        val boxes = executor.detector?.detect(f, threshold, -1) ?: emptyList()
        return boxes.sortedByDescending { it.confidence }
    }

    /** F prompt with the "Absorb" text, then F. */
    open fun pickEcho(): Boolean {
        if (findFWithText(targetText = absorbEchoText()) != null) {
            sendKey("f")
            if (!handleClaimButton()) {
                logDebug("found a echo picked")
                return true
            }
        }
        return false
    }

    /** Any interaction entry, then F (and close a claim popup). */
    open fun pickF(handleClaim: Boolean = true): Boolean {
        if (findInteractIcon() != null) {
            sendKey("f", afterSleep = 1.0)
            if (!handleClaim) return true
            if (!handleClaimButton()) {
                logDebug("found a echo picked")
                return true
            }
        }
        return false
    }

    /** The first interaction entry is an NPC dialog (three dots icon). */
    open fun isPickF(): Boolean {
        val f = findInteractIcon() ?: return false
        val dialogSearch = f.copy(
            xOffset = -f.width * 0.5, widthOffset = f.width * 1.0, heightOffset = f.height * 1.0, yOffset = -f.height * 0.5,
            name = "search_dialog"
        )
        val dialog3Dots = findFeature("dialog_3_dots", box = dialogSearch, threshold = 0.6)
        return dialog3Dots.isNotEmpty()
    }

    /** MOBILE-HUD: PC middle click at the centre (camera behind the character), then 1 s. */
    open fun centerCamera() {
        click(0.5, 0.5, downTime = 0.2, key = "middle")
        sleep(1.0)
    }

    open fun turnDirection(direction: String) {
        if (direction != "w") sendKey(direction, downTime = 0.05, afterSleep = 0.5)
        centerCamera()
    }

    fun incrDrop(dropped: Boolean) {
        if (dropped) {
            val count = ((infoGet("Echo Count") as? Number)?.toInt() ?: 0) + 1
            infoSet("Echo Count", count)
            val elapsed = maxOf((System.currentTimeMillis() - startTime) / 1000.0, 1.0)
            infoSet("Echo per Hour", pyRound(count / elapsed * 3600))
        }
    }

    // ------------------------------------------------------------------ main screen / dialogs

    open fun waitInTeamAndWorld(timeOut: Double = 10.0, raiseIfNotFound: Boolean = true, esc: Boolean = false): Boolean {
        val success = waitUntil(
            { inTeamAndWorld() }, timeOut = timeOut, raiseIfNotFound = raiseIfNotFound,
            postAction = { if (esc) back(afterSleep = 2.0) }
        ) == true
        if (success) sleep(0.5)
        return success
    }

    open fun escWorldConfirm(sendEsc: Boolean = true) {
        if (sendEsc) sendKey("esc", afterSleep = 1.0)
        clickDialogRightButton()
        waitInTeamAndWorld(timeOut = 120.0)
    }

    open fun clickDialogRightButton(): Box {
        val confirm = findOne(listOf(Labels.confirm_btn_hcenter_vcenter, Labels.confirm_btn_highlight_hcenter_vcenter))
            ?: throw CannotFindException(tr("can't find dialog right button"))
        click(confirm, afterSleep = 2.0)
        return confirm
    }

    open fun escCancel(sendEsc: Boolean = true) {
        if (sendEsc) sendKey("esc", afterSleep = 1.0)
        clickDialogLeftButton()
        waitInTeamAndWorld(timeOut = 120.0)
    }

    open fun clickDialogLeftButton(): Box {
        val cancel = findOne(listOf(Labels.cancel_button_hcenter_vcenter, Labels.cancel_button_highlight_hcenter_vcenter))
            ?: throw CannotFindException(tr("can't find dialog left button"))
        click(cancel, afterSleep = 2.0)
        return cancel
    }

    open fun ensureMain(esc: Boolean = true, timeOut: Double = 30.0) {
        infoSet("current task", "wait main esc=$esc")
        loginScreenVisible = false
        var t = timeOut
        if (!loggedIn) t = LOGIN_TIMEOUT
        // Finish each wait on an update frame so the framework never reports a timeout during an update.
        while (true) {
            updateSeen = false
            if (waitUntil({ isMain(esc = esc) || updateSeen }, timeOut = t, raiseIfNotFound = false) != true) {
                if (!loggedIn && loginScreenVisible) throw CannotFindException(tr("Timed out on the game login screen."))
                throw IllegalStateException(tr("Please start in game world and in team!"))
            }
            if (!updateSeen) break
        }
        sleep(0.5)
        infoSet("current task", "in main esc=$esc")
    }

    open fun isMain(esc: Boolean = true): Boolean {
        if (inTeamAndWorld()) {
            loggedIn = true
            if (inRealm()) escWorldConfirm()
            return true
        }
        if (waitLogin() || loginScreenVisible) return false
        if (handleMonthlyCard()) return false
        if (esc) {
            if (dismissRewardPopup()) return false
            if (leaveGarden()) return false
            if (leaveChallengeFailed()) return false
            if (executor.interaction is MobileInteraction && WWGlobals.gameStarting()) {
                // Phone: BACK on the splash / Kuro SDK login screens quits the game; wait for the login screen or HUD
                logDebug("game starting, waiting without BACK")
                sleep(1.0)
                return false
            }
            logDebug("main esc")
            back(afterSleep = 2.0)
            return false
        }
        return false
    }

    /**
     * The Exit button of the "Challenge Failed" screen, null when that screen is not shown. A team challenge (Nightmare
     * or Tacet Discord nest, Tacet Field, realm) shows it when the whole team is down: Exit / Restart, "Leaving in
     * 300s". Only Exit is ever returned.
     */
    fun challengeFailedExit(): Box? {
        if (MobileHud.hudVisible(this)) return null
        if (ocr(0.3, 0.2, 0.7, 0.4, match = CHALLENGE_FAILED_TEXT).isEmpty()) return null
        return ocr(0.25, 0.79, 0.5, 0.91, match = CHALLENGE_EXIT_TEXT).firstOrNull()
    }

    /**
     * Phone: leaves the "Challenge Failed" screen through Exit. The screen ignores BACK: a task sending BACK there gets
     * nowhere until its 300 s countdown ends.
     */
    open fun leaveChallengeFailed(): Boolean {
        val exit = challengeFailedExit() ?: return false
        logInfo(tr("Challenge failed: the team was defeated. Leaving the challenge."), notify = true)
        click(exit, afterSleep = 2.0)
        return true
    }

    /** Phone: steps out of the garden mini-game, whose pages all ignore BACK (see [GardenTask.leaveStep]). */
    open fun leaveGarden(): Boolean {
        if (executor.interaction !is MobileInteraction) return false
        val garden = this as? GardenTask ?: getTaskByClass(GardenTask::class.java)
        if (garden == null) {
            logDebug("leaveGarden: no GardenTask registered"); return false
        }
        return garden.leaveStep()
    }

    /**
     * Phone: some reward popups ("Items Obtained" with Unlock / Confirm) ignore Android BACK. Taps their Confirm
     * button (never Unlock or anything that buys); true when one was tapped.
     */
    open fun dismissRewardPopup(): Boolean {
        if (executor.interaction !is MobileInteraction) return false
        val texts = ocr(0.15, 0.12, 0.85, 0.97, threshold = 0.8, log = false)
        val title = Regex("^(?:Items Obtained|Rewards Obtained|获得物品|獲得物品|获得奖励|獲得獎勵|获得|獲得)$", RegexOption.IGNORE_CASE)
        if (texts.none { b -> b.name?.let { title.matches(it.trim()) } == true && b.y < height * 0.4 }) return false
        val confirm = texts.filter { b ->
            b.name?.let { Regex("^(?:Confirm|OK|确定|確定)$", RegexOption.IGNORE_CASE).matches(it.trim()) } == true && b.y > height * 0.75
        }
        if (confirm.size != 1) return false
        logInfo("closing a reward popup (Confirm)")
        click(confirm[0], afterSleep = 1.5)
        return true
    }

    /** Login / update / notice handling while not logged in. True once the HUD is visible. */
    open fun waitLogin(): Boolean {
        loginScreenVisible = false
        if (loggedIn) return false
        if (inTeamAndWorld()) {
            loggedIn = true
            return true
        }
        handleMonthlyCard()
        val loginClose = findOne("login_close", horizontalVariance = 0.15, verticalVariance = 0.1)
        if (loginClose != null) {
            click(loginClose, afterSleep = 1.0)
            logInfo(tr("Close the notice!"))
            return false
        }
        var texts: List<Box> = ocr(log = debug)

        if (findBoxes(texts, match = UPDATE_RESTART).isNotEmpty()) {
            loginScreenVisible = true
            val confirm = findBoxes(texts, match = UPDATE_CONFIRM)
            if (confirm.isEmpty()) return false
            logInfo(tr("Game update completed; the game will restart"))
            click(confirm)
            return false
        }
        // An error dialog can leave the download bar visible underneath.
        if (findBoxes(texts, match = UPDATE_ERROR).isNotEmpty()) {
            loginScreenVisible = true
            sleep(3.0)
            return false
        }
        val progress = findBoxes(texts, match = UPDATE_PROGRESS)
        if (progress.isNotEmpty()) {
            loginScreenVisible = true
            val now = com.okww.engine.ww.monotonic()
            if (now >= nextUpdateLog) {
                logger.info("Waiting for game update: ${progress[0].name}")
                nextUpdateLog = now + 60
            }
            updateSeen = true
            sleep(3.0)
            return false
        }

        val loginBox = boxOfScreen(0.3, 0.3, 0.7, 0.7, hcenter = true, vcenter = true)
        var login = findBoxes(texts, boundary = loginBox, match = LOGIN_TEXTS)
        if (login.isNotEmpty()) {
            loginScreenVisible = true
            if (findBoxes(texts, boundary = loginBox, match = "+86").isEmpty()) {
                // the game may be auto logging in with saved credentials, wait and confirm the login button is
                // still there before clicking (#1356)
                sleep(LOGIN_CLICK_SETTLE_TIME)
                texts = ocr(log = debug)
                login = findBoxes(texts, boundary = loginBox, match = LOGIN_TEXTS)
                loginScreenVisible = login.isNotEmpty()
                if (login.isNotEmpty() && findBoxes(texts, boundary = loginBox, match = "+86").isEmpty()) {
                    click(login, afterSleep = 1.0)
                    logInfo(tr("Click the Login button!"))
                }
            }
            return false
        }
        val agree = findBoxes(texts, boundary = loginBox, match = "同意")
        if (agree.isNotEmpty()) {
            logDebug("found agree $agree")
            if (findBoxes(texts, boundary = loginBox, match = Regex("隐私")).isNotEmpty()) {
                click(agree, afterSleep = 1.0)
                logInfo(tr("Click the Agree button!"))
            }
            return false
        }
        val start = findBoxes(texts, boundary = "bottom_right", match = listOf("开始游戏", Regex("进入游戏")))
        if (start.isNotEmpty()) {
            if (findBoxes(texts, boundary = "bottom_right", match = LOGIN_TEXTS).isEmpty()) {
                click(start)
                logInfo("Click Start Game! $start")
                return false
            }
        }
        // Phone: "Tap to land in Solaris-3" at the bottom centre (no switch-account icon next to it).
        val tapToLand = findBoxes(texts, boundary = boxOfScreen(0.3, 0.85, 0.7, 0.99), match = TAP_TO_LAND)
        if (tapToLand.isNotEmpty()) {
            loginScreenVisible = true
            click(tapToLand[0], afterSleep = 3.0)
            logInfo(tr("Click the Login button!"))
            return false
        }
        val switchLogin = findOne(Labels.switch_account, verticalVariance = 0.1, threshold = 0.7)
        if (switchLogin != null) {
            val boxes = findBoxes(texts, boundary = boxOfScreen(0.37, 0.63, 0.63, 0.99, hcenter = true, vcenter = true))
            if (boxes.isNotEmpty()) {
                loginScreenVisible = findBoxes(boxes, match = CONNECT_TEXT).isNotEmpty()
                // The side template may also match a HUD icon. Never click unrelated lower text.
                if (!loginScreenVisible) return false
                logInfo("wait_login $switchLogin $boxes")
                clickRelative(0.503, 0.926, hcenter = true, vcenter = true, afterSleep = 3.0)
                return false
            }
        }
        return false
    }

    /** English mobile client for now (PC derived it from the window title). Per-language branches are kept. */
    open val gameLang: String get() = "en_US"

    open fun claimMail(onlyIfNew: Boolean = false) {
        infoSet("current task", "claim mail")
        back(afterSleep = 1.5)
        // The new terminal added a clock in the old mail slot. The envelope has a solid white base.
        for (x in listOf(0.573, 0.64)) {
            val base = boxOfScreen(x - 0.01, 0.962, x + 0.01, 0.972)
            if (calculateColorPercentage(fWhiteColor, base) < 0.65) continue
            // Claim All remains enabled even with no attachments left.
            val badge = boxOfScreen(x + 0.011, 0.93, x + 0.02, 0.945)
            if (onlyIfNew && calculateColorPercentage(NOTIFICATION_RED, badge) < 0.12) break
            click(x, 0.958, afterSleep = 1.2)
            // The adjacent button deletes read mail. Require the exact label and a lit button.
            val buttons = ocr(
                0.03, 0.87, 0.21, 0.96, log = false, match = Regex(
                    "^(全部[领領]取|一[键鍵][领領]取|Claim\\s*All|Collect\\s*All|一括受取|すべて受け取る|" +
                        "모두\\s*받기|Reclamar todo)$", RegexOption.IGNORE_CASE
                )
            )
            if (buttons.size == 1 && calculateColorPercentage(fWhiteColor, boxOfScreen(0.07, 0.91, 0.086, 0.925)) > 0.6) {
                click(buttons[0], afterSleep = 1.5)
            }
            break
        }
        ensureMain(timeOut = 20.0)
    }

    /** PC B (Backpack): Terminal -> second page -> Backpack tile (found by its caption when possible). */
    open fun openBackpack() {
        val mi = executor.interaction as? MobileInteraction ?: return
        if (!MobileHud.hudVisible(this)) {
            mi.back(); sleep(1.0)
        }
        executor.resetScene()
        mi.tapHudPoint(mi.hud.terminal)
        sleep(1.5)
        mi.tapHudPoint(mi.hud.terminalNextPage)
        sleep(1.2)
        val caption = ocr(0.35, 0.15, 0.95, 0.4, match = Regex("^(Backpack|Inventory|背包)$", RegexOption.IGNORE_CASE))
        if (caption.isNotEmpty()) {
            val c = caption[0]
            // the icon is above its caption; the tile reacts on both
            tapFrame(c.x + c.width / 2.0, c.y - c.height * 1.5)
        } else mi.tapHudPoint(mi.hud.terminalBackpack)
    }

    /** PC alt + click on the terminal icon (top right); on mobile the terminal icon is tapped directly. */
    open fun openEscMenu() {
        val mi = executor.interaction as? MobileInteraction
        executor.resetScene()
        if (mi != null) mi.tapHudPoint(mi.hud.terminal) else clickRelative(0.95, 0.04)
        sleep(0.5)
    }

    open fun openBossBook(name: String, afterSleep: Double = 2.0) {
        logInfo("open_boss_book $name")
        val x = 0.24
        sleep(0.4)
        val y = when (name) {
            "ningsu" -> 0.4
            "moni" -> 0.3
            "qiangdi" -> 0.49
            "wuyin" -> 0.73
            "zhange" -> 0.61
            "canxiang" -> 0.83
            "mengyan" -> {
                if (executor.interaction is MobileInteraction) {
                    // Phone: the tab column scrolls only by dragging; Nightmare Purification is its last tab.
                    val cx = (width * 0.21).toInt()
                    swipe(cx, (height * 0.8).toInt(), cx, (height * 0.3).toInt(), duration = 0.3, afterSleep = 1.0)
                    val tab = ocr(0.05, 0.6, 0.33, 0.95, match = NIGHTMARE_TAB, log = false)
                    if (tab.isNotEmpty()) {
                        click(tab[0], afterSleep = afterSleep)
                        return
                    }
                    0.82
                } else {
                    clickRelative(0.356, 0.882, afterSleep = afterSleep)
                    0.86
                }
            }
            else -> throw IllegalArgumentException("unknown_lang $name")
        }
        clickRelative(x, y, afterSleep = afterSleep, name = name)
    }

    /**
     * MOBILE-HUD: opens the guidebook from the open world. PC: the Guidebook key, then (if the HUD is still
     * visible) alt + click on the top-bar guidebook icon.
     */
    open fun sendGuidebookKey() {
        val bookKey = keyConfig["Guidebook Key"] ?: keyConfig["索拉指南"] ?: "f2"
        logInfo("click $bookKey to open the book")
        if (inTeamAndWorld()) {
            sendKey(bookKey, afterSleep = 4.0)
            logInfo("send $bookKey key to open")
        }
        if (inTeamAndWorld()) {
            logInfo(tr("send f2 key mouse key to open the book"))
            sendKey(bookKey, afterSleep = 4.0) // the guidebook icon of the top bar
        }
    }

    open fun openF2Book(feature: String = "gray_book_all_monsters", selectTab: Boolean = true): Box {
        if (this is BaseCombatTask) resetToFalse("opening book")
        ensureMain()
        sendGuidebookKey()
        val grayBookBoss = waitBook(feature)
        if (grayBookBoss == null) {
            logError(tr("can't find gray_book_boss, make sure f2 is the hotkey for book"), notify = true)
            throw IllegalStateException(tr("can't find gray_book_boss, make sure f2 is the hotkey for book"))
        }
        sleep(2.0)
        if (selectTab) clickBox(grayBookBoss, afterSleep = 1.5)
        return grayBookBoss
    }

    open fun clickTravalButton(): Boolean? {
        for (featureName in listOf("fast_travel_custom", "gray_teleport", "remove_custom")) {
            if (findOne(featureName, threshold = 0.7) != null) {
                sleep(0.5)
                val feature = findOne(featureName, threshold = 0.7) ?: continue
                click(feature, afterSleep = 1.0)
                if (feature.name == "fast_travel_custom") {
                    val confirm = waitFeature(
                        listOf("confirm_btn_hcenter_vcenter", "confirm_btn_highlight_hcenter_vcenter"),
                        raiseIfNotFound = false, threshold = 0.6, timeOut = 2.0
                    )
                    if (confirm != null) {
                        click(0.49, 0.55, afterSleep = 0.5) // "do not remind again"
                        click(confirm, afterSleep = 0.5)
                        clickConfirm()
                    }
                }
                if (feature.name != "remove_custom") waitClickSkipDialogConfirm()
                return true
            }
        }
        return null
    }

    open fun clickConfirm(timeout: Double = 1.0): Boolean = waitClickFeature(
        listOf("confirm_btn_hcenter_vcenter", "confirm_btn_highlight_hcenter_vcenter"),
        relativeX = -1.0, raiseIfNotFound = false, threshold = 0.6, timeOut = timeout
    )

    open fun clickSkipDialogConfirm(): Boolean {
        val skipDialogConfirm = findOne(
            listOf("confirm_btn_hcenter_vcenter", "confirm_btn_highlight_hcenter_vcenter"),
            horizontalVariance = 0.1, verticalVariance = 0.1,
        ) ?: return false
        var skipDialogCheck = findOne("skip_dialog_check", horizontalVariance = 0.1, verticalVariance = 0.1)
        if (skipDialogCheck == null) {
            val checkFeature = getFeatureByName("skip_dialog_check")
            if (checkFeature != null) {
                val wide = org.opencv.core.Mat()
                Imgproc.resize(checkFeature.mat, wide, Size(0.0, 0.0), WIDE_MODE_UI_SCALE, WIDE_MODE_UI_SCALE, Imgproc.INTER_AREA)
                skipDialogCheck = findOne("skip_dialog_check", box = boxOfScreen(0.35, 0.45, 0.55, 0.65), template = wide)
            }
        }
        if (skipDialogCheck == null) return false
        logger.info("confirm dialog exists, click confirm")
        sleep(0.5)
        click(skipDialogCheck)
        sleep(0.5)
        click(skipDialogConfirm)
        sleep(0.2)
        return true
    }

    fun waitClickSkipDialogConfirm(timeOut: Double = 3.0): Boolean =
        waitUntil({ clickSkipDialogConfirm() }, timeOut = timeOut, raiseIfNotFound = false) == true

    open fun clickTeamChallenge() {
        waitClickFeature("team_start_challenge", raiseIfNotFound = true, clickAfterDelay = 0.5, afterSleep = 1.0)
        waitClickSkipDialogConfirm()
    }

    fun waitClickTravel() {
        waitUntil({ clickTravalButton() }, raiseIfNotFound = true, timeOut = 10.0)
    }

    open fun waitBook(feature: String = "gray_book_all_monsters", timeOut: Double = 3.0): Box? {
        val grayBookBoss = waitUntil({ findOne(feature, box = "box_gray_book", threshold = 0.3) }, timeOut = timeOut, settleTime = 1.0)
        logger.info("found gray_book_boss $grayBookBoss")
        return grayBookBoss
    }

    open fun checkMain(): Boolean {
        if (!inTeam().inTeam) {
            // Python click_relative(0, 0)
            clickRelative(0.0, 0.0)
            sendKey("esc")
            sleep(1.0)
            if (!inTeam().inTeam) throw IllegalStateException(tr("must be in game world and in teams"))
        }
        return true
    }

    open fun jump(afterSleep: Double = 0.01) {
        sendKey(keyConfig["Jump Key"] ?: WWKeys.JUMP, afterSleep = afterSleep)
    }

    // ------------------------------------------------------------------ minimap navigation (MOBILE-HUD)

    fun getAngleBetween(myAngle: Double, angle: Double): Double {
        var toTurn = if (myAngle > angle) angle - myAngle else -(myAngle - angle)
        if (toTurn > 180) toTurn -= 360 else if (toTurn < -180) toTurn += 360
        return toTurn
    }

    open fun getMyAngle(): Double = rotateArrowAndFind().first.toDouble()

    /**
     * MOBILE-HUD: player arrow on the PC minimap (`arrow` template inside its own box), brute-forced over 360
     * rotations. Returns (angle, best match).
     */
    open fun rotateArrowAndFind(): Pair<Int, Box?> {
        val arrowTemplate = getFeatureByName("arrow") ?: return 0 to null
        val originalMat = arrowTemplate.mat
        var maxConf = 0.0
        var maxAngle = 0
        var maxTarget: Box? = null
        val h = originalMat.rows()
        val w = originalMat.cols()
        val center = org.opencv.core.Point((w / 2).toDouble(), (h / 2).toDouble())
        val targetBox = getBoxByName("arrow")
        for (angle in 0 until 360) {
            val rotation = Imgproc.getRotationMatrix2D(center, -angle.toDouble(), 1.0)
            val template = org.opencv.core.Mat()
            Imgproc.warpAffine(originalMat, template, rotation, Size(w.toDouble(), h.toDouble()))
            val target = findOne(box = targetBox, template = template, threshold = 0.01)
            if (target != null && target.confidence > maxConf) {
                maxConf = target.confidence
                maxAngle = angle
                maxTarget = target
            }
            template.release(); rotation.release()
        }
        return maxAngle to maxTarget
    }

    /** MOBILE-HUD: angle to turn towards [feature] on the PC minimap (`box_minimap`). */
    open fun getMiniMapTurnAngle(feature: String, threshold: Double = 0.72, xOffset: Double = 0.0, yOffset: Double = 0.0): Double? {
        val box = getBoxByName("box_minimap")
        val target = findOne(feature, box = box, threshold = threshold)
        if (target == null) {
            logInfo("Can not find $feature on minimap")
            return null
        } else logDebug("found $box on minimap")
        target.x = pyRound(target.x + target.width * xOffset)
        target.y = pyRound(target.y + target.height * yOffset)
        val directionAngle = calculateAngleClockwise(box, target)
        val myAngle = getMyAngle()
        val toTurn = getAngleBetween(myAngle, directionAngle)
        logInfo("angle: $myAngle, to_turn: $toTurn")
        return toTurn
    }

    /** Releases keys and mouse to stop character movement. */
    fun stopMovement(currentDirection: String?) {
        if (currentDirection != null) {
            mouseUp(key = "right")
            sendKeyUp(currentDirection)
        }
    }

    /** Python _navigate_based_on_angle: returns (new_direction, new_adjust, should_continue). */
    open fun navigateBasedOnAngle(angle: Double, currentDirection0: String?, currentAdjust0: String?): NavigationStep {
        var currentDirection = currentDirection0
        var currentAdjust = currentAdjust0
        // 1. minor adjustments if already moving forward
        if (currentDirection == "w") {
            val minorAdjust = when {
                angle in 10.0..80.0 -> "d"
                angle in -80.0..-10.0 -> "a"
                else -> null
            }
            if (minorAdjust != null) {
                sendKeyDown(minorAdjust)
                sleep(0.1)
                middleClick(downTime = 0.1)
                sendKeyUp(minorAdjust)
                sleep(0.01)
                return NavigationStep(currentDirection, currentAdjust, true)
            }
        }
        // 2. clean up previous adjustments
        if (currentAdjust != null) {
            sendKeyUp(currentAdjust)
            currentAdjust = null
        }
        // 3. major direction
        val newDirection = when {
            angle >= -45 && angle <= 45 -> "w"
            angle > 45 && angle <= 135 -> "d"
            angle > -135 && angle <= -45 -> "a"
            else -> "s"
        }
        // 4. change direction if needed
        if (currentDirection != newDirection) {
            logInfo("changed direction $angle $currentDirection -> $newDirection")
            if (currentDirection != null) {
                mouseUp(key = "right")
                sendKeyUp(currentDirection)
                waitUntil({ inCombat() }, timeOut = 0.2)
            }
            turnDirection(newDirection)
            sendKeyDown("w")
            waitUntil({ inCombat() }, timeOut = 0.2)
            mouseDown(key = "right")
            currentDirection = "w" // after turning we always move forward
            waitUntil({ inCombat() }, timeOut = 1.0)
        }
        return NavigationStep(currentDirection, currentAdjust, false)
    }

    /** MOBILE-HUD: floating treasure / objective marker (`treasure_icon`). */
    open fun findTreasureIcon(): Box? = findOne(
        "treasure_icon", box = boxOfScreen(0.03, 0.1, 0.97, 0.81, hcenter = true, vcenter = true),
        threshold = 0.8, targetHeight = 720
    )

    /** Logger access for the extension-function helpers (BaseTask.logger is protected). */
    fun logInfoQuiet(msg: String) = logger.info(msg)
}
