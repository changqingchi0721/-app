package com.example.ui.components

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.heartbeat.HeartbeatNotifications
import com.example.ui.CompanionUiState
import com.example.ui.CompanionViewModel
import org.json.JSONObject

@Composable
internal fun HeartbeatSettingsCard(state: CompanionUiState, viewModel: CompanionViewModel) {
    val context = LocalContext.current
    val notifications = remember(context) { HeartbeatNotifications(context) }
    var allowed by remember(notifications) { mutableStateOf(notifications.alertsAllowed()) }
    var permissionRequested by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissionRequested = true
        allowed = notifications.alertsAllowed()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = notifications.alertsAllowed() }

    val connected = state.isUsingRealBackend && state.config.serverUrl.isNotBlank()
    LaunchedEffect(state.config.serverUrl, state.config.token, connected) {
        if (connected) viewModel.refreshHeartbeatConfig()
    }
    val config = state.heartbeatConfig
    val canEdit = connected && config != null && !state.heartbeatBusy
    var editQuietHours by remember { mutableStateOf(false) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("自主唤醒（心跳模式）", style = MaterialTheme.typography.titleMedium)
            Text(if (allowed) "通知已允许" else "通知未允许")
            if (!allowed) {
                TextButton(onClick = {
                    if (Build.VERSION.SDK_INT >= 33 && !permissionRequested &&
                        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                        android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    }
                }) { Text("允许通知") }
            }
            Text("iQOO / OriginOS 锁屏提醒：在系统「电池 → 后台耗电管理」允许后台高耗电。",
                style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("启用自主唤醒", Modifier.weight(1f))
                Switch(checked = config?.enabled == true, enabled = canEdit,
                    onCheckedChange = { viewModel.setHeartbeatConfig(JSONObject().put("enabled", it)) })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("实时陪伴保活（秒达）", Modifier.weight(1f))
                Switch(checked = state.heartbeatKeepalive,
                    enabled = !state.heartbeatBusy && (state.heartbeatKeepalive || connected && allowed),
                    onCheckedChange = viewModel::setHeartbeatKeepalive)
            }
            Text("关闭实时陪伴时，系统约每 15 分钟检查通知。", style = MaterialTheme.typography.bodySmall)
            val quietStart = config?.quietStart ?: "23:30"
            val quietEnd = config?.quietEnd ?: "08:00"
            TextButton(enabled = canEdit, onClick = { editQuietHours = true }) {
                Text("免打扰 $quietStart ~ $quietEnd")
            }
            Text("仅约定提醒 ＋ 每日 ${config?.dailyMin ?: 2}~${config?.dailyMax ?: 3} 次随机想念",
                style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = connected && allowed && !state.heartbeatBusy, onClick = viewModel::testHeartbeat) {
                Text("立即测试一次唤醒")
            }
            if (connected && config == null && !state.heartbeatBusy) {
                TextButton(onClick = viewModel::refreshHeartbeatConfig) { Text("重新读取心跳设置") }
            }
            state.heartbeatNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }

    if (editQuietHours && config != null) {
        var start by remember(config.quietStart) { mutableStateOf(config.quietStart) }
        var end by remember(config.quietEnd) { mutableStateOf(config.quietEnd) }
        val timeFormat = Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")
        AlertDialog(onDismissRequest = { editQuietHours = false }, title = { Text("免打扰时段") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(start, { start = it.take(5) }, label = { Text("开始 HH:mm") }, singleLine = true)
                    OutlinedTextField(end, { end = it.take(5) }, label = { Text("结束 HH:mm") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(enabled = canEdit && timeFormat.matches(start) && timeFormat.matches(end), onClick = {
                    viewModel.setHeartbeatConfig(JSONObject().put("quiet_start", start).put("quiet_end", end))
                    editQuietHours = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editQuietHours = false }) { Text("取消") } })
    }
}
