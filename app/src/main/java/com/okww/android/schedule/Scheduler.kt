package com.okww.android.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.okww.android.App
import com.okww.android.service.EngineService

/**
 * Arms one exact alarm for the earliest enabled schedule. When it fires, every due schedule is started through
 * [EngineService] (which starts the engine if needed) and the alarm is armed again.
 * Like Task Scheduler's StartWhenAvailable, a run missed while the phone was off is started on the next boot.
 */
object Scheduler {
    private const val TAG = "Scheduler"
    const val ACTION_ALARM = "com.okww.android.SCHEDULE_ALARM"

    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 1, Intent(context, ScheduleReceiver::class.java).setAction(ACTION_ALARM),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Sets (or clears) the alarm for the next run. */
    fun rearm(context: Context) {
        val store = App.instance.schedules
        val now = System.currentTimeMillis()
        val next = store.items.value.mapNotNull { it.nextRun(now) }.minOrNull()
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = pendingIntent(context)
        if (next == null) {
            am.cancel(pi)
            Log.i(TAG, "no scheduled run")
            return
        }
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        Log.i(TAG, "next scheduled run ${Schedule.format(next)} (exact=$exact)")
    }

    /** Starts every due schedule, marks it handled, then arms the next alarm. */
    fun runDue(context: Context) {
        val store = App.instance.schedules
        val now = System.currentTimeMillis()
        val due = store.items.value.filter { it.isDue(now) }
        if (due.isNotEmpty()) {
            store.update { list -> list.map { s -> if (due.any { it.id == s.id }) s.copy(handledUntil = now, lastRun = now) else s } }
            for (s in due) {
                Log.i(TAG, "scheduled run: ${com.okww.android.ui.cleanTaskName(s.taskName)} (${s.triggerText()})")
                EngineService.runSchedule(context, s.id)
            }
        }
        rearm(context)
    }
}

/** Alarm, boot, app update and clock changes. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Scheduler.ACTION_ALARM,
            Intent.ACTION_BOOT_COMPLETED,
            -> Scheduler.runDue(context)
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                Scheduler.runDue(context)
                // The update stopped our service but not the root engine: reattach (only if an engine answers with
                // our token), which restarts the engine with this build when it is idle.
                (context.applicationContext as com.okww.android.App).controller.attachIfRunning()
            }
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> Scheduler.rearm(context)
        }
    }
}
