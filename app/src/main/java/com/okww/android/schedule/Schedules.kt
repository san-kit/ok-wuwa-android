package com.okww.android.schedule

import android.content.Context
import androidx.core.content.edit
import com.okww.android.engine.EngineJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.UUID

/**
 * Port of ok-script's Schedule page (`ScheduleTaskTab` + `windows_schedule.py`). On Windows a schedule is a Task
 * Scheduler entry that starts the app with `-t N [-e]`; here it is an exact alarm that starts the engine and the task.
 * The trigger semantics are the same as the generated Task Scheduler XML:
 * Daily every day, Weekly every Monday, Monthly on day 1, Once at the next HH:mm, Custom every N days or N hours,
 * all at the chosen local time, counted from the day the schedule was created.
 */
@Serializable
enum class TriggerType(val label: String) {
    Daily("Daily"), Weekly("Weekly"), Monthly("Monthly"), Once("Once"), Custom("Custom");
}

/** One-time tasks with `support_schedule_task = True` in the original, used while the engine is not connected. */
val SCHEDULABLE_FALLBACK = linkedMapOf(
    "DailyTask" to "Daily Task",
    "NightmareNestTask" to "Nightmare Nest Task",
    "TacetTask" to "Tacet Suppression",
    "ForgeryTask" to "Forgery Challenge",
    "SimulationTask" to "Simulation Challenge",
)

