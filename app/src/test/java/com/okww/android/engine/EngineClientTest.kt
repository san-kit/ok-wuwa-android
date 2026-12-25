package com.okww.android.engine

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ServerSocket

/** "Connection refused" means the engine process is gone: the app says so instead of retrying silently. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class EngineClientTest {
    private fun waitFor(timeoutMs: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return true
            Thread.sleep(50)
        }
        return cond()
    }

    @Test
    fun refusedConnectionsMeanTheEngineStopped() {
        val port = ServerSocket(0).use { it.localPort } // nothing listens there now
        val client = EngineClient()
        try {
            client.connect("token", port)
            assertTrue("engine reported stopped", waitFor(8_000) { client.engineStopped.value })
            assertEquals(ConnectionStatus.Reconnecting, client.status.value)

            FakeEngine(port = port).use {
                // the app started a new engine: tried right away instead of after the back-off (up to 8 s)
                client.connect("token", port)
                assertTrue("connected", waitFor(3_000) { client.status.value == ConnectionStatus.Connected })
                assertFalse(client.engineStopped.value)
            }
        } finally {
            client.disconnect()
        }
    }
}
