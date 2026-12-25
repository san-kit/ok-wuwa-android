package com.okww.android.engine

/**
 * Resolves the task of a "run task" command (ok-script's `-t` argument, `OK.find_task_by_name`): a 1-based one-time
 * task number as listed on the Tasks page, a class name (`DailyTask`, also as `src.task.DailyTask`), or a task
 * name. Names and class names match case-insensitively, exactly first, then by a unique partial match. Like `-t`
 * with the UI, only one-time tasks (custom scripts included) can be started.
 */
object TaskMatcher {
    sealed interface Result {
        data class Found(val task: TaskInfo) : Result
        data class Error(val message: String) : Result
    }

    fun find(tasks: List<TaskInfo>, query: String): Result {
        val q = query.trim()
        if (q.isEmpty()) return Result.Error("Task name is required")
        val onetime = tasks.filter { !it.isTrigger }
        q.toIntOrNull()?.let { n ->
            return onetime.getOrNull(n - 1)?.let { Result.Found(it) }
                ?: Result.Error("There is no one-time task number $n (1 to ${onetime.size})")
        }
        match(onetime, q)?.let { return it }
        return when (val trigger = match(tasks.filter { it.isTrigger }, q)) {
            is Result.Found -> Result.Error("${trigger.task.name} is a trigger task: enable it on the Triggers page")
            else -> Result.Error("Task not found: $q")
        }
    }

    /** find_task_by_name: null when nothing matches. */
    private fun match(tasks: List<TaskInfo>, query: String): Result? {
        val q = query.lowercase()
        fun pick(matches: List<TaskInfo>): Result? = when (matches.size) {
            0 -> null
            1 -> Result.Found(matches[0])
            else -> Result.Error("Multiple tasks matched \"$query\": ${matches.joinToString(", ") { it.id }}")
        }
        // module path + class name (src.task.DailyTask): the class name decides
        if ('.' in q) pick(tasks.filter { it.id.lowercase() == q.substringAfterLast('.') })?.let { return it }
        pick(tasks.filter { it.name.lowercase() == q || it.id.lowercase() == q })?.let { return it }
        pick(tasks.filter { q in it.name.lowercase() || q in it.id.lowercase() })?.let { return it }
        return null
    }
}
