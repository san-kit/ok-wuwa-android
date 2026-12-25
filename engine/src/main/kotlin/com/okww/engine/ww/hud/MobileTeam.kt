package com.okww.engine.ww.hud

import com.okww.engine.core.Box
import com.okww.engine.core.Log
import com.okww.engine.task.BaseTask
import com.okww.engine.ww.chars.CharFactory

/**
 * Tracks the party on the mobile HUD. The phone shows only the two OFF-field members (in team-slot order) at the
 * right edge; the member on the field has no portrait. Members are identified by their portrait (the PC character
 * templates match the phone portraits at 1.25x).
 *
 * Slots are the tracker's own (stable for a team; they are the indices of `BaseCombatTask.chars`). The real team
 * order does not matter: switching taps the portrait of the wanted member.
 */
class MobileTeam {
    class Member(var name: String?, var confidence: Double) {
        override fun toString() = name ?: "unknown"
    }

    val members = ArrayList<Member>()

    /** Tracker slot of the member on the field (-1 unknown). */
    var current = -1
        private set

    /** Incremented whenever a member's identity changes (callers rebuild their character objects). */
    var version = 0
        private set

    /** A portrait identified in box top (0) / bottom (1). */
    data class Seen(val box: Box, val name: String, val confidence: Double)

    private val lastFullScan = LongArray(2)
    /** Result of the last full scan per box, held until the next one while a member is unknown. */
    private val lastScanSeen = arrayOfNulls<Box>(2)

    /**
     * Per box: a small grey thumbnail of the portrait last matched and the answer for it. The portraits rarely change
     * between frames, and matching them on every trigger pass was the engine's main cost while idle in the world.
     */
    private val thumbs = arrayOfNulls<org.opencv.core.Mat>(2)
    private val thumbAnswer = arrayOfNulls<Box>(2)
    private val thumbAt = LongArray(2)
    private var thumbKnown: List<String> = emptyList()

    private fun forgetThumbs() {
        for (i in thumbs.indices) { thumbs[i]?.release(); thumbs[i] = null; thumbAnswer[i] = null; thumbAt[i] = 0L }
    }

    private fun thumb(t: BaseTask, box: Box): org.opencv.core.Mat? {
        val f = t.frame ?: return null
        val x1 = maxOf(box.x, 0); val y1 = maxOf(box.y, 0)
        val x2 = minOf(box.x + box.width, f.cols()); val y2 = minOf(box.y + box.height, f.rows())
        if (x2 <= x1 || y2 <= y1) return null
        val crop = f.submat(org.opencv.core.Rect(x1, y1, x2 - x1, y2 - y1))
        val gray = org.opencv.core.Mat()
        val small = org.opencv.core.Mat()
        try {
            if (crop.channels() == 1) crop.copyTo(gray) else org.opencv.imgproc.Imgproc.cvtColor(crop, gray, org.opencv.imgproc.Imgproc.COLOR_BGR2GRAY)
            org.opencv.imgproc.Imgproc.resize(gray, small, org.opencv.core.Size(THUMB_SIZE, THUMB_SIZE), 0.0, 0.0, org.opencv.imgproc.Imgproc.INTER_AREA)
            return small
        } finally {
            gray.release(); crop.release()
        }
    }

    private fun sameThumb(a: org.opencv.core.Mat, b: org.opencv.core.Mat): Boolean {
        val d = org.opencv.core.Mat()
        try {
            org.opencv.core.Core.absdiff(a, b, d)
            return org.opencv.core.Core.mean(d).`val`[0] < THUMB_SAME
        } finally {
            d.release()
        }
    }

    fun reset() {
        members.clear(); current = -1; version++; pendingSwitch = -1; placeholderSince = 0L
        lastFullScan.fill(0L); lastScanSeen.fill(null); forgetThumbs()
        revalidate = false; bothStrangers = 0; hudHiddenSince = 0L; seenAt.clear()
    }

    /** Clock of the miss and last-seen bookkeeping (internal for tests). */
    internal var clock: () -> Long = { System.currentTimeMillis() }

