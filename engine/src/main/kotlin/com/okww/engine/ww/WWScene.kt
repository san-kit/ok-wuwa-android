package com.okww.engine.ww

import com.okww.engine.core.Box
import com.okww.engine.task.Scene

/**
 * Port of src/scene/WWScene.py: per-frame memo shared by all tasks, cleared on every reset_scene()
 * (new frame / any input). The abyss-start trackers survive [reset] on purpose (cleared by [resetAbyssStart]).
 *
 * Installed as `executor.scene` by [com.okww.engine.ww.task.BaseWWTask.onCreate].
 */
class WWScene : Scene() {
    /** Memoised in_team() result for the current frame (Python stores the bool returned by in_team_and_world). */
    private var _inTeam: Boolean? = null
    private var _echoEnhanceBtn: Any? = null
    private var _inCombat: Boolean? = null
    var cdRefreshed = false

    /** Party tracker of the mobile HUD (persists across frames). */
    val team = com.okww.engine.ww.hud.MobileTeam()

    var abyssStartSeenAt: Double? = null
    var abyssFDisappearedAt: Double? = null
    var abyssStartMarkerBox: Box? = null

    fun resetAbyssStart() {
        abyssStartSeenAt = null
        abyssFDisappearedAt = null
        abyssStartMarkerBox = null
    }

    override fun reset() {
        super.reset()
        _inTeam = null
        _echoEnhanceBtn = null
        _inCombat = null
        cdRefreshed = false
    }

    fun inCombat(): Boolean? = _inCombat

    fun setInCombat(): Boolean {
        _inCombat = true
        return true
    }

    fun setNotInCombat(): Boolean {
        _inCombat = false
        return false
    }

    fun inTeam(fn: () -> Boolean): Boolean {
        if (_inTeam == null) _inTeam = fn()
        return _inTeam!!
    }

    /** Python: memoises any truthy-or-falsy result of [fn] (None means "not computed yet"). */
    @Suppress("UNCHECKED_CAST")
    fun <T> echoEnhanceBtn(fn: () -> T?): T? {
        if (_echoEnhanceBtn == null) _echoEnhanceBtn = fn()
        return _echoEnhanceBtn as T?
    }
}
