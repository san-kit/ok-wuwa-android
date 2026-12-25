package com.okww.android.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.okww.android.App

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as App
        // Reattach to an engine that is already running (no root needed for this).
        if (savedInstanceState == null) {
            if (app.settings.autoStartGame.value) app.controller.autoStartGame() else app.controller.attachIfRunning()
        }
        setContent {
            val theme by app.settings.theme.collectAsStateWithLifecycle()
            OkWwTheme(theme) { AppRoot(app) }
        }
    }
}
