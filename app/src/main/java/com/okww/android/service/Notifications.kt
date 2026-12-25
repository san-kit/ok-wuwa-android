package com.okww.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import androidx.core.app.NotificationCompat
import com.okww.android.R
import com.okww.android.engine.ConnectionStatus
import com.okww.android.engine.EngineNotification
import com.okww.android.engine.EngineState
import com.okww.android.ui.MainActivity

object Notifications {
    const val CHANNEL_STATUS = "engine_status"
    const val CHANNEL_EVENTS = "engine_events"
    const val CHANNEL_ERRORS = "engine_errors"
    const val CHANNEL_MESSAGES = "engine_messages"
    /** How long a short message stays (the PC tool shows its toasts for 8 s). */
    private const val MESSAGE_TIMEOUT_MS = 8_000L
    const val ID_STATUS = 1
    private var nextEventId = 100

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_STATUS, "Engine status", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Persistent notification while the engine connection is active"
                    setShowBadge(false)
                },
                NotificationChannel(CHANNEL_EVENTS, "Task messages", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Messages sent by tasks (e.g. task finished)"
                },
                NotificationChannel(CHANNEL_MESSAGES, "Short messages", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Short task messages such as \"Stopped\", removed after 8 seconds"
                    setShowBadge(false)
                },
                NotificationChannel(CHANNEL_ERRORS, "Task errors", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Errors reported by the engine"
                    enableLights(true)
                    lightColor = Color.RED
                },
            )
        )
    }

    private fun openAppIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun serviceAction(context: Context, action: String, req: Int): PendingIntent = PendingIntent.getService(
        context, req,
        Intent(context, EngineService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun status(context: Context, status: ConnectionStatus, state: EngineState?, log: String?, engineStopped: Boolean = false): Notification {
        val current = state?.task(state.currentTask)
        val title = when (status) {
            ConnectionStatus.Connected -> when {
                state?.paused == true -> "Engine paused"
                current != null -> "Running: ${current.name}"
                else -> "Engine idle"
            }
            ConnectionStatus.Connecting -> "Connecting to the engine…"
            ConnectionStatus.Reconnecting ->
                if (engineStopped) "Engine stopped — open the app to start it again" else "Engine disconnected — reconnecting…"
            ConnectionStatus.Idle -> "Engine not connected"
        }
        val text = when {
            status != ConnectionStatus.Connected -> null
            !log.isNullOrBlank() -> log
            state?.game?.inFront == false -> "Game is not in front"
            else -> state?.triggerTasks?.count { it.enabled }?.let { "$it trigger task(s) enabled" }
        }
        val b = NotificationCompat.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_engine)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openAppIntent(context))
        if (status == ConnectionStatus.Connected) {
            if (current != null) b.addAction(0, "Stop task", serviceAction(context, EngineService.ACTION_STOP_TASK, 1))
            if (state?.paused == true) b.addAction(0, "Resume", serviceAction(context, EngineService.ACTION_RESUME, 2))
            else b.addAction(0, "Pause", serviceAction(context, EngineService.ACTION_PAUSE, 3))
        }
        b.addAction(0, "Disconnect", serviceAction(context, EngineService.ACTION_DISCONNECT, 4))
        return b.build()
    }

    fun postEvent(context: Context, n: EngineNotification) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        val channel = when {
            !n.tray -> CHANNEL_MESSAGES
            n.error -> CHANNEL_ERRORS
            else -> CHANNEL_EVENTS
        }
        val b = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_engine)
            .setContentTitle(n.title.ifBlank { if (n.error) "Error" else "OK-WUWA" })
            .setContentText(n.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(n.message))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
        if (!n.tray) {
            b.setTimeoutAfter(MESSAGE_TIMEOUT_MS).setSilent(true).setPriority(NotificationCompat.PRIORITY_LOW)
            if (n.error) b.setColor(Color.rgb(0xE5, 0x39, 0x35))
        } else if (n.error) {
            b.setColor(Color.rgb(0xE5, 0x39, 0x35)).setColorized(false)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
        }
        nm.notify(nextEventId++, b.build())
    }
}
