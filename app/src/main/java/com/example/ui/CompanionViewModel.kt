package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.VoicePlaybackState
import com.example.audio.VoicePlayerManager
import com.example.data.BackendApiClient
import com.example.data.DemoStreamStep
import com.example.data.LocalDemoEngine
import com.example.data.PairingLinkParser
import com.example.data.SettingsRepository
import com.example.data.model.AppMode
import com.example.data.model.ChatMessage
import com.example.data.model.ConnectionConfig
import com.example.data.model.ConnectionStatus
import com.example.data.model.KikimoraStatusState
import com.example.data.model.MessageSegment
import com.example.data.model.PiModelConfig
import com.example.data.model.PingResult
import com.example.data.model.SegmentKind
import com.example.data.model.SseEvent
import com.example.data.model.StageMediaSource
import com.example.data.model.StageOutfit
import com.example.data.model.UsageSummary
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

    val stageMediaSource: StageMediaSource
        get() = StageMediaSource.StaticSprite(activeOutfit)

    val isUsingRealBackend: Boolean
        get() = !config.useDemoMode && config.serverUrl.isNotBlank()
}

class CompanionViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepo = SettingsRepository(application.applicationContext)
    private val apiClient = BackendApiClient()
    private val demoEngine = LocalDemoEngine()
    private val voicePlayer = VoicePlayerManager(application.applicationContext)

    private val _uiState = MutableStateFlow(CompanionUiState())
    val uiState: StateFlow<CompanionUiState> = _uiState.asStateFlow()

    private var sseJob: Job? = null
    private var sseConnected: Boolean = false
    private var streamingBuffer = StringBuilder()

    init {
        viewModelScope.launch {
            voicePlayer.state.collectLatest { playback ->
                _uiState.update { it.copy(playbackState = playback) }
            }
        }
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

    fun avatarUrlFor(mood: String): String? {
        val state = _uiState.value
        if (!state.isUsingRealBackend) return null
        return apiClient.buildAvatarUrl(state.config.serverUrl, state.config.token, mood)
    }

    /**
     * Called when MainActivity receives ON_RESUME after lockscreen or backgrounding.
     * Re-checks SSE connection and silently pulls `/api/mobile/bootstrap` to sync wakeup_reply.
     */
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

    fun openLightbox(imageSource: String) {
        _uiState.update { it.copy(lightboxImage = imageSource) }
    }

    fun closeLightbox() {
        _uiState.update { it.copy(lightboxImage = null) }
    }

    fun toggleAutoPlayVoice() {
        val next = !_uiState.value.config.autoPlayVoice
        viewModelScope.launch {
            settingsRepo.setAutoPlayVoice(next)
            _uiState.update {
                it.copy(
                    config = it.config.copy(autoPlayVoice = next),
                    bannerNotice = if (next) "已开启语音自动播放" else "已关闭语音自动播放"
                )
            }
            if (!next) voicePlayer.stop()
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
                        it.copy(
                            pendingImage = prepared,
                            isCompressingImage = false
                        )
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
                    bannerNotice = "已从配对链接导入服务器配置，正在连接奇奇莫拉…"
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
            activateDemoMode("已切换为本地演示模式，随时可在设置中重连后端")
        }
    }

    fun sendMessage(rawText: String) {
        val trimmed = rawText.trim()
        val image = _uiState.value.pendingImage
        if (trimmed.isEmpty() && image == null) return
        if (_uiState.value.isSending) return

        val displayText = if (trimmed.isEmpty()) "（分享了一张照片）" else trimmed
        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            isFromUser = true,
            segments = listOf(MessageSegment(SegmentKind.SPEECH, displayText)),
            imageUriOrDataUrl = image?.previewUri?.toString(),
            timestamp = BackendApiClient.currentTimeLabel()
        )

        _uiState.update {
            it.copy(
                messages = it.messages + userMsg,
                pendingImage = null,
                isSending = true,
                toolStatusText = "奇奇莫拉正在想呢…",
                bannerNotice = null
            )
        }

        if (_uiState.value.isUsingRealBackend) {
            sendMessageToBackend(trimmed, image?.dataUrl)
        } else {
            sendMessageInDemo(userMsg, displayText, hasImage = image != null)
        }
    }

    fun switchMode(targetMode: AppMode) {
        if (_uiState.value.mode == targetMode) return
        _uiState.update { it.copy(mode = targetMode, manualOutfitOverride = null) }

        if (_uiState.value.isUsingRealBackend) {
            viewModelScope.launch {
                val cfg = _uiState.value.config
                apiClient.sendControl(
                    baseUrl = cfg.serverUrl,
                    token = cfg.token,
                    action = "set_mode",
                    params = mapOf("mode" to targetMode.wireValue)
                ).onSuccess { payload ->
                    if (payload != null) {
                        applyBootstrap(payload)
                    } else {
                        syncBootstrap(cfg, targetMode, silent = false)
                    }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(bannerNotice = "切换模式失败：${err.localizedMessage ?: "请重试"}")
                    }
                }
            }
        } else {
            val payload = demoEngine.switchMode(targetMode)
            applyBootstrap(payload)
        }
    }

    fun setDraftEnabled(enabled: Boolean) {
        _uiState.update { it.copy(draftEnabled = enabled) }
        if (_uiState.value.isUsingRealBackend) {
            viewModelScope.launch {
                val cfg = _uiState.value.config
                apiClient.sendControl(
                    baseUrl = cfg.serverUrl,
                    token = cfg.token,
                    action = "set_draft",
                    params = mapOf("draft" to enabled)
                ).onFailure { err ->
                    _uiState.update {
                        it.copy(bannerNotice = "更新 <draft> 失败：${err.localizedMessage ?: "网络异常"}")
                    }
                }
            }
        } else {
            applyBootstrap(demoEngine.setDraftEnabled(enabled))
        }
    }

    fun selectPiModel(preset: String) {
        _uiState.update { it.copy(piModel = it.piModel.copy(current = preset)) }
        if (_uiState.value.isUsingRealBackend) {
            viewModelScope.launch {
                val cfg = _uiState.value.config
                apiClient.sendControl(
                    baseUrl = cfg.serverUrl,
                    token = cfg.token,
                    action = "set_pi_model",
                    params = mapOf("pi_model" to preset, "preset" to preset)
                ).onFailure { err ->
                    _uiState.update {
                        it.copy(bannerNotice = "切换模型预设失败：${err.localizedMessage ?: "网络异常"}")
                    }
                }
            }
        } else {
            applyBootstrap(demoEngine.selectPiModel(preset))
        }
    }

    fun clearEntertainmentSession() {
        if (_uiState.value.mode != AppMode.ENTERTAINMENT) return
        if (_uiState.value.isUsingRealBackend) {
            viewModelScope.launch {
                val cfg = _uiState.value.config
                apiClient.sendControl(
                    baseUrl = cfg.serverUrl,
                    token = cfg.token,
                    action = "clear_short_session",
                    params = mapOf("mode" to AppMode.ENTERTAINMENT.wireValue)
                ).onSuccess { payload ->
                    if (payload != null) {
                        applyBootstrap(payload)
                    } else {
                        _uiState.update { it.copy(messages = emptyList(), bannerNotice = "已清空短会话记录") }
                    }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(bannerNotice = "清空会话失败：${err.localizedMessage ?: "请重试"}")
                    }
                }
            }
        } else {
            applyBootstrap(demoEngine.clearEntertainmentSession())
            _uiState.update { it.copy(bannerNotice = "已清空当前轻松私服短会话") }
        }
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
            val ok = syncBootstrap(config, _uiState.value.mode, silent = false)
            if (ok) {
                startSseLoop(config)
            }
        }
    }

    private suspend fun syncBootstrap(
        config: ConnectionConfig,
        mode: AppMode,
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
                            "后端同步失败：${err.localizedMessage ?: "请检查隧道地址与 Token"}"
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
                    when (event) {
                        is SseEvent.Connected -> {
                            sseConnected = true
                            retryDelayMs = 2000L
                            _uiState.update { it.copy(connectionStatus = ConnectionStatus.CONNECTED) }
                        }
                        is SseEvent.ToolStatus -> {
                            _uiState.update { it.copy(toolStatusText = event.text) }
                        }
                        is SseEvent.ReplyChunk -> {
                            handleSseChunk(event)
                        }
                        is SseEvent.MessageDone -> {
                            streamingBuffer.clear()
                            _uiState.update { state ->
                                val exists = state.messages.any { it.id == event.message.id }
                                val updatedList = if (exists) {
                                    state.messages.map { if (it.id == event.message.id) event.message else it }
                                } else {
                                    state.messages + event.message
                                }
                                state.copy(
                                    messages = updatedList,
                                    streamingMessage = null,
                                    toolStatusText = null,
                                    isSending = false
                                )
                            }
                            maybeAutoPlay(event.message)
                        }
                        is SseEvent.WakeupReply -> {
                            _uiState.update { state ->
                                val exists = state.messages.any { it.id == event.message.id }
                                state.copy(
                                    messages = if (exists) state.messages else state.messages + event.message,
                                    bannerNotice = "奇奇莫拉主动发来了一条新消息"
                                )
                            }
                            maybeAutoPlay(event.message)
                        }
                        is SseEvent.StateUpdate -> {
                            _uiState.update { state ->
                                state.copy(
                                    statusState = event.state,
                                    mode = event.mode ?: state.mode,
                                    draftEnabled = event.draftEnabled ?: state.draftEnabled,
                                    manualOutfitOverride = null
                                )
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
                if (!_uiState.value.isUsingRealBackend) break
                delay(retryDelayMs)
                retryDelayMs = (retryDelayMs * 2).coerceAtMost(15000L)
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

    private fun sendMessageToBackend(text: String, imageDataUrl: String?) {
        val cfg = _uiState.value.config
        val mode = _uiState.value.mode
        streamingBuffer.clear()
        viewModelScope.launch {
            apiClient.sendMessage(
                baseUrl = cfg.serverUrl,
                token = cfg.token,
                text = text,
                imageBase64 = imageDataUrl,
                mode = mode
            ).onSuccess { directReply ->
                if (directReply != null) {
                    streamingBuffer.clear()
                    _uiState.update { state ->
                        val exists = state.messages.any { it.id == directReply.id }
                        state.copy(
                            messages = if (exists) state.messages else state.messages + directReply,
                            streamingMessage = null,
                            toolStatusText = null,
                            isSending = false
                        )
                    }
                    maybeAutoPlay(directReply)
                    // Refresh state & usage quietly after reply completes
                    syncBootstrap(cfg, mode, silent = true)
                }
                // Otherwise wait for SSE reply_chunk / done events
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSending = false,
                        streamingMessage = null,
                        toolStatusText = null,
                        bannerNotice = "消息发送失败：${err.localizedMessage ?: "请检查网络连接"}"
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
                        maybeAutoPlay(step.message)
                    }
                }
            }
        }
    }

    private fun maybeAutoPlay(message: ChatMessage) {
        val audio = message.audioUrl ?: return
        if (!_uiState.value.config.autoPlayVoice) return
        // In demo mode only auto-play if it's real audio; keep demo audio tap-to-play or gentle auto-play
        voicePlayer.play(message.id, audio, _uiState.value.config.token)
    }

    private fun applyBootstrap(payload: com.example.data.model.BootstrapPayload) {
        _uiState.update {
            it.copy(
                mode = payload.mode,
                draftEnabled = payload.draftEnabled,
                statusState = payload.state,
                piModel = payload.piModel,
                usage = payload.usage,
                messages = payload.messages,
                manualOutfitOverride = null
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        sseJob?.cancel()
        voicePlayer.release()
    }
}
