package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Checkroom
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.audio.VoicePlaybackState
import com.example.audio.VoicePlayerManager
import com.example.data.model.AppMode
import com.example.data.model.ChatMessage
import com.example.data.model.ConnectionStatus
import com.example.data.model.KikimoraStatusState
import com.example.data.model.SegmentKind
import com.example.data.model.StageOutfit
import com.example.data.model.StageScene
import com.example.pet.PetAssetProvider
import com.example.pet.PetMotionController
import com.example.ui.theme.KikimoraColors
import com.example.util.PreparedImageAttachment

@Composable
fun KikimoraTopBar(
    connectionStatus: ConnectionStatus,
    statusState: KikimoraStatusState,
    stageScene: StageScene,
    onOpenScenePicker: () -> Unit,
    autoPlayVoice: Boolean,
    isStageExpanded: Boolean,
    showDrawerButton: Boolean,
    onToggleStage: () -> Unit,
    onToggleAutoPlay: () -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val colors = KikimoraColors.current
    val pulseTransition = rememberInfiniteTransition(label = "online_dot_pulse")
    val dotAlpha by pulseTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot_alpha"
    )

    val (dotColor, statusText) = when (connectionStatus) {
        ConnectionStatus.CONNECTED -> colors.onlineDot to stringResource(R.string.connected_badge)
        ConnectionStatus.DEMO -> colors.demoDot to stringResource(R.string.demo_mode_badge)
        ConnectionStatus.CONNECTING, ConnectionStatus.RECONNECTING ->
            colors.demoDot to stringResource(R.string.reconnecting_badge)
        ConnectionStatus.OFFLINE -> colors.gentleError to "离线"
    }

    Surface(
        color = colors.paperBackground.copy(alpha = 0.96f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onToggleStage)
                        .padding(vertical = 2.dp, horizontal = 2.dp)
                        .testTag("header_stage_toggle"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(R.string.character_name),
                                style = MaterialTheme.typography.titleLarge,
                                color = colors.warmBrownTitle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = CircleShape,
                                color = colors.creamSurface,
                                border = BorderStroke(1.dp, colors.cardBorder),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(onClick = onOpenSettings)
                                    .testTag("header_status_badge")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.5.dp)
                                            .alpha(dotAlpha)
                                            .clip(CircleShape)
                                            .background(dotColor)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = statusText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.narrationText
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = colors.postcardSurface,
                            border = BorderStroke(1.dp, colors.cardBorder),
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .clickable(onClick = onOpenScenePicker)
                                .testTag("header_scene_picker_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 9.dp, end = 5.dp, top = 3.dp, bottom = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${stageScene.label} · ${statusState.activity}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.narrationText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = "切换场景",
                                    tint = colors.narrationText.copy(alpha = 0.7f),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.width(4.dp))

                IconButton(
                    onClick = onToggleAutoPlay,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("toggle_autoplay_button")
                ) {
                    Icon(
                        imageVector = if (autoPlayVoice) {
                            Icons.AutoMirrored.Rounded.VolumeUp
                        } else {
                            Icons.AutoMirrored.Rounded.VolumeOff
                        },
                        contentDescription = stringResource(R.string.cd_toggle_autoplay),
                        tint = if (autoPlayVoice) colors.sakuraAccent else colors.narrationText
                    )
                }

                if (showDrawerButton) {
                    IconButton(
                        onClick = onOpenDrawer,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("open_drawer_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoStories,
                            contentDescription = stringResource(R.string.cd_open_drawer),
                            tint = colors.warmBrownTitle
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleStage)
                    .padding(vertical = 1.dp)
                    .testTag("stage_pull_handle"),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(26.dp)
                            .height(2.dp)
                            .clip(CircleShape)
                            .background(colors.cardBorder)
                    )
                    Icon(
                        imageVector = if (isStageExpanded) {
                            Icons.Rounded.KeyboardArrowUp
                        } else {
                            Icons.Rounded.KeyboardArrowDown
                        },
                        contentDescription = stringResource(R.string.cd_toggle_stage),
                        tint = colors.narrationText.copy(alpha = 0.7f),
                        modifier = Modifier.size(14.dp)
                    )
                    Box(
                        modifier = Modifier
                            .width(26.dp)
                            .height(2.dp)
                            .clip(CircleShape)
                            .background(colors.cardBorder)
                    )
                }
            }

            HorizontalDivider(thickness = 1.dp, color = colors.cardBorder)
        }
    }
}

