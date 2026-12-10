package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.PairingLinkParser
import com.example.data.model.ConnectionConfig
import com.example.data.BackendRoutes
import com.example.data.model.PingResult
import com.example.ui.theme.KikimoraColors

@Composable
fun ConnectionSettingsDialog(
    config: ConnectionConfig,
    isPinging: Boolean,
    pingResult: PingResult?,
    onDismiss: () -> Unit,
    onTestPing: (String, String) -> Unit,
    onDiscoverLan: () -> Unit,
    onSave: (lanUrl: String, publicUrl: String, token: String, useDemoMode: Boolean) -> Unit
) {
    val colors = KikimoraColors.current
    val clipboard = LocalClipboardManager.current

    var lanUrl by remember(config.lanServerUrl) { mutableStateOf(config.lanServerUrl) }
    var publicUrl by remember(config.publicServerUrl) { mutableStateOf(config.publicServerUrl) }
    var token by remember(config.token) { mutableStateOf(config.token) }
    var useDemoMode by remember(config.useDemoMode) { mutableStateOf(config.useDemoMode) }
    var showToken by remember { mutableStateOf(false) }
    var clipboardFeedback by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = colors.paperBackground,
            border = BorderStroke(1.dp, colors.cardBorder),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.warmBrownTitle
                        )
                        Text(
                            text = "连接同一 Wi‑Fi 上的电脑，或使用电脑生成的外网 HTTPS 地址。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.narrationText
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("close_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭设置",
                            tint = colors.narrationText
                        )
                    }
                }

                // One-tap clipboard import button
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.userBubble.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, colors.sakuraAccent.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "电脑生成配对链接后，复制到手机剪贴板即可导入。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkText
                        )
                        OutlinedButton(
                            onClick = {
                                val clipText = clipboard.getText()?.text
                                val parsed = PairingLinkParser.parse(clipText)
                                if (parsed != null) {
                                    if (parsed.token.isNotBlank() && parsed.token != token && token.isNotBlank()) {
                                        lanUrl = ""
                                        publicUrl = ""
                                    }
                                    if (BackendRoutes.isLanAddress(parsed.serverUrl)) lanUrl = parsed.serverUrl
                                    else publicUrl = parsed.serverUrl
                                    if (parsed.token.isNotBlank()) token = parsed.token
                                    useDemoMode = false
                                    clipboardFeedback = "已成功导入地址${if (parsed.token.isNotBlank()) "与 Token" else ""}！"
                                } else {
                                    clipboardFeedback = "剪贴板里没有识别到有效的 http(s):// 配对链接"
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colors.sakuraAccent.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("import_clipboard_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentPaste,
                                contentDescription = null,
                                tint = colors.sakuraDeep,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "从剪贴板一键导入 URL 和 Token",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.sakuraDeep
                            )
                        }
                        clipboardFeedback?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.warmBrownTitle
                            )
                        }
                    }
                }

                val fieldColors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.sakuraAccent,
                    unfocusedBorderColor = colors.cardBorder,
                    focusedContainerColor = colors.postcardSurface,
                    unfocusedContainerColor = colors.postcardSurface,
                    focusedTextColor = colors.inkText,
                    unfocusedTextColor = colors.inkText,
                    focusedLabelColor = colors.warmBrownTitle,
                    unfocusedLabelColor = colors.narrationText,
                    cursorColor = colors.sakuraAccent
                )

                OutlinedTextField(
                    value = lanUrl,
                    onValueChange = {
                        lanUrl = it
                        if (it.isNotBlank()) useDemoMode = false
                    },
                    label = { Text("局域网地址") },
                    placeholder = { Text("http://电脑的局域网 IP:18783") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lan_server_url_input")
                )

                OutlinedButton(onClick = onDiscoverLan, enabled = !isPinging) {
                    Text("自动搜索局域网电脑")
                }
                if (config.savedLanUrls.isNotEmpty()) {
                    Text(
                        "已记忆的局域网地址\n" + config.savedLanUrls.joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.narrationText
                    )
                }

                OutlinedTextField(
                    value = publicUrl,
                    onValueChange = {
                        publicUrl = it
                        if (it.isNotBlank()) useDemoMode = false
                    },
                    label = { Text("公网 HTTPS 地址") },
                    placeholder = { Text("https://…") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth().testTag("public_server_url_input")
                )
                Text(
                    text = when (config.serverUrl) {
                        "" -> "在家优先连局域网，外出时自动改用公网。"
                        config.lanServerUrl -> "当前通过局域网连接"
                        else -> "当前通过公网连接"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.narrationText
                )

                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("访问令牌 (Bearer Token)") },
                    placeholder = { Text("输入后端配置的访问 Token") },
                    singleLine = true,
                    visualTransformation = if (showToken) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(onClick = { showToken = !showToken }) {
                            Icon(
                                imageVector = if (showToken) {
                                    Icons.Outlined.VisibilityOff
                                } else {
                                    Icons.Outlined.Visibility
                                },
                                contentDescription = "显示或隐藏 Token",
                                tint = colors.narrationText
                            )
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bearer_token_input")
                )

                // Ping Test Button + Result
                val testUrl = if (config.serverUrl == config.lanServerUrl && config.serverUrl.isNotBlank()) {
                    lanUrl.ifBlank { publicUrl }
                } else publicUrl.ifBlank { lanUrl }
                OutlinedButton(
                    onClick = { onTestPing(testUrl, token) },
                    enabled = !isPinging && testUrl.isNotBlank(),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("ping_server_button")
                ) {
                    if (isPinging) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = colors.warmBrownTitle,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("正在测试 /api/mobile/ping …", color = colors.warmBrownTitle)
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.NetworkCheck,
                            contentDescription = null,
                            tint = colors.warmBrownTitle,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("测试连接 (Ping)", color = colors.warmBrownTitle)
                    }
                }

                pingResult?.let { res ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (res.ok) colors.creamSurface else colors.gentleErrorBg,
                        border = BorderStroke(
                            1.dp,
                            if (res.ok) colors.onlineDot.copy(alpha = 0.5f) else colors.gentleError.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = res.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (res.ok) colors.inkText else colors.gentleError,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                        )
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = colors.cardBorder)

                // Built-in Demo Mode toggle
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.postcardSurface,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "使用本地演示模式体验",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.inkText
                            )
                            Text(
                                text = "未开电脑时可本地体验对话分段、状态与双立绘换装",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.narrationText
                            )
                        }
                        Switch(
                            checked = useDemoMode,
                            onCheckedChange = { useDemoMode = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.postcardSurface,
                                checkedTrackColor = colors.sakuraAccent,
                                uncheckedThumbColor = colors.postcardSurface,
                                uncheckedTrackColor = colors.cardBorder,
                                uncheckedBorderColor = colors.cardBorder
                            ),
                            modifier = Modifier.testTag("demo_mode_switch")
                        )
                    }
                }

                Button(
                    onClick = { onSave(lanUrl, publicUrl, token, useDemoMode) },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.warmBrownTitle,
                        contentColor = colors.postcardSurface
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("save_connection_button")
                ) {
                    Text(
                        text = if (useDemoMode || (lanUrl.isBlank() && publicUrl.isBlank())) "进入本地演示模式" else "保存并连接奇奇莫拉",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}