    /** When each member's portrait was last recognised (name -> ms). */
    private val seenAt = HashMap<String, Long>()

    /** When the placeholder for the unidentified member on the field was created. */
    private var placeholderSince = 0L

    /** HUD hidden since (ms, 0 = visible); after [REVALIDATE_AFTER_MS] the team is re-identified. */
    private var hudHiddenSince = 0L
    private var lastUpdate = 0L
    /** Set after the HUD was hidden or unwatched for a while: the team may have changed (internal for tests). */
    internal var revalidate = false
    /** When the HUD was last seen before the gap that set [revalidate] (internal for tests). */
    internal var gapStart = 0L
    private var lastVisibleAt = 0L
    private var bothStrangers = 0

    /** Member whose portrait was just tapped (the portrait vanishes ~0.3 s later, the swapped one shows ~1.2 s). */
    private var pendingSwitch = -1
    private var pendingSince = 0L

    /** True while a tap on member [slot]'s portrait is still being processed by the game (do not tap again). */
    fun switchInFlight(slot: Int): Boolean =
        pendingSwitch == slot && System.currentTimeMillis() - pendingSince < RETAP_MS

    /** Called when the portrait of member [slot] is tapped. */
    fun expectSwitch(slot: Int) {
        pendingSwitch = slot
        pendingSince = System.currentTimeMillis()
        // the portraits change: scan again right away instead of holding the last answer
        lastFullScan.fill(0L); lastScanSeen.fill(null); forgetThumbs()
    }

    private fun allPortraitNames(t: BaseTask): List<String> {
        val all = t.executor.featureSet.allNames()
        return CharFactory.charNames.filter { it in all }
    }

    /** Identified portraits visible right now (top, bottom), memoised per frame. */
    fun visible(t: BaseTask): List<Seen?> = t.executor.scene.cached("mteam.visible") {
        if (t.frame == null) return@cached listOf<Seen?>(null, null)
        val known = members.mapNotNull { it.name }
        val needScan = members.size < 3 || members.any { it.name == null }
        val now = System.currentTimeMillis()
        if (known != thumbKnown) {
            forgetThumbs(); thumbKnown = known
        }
        (0..1).map { slot ->
            val box = MobileHud.portraitBox(t, slot)
            // the same portrait as last time (within THUMB_REUSE_MS): the same answer
            val th = thumb(t, box)
            val prev = thumbs[slot]
            if (th != null && prev != null && now - thumbAt[slot] < THUMB_REUSE_MS && sameThumb(th, prev)) {
                th.release()
                return@map thumbAnswer[slot]?.let { Seen(it, it.name!!, it.confidence) }
            }
            var best = if (known.isNotEmpty()) t.findBestMatchInBox(box, known, KNOWN_THRESHOLD) else null
            // A full scan matches every portrait template (~70) and is the tracker's main cost. While a member is
            // unknown it ran on every frame for a portrait that matched nothing; now every UNKNOWN_SCAN_MS, holding
            // its answer in between (new names must be seen on consecutive updates).
            if (best != null) lastScanSeen[slot] = null // a known member shows: a held answer is stale
            else {
                val interval = if (needScan) UNKNOWN_SCAN_MS else FULL_SCAN_INTERVAL_MS
                if (now - lastFullScan[slot] > interval) {
                    lastFullScan[slot] = now
                    best = t.findBestMatchInBox(box, allPortraitNames(t), NAME_THRESHOLD)
                    lastScanSeen[slot] = best
                } else if (needScan) best = lastScanSeen[slot]
            }
            // (A downed member's greyscale portrait still matches in colour, ~0.86. Matching without colour gains little
            // and confuses portraits: Cartethyia's scores 0.85 as Rover's.)
            thumbs[slot]?.release()
            thumbs[slot] = th; thumbAnswer[slot] = best; thumbAt[slot] = now
            best?.let { Seen(it, it.name!!, it.confidence) }
        }
    }

