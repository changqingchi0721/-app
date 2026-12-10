package com.example.heartbeat

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.BackendApiClient
import com.example.data.BackendRoutes
import com.example.data.SettingsRepository
import com.example.data.model.SseEvent
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class HeartbeatInboxWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val config = SettingsRepository(applicationContext).configFlow.first()
        if (config.useDemoMode || !config.hasEndpoint) return Result.success()
        return try {
            val base = BackendRoutes(applicationContext).select(config)
            if (base.isNotBlank()) HeartbeatDelivery.notifyInbox(applicationContext, api, base, config.token)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        private val api = BackendApiClient()

        internal fun schedule(context: Context) {
            val work = PeriodicWorkRequestBuilder<HeartbeatInboxWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("heartbeat-inbox", ExistingPeriodicWorkPolicy.KEEP, work)
        }
    }
}

class HeartbeatForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val api = BackendApiClient()

    override fun onCreate() {
        super.onCreate()
        val notifications = HeartbeatNotifications(this)
        notifications.createChannels()
        val ongoing = notifications.ongoing()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(HeartbeatNotifications.KEEPALIVE_ID, ongoing, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(HeartbeatNotifications.KEEPALIVE_ID, ongoing)
        }
        scope.launch {
            val routes = BackendRoutes(this@HeartbeatForegroundService)
            val settings = SettingsRepository(this@HeartbeatForegroundService)
            val pairings = settings.configFlow.map {
                it.takeIf { config -> !config.useDemoMode && config.hasEndpoint }?.let { config ->
                    Triple(config.lanServerUrl, config.publicServerUrl, config.token)
                }
            }.distinctUntilChanged()
            combine(routes.changes(), pairings, settings.heartbeatKeepalive) { network, pairing, enabled ->
                Triple(network, pairing, enabled)
            }.collectLatest { (network, pairing, enabled) ->
                if (!enabled || pairing == null) {
                    stopSelf()
                    return@collectLatest
                }
                if (network.network == null) return@collectLatest
                var backoff = 1_000L
                while (isActive) {
                    val connectedAt = SystemClock.elapsedRealtime()
                    try {
                        val config = settings.configFlow.first()
                        val base = routes.select(config)
                        if (base.isNotBlank()) {
                            api.openHeartbeatPoll(base, config.token).collect { event ->
                                if (event is SseEvent.Connected || event is SseEvent.HeartbeatReply) {
                                    HeartbeatDelivery.notifyInbox(this@HeartbeatForegroundService, api, base, config.token)
                                    if (event is SseEvent.HeartbeatReply) backoff = 1_000L
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Retry after a transient API or network failure.
                    }
                    if (SystemClock.elapsedRealtime() - connectedAt >= 30_000L) backoff = 1_000L
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(60_000L)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        internal fun setRunning(context: Context, enabled: Boolean) {
            val intent = Intent(context, HeartbeatForegroundService::class.java)
            if (enabled) ContextCompat.startForegroundService(context, intent)
            else context.stopService(intent)
        }
    }
}
