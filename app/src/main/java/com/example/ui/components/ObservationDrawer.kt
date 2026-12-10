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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checkroom
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.RestartAlt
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.AppMode
import com.example.data.model.ConnectionStatus
import com.example.data.model.KikimoraStatusState
import com.example.data.model.PiModelConfig
import com.example.data.model.PiModelPreset
import com.example.data.model.StageOutfit
import com.example.data.model.UsageSummary
import com.example.pet.PetAssetProvider
import com.example.ui.theme.KikimoraColors
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ObservationNotebookDrawer(
    outfit: StageOutfit,
    assetProvider: PetAssetProvider,
    expressionId: String,
    blushActive: Boolean,
    statusState: KikimoraStatusState,
    mode: AppMode,
    isSwitchingMode: Boolean,
    canSwitchMode: Boolean,
    draftEnabled: Boolean,
    autoPlayVoice: Boolean,
    ttsAvailable: Boolean,
    petScale: Float,
    dragInteractionEnabled: Boolean,
    piModel: PiModelConfig,
    usage: UsageSummary,
    connectionStatus: ConnectionStatus,
    showCloseButton: Boolean,
    onClose: () -> Unit,
    onToggleOutfitPreview: () -> Unit,
    onSwitchMode: (AppMode) -> Unit,
    onSetDraftEnabled: (Boolean) -> Unit,
    onSetAutoPlayVoice: (Boolean) -> Unit,
    onSetPetScale: (Float) -> Unit,
    onSetDragInteractionEnabled: (Boolean) -> Unit,
    onResetPetPosition: () -> Unit,
    onSelectPiModel: (PiModelPreset) -> Unit,
    onClearEntertainmentSession: () -> Unit,
    onOpenSettings: () -> Unit,
    onUploadDiagnostic: () -> Unit,
    isUploadingDiagnostic: Boolean,
    diagnosticNotice: String?,
    updateAction: @Composable () -> Unit = {},
    heartbeatCard: @Composable () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = KikimoraColors.current
    var showClearConfirm by remember { mutableStateOf(false) }
    var modelDropdownExpanded by remember { mutableStateOf(false) }

    val animatedAffection by animateFloatAsState(
        targetValue = (statusState.affection.toFloat() / 100f).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 450),
        label = "affection_progress"
    )

    Surface(
        color = colors.paperBackground,
        modifier = modifier.fillMaxHeight()
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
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
                                "本地演示手账 · 占位桌宠素材"
                            } else {
                                "V3 状态同步 · ${if (assetProvider.hasExternalManifest()) "外部素材包" else "内置占位立绘"}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.narrationText
                        )
                        TextButton(
                            onClick = onUploadDiagnostic,
                            enabled = !isUploadingDiagnostic,
                            modifier = Modifier.testTag("upload_diagnostic_button")
                        ) {
                            Text(if (isUploadingDiagnostic) "正在上传…" else "上传诊断报告")
                        }
                        diagnosticNotice?.let { notice ->
                            Text(notice, style = MaterialTheme.typography.labelSmall, color = colors.narrationText)
                        }
                        updateAction()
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

                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (isSwitchingMode) "正在切换模式…" else "对话模式",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.warmBrownTitle
                    )
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = colors.creamSurface,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(4.dp).selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            AppMode.entries.forEach { target ->
                                val selected = mode == target
                                val shape = RoundedCornerShape(10.dp)
                                Surface(
                                    shape = shape,
                                    color = if (selected) colors.userBubble else colors.creamSurface,
                                    border = if (selected) {
                                        BorderStroke(1.dp, colors.sakuraAccent.copy(alpha = 0.6f))
                                    } else null,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(shape)
                                        .selectable(
                                            selected = selected,
                                            enabled = canSwitchMode,
                                            role = Role.RadioButton,
                                            onClick = { onSwitchMode(target) }
                                        )
                                        .testTag("mode_segment_${target.wireValue}")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = target.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = colors.warmBrownTitle
                                        )
                                        Text(
                                            text = target.subtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.narrationText
                                        )
                                    }
                                }
                            }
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
                    heartbeatCard()

                    // 1. Top <KikimoraStage> Portrait Showcase Window
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = colors.postcardSurface,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(258.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(10.dp)
                        ) {
                            KikimoraStage(
                                outfit = outfit,
                                assetProvider = assetProvider,
                                expressionId = expressionId,
                                blushActive = blushActive,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(top = 4.dp)
                            )

                            Surface(
                                shape = RoundedCornerShape(99.dp),
                                color = colors.paperBackground.copy(alpha = 0.92f),
                                border = BorderStroke(1.dp, colors.cardBorder),
                                modifier = Modifier.align(Alignment.TopStart)
                            ) {
                                Text(
                                    text = outfit.label,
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
                                        text = if (outfit == StageOutfit.MAID) "换看私服" else "换看女仆",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.inkText
                                    )
                                }
                            }
                        }
                    }

                    // 2. 9-Item Status Grid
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
                                        text = "${statusState.affection.toString().removeSuffix(".0")} / 100",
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

                    // 3. Unified Controls Hub (Draft, Pi Model, Pet Scale/Reset, Auto-play Voice)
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

                            // Auto-play Voice switch unified in Observation Notebook
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "语音自动播报",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.inkText
                                    )
                                    Text(
                                        text = when {
                                            connectionStatus == ConnectionStatus.DEMO ->
                                                "演示回复使用预先合成的语音"
                                            ttsAvailable -> "电脑 TTS 就绪 · 每段回复自动播放一次"
                                            else -> "收到真实 audio_url 时生效，关闭仍可手动点播"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.narrationText
                                    )
                                }
                                Switch(
                                    checked = autoPlayVoice,
                                    onCheckedChange = onSetAutoPlayVoice,
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = colors.postcardSurface,
                                        checkedTrackColor = colors.sakuraAccent,
                                        uncheckedThumbColor = colors.postcardSurface,
                                        uncheckedTrackColor = colors.cardBorder,
                                        uncheckedBorderColor = colors.cardBorder
                                    ),
                                    modifier = Modifier.testTag("drawer_autoplay_switch")
                                )
                            }

                            HorizontalDivider(thickness = 1.dp, color = colors.cardBorder)

                            // Drag interaction mode toggle (off = large stage by default)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "桌宠拖曳互动",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.inkText
                                    )
                                    Text(
                                        text = if (dragInteractionEnabled) {
                                            "已开启小窗桌宠 · 可拎起、拖曳与甩飞"
                                        } else {
                                            "平常默认大屏互动 · 单点爪印、双击部位即可反应"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.narrationText
                                    )
                                }
                                Switch(
                                    checked = dragInteractionEnabled,
                                    onCheckedChange = onSetDragInteractionEnabled,
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = colors.postcardSurface,
                                        checkedTrackColor = colors.sakuraAccent,
                                        uncheckedThumbColor = colors.postcardSurface,
                                        uncheckedTrackColor = colors.cardBorder,
                                        uncheckedBorderColor = colors.cardBorder
                                    ),
                                    modifier = Modifier.testTag("drag_interaction_switch")
                                )
                            }

                            HorizontalDivider(thickness = 1.dp, color = colors.cardBorder)

                            // Pet Size Slider & Reset Position
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = if (dragInteractionEnabled) "桌宠立绘大小" else "大屏立绘比例",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.inkText
                                    )
                                    Text(
                                        text = "${(petScale * 100).roundToInt()}%",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.warmBrownTitle
                                    )
                                }
                                Slider(
                                    value = petScale,
                                    onValueChange = onSetPetScale,
                                    valueRange = 0.65f..1.35f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = colors.sakuraAccent,
                                        activeTrackColor = colors.sakuraAccent,
                                        inactiveTrackColor = colors.userBubble
                                    ),
                                    modifier = Modifier.testTag("pet_scale_slider")
                                )
                                if (dragInteractionEnabled) {
                                    OutlinedButton(
                                        onClick = onResetPetPosition,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, colors.cardBorder),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("reset_pet_position_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.RestartAlt,
                                            contentDescription = null,
                                            tint = colors.warmBrownTitle,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "立绘位置复位",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = colors.warmBrownTitle
                                        )
                                    }
                                }
                            }

                            HorizontalDivider(thickness = 1.dp, color = colors.cardBorder)

                            // Pi Model preset dropdown (label + provider/model/thinking)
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
                                                .padding(horizontal = 12.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = piModel.displayLabel,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = colors.inkText,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = buildString {
                                                        append("${piModel.currentProvider} / ${piModel.currentModel}")
                                                        if (!piModel.currentThinking.isNullOrBlank()) {
                                                            append(" · thinking:${piModel.currentThinking}")
                                                        }
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.narrationText,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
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
                                            val isSelected = preset.provider == piModel.currentProvider &&
                                                preset.model == piModel.currentModel
                                            DropdownMenuItem(
                                                text = {
                                                    Column {
                                                        Text(
                                                            text = preset.label,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            color = if (isSelected) colors.warmBrownTitle else colors.inkText
                                                        )
                                                        Text(
                                                            text = buildString {
                                                                append("${preset.provider} / ${preset.model}")
                                                                if (!preset.thinking.isNullOrBlank()) {
                                                                    append(" · ${preset.thinking}")
                                                                }
                                                            },
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = colors.narrationText
                                                        )
                                                    }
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
                    text = "这会发送 reset 指令重置当前 entertainment 模式的短会话历史，不会影响日常女仆模式的长期记忆。",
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