    /**
     * Updates the tracker from the current frame. Returns (hudVisible, currentSlot, teamSize) like ok-ww's in_team().
     */
    fun update(t: BaseTask): Triple<Boolean, Int, Int> {
        val now = System.currentTimeMillis()
        // Not watched for a while (no task looked at the HUD): the team may have changed in between.
        if (lastUpdate > 0 && now - lastUpdate > REVALIDATE_AFTER_MS) startGap()
        lastUpdate = now
        if (!MobileHud.hudVisible(t)) {
            if (hudHiddenSince == 0L) hudHiddenSince = now
            else if (now - hudHiddenSince > REVALIDATE_AFTER_MS) startGap()
            return Triple(false, -1, members.size.coerceAtLeast(1))
        }
        hudHiddenSince = 0L
        lastVisibleAt = now
        val seen = visible(t).filterNotNull()
        if (seen.isEmpty()) {
            // portraits hidden (single member, or covered): keep the last known state
            return Triple(true, current, members.size.coerceAtLeast(1))
        }
        // Teams only change through menus: after the HUD was hidden, or when both portraits are strangers at once
        // (a switch changes one portrait only), take the visible portraits as the team right away.
        val strangersNow = seen.filter { s -> members.none { it.name == s.name } }
        // One new portrait next to a known member while one member is still unknown: that member's portrait showed
        // (after a switch), the team is the same. Without this a pause or a cut-scene longer than
        // REVALIDATE_AFTER_MS turned the first switch afterwards into a "team change".
        val fillsPlaceholder = strangersNow.size == 1 && members.size == 3 && members.count { it.name == null } == 1
        // But a new team that kept one member shows the same pair after the menus (the kept member next to a new
        // portrait): it was read as the old team with its unknown member found, and a fight ran a departed member's
        // moves on a new character. The unknown member's portrait only shows once the engine switched away from it:
        // the same team only after a switch just before the gap (a cut-scene right after the tap) or since.
        val sameTeam = fillsPlaceholder && pendingSince >= gapStart - SWAP_ANIMATION_MS
        if (seen.size == 2 && (revalidate || (strangersNow.size == 2 && members.size >= 2))) {
            if (strangersNow.isNotEmpty() && !sameTeam) {
                if (strangersNow.size == 2 && !revalidate) {
                    bothStrangers++
                    if (bothStrangers < 2) return Triple(true, -1, maxOf(members.size, 3))
                }
                Log.i(TAG, "team changed: ${seen.map { it.name }} (was $members)")
                members.clear()
                for (x in seen) members += Member(x.name, x.confidence)
                // The member on the field stays unknown until its portrait shows after a switch. (Its attack button
                // shows the weapon glyph, not the character: Shorekeeper's and Phrolova's rectifier glyphs score 0.95
                // against each other, so a learned glyph named the wrong member.)
                version++
                strangers.clear()
                pendingSwitch = -1
                placeholderSince = 0L
            }
            revalidate = false
            bothStrangers = 0
        } else if (strangersNow.size < 2) bothStrangers = 0
        // a portrait that is not a known member: fill the placeholder, or the team changed
        countStrangers(seen)
        for (s in seen) {
            if (members.any { it.name == s.name }) continue
            // a new identity: portraits animate after a switch and can match the wrong template, so wait until the
            // same name is seen on consecutive updates (or with a very high score)
            if (!stableStranger(s, fillsPlaceholder)) continue
            val placeholder = members.indexOfFirst { it.name == null }
            // The placeholder stands for the member that was on the field when the tracker started; its portrait can
            // only show after a switch. A portrait recognised late (fade-in, effects) before any switch is another
            // member.
            val switchedSincePlaceholder = pendingSince > placeholderSince
            if (placeholder >= 0 && (switchedSincePlaceholder || members.size >= 3)) {
                members[placeholder] = Member(s.name, s.confidence)
                version++
                Log.i(TAG, "identified slot $placeholder = ${s.name}")
            } else if (members.size < 3) {
                members += Member(s.name, s.confidence)
                version++
                Log.i(TAG, "added slot ${members.size - 1} = ${s.name}")
            } else {
                Log.i(TAG, "team changed: ${s.name} not in $members")
                members.clear()
                for (x in seen) members += Member(x.name, x.confidence)
                version++
                strangers.clear()
                break
            }
        }
        // visible members; a portrait not identified yet stands for the unidentified member (when there is one)
        val visibleIdx = HashSet<Int>()
        var unstable = 0
        for (x in seen) {
            val i = members.indexOfFirst { it.name == x.name }
            if (i >= 0) {
                visibleIdx += i
                seenAt[x.name] = clock()
            } else {
                unstable++
                val placeholder = members.indexOfFirst { it.name == null }
                if (placeholder >= 0) visibleIdx += placeholder
            }
        }
        val notVisible = members.indices.filter { it !in visibleIdx }
        val previous = current
        val pending = pendingSwitch.takeIf { it >= 0 && System.currentTimeMillis() - pendingSince < PENDING_SWITCH_MS }
        current = when {
            notVisible.size == 1 -> notVisible[0].also { if (it == pendingSwitch) pendingSwitch = -1 }
            // the tapped portrait is gone while the swapped-in portrait is still animating: the switch happened
            pending != null && pending in notVisible && pending in members.indices -> pending
            notVisible.isEmpty() && members.size < 3 && unstable == 0 -> {
                members += Member(null, 0.0); version++; placeholderSince = System.currentTimeMillis(); members.size - 1
            }
            // one portrait not recognised this frame (effects, damage numbers): keep the last answer if consistent
            previous in notVisible -> previous
            else -> -1
        }
        return Triple(true, current, maxOf(members.size, seen.size + 1))
    }

