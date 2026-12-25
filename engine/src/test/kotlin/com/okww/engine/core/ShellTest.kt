package com.okww.engine.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShellTest {
    @Test
    fun returnsTheOutput() {
        assertEquals("hi\n", Shell.run("echo hi"))
    }

    @Test
    fun aHangingCommandIsCutOff() {
        // the old helper read the output to the end first, so its 10 s limit never applied
        val t0 = System.currentTimeMillis()
        val out = Shell.run("echo started; sleep 30", timeoutSeconds = 1)
        val ms = System.currentTimeMillis() - t0
        assertTrue(ms < 5_000, "returned after $ms ms")
        assertTrue(out.startsWith("started"), out)
    }
}
