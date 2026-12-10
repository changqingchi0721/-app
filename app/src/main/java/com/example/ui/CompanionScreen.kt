package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.ConnectionStatus
import com.example.data.model.StageScene
import com.example.ui.components.BedroomLightTogglePill
import com.example.ui.components.ChatMessageItem
import com.example.ui.components.AppUpdateAction
import com.example.ui.components.CollapsibleStageShowcase
import com.example.ui.components.ConnectionSettingsDialog
import com.example.ui.components.ImageLightboxOverlay
import com.example.ui.components.InteractivePetOverlay
import com.example.ui.components.KikimoraTopBar
import com.example.ui.components.ObservationNotebookDrawer
import com.example.ui.components.HeartbeatSettingsCard
import com.example.ui.components.PetReplyBubble
import com.example.ui.components.StageScenePickerDialog
import com.example.ui.components.StageSceneBackdrop
import com.example.ui.components.StationeryInputDock
import com.example.ui.components.ToolStatusPill
import com.example.ui.components.WelcomeStageBackdrop
import com.example.ui.theme.KikimoraColors
import com.example.util.AppDiagnostics

@Composable
fun CompanionScreen(
    viewModel: CompanionViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val petMotionState = viewModel.petMotionController.state.collectAsStateWithLifecycle()
    val petExpression by remember(petMotionState) {
        derivedStateOf { petMotionState.value.let { it.expressionId to it.blushActive } }
    }
    val colors = KikimoraColors.current

    var inputText by rememberSaveable { mutableStateOf("") }
    var isDrawerOpen by rememberSaveable { mutableStateOf(false) }
    var isStageFullFocus by remember { mutableStateOf(false) }
    var isScenePickerOpen by rememberSaveable { mutableStateOf(false) }
    var replyAtFocusEntry by rememberSaveable { mutableStateOf<String?>(null) }

    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.attachPickedImage(uri)
        }
    }

    val isEmptyChat = uiState.messages.isEmpty() &&
        uiState.streamingMessage == null &&
        uiState.toolStatusText == null

    val dragInteractionEnabled = uiState.config.dragInteractionEnabled
    val showFullStage = isStageFullFocus && uiState.isStageExpanded && !dragInteractionEnabled

    LaunchedEffect(showFullStage) {
        AppDiagnostics.record(if (showFullStage) AppDiagnostics.Event.STAGE_FULL else AppDiagnostics.Event.STAGE_SPLIT)
    }

    LaunchedEffect(uiState.isStageExpanded, dragInteractionEnabled) {
        if (!uiState.isStageExpanded || dragInteractionEnabled) {
            isStageFullFocus = false
        }
    }

    val totalDisplayItems = uiState.messages.size +
        (if (uiState.streamingMessage != null) 1 else 0) +
        (if (uiState.toolStatusText != null) 1 else 0)

    LaunchedEffect(
        totalDisplayItems,
        uiState.streamingMessage?.segments?.lastOrNull()?.text?.length,
        showFullStage,
        uiState.isStageExpanded,
        uiState.heartbeatFocusId
    ) {
        val focusId = uiState.heartbeatFocusId
        if (focusId != null) {
            isDrawerOpen = false
            isStageFullFocus = false
            val index = uiState.messages.indexOfFirst { it.id == focusId }
            if (!showFullStage && index >= 0) {
                listState.scrollToItem(index)
            }
        } else if (!showFullStage && totalDisplayItems > 0) {
            listState.scrollToItem(totalDisplayItems - 1)
        }
    }

    BackHandler(enabled = showFullStage && uiState.lightboxImage == null && !isDrawerOpen) {
        isStageFullFocus = false
    }
    BackHandler(enabled = uiState.lightboxImage != null) {
        viewModel.closeLightbox()
    }
    BackHandler(enabled = uiState.lightboxImage == null && isDrawerOpen) {
        isDrawerOpen = false
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.paperBackground)
    ) {
        val isExpandedWidth = maxWidth >= 840.dp
        val drawerWidth = (maxWidth * 0.82f).coerceIn(296.dp, 368.dp)

        Row(modifier = Modifier.fillMaxSize()) {
            // Primary Chat Pane
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(colors.paperBackground)
            ) {
                // Compact header without the avatar: the title, status and scene chips stay,
                // but the bar is short enough to leave the full-focus sprite much more height.
                KikimoraTopBar(
                    connectionStatus = uiState.connectionStatus,
                    statusState = uiState.statusState,
                    stageScene = uiState.stageScene,
                    onOpenScenePicker = { isScenePickerOpen = true },
                    autoPlayVoice = uiState.config.autoPlayVoice,
                    isStageExpanded = uiState.isStageExpanded,
                    showDrawerButton = !isExpandedWidth,
                    onToggleStage = viewModel::toggleStageExpanded,
                    onToggleAutoPlay = viewModel::toggleAutoPlayVoice,
                    onOpenDrawer = {
                        isDrawerOpen = true
                        viewModel.refreshNotebook()
                    },
                    onOpenSettings = viewModel::openSettings
                )

                AnimatedVisibility(visible = !uiState.bannerNotice.isNullOrBlank()) {
                    uiState.bannerNotice?.let { notice ->
                        val isError = uiState.connectionStatus == ConnectionStatus.OFFLINE
                        Surface(
                            color = if (isError) colors.gentleErrorBg else colors.creamSurface,
                            border = BorderStroke(
                                1.dp,
                                if (isError) colors.gentleError.copy(alpha = 0.35f) else colors.cardBorder
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                                .testTag("status_banner_notice")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = notice,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isError) colors.gentleError else colors.inkText,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isError) {
                                    TextButton(onClick = viewModel::retryBackendConnection) {
                                        Text("重试", color = colors.warmBrownTitle)
                                    }
                                    TextButton(onClick = viewModel::switchToDemoFallback) {
                                        Text("演示", color = colors.sakuraDeep)
                                    }
                                }
                                IconButton(
                                    onClick = viewModel::dismissBanner,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "关闭提示",
                                        tint = colors.narrationText,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Safe Chat Viewport Box: bounded strictly between top bar and bottom input dock!
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    val viewportHeight = maxHeight
                    if ((isEmptyChat && !showFullStage) || dragInteractionEnabled) {
                        StageSceneBackdrop(
                            scene = uiState.stageScene,
                            bedroomLightsOff = uiState.isBedroomLightsOff,
                            modifier = Modifier.matchParentSize()
                        )
                    }
                    if (isEmptyChat && !showFullStage) {
                        if (dragInteractionEnabled) {
                            WelcomeStageBackdrop(
                                outfit = uiState.activeOutfit,
                                dragEnabled = true,
                                onQuickPromptClick = { prompt -> viewModel.sendMessage(prompt) },
                                onToggleOutfitPreview = viewModel::toggleOutfitPreview,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .widthIn(max = 640.dp)
                            )
                            InteractivePetOverlay(
                                controller = viewModel.petMotionController,
                                assetProvider = viewModel.petAssetProvider,
                                outfit = uiState.activeOutfit,
                                petScale = uiState.config.petScale,
                                centerByDefault = true,
                                dragEnabled = true,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            InteractivePetOverlay(
                                controller = viewModel.petMotionController,
                                assetProvider = viewModel.petAssetProvider,
                                outfit = uiState.activeOutfit,
                                petScale = uiState.config.petScale,
                                centerByDefault = true,
                                dragEnabled = false,
                                maxHeroHeightRatio = if (viewportHeight < 480.dp) 0.96f else 0.88f,
                                modifier = Modifier.fillMaxSize()
                            )
                            WelcomeStageBackdrop(
                                outfit = uiState.activeOutfit,
                                dragEnabled = false,
                                onQuickPromptClick = { prompt -> viewModel.sendMessage(prompt) },
                                onToggleOutfitPreview = viewModel::toggleOutfitPreview,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .widthIn(max = 640.dp)
                            )
                            if (uiState.isStageExpanded) {
                                TextButton(
                                    onClick = {
                                        replyAtFocusEntry = uiState.latestPetReply?.id
                                        isStageFullFocus = true
                                    },
                                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                                ) { Text("全屏互动") }
                            }
                            if (uiState.stageScene == StageScene.BEDROOM) {
                                BedroomLightTogglePill(
                                    lightsOff = uiState.isBedroomLightsOff,
                                    onClick = viewModel::toggleBedroomLights,
                                    modifier = Modifier.align(Alignment.TopEnd).padding(10.dp)
                                )
                            }
                        }
                    } else if (!dragInteractionEnabled) {
                        val splitStageHeight = if (viewportHeight < 480.dp) {
                            (viewportHeight * 0.52f).coerceIn(190.dp, 260.dp)
                        } else {
                            (viewportHeight * 0.56f).coerceIn(290.dp, 440.dp)
                        }
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CollapsibleStageShowcase(
                                visible = uiState.isStageExpanded,
                                outfit = uiState.activeOutfit,
                                assetProvider = viewModel.petAssetProvider,
                                controller = viewModel.petMotionController,
                                petScale = uiState.config.petScale,
                                stageHeightDp = if (showFullStage) viewportHeight else splitStageHeight,
                                isFullFocus = showFullStage,
                                mode = uiState.mode,
                                statusState = uiState.statusState,
                                scene = uiState.stageScene,
                                bedroomLightsOff = uiState.isBedroomLightsOff,
                                onToggleBedroomLights = viewModel::toggleBedroomLights,
                                onToggleOutfitPreview = viewModel::toggleOutfitPreview,
                                onToggleFullFocus = {
                                    if (!showFullStage) replyAtFocusEntry = uiState.latestPetReply?.id
                                    isStageFullFocus = !showFullStage
                                },
                                onCollapse = {
                                    isStageFullFocus = false
                                    viewModel.setStageExpanded(false)
                                },
                                replyBubble = if (showFullStage) {
                                    {
                                        PetReplyBubble(
                                            reply = uiState.latestPetReply?.takeUnless { it.id == replyAtFocusEntry },
                                            waitingForReply = uiState.isSending,
                                            firstReplySegment = uiState.firstReplySegment,
                                            workStatus = uiState.toolStatusText,
                                            playbackState = uiState.playbackState,
                                            onToggleAudio = { viewModel.toggleAudioPlayback(it, syncStageAudio = true) }
                                        )
                                    }
                                } else null
                            )

                            if (!showFullStage) {
                                LazyColumn(
                                    state = listState,
                                    contentPadding = PaddingValues(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 10.dp,
                                        bottom = 20.dp
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .widthIn(max = 680.dp)
                                        .testTag("chat_message_list")
                                ) {
                                    items(
                                        items = uiState.messages,
                                        key = { it.id }
                                    ) { message ->
                                        ChatMessageItem(
                                            message = message,
                                            outfit = uiState.activeOutfit,
                                            avatarUrl = viewModel.avatarUrlFor(message.mood, message.avatarUrl),
                                            playbackState = uiState.playbackState,
                                            onToggleAudio = viewModel::toggleAudioPlayback,
                                            onImageClick = viewModel::openLightbox
                                        )
                                    }

                                    uiState.streamingMessage?.let { streaming ->
                                        item(key = "active_streaming_msg") {
                                            ChatMessageItem(
                                                message = streaming,
                                                outfit = uiState.activeOutfit,
                                                avatarUrl = viewModel.avatarUrlFor(streaming.mood, streaming.avatarUrl),
                                                playbackState = uiState.playbackState,
                                                onToggleAudio = viewModel::toggleAudioPlayback,
                                                onImageClick = viewModel::openLightbox
                                            )
                                        }
                                    }

                                    uiState.toolStatusText?.let { status ->
                                        item(key = "active_tool_status") {
                                            ToolStatusPill(text = status)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 12.dp,
                                bottom = 140.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 680.dp)
                                .testTag("chat_message_list")
                        ) {
                            items(
                                items = uiState.messages,
                                key = { it.id }
                            ) { message ->
                                ChatMessageItem(
                                    message = message,
                                    outfit = uiState.activeOutfit,
                                    avatarUrl = viewModel.avatarUrlFor(message.mood, message.avatarUrl),
                                    playbackState = uiState.playbackState,
                                    onToggleAudio = viewModel::toggleAudioPlayback,
                                    onImageClick = viewModel::openLightbox
                                )
                            }

                            uiState.streamingMessage?.let { streaming ->
                                item(key = "active_streaming_msg") {
                                    ChatMessageItem(
                                        message = streaming,
                                        outfit = uiState.activeOutfit,
                                        avatarUrl = viewModel.avatarUrlFor(streaming.mood, streaming.avatarUrl),
                                        playbackState = uiState.playbackState,
                                        onToggleAudio = viewModel::toggleAudioPlayback,
                                        onImageClick = viewModel::openLightbox
                                    )
                                }
                            }

                            uiState.toolStatusText?.let { status ->
                                item(key = "active_tool_status") {
                                    ToolStatusPill(text = status)
                                }
                            }
                        }

                        // Draggable desktop-pet sprite layer bounded strictly above the input bar
                        InteractivePetOverlay(
                            controller = viewModel.petMotionController,
                            assetProvider = viewModel.petAssetProvider,
                            outfit = uiState.activeOutfit,
                            petScale = uiState.config.petScale,
                            centerByDefault = false,
                            dragEnabled = true,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                // Bottom Stationery Input Dock (never obstructed by the pet viewport above)
                StationeryInputDock(
                    inputText = inputText,
                    onInputChange = { inputText = it },
                    pendingImage = uiState.pendingImage,
                    isCompressingImage = uiState.isCompressingImage,
                    isSending = uiState.isSending || uiState.isSwitchingMode,
                    onPickImage = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onClearImage = viewModel::clearPendingImage,
                    onSend = {
                        if (viewModel.sendMessage(inputText, syncStageAudio = showFullStage)) {
                            inputText = ""
                            focusManager.clearFocus()
                            keyboard?.hide()
                        }
                    }
                )
            }

            if (isExpandedWidth) {
                ObservationNotebookDrawer(
                    heartbeatCard = { HeartbeatSettingsCard(uiState, viewModel) },
                    outfit = uiState.activeOutfit,
                    assetProvider = viewModel.petAssetProvider,
                    expressionId = petExpression.first,
                    blushActive = petExpression.second,
                    statusState = uiState.statusState,
                    mode = uiState.mode,
                    isSwitchingMode = uiState.isSwitchingMode,
                    canSwitchMode = !uiState.isSending && !uiState.isSwitchingMode,
                    draftEnabled = uiState.draftEnabled,
                    autoPlayVoice = uiState.config.autoPlayVoice,
                    ttsAvailable = uiState.ttsAvailable,
                    petScale = uiState.config.petScale,
                    dragInteractionEnabled = uiState.config.dragInteractionEnabled,
                    piModel = uiState.piModel,
                    usage = uiState.usage,
                    connectionStatus = uiState.connectionStatus,
                    showCloseButton = false,
                    onClose = {},
                    onToggleOutfitPreview = viewModel::toggleOutfitPreview,
                    onSwitchMode = viewModel::switchMode,
                    onSetDraftEnabled = viewModel::setDraftEnabled,
                    onSetAutoPlayVoice = viewModel::setAutoPlayVoice,
                    onSetPetScale = viewModel::setPetScale,
                    onSetDragInteractionEnabled = viewModel::setDragInteractionEnabled,
                    onResetPetPosition = viewModel::resetPetPosition,
                    onSelectPiModel = viewModel::selectPiModel,
                    onClearEntertainmentSession = viewModel::clearEntertainmentSession,
                    onUploadDiagnostic = viewModel::uploadDiagnostic,
                    isUploadingDiagnostic = uiState.isUploadingDiagnostic,
                    diagnosticNotice = uiState.diagnosticNotice,
                    updateAction = { AppUpdateAction(uiState.config.serverUrl, uiState.config.token) },
                    onOpenSettings = viewModel::openSettings,
                    modifier = Modifier.width(348.dp)
                )
            }
        }

        if (!isExpandedWidth) {
            AnimatedVisibility(
                visible = isDrawerOpen,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.28f))
                        .clickable(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                            onClick = { isDrawerOpen = false }
                        )
                )
            }

            AnimatedVisibility(
                visible = isDrawerOpen,
                enter = slideInHorizontally(initialOffsetX = { it }),
                exit = slideOutHorizontally(targetOffsetX = { it }),
                modifier = Modifier.align(Alignment.CenterEnd)
            ) {
                ObservationNotebookDrawer(
                    heartbeatCard = { HeartbeatSettingsCard(uiState, viewModel) },
                    outfit = uiState.activeOutfit,
                    assetProvider = viewModel.petAssetProvider,
                    expressionId = petExpression.first,
                    blushActive = petExpression.second,
                    statusState = uiState.statusState,
                    mode = uiState.mode,
                    isSwitchingMode = uiState.isSwitchingMode,
                    canSwitchMode = !uiState.isSending && !uiState.isSwitchingMode,
                    draftEnabled = uiState.draftEnabled,
                    autoPlayVoice = uiState.config.autoPlayVoice,
                    ttsAvailable = uiState.ttsAvailable,
                    petScale = uiState.config.petScale,
                    dragInteractionEnabled = uiState.config.dragInteractionEnabled,
                    piModel = uiState.piModel,
                    usage = uiState.usage,
                    connectionStatus = uiState.connectionStatus,
                    showCloseButton = true,
                    onClose = { isDrawerOpen = false },
                    onToggleOutfitPreview = viewModel::toggleOutfitPreview,
                    onSwitchMode = viewModel::switchMode,
                    onSetDraftEnabled = viewModel::setDraftEnabled,
                    onSetAutoPlayVoice = viewModel::setAutoPlayVoice,
                    onSetPetScale = viewModel::setPetScale,
                    onSetDragInteractionEnabled = viewModel::setDragInteractionEnabled,
                    onResetPetPosition = viewModel::resetPetPosition,
                    onSelectPiModel = viewModel::selectPiModel,
                    onClearEntertainmentSession = viewModel::clearEntertainmentSession,
                    onUploadDiagnostic = viewModel::uploadDiagnostic,
                    isUploadingDiagnostic = uiState.isUploadingDiagnostic,
                    diagnosticNotice = uiState.diagnosticNotice,
                    updateAction = { AppUpdateAction(uiState.config.serverUrl, uiState.config.token) },
                    onOpenSettings = {
                        isDrawerOpen = false
                        viewModel.openSettings()
                    },
                    modifier = Modifier.width(drawerWidth)
                )
            }
        }

        if (uiState.isSettingsOpen) {
            ConnectionSettingsDialog(
                config = uiState.config,
                isPinging = uiState.isPinging,
                pingResult = uiState.pingResult,
                onDismiss = viewModel::closeSettings,
                onTestPing = viewModel::testConnection,
                onDiscoverLan = viewModel::discoverLan,
                onSave = viewModel::saveAndConnect
            )
        }

        uiState.lightboxImage?.let { img ->
            ImageLightboxOverlay(
                imageSource = img,
                onDismiss = viewModel::closeLightbox
            )
        }

        if (isScenePickerOpen) {
            StageScenePickerDialog(
                current = uiState.stageScene,
                onSelect = { scene ->
                    viewModel.setStageScene(scene)
                    isScenePickerOpen = false
                },
                onDismiss = { isScenePickerOpen = false }
            )
        }
    }
}
