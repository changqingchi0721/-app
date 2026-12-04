package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.VoicePlaybackState
import com.example.audio.VoicePlayer
import com.example.audio.VoicePlayerManager
import com.example.data.BackendApiClient
import com.example.data.CompanionBackendClient
import com.example.data.DemoStreamStep
import com.example.data.LocalDemoEngine
import com.example.data.PairingLinkParser
import com.example.data.SettingsRepository
import com.example.data.model.AppMode
import com.example.data.model.BootstrapPayload
import com.example.data.model.ChatMessage
import com.example.data.model.ConnectionConfig
import com.example.data.model.ConnectionStatus
import com.example.data.model.KikimoraStatusState
import com.example.data.model.MessageSegment
import com.example.data.model.PiModelConfig
import com.example.data.model.PiModelPreset
import com.example.data.model.PingResult
import com.example.data.model.SegmentKind
import com.example.data.model.SseEvent
import com.example.data.model.StageOutfit
import com.example.data.model.UsageSummary
import com.example.pet.AssetManagerPetAssetProvider
import com.example.pet.PetAssetProvider
import com.example.pet.PetMotionController
import com.example.util.ImageCompressor
import com.example.util.PreparedImageAttachment
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class CompanionUiState(
    val config: ConnectionConfig = ConnectionConfig(),
    val connectionStatus: ConnectionStatus = ConnectionStatus.DEMO,
    val mode: AppMode = AppMode.CHAT,
    val draftEnabled: Boolean = false,
    val statusState: KikimoraStatusState = KikimoraStatusState(),
    val piModel: PiModelConfig = PiModelConfig(),
    val usage: UsageSummary = UsageSummary(),
    val ttsAvailable: Boolean = false,
    val avatars: Map<String, String> = emptyMap(),
    val messages: List<ChatMessage> = emptyList(),
    val streamingMessage: ChatMessage? = null,
    val toolStatusText: String? = null,
    val isSending: Boolean = false,
    val isStageExpanded: Boolean = false,
    val manualOutfitOverride: StageOutfit? = null,
    val pendingImage: PreparedImageAttachment? = null,
    val isCompressingImage: Boolean = false,
    val lightboxImage: String? = null,
    val isSettingsOpen: Boolean = false,
    val isPinging: Boolean = false,
    val pingResult: PingResult? = null,
    val bannerNotice: String? = null,
    val playbackState: VoicePlaybackState = VoicePlaybackState()
) {
    val activeOutfit: StageOutfit
        get() = manualOutfitOverride ?: statusState.inferOutfit(mode)

    val isUsingRealBackend: Boolean
        get() = !config.useDemoMode && config.serverUrl.isNotBlank()
}

