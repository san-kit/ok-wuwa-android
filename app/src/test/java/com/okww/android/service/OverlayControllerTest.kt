package com.okww.android.service

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ApplicationProvider
import com.okww.android.AppSettings
import com.okww.android.engine.EngineClient
import com.okww.android.engine.FakeEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The floating panel is added to the WindowManager by a service: no activity provides the lifecycle owner Compose
 * needs. Tapping the tab must open the panel without crashing the app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w905dp-h411dp-land-xxxhdpi")
class OverlayControllerTest {
    private lateinit var app: Application
    private lateinit var scope: CoroutineScope
    private lateinit var overlay: OverlayController

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        overlay = OverlayController(app, EngineClient(), AppSettings(app), scope)
    }

    @After
    fun tearDown() {
        overlay.hide()
        idle()
        scope.cancel()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun field(name: String): Any? =
        OverlayController::class.java.getDeclaredField(name).apply { isAccessible = true }.get(overlay)

    private fun tap(v: View) {
        val t = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        val up = MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, 10f, 10f, 0)
        v.dispatchTouchEvent(down)
        v.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    @Test
    fun tappingTheTabOpensThePanel() {
        overlay.show()
        idle()
        val root = field("root") as View
        assertTrue("overlay window attached", root.isAttachedToWindow)

        tap(field("tab") as View)
        idle()

        val panel = field("panelView") as ComposeView?
        assertNotNull("panel created", panel)
        assertTrue("panel attached to the overlay window", panel!!.isAttachedToWindow)
        assertTrue("panel composed", panel.hasComposition)
    }

    @Test
    fun thePanelPausesARunningTaskAsItsOwnPause() {
        // a task runs: opening the panel pauses it with auto (the engine resumes if the app dies), closing resumes
        val state = """{"paused":false,"currentTask":"NightmareNestTask","tasks":[{"id":"NightmareNestTask","name":"Nightmare Nest"}]}"""
        FakeEngine(state).use { engine ->
            val client = EngineClient()
            try {
                client.connect("token", engine.port)
                overlay = OverlayController(app, client, AppSettings(app), scope)
                overlay.show()
                val end = System.currentTimeMillis() + 5_000
                while (field("state") == null && System.currentTimeMillis() < end) {
                    idle(); Thread.sleep(20)
                }
                assertNotNull("engine state reached the overlay", field("state"))

                tap(field("tab") as View)
                val pause = engine.awaitRequest("pause", pump = ::idle)
                assertNotNull("pause sent", pause)
                assertEquals("true", pause!!["args"]?.jsonObject?.get("auto")?.jsonPrimitive?.content)

                overlay.hide()
                assertNotNull("resume sent when the overlay goes", engine.awaitRequest("resume", pump = ::idle))
            } finally {
                client.disconnect()
            }
        }
    }

    @Test
    fun thePanelStaysOpenWhileTriggersTakeTurns() {
        // with triggers on, the pause comes back naming another trigger as the current task: the panel took that for a
        // newly started task, closed again at once and resumed
        val tasks = """[{"id":"AutoPickTask","type":"trigger","enabled":true},{"id":"AutoLoginTask","type":"trigger","enabled":true}]"""
        FakeEngine("""{"paused":false,"currentTask":"AutoPickTask","tasks":$tasks}""").use { engine ->
            engine.stateAfter = { cmd ->
                if (cmd == "pause") """{"paused":true,"currentTask":"AutoLoginTask","tasks":$tasks}""" else null
            }
            val client = EngineClient()
            try {
                client.connect("token", engine.port)
                overlay = OverlayController(app, client, AppSettings(app), scope)
                overlay.show()
                val end = System.currentTimeMillis() + 5_000
                while (field("state") == null && System.currentTimeMillis() < end) {
                    idle(); Thread.sleep(20)
                }
                assertNotNull("engine state reached the overlay", field("state"))

                tap(field("tab") as View)
                assertNotNull("pause sent", engine.awaitRequest("pause", pump = ::idle))
                val until = System.currentTimeMillis() + 1_500 // the state event after the pause arrives and is applied
                while (System.currentTimeMillis() < until) {
                    idle(); Thread.sleep(20)
                }
                assertEquals("AutoLoginTask", client.state.value?.currentTask)
                assertTrue("the panel is still open", field("expanded") as Boolean)
                assertEquals("no resume", null, engine.awaitRequest("resume", timeoutMs = 300, pump = ::idle))
            } finally {
                client.disconnect()
            }
        }
    }

    @Test
    fun panelOpensAgainAfterTheOverlayIsShownAgain() {
        // the service hides the overlay while the app is in front and shows a new one when the app leaves
        overlay.show()
        idle()
        tap(field("tab") as View)
        idle()
        overlay.hide()
        idle()
        assertFalse((field("root") as View).isAttachedToWindow)

        overlay = OverlayController(app, EngineClient(), AppSettings(app), scope)
        overlay.show()
        idle()
        tap(field("tab") as View)
        idle()
        val panel = field("panelView") as ComposeView?
        assertTrue("panel attached after a second show", panel?.isAttachedToWindow == true)
        assertTrue(panel!!.hasComposition)
    }
}