    private fun startGap() {
        if (!revalidate) gapStart = lastVisibleAt
        revalidate = true
    }

    /** Unknown names seen on consecutive updates: name -> (updates, first seen ms). */
    private val strangers = HashMap<String, Pair<Int, Long>>()

    /** Counts the strangers of this update (names not seen now are forgotten: they must be consecutive). */
    private fun countStrangers(seen: List<Seen>) {
        val now = System.currentTimeMillis()
        val names = seen.map { it.name }.filter { n -> members.none { it.name == n } }.toSet()
        strangers.keys.retainAll(names)
        if (now - pendingSince < SWAP_ANIMATION_MS) {
            strangers.clear(); return
        }
        for (n in names) strangers[n] = strangers[n]?.let { (c, since) -> (c + 1) to since } ?: (1 to now)
    }

    /**
     * [fillsPlaceholder]: the only unknown portrait next to the other members, with one member not identified yet (the
     * one on the field when tracking started). Its portrait shows only while it is off the field, which in a fast
     * rotation is a second or two at a time, and the rotation reads the party rarely: in boss fights the main DPS that
     * started on the field stayed a generic character for most or all of the fight. A clear match names it at once
     * (after the swap animation, like any stranger).
     */
    private fun stableStranger(s: Seen, fillsPlaceholder: Boolean): Boolean {
        val (count, since) = strangers[s.name] ?: return false
        if (fillsPlaceholder && s.confidence >= PLACEHOLDER_THRESHOLD) return true
        if (count == 1) return members.isEmpty() && s.confidence >= SURE_THRESHOLD
        return count >= STRANGER_UPDATES && System.currentTimeMillis() - since >= STRANGER_MIN_MS
    }

    /** Box of the portrait to tap to bring member [slot] on the field (null if it is not visible). */
    fun portraitOf(t: BaseTask, slot: Int): Box? {
        if (slot !in members.indices) return null
        // null: the member that was on the field when tracking started, not recognised since (without this, a switch
        // to that member found no portrait and the team was reset mid-fight)
        val name = members[slot].name
        val v = visible(t)
        if (name != null) for (k in v.indices) if (v[k]?.name == name) return MobileHud.portraitBox(t, k)
        val k = eliminated(v, slot)
        if (k >= 0) {
            Log.d(TAG, "switch: ${name ?: "member $slot"}'s portrait not recognised, tapping the other one (box $k)")
            return MobileHud.portraitBox(t, k)
        }
        return null
    }