@Composable
fun CollapsibleStageShowcase(
    visible: Boolean,
    outfit: StageOutfit,
    assetProvider: PetAssetProvider,
    controller: PetMotionController,
    petScale: Float,
    stageHeightDp: Dp,
    isFullFocus: Boolean,
    mode: AppMode,
    statusState: KikimoraStatusState,
    scene: StageScene,
    onToggleOutfitPreview: () -> Unit,
    onToggleFullFocus: () -> Unit,
    onCollapse: () -> Unit,
    replyBubble: (@Composable () -> Unit)? = null,
    bubbleVisible: Boolean = replyBubble != null
) {
    val colors = KikimoraColors.current
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(animationSpec = spring(stiffness = 380f)) + fadeIn(tween(240)),
        exit = shrinkVertically(animationSpec = spring(stiffness = 420f)) + fadeOut(tween(180))
    ) {
        Surface(
            color = Color.Transparent,
            shape = if (isFullFocus) RoundedCornerShape(0.dp) else RoundedCornerShape(22.dp),
            border = if (isFullFocus) null else BorderStroke(1.dp, colors.cardBorder),
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isFullFocus) {
                        Modifier
                    } else {
                        Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    }
                )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(stageHeightDp)
                    // The stage layer is intentionally larger than the card: clipping it here is
                    // what turns the same composition into a near shot in the chat card.
                    .clip(if (isFullFocus) RoundedCornerShape(0.dp) else RoundedCornerShape(22.dp))
            ) {
                StageViewport(
                    scene = scene,
                    controller = controller,
                    assetProvider = assetProvider,
                    outfit = outfit,
                    petScale = petScale,
                    anchorTop = !isFullFocus,
                    modifier = Modifier.matchParentSize()
                )
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                val isCompactStage = maxHeight < 480.dp
                val controlsHeight = minOf(36.dp, maxHeight * 0.14f)
                val bubbleHeight = minOf(118.dp, maxHeight * 0.24f)
                val bubbleMaxWidth = minOf(320.dp, (maxWidth - 24.dp).coerceAtLeast(200.dp))
                if (isFullFocus && isCompactStage) {
                    // Keyboard-up compact viewport: the reply bubble gets its own lane above the
                    // sprite so the head, ears and face are never covered. The lane keeps a fixed
                    // height (a long segment scrolls inside the bubble) and animates in and out,
                    // so the sprite slides instead of jumping when a reply arrives. The bubble is
                    // always measured with a bounded height because it contains a scrollable body.
                    val laneHeight = (maxHeight * 0.36f).coerceIn(88.dp, 150.dp)
                    val animatedLaneHeight by animateDpAsState(
                        targetValue = if (bubbleVisible) laneHeight else 0.dp,
                        animationSpec = spring(stiffness = 420f),
                        label = "compact_bubble_lane"
                    )
                    Column(modifier = Modifier.fillMaxSize()) {
                        Spacer(modifier = Modifier.height(controlsHeight))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(animatedLaneHeight)
                                .padding(bottom = 4.dp)
                                .clipToBounds(),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            Box(modifier = Modifier.widthIn(max = bubbleMaxWidth)) {
                                replyBubble?.invoke()
                            }
                        }
                        Spacer(modifier = Modifier.fillMaxWidth().weight(1f))
                    }
                } else {
                    // Reserve a lane above the sprite even between replies, so it never moves
                    // when the bubble appears and no part of its click/animation area is covered.
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (isFullFocus) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(controlsHeight + bubbleHeight)
                                    .padding(top = controlsHeight, bottom = 6.dp)
                                    .clipToBounds(),
                                contentAlignment = Alignment.BottomCenter
                            ) {
                                Box(modifier = Modifier.widthIn(max = bubbleMaxWidth)) {
                                    replyBubble?.invoke()
                                }
                            }
                        }
                        Spacer(modifier = Modifier.fillMaxWidth().weight(1f))
                    }
                }

                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = colors.paperBackground.copy(alpha = 0.90f),
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier.align(Alignment.TopStart)
                ) {
                    Text(
                        text = "${outfit.shortBadge} · ${statusState.mood}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.warmBrownTitle,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                Row(
                    modifier = Modifier.align(Alignment.TopEnd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(99.dp),
                        color = colors.creamSurface.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .clickable(onClick = onToggleFullFocus)
                            .testTag("stage_full_focus_button")
                    ) {
                        Text(
                            text = if (isFullFocus) "返回对话" else "全屏互动",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.warmBrownTitle,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    IconButton(
                        onClick = onCollapse,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("collapse_top_stage_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowUp,
                            contentDescription = stringResource(R.string.cd_toggle_stage),
                            tint = colors.narrationText
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = colors.userBubble.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, colors.sakuraAccent.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .clip(RoundedCornerShape(99.dp))
                        .clickable(onClick = onToggleOutfitPreview)
                        .testTag("top_stage_outfit_preview_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Checkroom,
                            contentDescription = stringResource(R.string.cd_preview_outfit),
                            tint = colors.sakuraDeep,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (outfit == StageOutfit.MAID) "预览私服" else "预览女仆装",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkText
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = colors.creamSurface.copy(alpha = 0.90f),
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier.align(Alignment.BottomStart)
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.narrationText,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
                }
            }
        }
    }
}

/**
 * Empty-state welcome backdrop card. Leaves the center viewport clear for the
 * interactive Kikimora stage (large-stage hero by default, or compact top card when drag mode is enabled).
 */
@Composable
fun WelcomeStageBackdrop(
    outfit: StageOutfit,
    onQuickPromptClick: (String) -> Unit,
    onToggleOutfitPreview: () -> Unit,
    modifier: Modifier = Modifier,
    dragEnabled: Boolean = false
) {
    val colors = KikimoraColors.current
    val starterPrompts = listOf(
        "今天在家里过得怎么样？",
        "换上居家私服陪我聊聊吧",
        "看看你现在的状态手账"
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        val isCompactStage = maxHeight < 460.dp
        Surface(
            shape = RoundedCornerShape(99.dp),
            color = colors.postcardSurface.copy(alpha = 0.92f),
            border = BorderStroke(1.dp, colors.cardBorder),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 6.dp)
                .clip(RoundedCornerShape(99.dp))
                .clickable(onClick = onToggleOutfitPreview)
                .testTag("welcome_outfit_preview_button")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Checkroom,
                    contentDescription = stringResource(R.string.cd_preview_outfit),
                    tint = colors.warmBrownTitle,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = outfit.shortBadge,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.warmBrownTitle
                )
            }
        }

        if (isCompactStage) {
            // Keep the sprite unobstructed while the software keyboard shrinks the viewport.
        } else if (dragEnabled) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = colors.postcardSurface.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 42.dp)
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(R.string.welcome_quote),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.warmBrownTitle,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "试着按住拖动立绘、轻点留下爪印，或双击猫耳、头部与尾巴互动。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.narrationText,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                    ) {
                        starterPrompts.forEachIndexed { idx, prompt ->
                            Surface(
                                shape = RoundedCornerShape(99.dp),
                                color = colors.creamSurface,
                                border = BorderStroke(1.dp, colors.cardBorder),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .clickable { onQuickPromptClick(prompt) }
                                    .testTag("starter_prompt_$idx")
                            ) {
                                Text(
                                    text = prompt,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.inkText,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = colors.postcardSurface.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, colors.cardBorder.copy(alpha = 0.85f)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 4.dp)
                    .fillMaxWidth()
                    .widthIn(max = 540.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "轻点留下爪印，双击猫耳、头部与尾巴互动 · 可在观察手账切换桌宠拖曳",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.narrationText,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                    ) {
                        starterPrompts.forEachIndexed { idx, prompt ->
                            Surface(
                                shape = RoundedCornerShape(99.dp),
                                color = colors.creamSurface.copy(alpha = 0.95f),
                                border = BorderStroke(1.dp, colors.cardBorder),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .clickable { onQuickPromptClick(prompt) }
                                    .testTag("starter_prompt_$idx")
                            ) {
                                Text(
                                    text = prompt,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.inkText,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ChatMessageItem(
    message: ChatMessage,
    outfit: StageOutfit,
    avatarUrl: String?,
    playbackState: VoicePlaybackState,
    onToggleAudio: (String, String) -> Unit,
    onImageClick: (String) -> Unit
) {
    if (message.isFromUser) {
        UserMessageBubble(
            message = message,
            onImageClick = onImageClick
        )
    } else {
        KikimoraTurnBlock(
            message = message,
            outfit = outfit,
            avatarUrl = avatarUrl,
            playbackState = playbackState,
            onToggleAudio = onToggleAudio
        )
    }
}

@Composable
private fun UserMessageBubble(
    message: ChatMessage,
    onImageClick: (String) -> Unit
) {
    val colors = KikimoraColors.current
    val text = message.segments.joinToString("\n") { it.text }.trim()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.End
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 6.dp,
                bottomStart = 20.dp,
                bottomEnd = 20.dp
            ),
            color = colors.userBubble,
            border = BorderStroke(1.dp, colors.sakuraAccent.copy(alpha = 0.22f)),
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                message.imageUriOrDataUrl?.let { imgSrc ->
                    AsyncImage(
                        model = ImageRequest.Builder(LocalContext.current)
                            .data(imgSrc)
                            .crossfade(true)
                            .build(),
                        contentDescription = "主人发送的照片",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 210.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, colors.cardBorder, RoundedCornerShape(14.dp))
                            .clickable { onImageClick(imgSrc) }
                            .testTag("user_message_image_${message.id}")
                    )
                    if (text.isNotBlank() && text != "（分享了一张照片）") {
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
                if (text.isNotBlank() && (message.imageUriOrDataUrl == null || text != "（分享了一张照片）")) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.inkText
                    )
                }
            }
        }
        if (message.timestamp.isNotBlank()) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = message.timestamp,
                style = MaterialTheme.typography.labelSmall,
                color = colors.narrationText.copy(alpha = 0.78f),
                modifier = Modifier.padding(end = 6.dp)
            )
        }
    }
}

