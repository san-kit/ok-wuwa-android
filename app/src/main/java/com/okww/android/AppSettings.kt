package com.okww.android

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.okww.android.engine.ENGINE_PORT
import java.security.SecureRandom

enum class ThemeMode { Dark, System, Light }

/** App-side preferences, exposed as StateFlows. */
class AppSettings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("okww", Context.MODE_PRIVATE)

    private val _token = MutableStateFlow(prefs.getString(KEY_TOKEN, null) ?: newToken().also { saveToken(it) })
    val token: StateFlow<String> = _token.asStateFlow()

    private val _port = MutableStateFlow(prefs.getInt(KEY_PORT, ENGINE_PORT))
    /** Engine TCP port (default 47391; overridable for development engines). */
    val port: StateFlow<Int> = _port.asStateFlow()

    fun setPort(value: Int) {
        if (value !in 1..65535) return
        _port.value = value
        prefs.edit { putInt(KEY_PORT, value) }
    }

    val overlayEnabled = pref(KEY_OVERLAY, true)
    val overlayAutoCollapse = pref(KEY_AUTO_COLLAPSE, true)
    val overlayHideInApp = pref(KEY_HIDE_IN_APP, true)

    /**
     * Cached copy of the engine's Basic Options › Auto Start Game When App Starts (the engine may not be running when
     * the app opens, so the app remembers the last value it saw).
     */
    val autoStartGame = pref(KEY_AUTO_START_GAME, false)

    /** Set when the user starts the engine, cleared on stop: reattach automatically on app start. */
    val engineWanted = pref(KEY_ENGINE_WANTED, false)

    private val _theme = MutableStateFlow(
        runCatching { ThemeMode.valueOf(prefs.getString(KEY_THEME, null) ?: "") }.getOrDefault(ThemeMode.Dark)
    )
    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()

    fun setTheme(mode: ThemeMode) {
        _theme.value = mode
        prefs.edit { putString(KEY_THEME, mode.name) }
    }

    fun setToken(value: String) {
        val t = value.trim()
        if (t.isEmpty()) return
        _token.value = t
        saveToken(t)
    }

    fun regenerateToken(): String = newToken().also { setToken(it) }

    /** Overlay tab docked on the right (true) or left screen edge. */
    var tabRight: Boolean
        get() = prefs.getBoolean(KEY_TAB_RIGHT, true)
        set(v) = prefs.edit { putBoolean(KEY_TAB_RIGHT, v) }

    /** Top of the overlay tab as a fraction of the screen height (-1 = default). */
    var tabY: Float
        get() = prefs.getFloat(KEY_TAB_Y, -1f)
        set(v) = prefs.edit { putFloat(KEY_TAB_Y, v) }

    private val _tabReset = MutableStateFlow(0)

    /** Bumped by [resetTab]; a shown overlay moves its tab back to the default place. */
    val tabReset: StateFlow<Int> = _tabReset.asStateFlow()

    fun resetTab() {
        prefs.edit { remove(KEY_TAB_RIGHT); remove(KEY_TAB_Y) }
        _tabReset.value++
    }

    private fun saveToken(t: String) = prefs.edit { putString(KEY_TOKEN, t) }

    private fun pref(key: String, default: Boolean) = BoolPref(prefs, key, default)

    class BoolPref(private val prefs: SharedPreferences, private val key: String, default: Boolean) {
        private val flow = MutableStateFlow(prefs.getBoolean(key, default))
        val state: StateFlow<Boolean> = flow.asStateFlow()
        var value: Boolean
            get() = flow.value
            set(v) {
                flow.value = v
                prefs.edit { putBoolean(key, v) }
            }
    }

    companion object {
        private const val KEY_TOKEN = "token"
        private const val KEY_PORT = "port"
        private const val KEY_OVERLAY = "overlay_enabled"
        private const val KEY_AUTO_COLLAPSE = "overlay_auto_collapse"
        private const val KEY_HIDE_IN_APP = "overlay_hide_in_app"
        private const val KEY_ENGINE_WANTED = "engine_wanted"
        private const val KEY_AUTO_START_GAME = "auto_start_game"
        private const val KEY_THEME = "theme"
        private const val KEY_TAB_RIGHT = "tab_right"
        private const val KEY_TAB_Y = "tab_y"

        fun newToken(): String {
            val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
