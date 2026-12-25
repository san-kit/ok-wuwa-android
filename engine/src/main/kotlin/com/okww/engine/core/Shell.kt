package com.okww.engine.core

import java.util.concurrent.TimeUnit

/** `sh -c` for the engine process (process checks, launching and closing the game). */
object Shell {
    /**
     * Output (stdout and stderr) of `sh -c [cmd]`, waiting at most [timeoutSeconds]: a command that hangs is killed
     * and what it printed so far is returned. Reading the output to the end before waiting, as before, had no limit
     * at all, and callers such as the game-process check hold the engine's lock while they wait.
     */
    fun run(cmd: String, timeoutSeconds: Long = 10): String {
        val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
        val out = StringBuilder()
        val reader = Thread({
            try {
                p.inputStream.bufferedReader().use { r ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = r.read(buf)
                        if (n < 0) break
                        synchronized(out) { out.append(buf, 0, n) }
                    }
                }
            } catch (_: Throwable) {
            }
        }, "shell-output").apply { isDaemon = true; start() }
        if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            Log.w("Shell", "no answer after ${timeoutSeconds}s, killed: $cmd")
            p.destroyForcibly()
        }
        // a child that outlives the shell can keep the output open: don't wait for it
        reader.join(1_000)
        if (reader.isAlive) runCatching { p.inputStream.close() }
        return synchronized(out) { out.toString() }
    }
}
