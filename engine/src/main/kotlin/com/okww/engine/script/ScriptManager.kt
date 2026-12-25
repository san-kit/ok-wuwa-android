package com.okww.engine.script

import com.okww.engine.core.Log
import com.okww.engine.task.TaskExecutor
import java.io.File

/**
 * Loads `<dir>/<name>.js` as one-time [ScriptTask]s (group "Custom Tasks") and keeps the executor's task list in sync
 * when scripts are saved or deleted (ok-script `TaskManager.load_user_tasks` / `reload_task_code`).
 */
class ScriptManager(val dir: File, private val executor: TaskExecutor) {
    private val tag = "Scripts"
    private val lock = Any()

    data class Entry(val file: String, val taskId: String, val name: String, val description: String, val error: CompileError?)

    sealed class SaveResult {
        data class Saved(val file: String, val taskId: String) : SaveResult()
        data class Invalid(val error: CompileError) : SaveResult()
    }

    fun tasks(): List<ScriptTask> = executor.onetimeTasks.filterIsInstance<ScriptTask>()

    private fun files(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(ScriptSource.EXTENSION) && !f.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()

    /** Scans the folder: adds new scripts, updates headers/errors of known ones, removes deleted ones (unless running). */
    fun reload() = synchronized(lock) {
        dir.mkdirs()
        val current = tasks().associateBy { it.file.name }
        val seen = HashSet<String>()
        for (f in files()) {
            seen += f.name
            val source = try {
                f.readText()
            } catch (t: Throwable) {
                Log.w(tag, "cannot read ${f.name}: $t"); continue
            }
            val header = ScriptSource.parseHeader(source, f.name)
            val error = JsRuntime.compileCheck(source, f.name)
            if (error != null) Log.w(tag, "${f.name}: $error")
            val task = current[f.name]
            if (task != null) {
                task.header = header
                task.compileError = error
            } else {
                val t = ScriptTask(f, header).also { it.compileError = error }
                executor.addOnetimeTask(t)
                Log.i(tag, "loaded custom task ${t.taskId} (${f.name})")
            }
        }
        for ((name, task) in current) if (name !in seen) {
            if (executor.removeOnetimeTask(task)) Log.i(tag, "removed custom task ${task.taskId}")
            else Log.w(tag, "${task.taskId} is running, kept until the next reload")
        }
        executor.host.onTaskStateChanged()
    }

    fun list(): List<Entry> = tasks().sortedBy { it.file.name.lowercase() }.map {
        Entry(it.file.name, it.taskId, it.name, it.description, it.compileError)
    }

    private fun fileOf(name: String) = File(dir, ScriptSource.validateFileName(name))

    fun read(file: String): String {
        val f = fileOf(file)
        if (!f.isFile) throw IllegalArgumentException("${f.name} does not exist")
        return f.readText()
    }

    private fun runningTask(fileName: String) = tasks().firstOrNull { it.file.name == fileName && (it.running || executor.currentTask === it) }

    /**
     * Compiles [source] first (a syntax error is returned and nothing is written), then writes the file and reloads.
     * [create]: fail if the file already exists (Create / Copy Task).
     */
    fun save(file: String, source: String, create: Boolean = false): SaveResult = synchronized(lock) {
        val f = fileOf(file)
        if (create && f.exists()) throw IllegalArgumentException("${f.name} already exists")
        runningTask(f.name)?.let { throw IllegalStateException("${it.name} is running; stop it before saving") }
        JsRuntime.compileCheck(source, f.name)?.let { return SaveResult.Invalid(it) }
        dir.mkdirs()
        val tmp = File(dir, ".${f.name}.tmp")
        tmp.writeText(source)
        if (!tmp.renameTo(f)) {
            f.writeText(source); tmp.delete()
        }
        reload()
        SaveResult.Saved(f.name, ScriptSource.taskId(f.name))
    }

    fun delete(file: String) = synchronized(lock) {
        val f = fileOf(file)
        runningTask(f.name)?.let { throw IllegalStateException("${it.name} is running; stop it before deleting") }
        if (!f.exists()) throw IllegalArgumentException("${f.name} does not exist")
        if (!f.delete()) throw IllegalStateException("cannot delete ${f.name}")
        reload()
        // its saved config / info
        executor.configFolder?.let { File(it, "${ScriptSource.taskId(f.name)}.json").delete() }
    }
}
