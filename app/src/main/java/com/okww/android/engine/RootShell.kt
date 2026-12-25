package com.okww.android.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Runs commands through `su`. Every call may show the root manager's grant prompt. */
object RootShell {

    data class Result(val exitCode: Int, val stdout: String, val stderr: String) {
        val ok: Boolean get() = exitCode == 0
        val output: String get() = listOf(stdout, stderr).filter { it.isNotBlank() }.joinToString("\n").trim()
    }

    sealed interface RootStatus {
        data object Unknown : RootStatus
        data object Checking : RootStatus
        data object Granted : RootStatus
        data object NoSu : RootStatus
        data class Denied(val detail: String) : RootStatus
    }

    /** Whether a `su` binary seems to exist (does not invoke it, so no prompt). */
    fun suBinaryPresent(): Boolean {
        val dirs = (System.getenv("PATH") ?: "").split(':') +
            listOf("/system/bin", "/system/xbin", "/sbin", "/debug_ramdisk", "/su/bin")
        return dirs.distinct().any { it.isNotEmpty() && File(it, "su").exists() }
    }

    /** Runs [command] as root via `su -c`. Throws [IOException] if `su` cannot be executed. */
    suspend fun run(command: String, timeoutSec: Long = 30): Result = withContext(Dispatchers.IO) {
        val process = ProcessBuilder("su", "-c", command).start()
        process.outputStream.close()
        coroutineScope {
            val out = async(Dispatchers.IO) { process.inputStream.bufferedReader().readText() }
            val err = async(Dispatchers.IO) { process.errorStream.bufferedReader().readText() }
            if (!process.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                Result(-1, "", "Timed out waiting for su (prompt not answered?)")
            } else {
                Result(process.exitValue(), out.await(), err.await())
            }
        }
    }

    /** Checks root access with `su -c id` (expects uid=0). */
    suspend fun check(): RootStatus = try {
        val r = run("id", timeoutSec = 60)
        when {
            r.ok && r.stdout.contains("uid=0") -> RootStatus.Granted
            else -> RootStatus.Denied(r.output.ifBlank { "su exited with code ${r.exitCode}" })
        }
    } catch (e: IOException) {
        RootStatus.NoSu
    }

    /** Single-quotes a string for sh. */
    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