@Serializable
data class Schedule(
    val id: String = UUID.randomUUID().toString(),
    val taskId: String,
    val taskName: String,
    val trigger: TriggerType = TriggerType.Daily,
    val hour: Int = 9,
    val minute: Int = 0,
    val intervalDays: Int = 0,
    val intervalHours: Int = 0,
    /** ExecutionTimeLimit in hours, 0 = unlimited. */
    val timeoutHours: Int = 0,
    /** `-e`: exit the game and the app after the task is done. */
    val autoExit: Boolean = true,
    val enabled: Boolean = true,
    /** StartBoundary: the first possible run (epoch ms). */
    val start: Long = 0,
    /** Occurrences up to this time (epoch ms) are done or were skipped (before creation, while disabled). */
    val handledUntil: Long = 0,
    /** When this schedule last started its task (epoch ms, 0 = never). */
    val lastRun: Long = 0,
) {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val time: LocalTime get() = LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
    private val startDate: LocalDate get() = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()

    private fun at(date: LocalDate): ZonedDateTime = ZonedDateTime.of(date, time, zone)

    /** Latest occurrence at or before [t] (epoch ms), or null. */
    fun occurrenceAtOrBefore(t: Long): Long? {
        if (t < start) return null
        val now = Instant.ofEpochMilli(t).atZone(zone)
        val today = now.toLocalDate()
        fun onOrBefore(candidate: LocalDate, step: (LocalDate) -> LocalDate): Long? {
            var d = candidate
            var guard = 0
            while (guard++ < 1000) {
                if (d.isBefore(startDate)) return null
                val ms = at(d).toInstant().toEpochMilli()
                if (ms <= t && ms >= start) return ms
                d = step(d)
            }
            return null
        }
        return when (effectiveTrigger()) {
            TriggerType.Daily -> onOrBefore(today) { it.minusDays(1) }
            TriggerType.Weekly -> onOrBefore(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))) { it.minusWeeks(1) }
            TriggerType.Monthly -> onOrBefore(today.withDayOfMonth(1)) { it.minusMonths(1).withDayOfMonth(1) }
            TriggerType.Once -> start.takeIf { it <= t }
            TriggerType.Custom -> if (intervalDays > 0) {
                val days = ChronoUnit.DAYS.between(startDate, today)
                onOrBefore(startDate.plusDays(days - Math.floorMod(days, intervalDays.toLong()))) { it.minusDays(intervalDays.toLong()) }
            } else {
                val step = intervalHours * 3_600_000L
                start + (t - start) / step * step
            }
        }
    }

    /** Earliest occurrence after [t] (epoch ms), or null (a Once schedule that already ran). */
    fun occurrenceAfter(t: Long): Long? {
        val from = maxOf(t, start - 1)
        val now = Instant.ofEpochMilli(from).atZone(zone)
        val today = now.toLocalDate()
        fun firstAfter(candidate: LocalDate, step: (LocalDate) -> LocalDate): Long? {
            var d = candidate
            var guard = 0
            while (guard++ < 1000) {
                val ms = at(d).toInstant().toEpochMilli()
                if (ms > from && ms >= start) return ms
                d = step(d)
            }
            return null
        }
        return when (effectiveTrigger()) {
            TriggerType.Daily -> firstAfter(maxOf(today, startDate)) { it.plusDays(1) }
            TriggerType.Weekly -> firstAfter(maxOf(today, startDate).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY))) { it.plusWeeks(1) }
            TriggerType.Monthly -> {
                val base = maxOf(today, startDate)
                firstAfter(if (base.dayOfMonth == 1) base else base.plusMonths(1).withDayOfMonth(1)) { it.plusMonths(1).withDayOfMonth(1) }
            }
            TriggerType.Once -> start.takeIf { it > from }
            TriggerType.Custom -> if (intervalDays > 0) {
                val base = maxOf(today, startDate)
                val days = ChronoUnit.DAYS.between(startDate, base)
                val rem = Math.floorMod(days, intervalDays.toLong())
                firstAfter(if (rem == 0L) base else base.plusDays(intervalDays - rem)) { it.plusDays(intervalDays.toLong()) }
            } else {
                val step = intervalHours * 3_600_000L
                if (from < start) start else start + ((from - start) / step + 1) * step
            }
        }
    }

    /** Custom without an interval falls back to daily, as in `_get_trigger_xml`. */
    fun effectiveTrigger(): TriggerType =
        if (trigger == TriggerType.Custom && intervalDays <= 0 && intervalHours <= 0) TriggerType.Daily else trigger

    /** The next run of an enabled schedule, or null. */
    fun nextRun(now: Long = System.currentTimeMillis()): Long? =
        if (!enabled) null else occurrenceAfter(maxOf(now, handledUntil))

    /** True when an occurrence passed that has not run yet (the alarm time, or a run missed while the phone was off). */
    fun isDue(now: Long = System.currentTimeMillis()): Boolean {
        if (!enabled) return false
        val prev = occurrenceAtOrBefore(now) ?: return false
        return prev > handledUntil
    }

    fun triggerText(): String = when (effectiveTrigger()) {
        TriggerType.Weekly -> "Weekly (Mon)"
        TriggerType.Monthly -> "Monthly (day 1)"
        TriggerType.Custom -> buildString {
            append("Every ")
            if (intervalDays > 0) append("$intervalDays d") else append("$intervalHours h")
        }
        else -> effectiveTrigger().label
    } + " at %02d:%02d".format(hour, minute)

    companion object {
        /** A new schedule. StartBoundary is today at HH:mm; Once moves to tomorrow if that time has passed. */
        fun create(
            taskId: String, taskName: String, trigger: TriggerType, hour: Int, minute: Int,
            intervalDays: Int, intervalHours: Int, timeoutHours: Int, autoExit: Boolean,
            enabled: Boolean = true, id: String = UUID.randomUUID().toString(),
            now: Long = System.currentTimeMillis(),
        ): Schedule {
            val zone = ZoneId.systemDefault()
            val nowDt = Instant.ofEpochMilli(now).atZone(zone)
            var startDt = LocalDateTime.of(nowDt.toLocalDate(), LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))).atZone(zone)
            if (trigger == TriggerType.Once && !startDt.isAfter(nowDt)) startDt = startDt.plusDays(1)
            return Schedule(
                id = id, taskId = taskId, taskName = taskName, trigger = trigger,
                hour = hour.coerceIn(0, 23), minute = minute.coerceIn(0, 59),
                intervalDays = intervalDays.coerceIn(0, 365), intervalHours = intervalHours.coerceIn(0, 23),
                timeoutHours = timeoutHours.coerceIn(0, 12), autoExit = autoExit, enabled = enabled,
                start = startDt.toInstant().toEpochMilli(), handledUntil = now,
            )
        }

        private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        fun format(ms: Long): String = fmt.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    }
}

/** Persistent list of schedules (app preferences). */
class ScheduleStore(context: Context) {
    private val prefs = context.getSharedPreferences("okww_schedules", Context.MODE_PRIVATE)
    private val serializer = ListSerializer(Schedule.serializer())
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<Schedule>> = _items.asStateFlow()

    private fun load(): List<Schedule> = runCatching {
        EngineJson.decodeFromString(serializer, prefs.getString(KEY, null) ?: "[]")
    }.getOrDefault(emptyList())

    /** Re-reads the list (another component, e.g. the alarm receiver, may have changed it). */
    fun reload() {
        _items.value = load()
    }

    @Synchronized
    fun update(transform: (List<Schedule>) -> List<Schedule>) {
        val next = transform(load())
        prefs.edit(commit = true) { putString(KEY, EngineJson.encodeToString(serializer, next)) }
        _items.value = next
    }

    fun get(id: String): Schedule? = _items.value.firstOrNull { it.id == id } ?: load().firstOrNull { it.id == id }

    companion object {
        private const val KEY = "schedules"
    }
}
