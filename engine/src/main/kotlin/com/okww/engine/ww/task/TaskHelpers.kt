package com.okww.engine.ww.task

import com.okww.engine.task.BaseTask
import com.okww.engine.ww.rethrowIfControl

// ok-script BaseTask helpers used by the ported one-time tasks that the Kotlin BaseTask does not offer.

/**
 * ok-script `run_task_by_class`: runs another registered task inside the current one, sharing this task's info
 * panel. Python swaps `task.info = self.info`; the Kotlin `info` map is a `val`, so the caller's info is copied
 * into the target before the run and the target's entries are copied back (through [BaseTask.infoSet]) after it,
 * then the target's own info is restored.
 */
fun <T : BaseTask> BaseTask.runTaskByClass(cls: Class<T>) {
    // Python raises AttributeError on None.info when the task is not registered.
    val task = getTaskByClass(cls) ?: throw IllegalStateException("task ${cls.simpleName} is not registered")
    val oldInfo = synchronized(task.info) { LinkedHashMap(task.info) }
    val shared = synchronized(info) { LinkedHashMap(info) }
    synchronized(task.info) {
        task.info.clear()
        task.info.putAll(shared)
    }
    try {
        task.run()
    } catch (e: Exception) {
        e.rethrowIfControl()
        logError("run_task_by_class $cls", e)
        throw e
    } finally {
        val result = synchronized(task.info) { LinkedHashMap(task.info) }
        for ((k, v) in result) if (shared[k] != v || k !in shared) infoSet(k, v)
        synchronized(task.info) {
            task.info.clear()
            task.info.putAll(oldInfo)
        }
    }
}

/** ok-script `move(x, y)`: moves the pointer (frame pixels) and resets the scene. */
fun BaseTask.move(x: Int, y: Int) {
    executor.interaction.move(x, y)
    executor.resetScene()
}

/**
 * ok-script `add_exit_after_config`. The Kotlin executor does not act on this option (there is no game/app exit on
 * the phone); the key is kept so the option set matches Python.
 */
fun BaseTask.addExitAfterConfig() {
    defaultConfig["Exit After Task"] = false
    configDescription["Exit After Task"] = "Exit the Game and the App after Successfully Executing the Task"
}

/** Python `str.format` with named `{key}` placeholders (no format specs). */
fun String.pyFormat(vararg args: Pair<String, Any?>): String {
    var s = this
    for ((k, v) in args) s = s.replace("{$k}", v.toString())
    return s
}

/** Python `f'{value:g}'` for the small positive values used here. */
fun formatG(value: Double): String =
    if (value == Math.floor(value) && !value.isInfinite()) value.toLong().toString() else value.toString()
