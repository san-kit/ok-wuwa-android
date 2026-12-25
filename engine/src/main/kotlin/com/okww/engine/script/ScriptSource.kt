package com.okww.engine.script

import java.util.zip.CRC32

/** `// name:` / `// description:` header of a custom script (ok-script task `name` / `description`). */
data class ScriptHeader(val name: String, val description: String)

/**
 * Pure helpers for custom script files (`<dataDir>/ok_tasks/<name>.js`): header parsing, stable task ids, file name
 * validation, the new-task template and replacing the body of `function run()` with recorded code.
 */
object ScriptSource {
    const val GROUP = "Custom Tasks"
    const val ID_PREFIX = "Script_"
    const val EXTENSION = ".js"

    private val headerLine = Regex("""^\s*//\s*([A-Za-z_][\w-]*)\s*:\s?(.*)$""")

    /**
     * Reads `// key: value` lines from the comment block at the top of the file (blank lines allowed; the header
     * ends at the first line that is not a `//` comment). Missing name = file name without `.js`.
     */
    fun parseHeader(source: String, fileName: String): ScriptHeader {
        val values = HashMap<String, String>()
        for (raw in source.removePrefix("\uFEFF").lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (!line.startsWith("//")) break
            val m = headerLine.find(line) ?: continue
            val key = m.groupValues[1].lowercase()
            if (key !in values) values[key] = m.groupValues[2].trim()
        }
        val name = values["name"]?.takeIf { it.isNotBlank() } ?: baseName(fileName)
        return ScriptHeader(name, values["description"].orEmpty())
    }

    fun baseName(fileName: String) = fileName.removeSuffix(EXTENSION)

    /**
     * Stable, unique task id for a script file: `Script_<file name>` with characters outside `[A-Za-z0-9_]`
     * replaced by `_`; when anything had to be replaced a CRC32 of the real file name is appended so that
     * `a b.js` and `a_b.js` get different ids.
     */
    fun taskId(fileName: String): String {
        val base = baseName(fileName)
        val clean = base.replace(Regex("[^A-Za-z0-9_]"), "_")
        if (clean == base && clean.isNotEmpty()) return ID_PREFIX + clean
        val crc = CRC32().apply { update(fileName.toByteArray(Charsets.UTF_8)) }.value
        return ID_PREFIX + clean + "_" + java.lang.Long.toHexString(crc).padStart(8, '0')
    }

    /** Normalises a file name from the app (adds `.js`); throws on names that could escape the folder. */
    fun validateFileName(file: String): String {
        val f = file.trim().let { if (it.endsWith(EXTENSION, ignoreCase = true)) it.dropLast(EXTENSION.length) + EXTENSION else it + EXTENSION }
        val base = baseName(f)
        require(base.isNotBlank()) { "File name is empty" }
        require(!base.startsWith(".")) { "File name must not start with '.'" }
        require(f.none { it == '/' || it == '\\' || it == ':' || it == '\u0000' || it.isISOControl() }) { "File name must not contain / \\ :" }
        require(f.length <= 120) { "File name is too long" }
        return f
    }

    /** ok-script "Create New Task" template. */
    fun newTaskTemplate(name: String, description: String = ""): String {
        val n = name.replace(Regex("[\\r\\n]+"), " ").trim()
        val d = description.replace(Regex("[\\r\\n]+"), " ").trim()
        val js = n.replace("\\", "\\\\").replace("'", "\\'")
        return """
        |// name: $n
        |// description: $d
        |
        |// Runs when the task is started (see Guide for the API).
        |function run() {
        |    log_info('$js started')
        |}
        |""".trimMargin()
    }

    /** Replaces (or adds) the `// name:` header line, used by "Copy Task". */
    fun withName(source: String, name: String): String {
        val lines = source.lines().toMutableList()
        for (i in lines.indices) {
            val t = lines[i].trim()
            if (t.isEmpty()) continue
            if (!t.startsWith("//")) break
            val m = headerLine.find(t) ?: continue
            if (m.groupValues[1].equals("name", ignoreCase = true)) {
                lines[i] = "// name: $name"
                return lines.joinToString("\n")
            }
        }
        return "// name: $name\n$source"
    }

    /**
     * Replaces the body of the top-level `function run() { ... }` with [body] (indented 4 spaces). If there is
     * no `run` function one is appended. Strings, template literals and comments are skipped while matching braces.
     */
    fun replaceRunBody(source: String, body: String): String {
        val indented = body.trimEnd('\n', ' ').lines().joinToString("\n") { if (it.isBlank()) "" else "    $it" }
        val m = Regex("""function\s+run\s*\([^)]*\)\s*\{""").findAll(source).firstOrNull { !inCommentOrString(source, it.range.first) }
        if (m == null) {
            val sep = if (source.isEmpty() || source.endsWith("\n\n")) "" else if (source.endsWith("\n")) "\n" else "\n\n"
            return source + sep + "function run() {\n" + indented + "\n}\n"
        }
        val open = m.range.last
        val close = matchingBrace(source, open) ?: return source.substring(0, open + 1) + "\n" + indented + "\n}\n"
        return source.substring(0, open + 1) + "\n" + indented + "\n" + source.substring(close)
    }

    /** Index of the `}` matching the `{` at [open], or null. */
    fun matchingBrace(s: String, open: Int): Int? {
        var depth = 0
        var i = open
        while (i < s.length) {
            val c = s[i]
            when {
                c == '/' && i + 1 < s.length && s[i + 1] == '/' -> {
                    i = s.indexOf('\n', i).let { if (it < 0) s.length else it }; continue
                }
                c == '/' && i + 1 < s.length && s[i + 1] == '*' -> {
                    i = s.indexOf("*/", i + 2).let { if (it < 0) s.length else it + 2 }; continue
                }
                c == '"' || c == '\'' || c == '`' -> {
                    i = skipString(s, i); continue
                }
                c == '{' -> depth++
                c == '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return null
    }

    private fun skipString(s: String, start: Int): Int {
        val q = s[start]
        var i = start + 1
        while (i < s.length) {
            val c = s[i]
            if (c == '\\') {
                i += 2; continue
            }
            if (c == q) return i + 1
            if (c == '\n' && q != '`') return i + 1
            i++
        }
        return s.length
    }

    private fun inCommentOrString(s: String, pos: Int): Boolean {
        var i = 0
        while (i < pos) {
            val c = s[i]
            when {
                c == '/' && i + 1 < s.length && s[i + 1] == '/' -> {
                    val end = s.indexOf('\n', i).let { if (it < 0) s.length else it }
                    if (pos < end) return true
                    i = end; continue
                }
                c == '/' && i + 1 < s.length && s[i + 1] == '*' -> {
                    val end = s.indexOf("*/", i + 2).let { if (it < 0) s.length else it + 2 }
                    if (pos < end) return true
                    i = end; continue
                }
                c == '"' || c == '\'' || c == '`' -> {
                    val end = skipString(s, i)
                    if (pos < end) return true
                    i = end; continue
                }
            }
            i++
        }
        return false
    }
}
