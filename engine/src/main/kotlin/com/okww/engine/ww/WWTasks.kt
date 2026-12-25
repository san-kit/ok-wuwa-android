package com.okww.engine.ww

import com.okww.engine.ww.task.refillUsesCrystals
import com.okww.engine.app.EngineCore
import com.okww.engine.task.BaseTask
import com.okww.engine.ww.hud.MobileHud
import com.okww.engine.ww.hud.MobileCombatHud
import kotlinx.serialization.json.JsonObject

/** Task registry of the WW port (UI order). */
object WWTasks {
    fun create(): Pair<List<BaseTask>, List<BaseTask>> {
        // Same order as ok-ww config.py (CultivationTask, MultiAccount*, EnhanceEcho and ChangeEcho are not ported).
        val onetime = listOfNotNull<BaseTask>(
            com.okww.engine.ww.task.DailyTask(),
            // Listed only until the hard-coded codes expire.
            if (com.okww.engine.ww.task.codesActive()) com.okww.engine.ww.task.RedeemCodeTask() else null,
            com.okww.engine.ww.task.FarmEchoTask(),
            com.okww.engine.ww.task.NightmareNestTask(),
            com.okww.engine.ww.task.TacetTask(),
            com.okww.engine.ww.task.ForgeryTask(),
            com.okww.engine.ww.task.SimulationTask(),
            com.okww.engine.ww.task.MergeEchoTask(),
            com.okww.engine.ww.task.GardenTask(),
            DiagnosisTask(),
        )
        // Same order as ok-ww config.py (MouseResetTask is PC-only).
        val trigger = listOf<BaseTask>(
            com.okww.engine.ww.task.AutoCombatTask(),
            com.okww.engine.ww.task.AutoPickTask(),
            com.okww.engine.ww.task.AutoLoginTask(),
            com.okww.engine.ww.task.AutoDialogTask(),
            com.okww.engine.ww.task.FastTravelTask(),
        )
        // Dev engine only (tools/dev_engine.sh passes -Dokww.dev=true): single-step checks of shared flows.
        val dev = if (System.getProperty("okww.dev") == "true") listOf<BaseTask>(DevHealTask(), DevRedeemTask(), DevMergeTask())
        else emptyList()
        return (onetime + dev) to trigger
    }

    /** Dev: runs the death recovery (guidebook search "Crownless" -> Detect -> nearest waypoint). */
    class DevHealTask : com.okww.engine.ww.combat.BaseCombatTask(), com.okww.engine.ww.task.WWOneTimeTask {
        override val name = "dev: revive heal"
        override fun run(): Any? {
            reviveAtTowerAndHeal()
            return null
        }
    }

    /** Dev: the redeem flow with the expired hard-coded codes (each should come back with the game's error line). */
    class DevRedeemTask : com.okww.engine.ww.task.RedeemCodeTask() {
        override val name = "dev: redeem expired codes"
        override fun run(): Any? {
            startOneTimeTask()
            ensureMain(timeOut = 180.0)
            redeemAll(claimMail = false, force = true)
            return null
        }
    }

    /**
     * Dev: Merge Discarded Echoes without the 1000-echo dialog. Config "Merge" false (default) is a dry run that stops
     * with the first full batch selected; true merges like the task.
     */
    class DevMergeTask : com.okww.engine.ww.task.MergeEchoTask(), com.okww.engine.ww.task.WWOneTimeTask {
        override val name = "dev: merge echoes (no 1000 dialog)"
        init {
            defaultConfig["Merge"] = false
            defaultConfig["Max Batches"] = 1
        }
        override val requireDiscardDialog: Boolean get() = false
        override val dryRun: Boolean get() = !config.getBool("Merge")
        override val maxBatches: Int get() = config.getInt("Max Batches")
    }

    /** A task used only to evaluate debug probes on a fresh frame from the IPC thread. */
    private class ProbeTask : BaseTask() {
        override fun run(): Any? = null
    }