class CompanionViewModel(
    application: Application,
    private val apiClient: CompanionBackendClient,
    private val voicePlayer: VoicePlayer,
    val petAssetProvider: PetAssetProvider,
    private val autoInitialize: Boolean = true
) : AndroidViewModel(application) {

    @Suppress("unused")
    constructor(application: Application) : this(
        application = application,
        apiClient = BackendApiClient(),
        voicePlayer = VoicePlayerManager(application.applicationContext),
        petAssetProvider = AssetManagerPetAssetProvider(application.applicationContext),
        autoInitialize = true
    )

    private val settingsRepo = SettingsRepository(application.applicationContext)
    private val demoEngine = LocalDemoEngine()
    val petMotionController = PetMotionController(petAssetProvider)

    private val _uiState = MutableStateFlow(CompanionUiState())
    val uiState: StateFlow<CompanionUiState> = _uiState.asStateFlow()

    private var sseJob: Job? = null
    private var sseConnected: Boolean = false
    private var streamingBuffer = StringBuilder()

    init {
        viewModelScope.launch {
            petAssetProvider.preloadCommonAssets()
        }
        viewModelScope.launch {
            voicePlayer.state.collectLatest { playback ->
                _uiState.update { it.copy(playbackState = playback) }
            }
        }
        if (autoInitialize) {
            viewModelScope.launch {
                val savedConfig = settingsRepo.configFlow.first()
                _uiState.update { it.copy(config = savedConfig) }
                if (savedConfig.useDemoMode || savedConfig.serverUrl.isBlank()) {
                    activateDemoMode()
                } else {
                    connectBackend(savedConfig)
                }
            }
        }
    }

    fun avatarUrlFor(mood: String, explicitUrl: String? = null): String? {
        if (!explicitUrl.isNullOrBlank()) return explicitUrl
        val state = _uiState.value
        if (!state.isUsingRealBackend) return null
        val mapped = state.avatars[mood.lowercase()] ?: state.avatars["neutral"]
        if (!mapped.isNullOrBlank()) return mapped
        return apiClient.buildAvatarUrl(state.config.serverUrl, state.config.token, mood)
    }

    fun onAppResumed() {
        val current = _uiState.value
        if (!current.isUsingRealBackend) return
        viewModelScope.launch {
            syncBootstrap(current.config, current.mode, silent = true)
            if (!sseConnected || sseJob?.isActive != true) {
                startSseLoop(current.config)
            }
        }
    }

    fun openSettings() {
        _uiState.update { it.copy(isSettingsOpen = true, pingResult = null) }
    }

    fun closeSettings() {
        _uiState.update { it.copy(isSettingsOpen = false) }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(bannerNotice = null) }
    }

    fun toggleStageExpanded() {
        _uiState.update { it.copy(isStageExpanded = !it.isStageExpanded) }
    }

    fun setStageExpanded(expanded: Boolean) {
        _uiState.update { it.copy(isStageExpanded = expanded) }
    }

    fun toggleOutfitPreview() {
        _uiState.update { current ->
            val next = current.activeOutfit.toggled()
            val inferred = current.statusState.inferOutfit(current.mode)
            current.copy(
                manualOutfitOverride = if (next == inferred) null else next
            )
        }
    }

    fun setPetScale(scale: Float) {
        val clamped = scale.coerceIn(0.65f, 1.35f)
        _uiState.update { it.copy(config = it.config.copy(petScale = clamped)) }
        viewModelScope.launch {
            settingsRepo.setPetScale(clamped)
        }
    }

    fun resetPetPosition() {
        petMotionController.resetPosition()
        _uiState.update { it.copy(bannerNotice = "立绘已复位到默认展台位置") }
    }

    fun openLightbox(imageSource: String) {
        _uiState.update { it.copy(lightboxImage = imageSource) }
    }

    fun closeLightbox() {
        _uiState.update { it.copy(lightboxImage = null) }
    }

    fun toggleAutoPlayVoice() {
        setAutoPlayVoice(!_uiState.value.config.autoPlayVoice)
    }

    fun setAutoPlayVoice(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setAutoPlayVoice(enabled)
            _uiState.update {
                it.copy(
                    config = it.config.copy(autoPlayVoice = enabled),
                    bannerNotice = if (enabled) "已开启语音自动播报" else "已关闭语音自动播报（仍可手动点播）"
                )
            }
            if (!enabled) voicePlayer.stop()
        }
    }

    fun toggleAudioPlayback(messageId: String, audioUrl: String) {
        voicePlayer.togglePlay(
            messageId = messageId,
            audioUrl = audioUrl,
            authToken = _uiState.value.config.token
        )
    }

    fun attachPickedImage(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isCompressingImage = true) }
            ImageCompressor.compress(getApplication(), uri)
                .onSuccess { prepared ->
                    _uiState.update {
                        it.copy(pendingImage = prepared, isCompressingImage = false)
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isCompressingImage = false,
                            bannerNotice = "图片处理失败：${err.localizedMessage ?: "请重试"}"
                        )
                    }
                }
        }
    }

    fun clearPendingImage() {
        _uiState.update { it.copy(pendingImage = null) }
    }

    fun handleIncomingPairingLink(rawLink: String?): Boolean {
        val parsed = PairingLinkParser.parse(rawLink) ?: return false
        viewModelScope.launch {
            val nextConfig = _uiState.value.config.copy(
                serverUrl = parsed.serverUrl,
                token = parsed.token,
                useDemoMode = false
            )
            settingsRepo.saveConnection(nextConfig.serverUrl, nextConfig.token, useDemoMode = false)
            _uiState.update {
                it.copy(
                    config = nextConfig,
                    isSettingsOpen = false,
                    bannerNotice = "已从配对链接导入服务器配置，正在连接 V3…"
                )
            }
            connectBackend(nextConfig)
        }
        return true
    }

    fun testConnection(serverUrl: String, token: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isPinging = true, pingResult = null) }
            val result = apiClient.ping(serverUrl, token)
            _uiState.update { it.copy(isPinging = false, pingResult = result) }
        }
    }

    fun saveAndConnect(serverUrl: String, token: String, useDemoMode: Boolean) {
        viewModelScope.launch {
            val cleanUrl = PairingLinkParser.normalizeServerUrl(serverUrl).orEmpty()
            val effectiveDemo = useDemoMode || cleanUrl.isBlank()
            val nextConfig = _uiState.value.config.copy(
                serverUrl = cleanUrl,
                token = token.trim(),
                useDemoMode = effectiveDemo
            )
            settingsRepo.saveConnection(nextConfig.serverUrl, nextConfig.token, effectiveDemo)
            _uiState.update {
                it.copy(
                    config = nextConfig,
                    isSettingsOpen = false,
                    pingResult = null,
                    manualOutfitOverride = null
                )
            }
            if (effectiveDemo) {
                activateDemoMode("已切换至本地演示模式")
            } else {
                connectBackend(nextConfig)
            }
        }
    }

    fun retryBackendConnection() {
        val cfg = _uiState.value.config
        if (cfg.serverUrl.isNotBlank()) {
            connectBackend(cfg.copy(useDemoMode = false))
        } else {
            openSettings()
        }
    }

    fun switchToDemoFallback() {
        viewModelScope.launch {
            settingsRepo.setDemoMode(true)
            _uiState.update {
                it.copy(config = it.config.copy(useDemoMode = true))
            }
            activateDemoMode("已切换为本地演示模式，随时可在观察手账中重连 V3")
        }
    }

    fun sendMessage(rawText: String, overrideImageDataUrl: String? = null) {
        val trimmed = rawText.trim()
        val image = _uiState.value.pendingImage
        val effectiveImageDataUrl = overrideImageDataUrl ?: image?.dataUrl
        val previewImage = image?.previewUri?.toString() ?: overrideImageDataUrl
        if (trimmed.isEmpty() && effectiveImageDataUrl == null) return
        if (_uiState.value.isSending) return

        val displayText = if (trimmed.isEmpty()) "（分享了一张照片）" else trimmed
        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            isFromUser = true,
            segments = listOf(MessageSegment(SegmentKind.SPEECH, displayText)),
            imageUriOrDataUrl = previewImage,
            timestamp = BackendApiClient.currentTimeLabel()
        )

        _uiState.update {
            it.copy(
                messages = it.messages + userMsg,
                pendingImage = null,
                isSending = true,
                streamingMessage = null,
                toolStatusText = "奇奇莫拉正在想呢…",
                bannerNotice = null
            )
        }

        if (_uiState.value.isUsingRealBackend) {
            // Allow empty text when only an image is sent
            sendMessageToBackend(text = trimmed, imageB64 = effectiveImageDataUrl)
        } else {
            sendMessageInDemo(userMsg, displayText, hasImage = effectiveImageDataUrl != null)
        }
    }

    fun switchMode(targetMode: AppMode) {
        val previousMode = _uiState.value.mode
        if (previousMode == targetMode) return

        if (!_uiState.value.isUsingRealBackend) {
            val payload = demoEngine.switchMode(targetMode)
            applyBootstrap(payload)
            return
        }

        // Optimistic preview, strictly rolled back to previousMode on failure
        _uiState.update { it.copy(mode = targetMode, manualOutfitOverride = null) }
        viewModelScope.launch {
            val cfg = _uiState.value.config
            apiClient.sendControl(
                baseUrl = cfg.serverUrl,
                token = cfg.token,
                payload = BackendApiClient.buildModeControlBody(targetMode)
            ).onSuccess { control ->
                val confirmedMode = control.mode ?: targetMode
                _uiState.update { state ->
                    state.copy(
                        mode = confirmedMode,
                        messages = control.history ?: state.messages,
                        statusState = control.state ?: state.statusState,
                        manualOutfitOverride = null
                    )
                }
                if (control.history == null) {
                    syncBootstrap(cfg, confirmedMode, silent = true)
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        mode = previousMode,
                        bannerNotice = "切换模式失败：${err.message ?: "已恢复先前模式"}"
                    )
                }
            }
        }
    }

    fun setDraftEnabled(enabled: Boolean) {
        val previousDraft = _uiState.value.draftEnabled
        if (previousDraft == enabled) return

        if (!_uiState.value.isUsingRealBackend) {
            applyBootstrap(demoEngine.setDraftEnabled(enabled))
            return
        }

        _uiState.update { it.copy(draftEnabled = enabled) }
        viewModelScope.launch {
            val cfg = _uiState.value.config
            apiClient.sendControl(
                baseUrl = cfg.serverUrl,
                token = cfg.token,
                payload = BackendApiClient.buildDraftControlBody(enabled)
            ).onSuccess { control ->
                _uiState.update { it.copy(draftEnabled = control.draftEnabled ?: enabled) }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        draftEnabled = previousDraft,
                        bannerNotice = "更新 <draft> 失败：${err.message ?: "已恢复先前设置"}"
                    )
                }
            }
        }
    }

    fun selectPiModel(preset: PiModelPreset) {
        val previousPi = _uiState.value.piModel
        if (previousPi.currentProvider == preset.provider && previousPi.currentModel == preset.model) return

        if (!_uiState.value.isUsingRealBackend) {
            applyBootstrap(demoEngine.selectPiModel(preset))
            return
        }

        _uiState.update { state ->
            state.copy(
                piModel = state.piModel.copy(
                    currentProvider = preset.provider,
                    currentModel = preset.model,
                    currentLabel = preset.label,
                    currentThinking = preset.thinking
                )
            )
        }
        viewModelScope.launch {
            val cfg = _uiState.value.config
            apiClient.sendControl(
                baseUrl = cfg.serverUrl,
                token = cfg.token,
                payload = BackendApiClient.buildPiModelControlBody(preset)
            ).onSuccess { control ->
                control.piModel?.let { confirmed ->
                    _uiState.update { it.copy(piModel = confirmed) }
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        piModel = previousPi,
                        bannerNotice = "切换 Pi 模型失败：${err.message ?: "已恢复先前模型"}"
                    )
                }
            }
        }
    }

    fun clearEntertainmentSession() {
        if (_uiState.value.mode != AppMode.ENTERTAINMENT) return
        if (!_uiState.value.isUsingRealBackend) {
            applyBootstrap(demoEngine.clearEntertainmentSession())
            _uiState.update { it.copy(bannerNotice = "已清空当前轻松私服短会话") }
            return
        }

        viewModelScope.launch {
            val cfg = _uiState.value.config
            apiClient.sendControl(
                baseUrl = cfg.serverUrl,
                token = cfg.token,
                payload = BackendApiClient.buildResetControlBody()
            ).onSuccess { control ->
                _uiState.update { state ->
                    state.copy(
                        messages = control.history ?: emptyList(),
                        statusState = control.state ?: state.statusState,
                        bannerNotice = "已清空短会话记录"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(bannerNotice = "清空短会话失败：${err.message ?: "请重试"}")
                }
            }
        }
    }

    /**
     * Exposed internally for deterministic testing of real V3 backend coordination.
     */
    internal fun configureForTest(config: ConnectionConfig) {
        _uiState.update { it.copy(config = config) }
        connectBackend(config)
    }

    private fun activateDemoMode(notice: String? = null) {
        sseJob?.cancel()
        sseConnected = false
        val payload = demoEngine.bootstrap(_uiState.value.mode)
        applyBootstrap(payload)
        _uiState.update {
            it.copy(
                connectionStatus = ConnectionStatus.DEMO,
                isSending = false,
                streamingMessage = null,
                toolStatusText = null,
                bannerNotice = notice
            )
        }
    }

    private fun connectBackend(config: ConnectionConfig) {
        sseJob?.cancel()
        sseConnected = false
        _uiState.update { it.copy(connectionStatus = ConnectionStatus.CONNECTING) }
        viewModelScope.launch {
            val ok = syncBootstrap(config, mode = null, silent = false)
            if (ok) {
                startSseLoop(config)
            }
        }
    }

    private suspend fun syncBootstrap(
        config: ConnectionConfig,
        mode: AppMode?,
        silent: Boolean
    ): Boolean {
        val res = apiClient.bootstrap(config.serverUrl, config.token, mode)
        return res.fold(
            onSuccess = { payload ->
                applyBootstrap(payload)
                _uiState.update {
                    it.copy(
                        connectionStatus = ConnectionStatus.CONNECTED,
                        bannerNotice = if (silent) it.bannerNotice else null
                    )
                }
                true
            },
            onFailure = { err ->
                _uiState.update {
                    it.copy(
                        connectionStatus = ConnectionStatus.OFFLINE,
                        bannerNotice = if (silent) {
                            it.bannerNotice
                        } else {
                            "后端同步失败：${err.message ?: "请检查隧道地址与 Token"}"
                        }
                    )
                }
                false
            }
        )
    }

    private fun startSseLoop(config: ConnectionConfig) {
        sseJob?.cancel()
        sseJob = viewModelScope.launch {
            var retryDelayMs = 2000L
            while (true) {
                if (!_uiState.value.isUsingRealBackend) break
                apiClient.openEventStream(config.serverUrl, config.token).collect { event ->
                    handleSseEvent(event, config)
                    if (event is SseEvent.Connected) {
                        retryDelayMs = 2000L
                    }
                }
                if (!_uiState.value.isUsingRealBackend) break
                delay(retryDelayMs)
                retryDelayMs = (retryDelayMs * 2).coerceAtMost(15000L)
            }
        }
    }

    internal fun handleSseEvent(event: SseEvent, config: ConnectionConfig = _uiState.value.config) {
        when (event) {
            is SseEvent.Connected -> {
                sseConnected = true
                _uiState.update { it.copy(connectionStatus = ConnectionStatus.CONNECTED) }
            }

            is SseEvent.ToolStatus -> {
                if (_uiState.value.isSending) {
                    _uiState.update { it.copy(toolStatusText = event.text) }
                }
            }

            is SseEvent.ReplyChunk -> {
                if (_uiState.value.isSending) {
                    handleSseChunk(event)
                }
            }

            is SseEvent.WakeupReply -> {
                val msg = event.message
                _uiState.update { state ->
                    val exists = state.messages.any {
                        it.id == msg.id || (msg.turnId != null && it.turnId == msg.turnId)
                    }
                    state.copy(
                        messages = if (exists) state.messages else state.messages + msg,
                        bannerNotice = "奇奇莫拉主动发来了一条新消息"
                    )
                }
                petMotionController.applyReplyExpression(msg.mood, msg.blush)
                petMotionController.enqueueReplyActions(msg.turnId, msg.actionSequence)
                maybeAutoPlay(msg)
            }

            is SseEvent.BotModeUpdate -> {
                _uiState.update { it.copy(mode = event.mode, manualOutfitOverride = null) }
            }

            is SseEvent.ChatOptionUpdate -> {
                _uiState.update { it.copy(draftEnabled = event.draftEnabled) }
            }

            is SseEvent.PiModelUpdate -> {
                _uiState.update { state ->
                    val cur = state.piModel
                    val presets = event.presets ?: cur.presets
                    val nextProvider = event.provider ?: cur.currentProvider
                    val nextModel = event.model ?: cur.currentModel
                    val matchedPreset = presets.firstOrNull {
                        it.provider == nextProvider && it.model == nextModel
                    }
                    state.copy(
                        piModel = cur.copy(
                            currentProvider = nextProvider,
                            currentModel = nextModel,
                            currentLabel = event.label ?: matchedPreset?.label ?: nextModel,
                            currentThinking = event.thinking ?: matchedPreset?.thinking ?: cur.currentThinking,
                            presets = presets
                        )
                    )
                }
            }

            is SseEvent.PartialStateUpdate -> {
                _uiState.update { state ->
                    val merged = BackendApiClient.mergeStatusState(state.statusState, event.fields)
                    state.copy(
                        statusState = merged,
                        manualOutfitOverride = null
                    )
                }
                val moodVal = event.fields["mood"]?.toString()
                    ?: event.fields["心情"]?.toString()
                    ?: _uiState.value.statusState.mood
                val blushVal = event.fields["blush"] as? Boolean ?: false
                petMotionController.applyReplyExpression(moodVal, blushVal)

                if (event.requiresBootstrapRefresh && _uiState.value.isUsingRealBackend) {
                    viewModelScope.launch {
                        syncBootstrap(config, _uiState.value.mode, silent = true)
                    }
                }
            }

            is SseEvent.UsageUpdate -> {
                _uiState.update { it.copy(usage = event.usage) }
            }

            is SseEvent.Disconnected -> {
                sseConnected = false
                _uiState.update { state ->
                    if (state.isUsingRealBackend) {
                        state.copy(connectionStatus = ConnectionStatus.RECONNECTING)
                    } else {
                        state
                    }
                }
            }
        }
    }

    private fun handleSseChunk(event: SseEvent.ReplyChunk) {
        streamingBuffer.append(event.chunk)
        val segments = if (event.kind != null) {
            listOf(MessageSegment(event.kind, streamingBuffer.toString()))
        } else {
            BackendApiClient.splitNaturalSegments(streamingBuffer.toString(), isFromUser = false)
        }
        val draftMsg = ChatMessage(
            id = event.messageId ?: "streaming_active",
            isFromUser = false,
            segments = segments,
            mood = event.mood ?: _uiState.value.streamingMessage?.mood ?: "neutral",
            timestamp = BackendApiClient.currentTimeLabel(),
            isStreaming = true
        )
        _uiState.update {
            it.copy(
                streamingMessage = draftMsg,
                toolStatusText = null
            )
        }
    }

    private fun sendMessageToBackend(text: String, imageB64: String?) {
        val cfg = _uiState.value.config
        streamingBuffer.clear()
        viewModelScope.launch {
            apiClient.sendChat(
                baseUrl = cfg.serverUrl,
                token = cfg.token,
                text = text,
                imageB64 = imageB64,
                tts = true
            ).onSuccess { turn ->
                streamingBuffer.clear()
                val replyMsg = turn.message
                _uiState.update { state ->
                    val alreadyAdded = state.messages.any {
                        it.id == replyMsg.id || (replyMsg.turnId != null && it.turnId == replyMsg.turnId)
                    }
                    val updatedStatus = when {
                        turn.fullState != null -> turn.fullState
                        turn.statePatch.isNotEmpty() -> BackendApiClient.mergeStatusState(state.statusState, turn.statePatch)
                        else -> state.statusState
                    }
                    state.copy(
                        messages = if (alreadyAdded) state.messages else state.messages + replyMsg,
                        mode = turn.mode ?: state.mode,
                        statusState = updatedStatus,
                        manualOutfitOverride = null,
                        streamingMessage = null,
                        toolStatusText = null,
                        isSending = false
                    )
                }
                petMotionController.applyReplyExpression(replyMsg.mood, replyMsg.blush)
                petMotionController.enqueueReplyActions(replyMsg.turnId, replyMsg.actionSequence)
                maybeAutoPlay(replyMsg)
            }.onFailure { err ->
                streamingBuffer.clear()
                _uiState.update {
                    it.copy(
                        isSending = false,
                        streamingMessage = null,
                        toolStatusText = null,
                        bannerNotice = "发送失败：${err.message ?: "请检查网络连接"}"
                    )
                }
            }
        }
    }

    private fun sendMessageInDemo(userMsg: ChatMessage, text: String, hasImage: Boolean) {
        demoEngine.recordUserMessage(userMsg)
        viewModelScope.launch {
            demoEngine.streamReply(text, hasImage).collect { step ->
                when (step) {
                    is DemoStreamStep.ToolStatus -> {
                        _uiState.update { it.copy(toolStatusText = step.status) }
                    }
                    is DemoStreamStep.StreamingPreview -> {
                        _uiState.update {
                            it.copy(
                                toolStatusText = null,
                                streamingMessage = ChatMessage(
                                    id = "demo_streaming",
                                    isFromUser = false,
                                    segments = step.segments,
                                    mood = step.mood,
                                    timestamp = BackendApiClient.currentTimeLabel(),
                                    isStreaming = true
                                )
                            )
                        }
                    }
                    is DemoStreamStep.Completed -> {
                        _uiState.update { state ->
                            state.copy(
                                messages = state.messages + step.message,
                                statusState = step.updatedState,
                                usage = step.updatedUsage,
                                manualOutfitOverride = null,
                                streamingMessage = null,
                                toolStatusText = null,
                                isSending = false
                            )
                        }
                        petMotionController.applyReplyExpression(step.message.mood, step.message.blush)
                    }
                }
            }
        }
    }

    private fun maybeAutoPlay(message: ChatMessage) {
        val audio = message.audioUrl ?: return
        if (!VoicePlayerManager.isPlayableAudioUrl(audio)) return
        if (!_uiState.value.config.autoPlayVoice) return
        voicePlayer.playAutoOnce(message.id, audio, _uiState.value.config.token)
    }

    private fun applyBootstrap(payload: BootstrapPayload) {
        _uiState.update {
            it.copy(
                mode = payload.mode,
                draftEnabled = payload.draftEnabled,
                statusState = payload.state,
                piModel = payload.piModel,
                usage = payload.usage,
                ttsAvailable = payload.ttsAvailable,
                avatars = payload.avatars,
                messages = payload.messages,
                manualOutfitOverride = null
            )
        }
        petMotionController.applyReplyExpression(payload.state.mood, blush = false)
    }

    override fun onCleared() {
        super.onCleared()
        sseJob?.cancel()
        voicePlayer.release()
    }
}
