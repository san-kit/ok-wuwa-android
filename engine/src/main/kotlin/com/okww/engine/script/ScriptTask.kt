package com.okww.engine.script

import com.okww.engine.core.Log
import com.okww.engine.ww.task.BaseWWTask
import org.mozilla.javascript.Function
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import java.io.File

/**
 * A custom one-time task backed by `<dataDir>/ok_tasks/<file>.js` (port of ok-script `custom_tasks`).
 * The file is read again on every start, so saved edits apply to the next run.
 */
class ScriptTask(val file: File, header: ScriptHeader) : BaseWWTask() {
    @Volatile
    var header: ScriptHeader = header

    /** Last compile error of the file (shown in the Script page; running it reports the same error). */
    @Volatile
    var compileError: CompileError? = null

    override val taskId: String = ScriptSource.taskId(file.name)
    override val name: String get() = header.name
    override val description: String get() = header.description
    override val groupName: String get() = ScriptSource.GROUP
    override val supportScheduleTask: Boolean get() = true

    override fun run(): Any? {
        val source = file.readText()
        val result = runSource(source, file.name)
        return if (result == false) false else null
    }

    /**
     * Evaluates [source] (top-level code, then `run()` if defined) on the calling (executor) thread.
     * Returns the value of `run()` converted to Kotlin (Boolean false = failed run).
     */
    fun runSource(source: String, fileName: String): Any? {
        logger.info("run script $fileName")
        return JsRuntime.withContext({ executor.checkEnabled() }) { cx ->
            try {
                val scope = ScriptGlobal(this)
                cx.initStandardObjects(scope)
                val api = ScriptApi(this, cx, scope)
                api.install()
                cx.evaluateString(scope, source, fileName, 1, null)
                val run = ScriptableObject.getProperty(scope, "run")
                val r = if (run is Function) run.call(cx, scope, scope, emptyArray()) else null
                if (r == null || r == Scriptable.NOT_FOUND || Undefined.isUndefined(r)) null else api.fromJs(r)
            } catch (t: Throwable) {
                val e = JsRuntime.translate(t, fileName)
                if (e is ScriptError) Log.w("ScriptTask", "${e.message}" + ((e.cause as? org.mozilla.javascript.RhinoException)?.scriptStackTrace?.let { "\n$it" } ?: ""))
                throw e
            }
        }
    }
}
