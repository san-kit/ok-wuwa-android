package com.okww.engine.script

import com.okww.engine.task.FinishedException
import com.okww.engine.task.TaskDisabledException
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.EvaluatorException
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.WrappedException

/** A script failed: message is `file.js:line: error`. */
class ScriptError(message: String, val line: Int = 0, cause: Throwable? = null) : RuntimeException(message, cause)

/** Compile (syntax) error of a script. */
data class CompileError(val message: String, val line: Int, val column: Int) {
    override fun toString() = "Line $line: $message"
}

/**
 * Mozilla Rhino in interpreted mode (no bytecode generation, so it runs on ART). One [Context] per thread:
 * enter it with [withContext].
 */
object JsRuntime {
    private const val CHECK_KEY = "okww.check"

    private class Factory : ContextFactory() {
        override fun makeContext(): Context {
            val cx = super.makeContext()
            @Suppress("DEPRECATION")
            cx.optimizationLevel = -1
            cx.languageVersion = Context.VERSION_ES6
            // calls observeInstructionCount every ~10k instructions so `while (true) {}` can still be stopped
            cx.instructionObserverThreshold = 10_000
            return cx
        }

        override fun observeInstructionCount(cx: Context, instructionCount: Int) {
            (cx.getThreadLocal(CHECK_KEY) as? Runnable)?.run()
        }
    }

    private val factory: ContextFactory = Factory()

    fun <T> withContext(check: Runnable? = null, block: (Context) -> T): T {
        val cx = factory.enterContext()
        val old = cx.getThreadLocal(CHECK_KEY)
        if (check != null) cx.putThreadLocal(CHECK_KEY, check)
        try {
            return block(cx)
        } finally {
            if (old != null) cx.putThreadLocal(CHECK_KEY, old) else cx.removeThreadLocal(CHECK_KEY)
            Context.exit()
        }
    }

    /** Syntax check; null when the source compiles. */
    fun compileCheck(source: String, fileName: String): CompileError? = withContext { cx ->
        try {
            cx.compileString(source, fileName, 1, null)
            null
        } catch (e: EvaluatorException) {
            CompileError(e.details() ?: e.message ?: "syntax error", e.lineNumber(), e.columnNumber())
        } catch (e: RhinoException) {
            CompileError(e.details() ?: e.message ?: "syntax error", e.lineNumber(), e.columnNumber())
        }
    }

    /**
     * Maps a failure inside a script to what the task should throw: stop/shutdown signals pass through unchanged,
     * everything else becomes a [ScriptError] with `file:line`.
     */
    fun translate(t: Throwable, fileName: String): RuntimeException {
        var e: Throwable = t
        while (e is WrappedException && e.wrappedException != null) {
            val w = e.wrappedException
            if (w is TaskDisabledException || w is FinishedException) return w as RuntimeException
            if (w !is WrappedException) {
                return ScriptError("${pos(e, fileName)}${w.message ?: w.javaClass.simpleName}", e.lineNumber(), w)
            }
            e = w
        }
        return when (e) {
            is TaskDisabledException, is FinishedException, is ScriptError -> e as RuntimeException
            is RhinoException -> ScriptError("${pos(e, fileName)}${e.details()}", e.lineNumber(), e)
            else -> ScriptError("$fileName: ${e.message ?: e.javaClass.simpleName}", 0, e)
        }
    }

    private fun pos(e: RhinoException, fileName: String): String {
        val src = e.sourceName() ?: fileName
        return if (e.lineNumber() > 0) "$src:${e.lineNumber()}: " else "$src: "
    }
}