@Composable
private fun KikimoraTurnBlock(
    message: ChatMessage,
    outfit: StageOutfit,
    avatarUrl: String?,
    playbackState: VoicePlaybackState,
    onToggleAudio: (String, String) -> Unit
) {
    val colors = KikimoraColors.current
    val lastSpeechIndex = message.segments.indexOfLast { it.kind == SegmentKind.SPEECH }
    val hasPlayableAudio = VoicePlayerManager.isPlayableAudioUrl(message.audioUrl)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        message.segments.forEachIndexed { index, segment ->
            when (segment.kind) {
                SegmentKind.NARRATION -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 6.dp, end = 24.dp)
                            .height(IntrinsicSize.Min)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .fillMaxHeight()
                                .padding(vertical = 3.dp)
                                .clip(CircleShape)
                                .background(colors.narrationAccent)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        StreamingCursorText(
                            text = segment.text,
                            style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Normal),
                            color = colors.narrationText,
                            showCursor = message.isStreaming && index == message.segments.lastIndex,
                            cursorColor = colors.sakuraAccent,
                            modifier = Modifier.padding(vertical = 1.dp)
                        )
                    }
                }

                SegmentKind.SPEECH -> {
                    val isFirstSpeech = index == message.segments.indexOfFirst { it.kind == SegmentKind.SPEECH }
                    val attachAudioHere = index == lastSpeechIndex && hasPlayableAudio

                    Surface(
                        shape = RoundedCornerShape(
                            topStart = 6.dp,
                            topEnd = 20.dp,
                            bottomStart = 20.dp,
                            bottomEnd = 20.dp
                        ),
                        color = colors.postcardSurface,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier.fillMaxWidth(0.94f)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.Top) {
                                if (isFirstSpeech) {
                                    KikimoraAvatar(
                                        outfit = outfit,
                                        remoteAvatarUrl = avatarUrl,
                                        mood = message.mood,
                                        blush = message.blush,
                                        size = 44.dp,
                                        cornerRadius = 13.dp,
                                        showMoodBadge = true
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    if (isFirstSpeech) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.character_name),
                                                style = MaterialTheme.typography.titleSmall,
                                                color = colors.warmBrownTitle
                                            )
                                            if (message.isWakeup) {
                                                Surface(
                                                    shape = RoundedCornerShape(99.dp),
                                                    color = colors.userBubble
                                                ) {
                                                    Text(
                                                        text = "后台回报",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = colors.sakuraDeep,
                                                        modifier = Modifier.padding(
                                                            horizontal = 7.dp,
                                                            vertical = 1.dp
                                                        )
                                                    )
                                                }
                                            }
                                            if (message.timestamp.isNotBlank()) {
                                                Text(
                                                    text = message.timestamp,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.narrationText.copy(alpha = 0.72f)
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(5.dp))
                                    }

                                    StreamingCursorText(
                                        text = segment.text,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = colors.inkText,
                                        showCursor = message.isStreaming && index == message.segments.lastIndex,
                                        cursorColor = colors.sakuraDeep
                                    )
                                }
                            }

                            if (attachAudioHere) {
                                val audioUrl = message.audioUrl!!
                                val isThisActive = playbackState.activeMessageId == message.id
                                val isPlaying = isThisActive && playbackState.isPlaying
                                val isPreparing = isThisActive && playbackState.isPreparing
                                val isFailed = playbackState.failedMessageId == message.id
                                val progress = if (isThisActive) playbackState.progress else 0f

                                Spacer(modifier = Modifier.height(10.dp))
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isFailed) colors.gentleErrorBg else colors.creamSurface,
                                    border = BorderStroke(
                                        1.dp,
                                        if (isFailed) colors.gentleError.copy(alpha = 0.4f) else colors.cardBorder
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onToggleAudio(message.id, audioUrl) }
                                        .testTag("audio_play_bar_${message.id}")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    when {
                                                        isFailed -> colors.gentleError.copy(alpha = 0.16f)
                                                        isPlaying -> colors.sakuraAccent
                                                        else -> colors.userBubble
                                                    }
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            when {
                                                isPreparing -> CircularProgressIndicator(
                                                    strokeWidth = 2.dp,
                                                    color = colors.sakuraDeep,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                isFailed -> Icon(
                                                    imageVector = Icons.Rounded.Refresh,
                                                    contentDescription = "重试播放语音",
                                                    tint = colors.gentleError,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                else -> Icon(
                                                    imageVector = if (isPlaying) {
                                                        Icons.Rounded.Pause
                                                    } else {
                                                        Icons.Rounded.PlayArrow
                                                    },
                                                    contentDescription = stringResource(R.string.cd_play_audio),
                                                    tint = if (isPlaying) colors.postcardSurface else colors.sakuraDeep,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(10.dp))
                                        if (isFailed) {
                                            Text(
                                                text = playbackState.errorMessage ?: "播放失败 · 点按重试",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.gentleError,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                        } else {
                                            LinearProgressIndicator(
                                                progress = { if (isThisActive) progress else 0f },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(4.dp)
                                                    .clip(CircleShape),
                                                color = colors.sakuraAccent,
                                                trackColor = colors.userBubble,
                                                strokeCap = StrokeCap.Round
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = if (isThisActive && playbackState.durationLabel.isNotBlank()) {
                                                    playbackState.durationLabel
                                                } else {
                                                    "点按播放"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.narrationText
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ToolStatusPill(text: String) {
    val colors = KikimoraColors.current
    Surface(
        shape = RoundedCornerShape(99.dp),
        color = colors.postcardSurface,
        border = BorderStroke(1.dp, colors.cardBorder),
        modifier = Modifier
            .padding(vertical = 4.dp)
            .testTag("tool_status_pill")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = colors.sakuraAccent,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = colors.narrationText
            )
        }
    }
}

@Composable
fun StationeryInputDock(
    inputText: String,
    onInputChange: (String) -> Unit,
    pendingImage: PreparedImageAttachment?,
    isCompressingImage: Boolean,
    isSending: Boolean,
    onPickImage: () -> Unit,
    onClearImage: () -> Unit,
    onSend: () -> Unit
) {
    val colors = KikimoraColors.current
    val canSend = !isSending && (inputText.isNotBlank() || pendingImage != null)
    val sendScale by animateFloatAsState(
        targetValue = if (canSend) 1f else 0.92f,
        animationSpec = spring(stiffness = 500f),
        label = "send_btn_scale"
    )

    Surface(
        color = colors.paperBackground,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column {
            HorizontalDivider(thickness = 1.dp, color = colors.cardBorder)

            AnimatedVisibility(visible = pendingImage != null || isCompressingImage) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isCompressingImage) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = colors.sakuraAccent,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "正在等比压缩照片（≤1280px）…",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.narrationText
                        )
                    } else if (pendingImage != null) {
                        Box(modifier = Modifier.size(64.dp)) {
                            AsyncImage(
                                model = pendingImage.previewUri,
                                contentDescription = "待发送照片预览",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .border(1.dp, colors.cardBorder, RoundedCornerShape(12.dp))
                            )
                            Surface(
                                shape = CircleShape,
                                color = colors.inkText.copy(alpha = 0.78f),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onClearImage)
                                    .testTag("clear_pending_image_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.cd_remove_image),
                                        tint = colors.postcardSurface,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "已准备照片（可不填文字直接发送）",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.inkText
                            )
                            Text(
                                text = "${pendingImage.width}×${pendingImage.height} · ${pendingImage.sizeKb} KB JPEG",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.narrationText
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                IconButton(
                    onClick = onPickImage,
                    enabled = !isSending && !isCompressingImage,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("pick_image_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PhotoLibrary,
                        contentDescription = stringResource(R.string.cd_pick_image),
                        tint = colors.warmBrownTitle
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = colors.postcardSurface,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp, max = 132.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (inputText.isEmpty()) {
                            Text(
                                text = stringResource(R.string.input_placeholder),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.narrationText.copy(alpha = 0.72f)
                            )
                        }
                        BasicTextField(
                            value = inputText,
                            onValueChange = onInputChange,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.inkText),
                            cursorBrush = SolidColor(colors.sakuraAccent),
                            maxLines = 5,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onPreviewKeyEvent { event ->
                                    if (event.key != Key.Enter || event.isShiftPressed) {
                                        false
                                    } else {
                                        if (event.type == KeyEventType.KeyUp && canSend) onSend()
                                        true
                                    }
                                }
                                .testTag("chat_message_input")
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    shape = CircleShape,
                    color = if (canSend) colors.userBubble else colors.creamSurface,
                    border = BorderStroke(
                        1.dp,
                        if (canSend) colors.sakuraAccent.copy(alpha = 0.55f) else colors.cardBorder
                    ),
                    modifier = Modifier
                        .size(48.dp)
                        .scale(sendScale)
                        .clip(CircleShape)
                        .clickable(enabled = canSend, onClick = onSend)
                        .testTag("send_message_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isSending) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = colors.sakuraAccent,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(R.string.cd_send_message),
                                tint = if (canSend) colors.sakuraDeep else colors.narrationText.copy(alpha = 0.45f),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ImageLightboxOverlay(
    imageSource: String,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.86f))
            .clickable(onClick = onDismiss)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current)
                .data(imageSource)
                .crossfade(true)
                .build(),
            contentDescription = "全屏大图预览",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(16.dp))
        )
        Surface(
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.55f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(48.dp)
                .clip(CircleShape)
                .clickable(onClick = onDismiss)
                .testTag("close_lightbox_button")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.cd_close_preview),
                    tint = Color.White
                )
            }
        }
    }
}
