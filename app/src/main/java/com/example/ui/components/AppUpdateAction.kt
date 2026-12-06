package com.example.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.example.update.AndroidRelease
import com.example.update.AppUpdater
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AppUpdateAction(baseUrl: String, token: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var release by remember(token) { mutableStateOf<AndroidRelease?>(null) }
    var ready by remember(token) { mutableStateOf<File?>(null) }
    var notice by remember(token) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var percent by remember { mutableStateOf<Int?>(null) }

    Column {
        TextButton(
            enabled = !busy && baseUrl.isNotBlank() && token.isNotBlank(),
            modifier = Modifier.testTag("check_app_update"),
            onClick = {
                busy = true
                percent = null
                notice = null
                scope.launch {
                    try {
                        val downloaded = ready
                        val available = release
                        if (downloaded != null) {
                            notice = if (AppUpdater.openInstaller(context, downloaded)) {
                                "请在系统安装页面确认覆盖更新"
                            } else {
                                "允许此 App 安装更新后，返回点击「安装更新」"
                            }
                        } else if (available != null) {
                            percent = 0
                            ready = AppUpdater.download(context, baseUrl, token, available) { completed ->
                                scope.launch { if (busy) percent = completed }
                            }
                            notice = if (AppUpdater.openInstaller(context, checkNotNull(ready))) {
                                "更新已校验，请在系统安装页面确认"
                            } else {
                                "允许此 App 安装更新后，返回点击「安装更新」"
                            }
                        } else {
                            release = AppUpdater.check(baseUrl, token)
                            notice = release?.let {
                                val mb = ((it.patch?.bytes ?: it.bytes) + 1_048_575L) / 1_048_576L
                                "发现 ${it.versionName}，下载约 ${mb} MB，支持续传"
                            }
                                ?: "当前没有可用的新版本"
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        notice = if (release != null && ready == null) {
                            "下载未完成，再点「下载更新」可以继续。"
                        } else error.localizedMessage ?: "更新失败，请稍后重试"
                    } finally {
                        percent = null
                        busy = false
                    }
                }
            }
        ) {
            Text(when {
                busy -> percent?.let { "正在下载 $it%" } ?: "正在检查…"
                ready != null -> "安装更新"
                release != null -> "下载更新 ${release?.versionName}"
                else -> "检查 App 更新"
            })
        }
        notice?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
    }
}
