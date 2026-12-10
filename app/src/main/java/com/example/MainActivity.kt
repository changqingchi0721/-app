package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import com.example.heartbeat.HeartbeatInboxWorker
import com.example.heartbeat.HeartbeatNotifications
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

    override fun onCreate(savedInstanceState: Bundle?) {
        AppDiagnostics.install(applicationContext)
        AppDiagnostics.record(AppDiagnostics.Event.ACTIVITY_START)
        super.onCreate(savedInstanceState)
        HeartbeatNotifications(this).createChannels()
        HeartbeatInboxWorker.schedule(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )

        handleIncomingIntent(intent)

        setContent {
            KikimoraTheme {
                CompanionScreen(viewModel = companionViewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onPause() {
        super.onPause()
        companionViewModel.setHeartbeatForeground(false)
    }

    override fun onResume() {
        super.onResume()
        companionViewModel.setHeartbeatForeground(true)
        companionViewModel.onAppResumed()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == HeartbeatNotifications.OPEN_HEARTBEAT) {
            val id = intent.getStringExtra("id")
            val seq = intent.getLongExtra("seq", 0)
            if (id != null && seq > 0) companionViewModel.openHeartbeat(seq, id)
            return
        }
        val dataStr = intent?.dataString ?: return
        companionViewModel.handleIncomingPairingLink(dataStr)
    }
}