    /**
     * The portrait box that must show member [slot] when it is not recognised (effects over it, a form change): in a
     * full team with a known member on the field, the other off-field member recognised in one box leaves the other
     * box to [slot], like pressing the member's number key on PC. -1 when that cannot be told.
     */
    internal fun eliminated(v: List<Seen?>, slot: Int): Int {
        if (members.size != 3 || current !in members.indices || current == slot) return -1
        val other = members.indices.singleOrNull { it != slot && it != current } ?: return -1
        val otherName = members[other].name ?: return -1
        val k = v.indexOfFirst { it?.name == otherName }
        if (k < 0) return -1
        val rest = v[1 - k]
        // the remaining box shows nothing recognised, or a name that is no member (a misread)
        return if (rest == null || members.none { it.name == rest.name }) 1 - k else -1
    }

    /** A member's portrait is recognised in either box (false while the column is hidden, dimmed or covered). */
    fun anyMemberVisible(t: BaseTask): Boolean = visible(t).any { s -> s != null && members.any { it.name == s.name } }

    private var missSlot = -1
    private var missCount = 0
    private var missSince = 0L
    private var missLast = 0L

    /**
     * A switch to member [slot] found no portrait for it. Misses that go on can mean the tracker holds a wrong member (a
     * misread identity): start over from the visible portraits. Only on evidence: another member's portrait is
     * readable, the wanted member was not seen for [RECENTLY_SEEN_MS], and the misses last [MISS_RESET_MS]. Right after
     * Augusta's majesty (her held liberation) the portraits stay unreadable for ~8-11 s: a reset then left the fight
     * without characters.
     */
    fun portraitMissing(t: BaseTask, slot: Int) {
        val now = clock()
        val name = members.getOrNull(slot)?.name
        val lastSeen = name?.let { seenAt[it] }
        if (lastSeen != null && now - lastSeen < RECENTLY_SEEN_MS) return
        if (!anyMemberVisible(t)) return
        if (slot != missSlot || now - missLast > MISS_GAP_MS) {
            missSlot = slot; missCount = 0; missSince = now
        }
        missCount++
        missLast = now
        if (missCount >= MISS_RESET_COUNT && now - missSince >= MISS_RESET_MS) {
            Log.i(TAG, "member $slot (${members.getOrNull(slot)}) never shows a portrait: re-identifying the team")
            reset()
            missSlot = -1; missCount = 0
        }
    }

    /** Portrait box (0 top, 1 bottom) currently showing member [slot], or -1. */
    fun portraitIndexOf(t: BaseTask, slot: Int): Int {
        val name = members.getOrNull(slot)?.name ?: return -1
        return visible(t).indexOfFirst { it?.name == name }
    }

    companion object {
        private const val TAG = "MobileTeam"
        const val NAME_THRESHOLD = 0.8
        const val KNOWN_THRESHOLD = 0.75
        const val FULL_SCAN_INTERVAL_MS = 2000L
        const val UNKNOWN_SCAN_MS = 250L
        /** Portrait thumbnails: size, mean grey difference that still counts as the same picture, longest reuse. */
        const val THUMB_SIZE = 16.0
        const val THUMB_SAME = 3.0
        const val THUMB_REUSE_MS = 1000L
        const val PENDING_SWITCH_MS = 2500L
        const val STRANGER_UPDATES = 3
        const val STRANGER_MIN_MS = 400L
        const val SWAP_ANIMATION_MS = 1600L
        const val SURE_THRESHOLD = 0.9
        /**
         * The unidentified member's portrait in one update. On the phone the right character scores 0.87-0.99
         * (lowest in a boss arena), any other template at most ~0.73.
         */
        const val PLACEHOLDER_THRESHOLD = 0.85
        const val RETAP_MS = 800L
        /** Longer than a liberation cutscene (the HUD hides for ~2-4 s), shorter than any trip through menus. */
        const val REVALIDATE_AFTER_MS = 6000L
        /** Portrait misses before the team is re-identified: at least this many, for at least this long. */
        const val MISS_RESET_COUNT = 6
        const val MISS_RESET_MS = 3000L
        /** A longer pause between two misses starts the count again. */
        const val MISS_GAP_MS = 2000L
        /** A member whose portrait showed this recently is no misread identity (its portrait is just unreadable now). */
        const val RECENTLY_SEEN_MS = 20_000L
    }
}
