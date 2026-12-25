package com.okww.android

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.okww.android.engine.EngineClient
import com.okww.android.engine.EngineController
import com.okww.android.schedule.ScheduleStore
import com.okww.android.schedule.Scheduler
import com.okww.android.service.Notifications
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class App : Application() {
    lateinit var settings: AppSettings
        private set
    lateinit var client: EngineClient
        private set
    lateinit var controller: EngineController
        private set
    lateinit var schedules: ScheduleStore
        private set

    private val _inForeground = MutableStateFlow(false)
    /** True while one of the app's activities is started. */
    val inForeground: StateFlow<Boolean> = _inForeground.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        instance = this
        settings = AppSettings(this)
        client = EngineClient()
        controller = EngineController(this, settings, client)
        schedules = ScheduleStore(this)
        Notifications.createChannels(this)
        Scheduler.rearm(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0
            override fun onActivityStarted(activity: Activity) { started++; _inForeground.value = started > 0 }
            override fun onActivityStopped(activity: Activity) { started--; _inForeground.value = started > 0 }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    companion object {
        lateinit var instance: App
            private set
    }
}
