package com.okww.android.service

import android.annotation.SuppressLint
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.okww.android.AppSettings
import com.okww.android.ThemeMode
import com.okww.android.engine.ConnectionStatus
import com.okww.android.engine.EngineClient
import com.okww.android.engine.EngineState
import com.okww.android.ui.MainActivity
import com.okww.android.ui.Motion
import com.okww.android.ui.OkWwTheme
import com.okww.android.ui.OverlayActions
import com.okww.android.ui.OverlayDimens
import com.okww.android.ui.OverlayPage
import com.okww.android.ui.OverlayPanel
import com.okww.android.ui.OverlayUi
import com.okww.android.ui.StatusColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.toArgb as composeToArgb

/**
 * Floating controls. Collapsed it is a narrow tab docked on a screen edge, inside the strip the game leaves free of
 * UI (its safe-area margin), so it neither hides game UI from the engine nor catches the engine's taps. Tapping it
 * opens the control panel ([OverlayPanel], Compose); while the panel is open a running task is paused, because the
 * engine sees the panel in its screen capture and its taps would land on it.
 *
 * The tab tracks the finger 1:1 and, on release, springs to the edge its momentum points at.
 */
@SuppressLint("ClickableViewAccessibility")
class OverlayController(
    context: Context,
    private val client: EngineClient,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
) {
    private val appContext = context
    private val wm = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Number) = (v.toFloat() * density).roundToInt()

    private val tabW = dp(TAB_WIDTH_DP)
    private val tabH = dp(TAB_HEIGHT_DP)

    private val root = PanelFrame(context)
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        title = "OK-WUWA overlay"
        // The edge strip next to a camera cutout is exactly the area the game leaves empty.
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    private var expanded = false
    private var attached = false
    private var jobs = emptyList<Job>()
    private var lastCurrentTask: String? = null
    private var tabJob: Job? = null

    /** This panel paused the engine when it opened and resumes it when it closes. */
    private var autoPaused = false
        set(value) {
            field = value
            ui = ui.copy(autoPaused = value, keptPaused = keptPaused)
        }
    /** The panel paused the engine and the user chose "Stay paused after closing". */
    private var keptPaused = false
        set(value) {
            field = value
            ui = ui.copy(autoPaused = autoPaused, keptPaused = value)
        }
    private var autoPausedAt = 0L

    private var status = ConnectionStatus.Idle
    private var state: EngineState? = null

    // ---- Compose panel state ----
    private var ui by mutableStateOf(OverlayUi())
    private var page by mutableStateOf(OverlayPage.Tasks)
    private var wide by mutableStateOf(true)
    private var maxPanelHeightDp by mutableStateOf(400f)
    private var originX by mutableStateOf(1f)
    private var originY by mutableStateOf(0.5f)
    private val panelVisible = MutableTransitionState(false)
    private var owner: OverlayOwner? = null
    private var panelView: ComposeView? = null

    // ---- Tab ----
    private val tabDot = View(context)
    private val tabDotDrawable = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    private val tabHalo = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    private val tabBackground = GradientDrawable().apply {
        setColor(Color.argb(214, 18, 18, 19))
        setStroke(dp(1), Color.argb(46, 255, 255, 255))
    }
    private val tab = FrameLayout(context).apply {
        background = tabBackground
        addView(tabDot, FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
        contentDescription = "OK-WUWA controls"
    }
    private var lastColor = 0

    private val configCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            // rotation: keep the tab on its edge, the panel on screen
            root.post { if (expanded) placePanel() else placeTab() }
        }

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit
    }

    init {
        tab.setOnTouchListener(TabTouch())
    }

    fun show() {
        if (attached) return
        ensureOwner()
        root.addView(tab, FrameLayout.LayoutParams(tabW, tabH))
        placeTab(update = false)
        runCatching { wm.addView(root, params) }.onSuccess { attached = true }
        appContext.registerComponentCallbacks(configCallbacks)
        jobs = listOf(
            scope.launch {
                combine(client.status, client.state, client.taskInfo) { s, st, i -> Triple(s, st, i) }
                    .collect { (s, st, i) ->
                        status = s
                        // a one-time task started (from the panel): get out of the way. Not a trigger: triggers take
                        // turns as the current task all the time, and the panel's own pause reports whichever was
                        // running, which closed the panel again the moment it opened
                        val newTask = st?.currentTask?.takeIf { id -> st.triggerTasks.none { it.id == id } }
                        if (newTask != null && newTask != lastCurrentTask && expanded && settings.overlayAutoCollapse.value) {
                            setExpanded(false)
                        }
                        lastCurrentTask = newTask
                        // resumed from elsewhere (notification, app) while the panel is open: get out of the way
                        if (expanded && autoPaused && st != null && !st.paused &&
                            System.currentTimeMillis() - autoPausedAt > 2_000
                        ) {
                            autoPaused = false
                            setExpanded(false)
                        }
                        state = st
                        ui = OverlayUi(s, st, i, autoPaused, keptPaused)
                        renderTab()
                    }
            },
            scope.launch { settings.tabReset.drop(1).collect { if (!expanded) placeTab() } },
        )
    }

    fun hide() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        tabJob?.cancel()
        if (autoPaused) {
            autoPaused = false
            // not on [scope]: hide() also runs while the service stops and its scope is cancelled
            client.resumeInBackground()
        }
        runCatching { appContext.unregisterComponentCallbacks(configCallbacks) }
        if (attached) runCatching { wm.removeViewImmediate(root) }
        root.removeAllViews()
        panelView?.disposeComposition()
        panelView = null
        owner?.stop()
        owner = null
        root.setViewTreeLifecycleOwner(null)
        root.setViewTreeSavedStateRegistryOwner(null)
        attached = false
        expanded = false
        panelVisible.targetState = false
    }

    // ------------------------------------------------------------------ expand / collapse

    private fun setExpanded(value: Boolean) {
        if (expanded == value) return
        expanded = value
        if (value) {
            tabJob?.cancel()
            keptPaused = false
            autoPauseIfBusy()
            root.removeAllViews()
            root.addView(panel(), FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            placePanel()
            panelVisible.targetState = true
        } else {
            panelVisible.targetState = false // the panel animates out, then onPanelGone() docks the tab again
            if (autoPaused) {
                autoPaused = false
                scope.launch { toastOnError(client.resume()) }
            }
        }
    }

    private fun onPanelGone() {
        if (expanded || !attached) return
        root.removeAllViews()
        root.addView(tab, FrameLayout.LayoutParams(tabW, tabH))
        placeTab()
    }

    /**
     * Compose installs its recomposer on the window's root view and takes the lifecycle from there, not from the
     * ComposeView: without an owner on [root] the panel throws "ViewTreeLifecycleOwner not found" the moment it is
     * attached (the tab tap) and takes the app down. A service window has no activity to provide one.
     */
    private fun ensureOwner(): OverlayOwner = owner ?: OverlayOwner().also {
        it.start()
        owner = it
        root.setViewTreeLifecycleOwner(it)
        root.setViewTreeSavedStateRegistryOwner(it)
    }

    private fun panel(): ComposeView = panelView ?: ComposeView(appContext).also { v ->
        val o = ensureOwner()
        v.setViewTreeLifecycleOwner(o)
        v.setViewTreeSavedStateRegistryOwner(o)
        v.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(o.lifecycle))
        val actions = OverlayActions(
            onClose = { setExpanded(false) },
            onPauseButton = ::onPauseButton,
            onKeepPaused = { keep ->
                // the engine resumes the panel's (auto) pause when the app disconnects; a kept pause is a plain one
                if (keep && autoPaused) {
                    autoPaused = false; keptPaused = true
                    scope.launch { toastOnError(client.pause()) }
                } else if (!keep && keptPaused && state?.paused == true) {
                    keptPaused = false; autoPaused = true
                    scope.launch { toastOnError(client.pause(auto = true)) }
                }
            },
            onStopCurrent = { scope.launch { toastOnError(client.stopTask()) } },
            onStart = { t ->
                // the task runs on the game: get the panel out of the way first
                autoPaused = false
                setExpanded(false)
                scope.launch { toastOnError(client.startTask(t.id)) }
            },
            onStopTask = { t ->
                scope.launch { toastOnError(if (t.id == state?.currentTask) client.stopTask() else client.stopTask(t.id)) }
            },
            onTrigger = { t, on -> scope.launch { toastOnError(client.setTriggerEnabled(t.id, on)) } },
            onOpenApp = {
                setExpanded(false)
                appContext.startActivity(Intent(appContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
            onHide = {
                settings.overlayEnabled.value = false
                Toast.makeText(appContext, "Overlay hidden. Turn it back on in the app's settings.", Toast.LENGTH_LONG).show()
            },
        )
        v.setContent {
            OkWwTheme(ThemeMode.Dark) {
                AnimatedVisibility(
                    visibleState = panelVisible,
                    // grows out of the tab's edge; leaves faster than it came
                    enter = fadeIn(tween(160, easing = Motion.EaseOut)) +
                        scaleIn(tween(220, easing = Motion.EaseOut), initialScale = 0.94f, transformOrigin = TransformOrigin(originX, originY)),
                    exit = fadeOut(tween(110, easing = Motion.EaseOut)) +
                        scaleOut(tween(140, easing = Motion.EaseOut), targetScale = 0.96f, transformOrigin = TransformOrigin(originX, originY)),
                ) {
                    OverlayPanel(ui, page, { page = it }, actions, wide, maxPanelHeightDp.dp)
                }
                LaunchedEffect(Unit) {
                    snapshotFlow { panelVisible.isIdle && !panelVisible.currentState }
                        .filter { it }
                        .collect { onPanelGone() }
                }
            }
        }
        panelView = v
    }

    /** The panel covers the game: a running task (or enabled triggers) must neither read nor tap under it. */
    private fun autoPauseIfBusy() {
        val st = state ?: return
        if (status != ConnectionStatus.Connected || st.paused) return
        if (st.currentTask == null && st.triggerTasks.none { it.enabled }) return
        autoPaused = true
        autoPausedAt = System.currentTimeMillis()
        scope.launch {
            val err = client.pause(auto = true)
            if (err != null) {
                autoPaused = false
                toastOnError(err)
            }
        }
    }

    private fun onPauseButton() {
        when {
            // closing resumes what the panel paused
            autoPaused -> setExpanded(false)
            state?.paused == true -> {
                keptPaused = false
                setExpanded(false)
                scope.launch { toastOnError(client.resume()) }
            }
            else -> scope.launch { toastOnError(client.pause()) }
        }
    }

    private fun toastOnError(error: String?) {
        if (error != null) Toast.makeText(appContext, error, Toast.LENGTH_SHORT).show()
    }

    // ------------------------------------------------------------------ tab

    private fun statusColor(): Int = when {
        status != ConnectionStatus.Connected -> StatusColors.Off
        state?.paused == true -> StatusColors.Paused
        state?.currentTask != null -> StatusColors.Running
        else -> StatusColors.Idle
    }.composeToArgb()

    private fun renderTab() {
        val color = statusColor()
        if (color == lastColor && tabDot.background != null) return
        lastColor = color
        tabDotDrawable.setColor(color)
        tabHalo.setColor(Color.argb(70, Color.red(color), Color.green(color), Color.blue(color)))
        // a soft halo around an 8 dp dot
        tabDot.background = LayerDrawable(arrayOf(tabHalo, tabDotDrawable)).apply { setLayerInset(1, dp(3), dp(3), dp(3), dp(3)) }
    }

    private fun screen(): Rect = wm.currentWindowMetrics.bounds

    private fun cutoutInsets(): android.graphics.Insets =
        wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())

    private fun tabTop(b: Rect = screen()): Int {
        val f = settings.tabY.takeIf { it in 0f..1f } ?: DEFAULT_TAB_Y
        return (f * b.height()).roundToInt().coerceIn(0, (b.height() - tabH).coerceAtLeast(0))
    }

    private fun shapeTab(right: Boolean) {
        tab.pivotX = if (right) tabW.toFloat() else 0f // press feedback shrinks toward the edge
        tab.pivotY = tabH / 2f
        val r = dp(12).toFloat()
        tabBackground.cornerRadii = if (right) floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
        else floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
    }

    /** Docks the tab flush on its edge (inner corners rounded). */
    private fun placeTab(update: Boolean = true) {
        val b = screen()
        val right = settings.tabRight
        params.x = if (right) b.width() - tabW else 0
        params.y = tabTop(b)
        shapeTab(right)
        tab.systemGestureExclusionRects = listOf(Rect(0, 0, tabW, tabH))
        renderTab()
        if (update) updateLayout()
    }

    /** Springs the tab to its edge from where the finger let go, carrying the release velocity (px/s). */
    private fun settleTab(vx: Float, vy: Float) {
        val b = screen()
        // project the flick like a scroll deceleration, then dock on the side it points at
        val projectedX = params.x + project(vx, 0.998f)
        val right = projectedX + tabW / 2f > b.width() / 2f
        val targetX = if (right) b.width() - tabW else 0
        val targetY = (params.y + project(vy, 0.99f)).roundToInt().coerceIn(0, (b.height() - tabH).coerceAtLeast(0))
        settings.tabRight = right
        settings.tabY = targetY.toFloat() / b.height().coerceAtLeast(1)
        shapeTab(right)
        tab.systemGestureExclusionRects = listOf(Rect(0, 0, tabW, tabH))
        tabJob?.cancel()
        tabJob = scope.launch(AndroidUiDispatcher.Main) {
            val ax = Animatable(params.x.toFloat())
            val ay = Animatable(params.y.toFloat())
            launch {
                ax.animateTo(targetX.toFloat(), spring(dampingRatio = 0.86f, stiffness = 340f), vx) {
                    params.x = value.roundToInt(); updateLayout()
                }
            }
            launch {
                ay.animateTo(targetY.toFloat(), spring(dampingRatio = 1f, stiffness = 340f), vy) {
                    params.y = value.roundToInt(); updateLayout()
                }
            }
        }
    }

    private fun project(velocity: Float, rate: Float): Float = velocity / 1000f * rate / (1f - rate)

    private inner class TabTouch : View.OnTouchListener {
        private val slop = ViewConfiguration.get(appContext).scaledTouchSlop
        private var tracker: VelocityTracker? = null
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false

        private fun track(e: MotionEvent) {
            // raw coordinates: the window itself moves under the finger
            val ev = MotionEvent.obtain(e)
            ev.setLocation(e.rawX, e.rawY)
            tracker?.addMovement(ev)
            ev.recycle()
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    tabJob?.cancel() // catch it mid-flight
                    tracker?.recycle()
                    tracker = VelocityTracker.obtain()
                    track(e)
                    downX = e.rawX; downY = e.rawY
                    startX = params.x; startY = params.y
                    dragging = false
                    tab.animate().scaleX(0.92f).scaleY(0.92f).setDuration(100).start()
                }
                MotionEvent.ACTION_MOVE -> {
                    track(e)
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        // grab offset kept: the tab moves with the finger from where it was touched
                        downX = e.rawX; downY = e.rawY
                        startX = params.x; startY = params.y
                    }
                    if (dragging) {
                        val b = screen()
                        params.x = (startX + (e.rawX - downX)).roundToInt().coerceIn(0, (b.width() - tabW).coerceAtLeast(0))
                        params.y = (startY + (e.rawY - downY)).roundToInt().coerceIn(0, (b.height() - tabH).coerceAtLeast(0))
                        updateLayout()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tab.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
                    track(e)
                    val t = tracker
                    t?.computeCurrentVelocity(1000, 8000f)
                    val vx = t?.xVelocity ?: 0f
                    val vy = t?.yVelocity ?: 0f
                    t?.recycle()
                    tracker = null
                    if (dragging) settleTab(vx, vy)
                    else if (e.actionMasked == MotionEvent.ACTION_UP) setExpanded(true)
                }
            }
            return true
        }
    }

    // ------------------------------------------------------------------ panel placement

    /** Next to the tab's edge, vertically centred on the tab (wide panels: on the screen). */
    private fun placePanel() {
        val b = screen()
        val inset = cutoutInsets()
        val pad = dp(OverlayDimens.ShadowPad.value)
        wide = b.width() / density >= 640f
        val margin = dp(8)
        maxPanelHeightDp = ((b.height() - 2 * margin - 2 * pad) / density).coerceAtLeast(200f)
        val w = dp((if (wide) OverlayDimens.WideWidth else OverlayDimens.NarrowWidth).value) + 2 * pad
        val estH = if (wide) dp(minOf(maxPanelHeightDp, OverlayDimens.MaxWideHeight.value)) + 2 * pad
        else (b.height() * 0.8f).roundToInt()
        val right = settings.tabRight
        params.x = if (right) b.width() - inset.right - w - margin + pad else inset.left + margin - pad
        val tabCenter = tabTop(b) + tabH / 2
        params.y = if (wide) (b.height() - estH) / 2 else (tabCenter - dp(40)).coerceAtLeast(0)
        originX = if (right) 1f else 0f
        originY = ((tabCenter - params.y).toFloat() / estH.coerceAtLeast(1)).coerceIn(0f, 1f)
        clampToScreen(w, estH)
        updateLayout()
        root.post { clampAndUpdate() }
    }

    private fun clampToScreen(w: Int, h: Int) {
        val b = screen()
        params.x = params.x.coerceIn(0, (b.width() - w).coerceAtLeast(0))
        params.y = params.y.coerceIn(0, (b.height() - h).coerceAtLeast(0))
    }

    private fun clampAndUpdate() {
        val w = root.width.takeIf { it > 0 } ?: return
        val h = root.height.takeIf { it > 0 } ?: return
        clampToScreen(w, h)
        updateLayout()
    }

    private fun updateLayout() {
        if (attached) runCatching { wm.updateViewLayout(root, params) }
    }

    /**
     * Window root. While the panel is shown, a drag that starts on its top strip moves the panel (taps there still
     * reach the buttons); everything else goes to the panel's content.
     */
    private inner class PanelFrame(context: Context) : FrameLayout(context) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var inStrip = false
        private var moving = false

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            if (!expanded) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val pad = dp(OverlayDimens.ShadowPad.value)
                    inStrip = e.y >= pad && e.y <= pad + dp(OverlayDimens.DragStrip.value)
                    moving = false
                    downX = e.rawX; downY = e.rawY
                    startX = params.x; startY = params.y
                }
                MotionEvent.ACTION_MOVE -> if (inStrip && (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop)) {
                    moving = true
                    downX = e.rawX; downY = e.rawY
                    startX = params.x; startY = params.y
                    return true
                }
            }
            return false
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!moving) return super.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (e.rawX - downX).roundToInt()
                    params.y = startY + (e.rawY - downY).roundToInt()
                    clampToScreen(width, height)
                    updateLayout()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> moving = false
            }
            return true
        }
    }

    /** Lifecycle + saved state for the panel's ComposeView (a service window has no activity). */
    private class OverlayOwner : SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

        fun start() {
            saved.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun stop() {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }

    companion object {
        /** Narrower than the margin the game keeps free at the screen edges (~85 px on a 3168 px wide screen). */
        const val TAB_WIDTH_DP = 22
        const val TAB_HEIGHT_DP = 52
        /** Upper third of the right edge: clear of a centred camera cutout and of the notification pull-down. */
        const val DEFAULT_TAB_Y = 0.26f
    }
}