    private var probe: ProbeTask? = null

    /** Probe for menu helpers that are BaseWWTask extensions. */
    private class WWProbeTask : com.okww.engine.ww.task.BaseWWTask() {
        override val name = "probe"
        override fun run(): Any? = null
    }

    private var wwProbe: WWProbeTask? = null

    fun debugProbe(engine: EngineCore, name: String, args: JsonObject): Any? {
        val t = probe ?: ProbeTask().also { it.attachForProbe(engine.probeExecutor); probe = it }
        com.okww.engine.ww.hud.MobileActionIcon.attachDir(java.io.File(engine.dataDir, "action_icons"))
        t.executor.nextFrame()
        return when (name) {
            "frameSize" -> mapOf("w" to engine.executor.frameWidth, "h" to engine.executor.frameHeight)
            "type" -> {
                val text = (args["text"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
                t.executor.interaction.inputText(text)
                if ((args["enter"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true") t.executor.interaction.sendKey("enter")
                mapOf("typed" to text.length)
            }
            "refill" -> {
                val w = wwProbe ?: WWProbeTask().also { it.attachForProbe(engine.probeExecutor); wwProbe = it }
                val gem = w.findOne("gem_add_stamina", horizontalVariance = 0.4, verticalVariance = 0.05)
                w.executor.nextFrame()
                mapOf("gem" to gem?.toString(), "crystals" to w.refillUsesCrystals("probe"))
            }
            "hud" -> {
                val chars = listOf(0, 1).map { slot ->
                    val box = MobileHud.portraitBox(t, slot)
                    val names = t.executor.featureSet.allNames().filter { it.startsWith("char_") && !Regex("^char_\\d_.*").matches(it) }
                    val best = t.findBestMatchInBox(box, names, 0.5)
                    mapOf("box" to box.toString(), "char" to best?.name, "conf" to best?.confidence)
                }
                mapOf(
                    "visible" to MobileHud.hudVisible(t),
                    "jump" to MobileHud.findGlyph(t, "mhud_jump", 0.3)?.confidence,
                    "dodge" to MobileHud.findGlyph(t, "mhud_dodge", 0.3)?.confidence,
                    "terminal" to MobileHud.findGlyph(t, "mhud_terminal", 0.3)?.confidence,
                    "portraits" to chars,
                )
            }
            "fight" -> {
                val c = combatProbe ?: ProbeCombatTask().also { it.attachForProbe(engine.probeExecutor); combatProbe = it }
                if (args["reset"]?.toString() == "true") {
                    c.scene.team.reset(); c.chars = mutableListOf(null, null, null)
                }
                val team = c.inTeam()
                if (team.inTeam && (c.chars.all { it == null } || args["load"]?.toString() == "true")) c.loadChars()
                val cur = c.getCurrentChar()
                val (hasName, noName) = c.getTargetNames()
                val tb = c.getBoxByName(hasName).scale(1.1)
                val out = linkedMapOf<String, Any?>(
                    "team" to "$team ${c.scene.team.members} v${c.scene.team.version}",
                    "chars" to c.chars.map { ch -> ch?.let { "${it.index}:${it.javaClass.simpleName}:${it.charName}${if (it.isCurrentChar) "*" else ""}" } },
                    "has_target" to c.findOne(hasName, box = tb, threshold = 0.3)?.confidence,
                    "no_target" to c.findOne(noName, box = tb, threshold = 0.3)?.confidence,
                    "health" to c.hasHealthBar(),
                    "realm" to c.inRealm(), "world" to c.inWorld(),
                    "interact" to c.findInteractIcon()?.toString(),
                )
                if (cur != null) {
                    out["available"] = listOf("resonance", "echo", "liberation").associateWith { c.available(it) }
                    out["white"] = mapOf("resonance" to cur.currentResonance(), "echo" to cur.currentEcho(), "liberation" to cur.currentLiberation())
                    c.refreshCd(); out["cds"] = c.cds[cur.index]
                    out["con"] = c.getCurrentCon(); out["ring"] = cur.ringIndex
                    out["forteFull"] = cur.isForteFull()
                    c.updateLibPortraitIcon()
                    out["libReady"] = c.chars.map { it?._liberationAvailable }
                }
                out
            }
            "team" -> {
                val c = combatProbe ?: ProbeCombatTask().also { it.attachForProbe(engine.probeExecutor); combatProbe = it }
                val t0 = System.nanoTime()
                val st = c.inTeam()
                val vis = c.scene.team.visible(c).map { it?.let { s -> "${s.name}:${"%.2f".format(s.confidence)}" } }
                mapOf(
                    "st" to "${st.inTeam}/${st.current}/${st.count}", "members" to c.scene.team.members.toString(),
                    "visible" to vis, "hud" to MobileHud.hudVisible(c),
                    "ms" to (System.nanoTime() - t0) / 1_000_000,
                )
            }
            "action" -> {
                val c = combatProbe ?: ProbeCombatTask().also { it.attachForProbe(engine.probeExecutor); combatProbe = it }
                val st = c.inTeam()
                val name = c.scene.team.members.getOrNull(st.current)?.name
                mapOf(
                    "current" to name, "idle" to com.okww.engine.ww.hud.MobileActionIcon.hasIdle(name),
                    "sim" to com.okww.engine.ww.hud.MobileActionIcon.similarity(c, name),
                    "changed" to com.okww.engine.ww.hud.MobileActionIcon.changed(c, name),
                    "others" to c.scene.team.members.mapNotNull { it.name }.associateWith { com.okww.engine.ww.hud.MobileActionIcon.similarity(c, it) },
                    "target" to c.hasTarget(),
                )
            }
            "act" -> {
                val c = combatProbe ?: ProbeCombatTask().also { it.attachForProbe(engine.probeExecutor); combatProbe = it }
                c.inTeam()
                val key = args["key"]?.toString()?.trim('"') ?: "f"
                mapOf("sent" to c.sendKey(key), "team" to c.scene.team.members.toString())
            }
            "combat" -> mapOf(
                "white" to MobileCombatHud.skillButtons.associate { it.name to MobileCombatHud.whiteRatio(t, it) },
                "cds" to MobileCombatHud.readCooldowns(t),
                "hpBars" to MobileCombatHud.enemyHealthBars(t, true).map { it.toString() },
                "boss" to MobileCombatHud.bossHealthBar(t)?.toString(),
                "interact" to MobileCombatHud.findInteract(t, 0.5)?.let { "$it" },
                "realm" to MobileCombatHud.inRealmIcon(t),
                "team" to team.update(t).toString() + " " + team.members.toString(),
            )
            else -> throw IllegalArgumentException("unknown probe $name")
        }
    }

    private val team = com.okww.engine.ww.hud.MobileTeam()

    private class ProbeCombatTask : com.okww.engine.ww.combat.BaseCombatTask() {
        override fun run(): Any? = null
    }

    private var combatProbe: ProbeCombatTask? = null
}

/** Shows what the engine sees: capture size, OCR of the screen, HUD state. */
class DiagnosisTask : BaseTask() {
    override val name = "Diagnosis"
    override val description = "Checks capture, OCR and touch mapping, and logs what the engine detects."
    override val groupName = "Tools"
    override val icon: String? = "diagnosis"

    override fun run(): Any? {
        val f = frame ?: throw IllegalStateException("No frame captured")
        logInfo("capture ${f.cols()}x${f.rows()}")
        val texts = ocr(0.0, 0.0, 1.0, 1.0)
        infoSet("OCR lines", texts.size)
        logInfo("OCR: " + texts.take(12).joinToString(" | ") { it.name ?: "" })
        return null
    }
}
