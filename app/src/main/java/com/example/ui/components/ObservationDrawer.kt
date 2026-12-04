package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checkroom
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.AppMode
import com.example.data.model.ConnectionStatus
import com.example.data.model.KikimoraStatusState
import com.example.data.model.PiModelConfig
import com.example.data.model.StageMediaSource
import com.example.data.model.StageOutfit
import com.example.data.model.UsageSummary
import com.example.ui.theme.KikimoraColors
import java.util.Locale

@Composable
fun ObservationNotebookDrawer(
    mediaSource: StageMediaSource,
    statusState: KikimoraStatusState,
    mode: AppMode,
    draftEnabled: Boolean,
    piModel: PiModelConfig,
    usage: UsageSummary,
    connectionStatus: ConnectionStatus,
    showCloseButton: Boolean,
    onClose: () -> Unit,
    onToggleOutfitPreview: () -> Unit,
    onSwitchMode: (AppMode) -> Unit,
    onSetDraftEnabled: (Boolean) -> Unit,
    onSelectPiModel: (String) -> Unit,
    onClearEntertainmentSession: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KikimoraColors.current
    var showClearConfirm by remember { mutableStateOf(false) }
    var modelDropdownExpanded by remember { mutableStateOf(false) }

    val animatedAffection by animateFloatAsState(
        targetValue = (statusState.affection / 100f).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 450),
        label = "affection_progress"
    )

    Surface(
        color = colors.paperBackground,
        modifier = modifier.fillMaxHeight()
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            // Left hairline border separating drawer from chat area
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(colors.cardBorder)
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Notebook Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.drawer_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.warmBrownTitle
                        )
                        Text(
                            text = if (connectionStatus == ConnectionStatus.DEMO) {
                                "本地演示手账 · 实时同步"
                            } else {
                                "贴身状态记录"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.narrationText
                        )
                    }
                    if (showCloseButton) {
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("close_drawer_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.cd_close_drawer),
                                tint = colors.narrationText
                            )
                        }
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = colors.cardBorder)

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // 1. Top <KikimoraStage> Portrait Showcase Window
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = colors.postcardSurface,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(264.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(10.dp)
                        ) {
                            KikimoraStage(
                                mediaSource = mediaSource,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(top = 4.dp),
                                contentScale = ContentScale.Fit,
                                alignment = Alignment.BottomCenter
                            )

                            Surface(
                                shape = RoundedCornerShape(99.dp),
                                color = colors.paperBackground.copy(alpha = 0.92f),
                                border = BorderStroke(1.dp, colors.cardBorder),
                                modifier = Modifier.align(Alignment.TopStart)
                            ) {
                                Text(
                                    text = mediaSource.outfit.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.warmBrownTitle,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(99.dp),
                                color = colors.userBubble.copy(alpha = 0.95f),
                                border = BorderStroke(1.dp, colors.sakuraAccent.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .clip(RoundedCornerShape(99.dp))
                                    .clickable(onClick = onToggleOutfitPreview)
                                    .testTag("drawer_outfit_preview_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Checkroom,
                                        contentDescription = stringResource(R.string.cd_preview_outfit),
                                        tint = colors.sakuraDeep,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = if (mediaSource.outfit == StageOutfit.MAID) "换看私服" else "换看女仆",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.inkText
                                    )
                                }
                            }
                        }
                    }

                    // 2. 9-Item Status Grid (8 2-col cards + full-width Affection card)
                    NotebookSectionHeader(title = stringResource(R.string.drawer_section_state))

                    val entries = statusState.gridEntries()
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        entries.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                pair.forEach { (label, value) ->
                                    StatusMiniCard(
                                        label = label,
                                        value = value,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (pair.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }

                        // 9th Item: Affection Progress Card
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = colors.postcardSurface,
                            border = BorderStroke(1.dp, colors.cardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Favorite,
                                            contentDescription = null,
                                            tint = colors.sakuraAccent,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "好感度",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.warmBrownTitle
                                        )
                                    }
                                    Text(
                                        text = "${statusState.affection} / 100",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.sakuraDeep
                                    )
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { animatedAffection },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(CircleShape),
                                    color = colors.sakuraAccent,
                                    trackColor = colors.userBubble,
                                    strokeCap = StrokeCap.Round
                                )
                            }
                        }
                    }

                    // 3. Companion Controls (/api/mobile/control)
                    NotebookSectionHeader(title = stringResource(R.string.drawer_section_controls))

                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = colors.postcardSurface,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            // Mode segmented toggle
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "陪伴模式与默认服装",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.narrationText
                                )
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = colors.creamSurface,
                                    border = BorderStroke(1.dp, colors.cardBorder),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        AppMode.entries.forEach { target ->
                                            val selected = mode == target
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (selected) colors.postcardSurface else colors.creamSurface,
                                                border = if (selected) {
                                                    BorderStroke(1.dp, colors.sakuraAccent.copy(alpha = 0.45f))
                                                } else {
                                                    null
                                                },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable { onSwitchMode(target) }
                                                    .testTag("mode_segment_${target.wireValue}")
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(vertical = 9.dp, horizontal = 6.dp),
                                                    horizontalAlignment = Alignment.CenterHorizontally
                                                ) {
                                                    Text(
                                                        text = target.label,
                                                        style = MaterialTheme.typography.labelLarge,
                                                        color = if (selected) colors.warmBrownTitle else colors.narrationText
                                                    )
                                                    Text(
                                                        text = target.wireValue,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = colors.narrationText.copy(alpha = 0.7f)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(thickness = 1.dp, color = colors.cardBorder)

                            // <draft> switch
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "<draft> 草稿思考",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.inkText
                                    )
                                    Text(
                                        text = "回复前先在草稿中整理情绪与动作",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.narrationText
                                    )
                                }
                                Switch(
                                    checked = draftEnabled,
                                    onCheckedChange = onSetDraftEnabled,
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = colors.postcardSurface,
                                        checkedTrackColor = colors.sakuraAccent,
                                        uncheckedThumbColor = colors.postcardSurface,
                                        uncheckedTrackColor = colors.cardBorder,
                                        uncheckedBorderColor = colors.cardBorder
                                    ),
                                    modifier = Modifier.testTag("draft_mode_switch")
                                )
                            }

                            HorizontalDivider(thickness = 1.dp, color = colors.cardBorder)

                            // Pi Model preset dropdown
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "Pi 模型预设",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.narrationText
                                )
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = colors.creamSurface,
                                        border = BorderStroke(1.dp, colors.cardBorder),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { modelDropdownExpanded = true }
                                            .testTag("pi_model_dropdown_trigger")
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = piModel.current,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = colors.inkText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                                contentDescription = "选择 Pi 模型预设",
                                                tint = colors.narrationText
                                            )
                                        }
                                    }

                                    DropdownMenu(
                                        expanded = modelDropdownExpanded,
                                        onDismissRequest = { modelDropdownExpanded = false },
                                        containerColor = colors.postcardSurface
                                    ) {
                                        piModel.presets.forEach { preset ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = preset,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        color = if (preset == piModel.current) {
                                                            colors.warmBrownTitle
                                                        } else {
                                                            colors.inkText
                                                        }
                                                    )
                                                },
                                                onClick = {
                                                    modelDropdownExpanded = false
                                                    onSelectPiModel(preset)
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            // Entertainment-only Clear Short Session button
                            if (mode == AppMode.ENTERTAINMENT) {
                                HorizontalDivider(thickness = 1.dp, color = colors.cardBorder)
                                OutlinedButton(
                                    onClick = { showClearConfirm = true },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, colors.gentleError.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("clear_short_session_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = null,
                                        tint = colors.gentleError,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "清空短会话",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colors.gentleError
                                    )
                                }
                            }
                        }
                    }

                    // 4. Today's Usage & Connection Settings Footer
                    NotebookSectionHeader(title = stringResource(R.string.drawer_section_usage))

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = colors.postcardSurface,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                UsageStatColumn(label = "今日对话", value = "${usage.calls} 次")
                                UsageStatColumn(label = "Tokens", value = formatTokenCount(usage.tokens))
                                UsageStatColumn(
                                    label = "估算费用",
                                    value = String.format(Locale.US, "¥%.2f", usage.costCny)
                                )
                            }

                            HorizontalDivider(thickness = 1.dp, color = colors.cardBorder)

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = colors.creamSurface,
                                border = BorderStroke(1.dp, colors.cardBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(onClick = onOpenSettings)
                                    .testTag("drawer_open_settings_button")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Settings,
                                        contentDescription = stringResource(R.string.cd_open_settings),
                                        tint = colors.warmBrownTitle,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.settings_title),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colors.warmBrownTitle
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = colors.postcardSurface,
            title = {
                Text(
                    text = "清空轻松私服短会话？",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.warmBrownTitle
                )
            },
            text = {
                Text(
                    text = "这会重置当前 entertainment 模式的短会话历史，不会影响日常女仆模式的长期记忆。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkText
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        onClearEntertainmentSession()
                    },
                    modifier = Modifier.testTag("confirm_clear_session_button")
                ) {
                    Text(text = "确认清空", color = colors.gentleError)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(text = "先留着", color = colors.narrationText)
                }
            }
        )
    }
}

@Composable
private fun NotebookSectionHeader(title: String) {
    val colors = KikimoraColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(14.dp)
                .clip(CircleShape)
                .background(colors.sakuraAccent)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.warmBrownTitle
        )
    }
}

@Composable
private fun StatusMiniCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val colors = KikimoraColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.postcardSurface,
        border = BorderStroke(1.dp, colors.cardBorder),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.narrationText
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun UsageStatColumn(label: String, value: String) {
    val colors = KikimoraColors.current
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.narrationText
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge,
            color = colors.inkText
        )
    }
}

private fun formatTokenCount(tokens: Long): String {
    return when {
        tokens >= 1_000_000L -> String.format(Locale.US, "%.1fM", tokens / 1_000_000.0)
        tokens >= 1_000L -> String.format(Locale.US, "%.1fk", tokens / 1_000.0)
        else -> tokens.toString()
    }
}
