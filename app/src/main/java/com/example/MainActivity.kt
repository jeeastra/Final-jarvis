package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.JarvisStore
import com.example.ui.JarvisRootScreen
import com.example.ui.MainViewModel
import com.example.ui.theme.JarvisTheme

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        JarvisStore.init(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.parseColor("#05060A")),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.parseColor("#05060A"))
        )
        setContent {
            val uiConfig by viewModel.uiConfig.collectAsStateWithLifecycle()
            JarvisTheme(uiConfig = uiConfig) {
                JarvisRootScreen(viewModel = viewModel)
            }
        }
    }
}
