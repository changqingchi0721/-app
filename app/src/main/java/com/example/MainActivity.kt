package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.ui.CompanionScreen
import com.example.ui.CompanionViewModel
import com.example.ui.theme.KikimoraTheme
import com.example.util.AppDiagnostics

class MainActivity : ComponentActivity() {

    private val companionViewModel: CompanionViewModel by viewModels()
    private var hasPausedOnce = false

    override fun onCreate(savedInstanceState: Bundle?) {
        AppDiagnostics.install(applicationContext)
        AppDiagnostics.record(AppDiagnostics.Event.ACTIVITY_START)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )

        handlePairingIntent(intent)

        setContent {
            KikimoraTheme {
                CompanionScreen(viewModel = companionViewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePairingIntent(intent)
    }

    override fun onPause() {
        super.onPause()
        hasPausedOnce = true
    }

    override fun onResume() {
        super.onResume()
        if (hasPausedOnce) {
            companionViewModel.onAppResumed()
        }
    }

    private fun handlePairingIntent(intent: Intent?) {
        val dataStr = intent?.dataString ?: return
        companionViewModel.handleIncomingPairingLink(dataStr)
    }
}
