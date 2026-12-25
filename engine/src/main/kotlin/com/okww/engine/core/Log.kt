package com.okww.engine.core

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

enum class LogLevel { DEBUG, INFO, WARN, ERROR }

data class LogRecord(val time: Long, val level: LogLevel, val tag: String, val message: String, val thread: String)

fun interface LogSink {
    fun log(record: LogRecord)
}

/** Minimal logging facade for the engine. Sinks: console, rolling file, IPC stream to the UI. */
object Log {
    @Volatile
    var minLevel: LogLevel = LogLevel.DEBUG
    private val sinks = CopyOnWriteArrayList<LogSink>()

    fun addSink(sink: LogSink) {
        sinks += sink
    }

    fun removeSink(sink: LogSink) {
        sinks -= sink
    }

    fun d(tag: String, msg: String) = emit(LogLevel.DEBUG, tag, msg)
    fun i(tag: String, msg: String) = emit(LogLevel.INFO, tag, msg)
    fun w(tag: String, msg: String) = emit(LogLevel.WARN, tag, msg)
    fun e(tag: String, msg: String, t: Throwable? = null) =
        emit(LogLevel.ERROR, tag, if (t != null) "$msg\n${stackTrace(t)}" else msg)

    fun stackTrace(t: Throwable): String = StringWriter().also { t.printStackTrace(PrintWriter(it)) }.toString()

    private fun emit(level: LogLevel, tag: String, msg: String) {
        if (level < minLevel) return
        val r = LogRecord(System.currentTimeMillis(), level, tag, msg, Thread.currentThread().name)
        for (s in sinks) {
            try {
                s.log(r)
            } catch (_: Throwable) {
            }
        }
    }

    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    fun format(r: LogRecord): String = synchronized(fmt) { "${fmt.format(Date(r.time))} ${r.level.name.first()} ${r.thread} ${r.tag}: ${r.message}" }

    val consoleSink = LogSink { println(format(it)) }

    /** Appends to a daily file in [dir] (ok-ww.log style). */
    class FileSink(private val dir: File, private val prefix: String = "okww") : LogSink {
        private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        private var currentDay = ""
        private var writer: PrintWriter? = null

        @Synchronized
        override fun log(record: LogRecord) {
            val day = dayFmt.format(Date(record.time))
            if (day != currentDay || writer == null) {
                writer?.close()
                dir.mkdirs()
                writer = PrintWriter(java.io.FileOutputStream(File(dir, "$prefix-$day.log"), true).bufferedWriter(), true)
                currentDay = day
                // prune logs older than 7 days
                dir.listFiles()?.filter { it.name.startsWith(prefix) && System.currentTimeMillis() - it.lastModified() > 7L * 86400_000 }?.forEach { it.delete() }
            }
            writer?.println(format(record))
        }
    }
}

/** Per-class logger like ok-script's Logger.get_logger. */
class Logger(private val tag: String) {
    fun debug(msg: String) = Log.d(tag, msg)
    fun info(msg: String) = Log.i(tag, msg)
    fun warning(msg: String) = Log.w(tag, msg)
    fun error(msg: String, t: Throwable? = null) = Log.e(tag, msg, t)
}
