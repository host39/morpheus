package com.host39.morpheus

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.host39.morpheus.ui.MorpheusApp
import com.host39.morpheus.ui.MorpheusTheme
import com.host39.morpheus.ui.isDark

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as MorpheusApplication
        app.startUnlocked()
        setContent {
            val library by app.libraries.current.collectAsStateWithLifecycle()
            val preferences by library.settings.preferences.collectAsStateWithLifecycle()
            val dark = preferences.theme.isDark()
            // The icons of the system follow the theme of the app, not the one of the phone.
            LaunchedEffect(dark) {
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(bars, bars)
            }
            MorpheusTheme(dark, preferences.accent) { MorpheusApp() }
        }
    }
}
