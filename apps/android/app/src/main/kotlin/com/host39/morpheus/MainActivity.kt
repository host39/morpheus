package com.host39.morpheus

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.host39.morpheus.ui.MorpheusApp
import com.host39.morpheus.ui.MorpheusTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        (application as MorpheusApplication).sync.start()
        setContent { MorpheusTheme { MorpheusApp() } }
    }
}
