package com.example.ui

import android.app.Application
import com.example.data.model.HeartbeatConfig
import com.example.data.model.HeartbeatItem
import com.example.heartbeat.HeartbeatDelivery
import com.example.heartbeat.HeartbeatForegroundService
import com.example.heartbeat.HeartbeatNotifications
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.InteractionVoiceBank
import com.example.audio.VoicePlaybackState
import com.example.audio.VoicePlayer
import com.example.audio.VoicePlayerManager
import com.example.data.BackendApiClient
import com.example.data.BackendRoutes
import com.example.data.ApiBusinessException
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
import com.example.data.model.MobileAudioTurn
import com.example.data.model.MessageSegment
import com.example.data.model.PiModelConfig
import com.example.data.model.PiModelPreset
import com.example.data.model.PingResult
import com.example.data.model.SegmentKind
import com.example.data.model.SseEvent
import com.example.data.model.StageOutfit
import com.example.data.model.StageScene
import com.example.data.model.UsageSummary
import com.example.pet.AssetManagerPetAssetProvider
import com.example.pet.PetAssetProvider
import com.example.pet.PetMotionController
import com.example.pet.PetMotionPhase
import com.example.util.AppDiagnostics
import com.example.util.ImageCompressor
import com.example.util.PreparedImageAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

data class CompanionUiState(
    val heartbeatConfig: HeartbeatConfig? = null,
    val heartbeatKeepalive: Boolean = false,
    val heartbeatBusy: Boolean = false,
    val heartbeatNotice: String? = null,
    val heartbeatFocusId: String? = null,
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
    val firstReplySegment: MessageSegment? = null,
    val latestPetReply: ChatMessage? = null,
    val toolStatusText: String? = null,
    val isSending: Boolean = false,
    val isSwitchingMode: Boolean = false,
    val isStageExpanded: Boolean = true,
    val pendingImage: PreparedImageAttachment? = null,
    val isCompressingImage: Boolean = false,
    val lightboxImage: String? = null,
    val isSettingsOpen: Boolean = false,
    val isPinging: Boolean = false,
    val pingResult: PingResult? = null,
    val bannerNotice: String? = null,
    val isUploadingDiagnostic: Boolean = false,
    val diagnosticNotice: String? = null,
    val playbackState: VoicePlaybackState = VoicePlaybackState()
) {
    val activeOutfit: StageOutfit
        get() = config.stageOutfit

    val stageScene: StageScene
        get() = StageScene.fromId(config.stageSceneId)

    val isBedroomLightsOff: Boolean
        get() = stageScene == StageScene.BEDROOM && config.bedroomLightsOff

    val isUsingRealBackend: Boolean
        get() = !config.useDemoMode && config.hasEndpoint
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
    private val interactionVoiceBank by lazy { InteractionVoiceBank(application) }
    val petMotionController = PetMotionController(petAssetProvider)

    private val _uiState = MutableStateFlow(CompanionUiState())
    val uiState: StateFlow<CompanionUiState> = _uiState.asStateFlow()

    private var sseJob: Job? = null
    private var routeJob: Job? = null
    private var bootstrapJob: Job? = null
    private val backendRoutes = BackendRoutes(application)
    private var historyVoiceRequest: Job? = null
    private var replyActionJob: Job? = null
    private var sseConnected: Boolean = false
    private var streamingBuffer = StringBuilder()
    private var notebookGeneration = 0L

    init {
        if (autoInitialize) {
            viewModelScope.launch {
                kotlinx.coroutines.delay(180L)
                petAssetProvider.preloadCommonAssets()
            }
        }
        viewModelScope.launch {
            voicePlayer.state.collectLatest { playback ->
                _uiState.update { it.copy(playbackState = playback) }
            }
        }
        viewModelScope.launch {
            if (autoInitialize) withContext(Dispatchers.IO) { interactionVoiceBank }
            petMotionController.state.map { motion ->
                val actionId = when (motion.motionPhase) {
                    PetMotionPhase.PART_REACTION ->
                        motion.activeActionId?.takeIf { motion.presentedActionRunId == motion.actionRunId }
                    PetMotionPhase.LANDING -> motion.activeActionId
                    PetMotionPhase.PICKED_UP, PetMotionPhase.AIRBORNE_DRAG ->
                        motion.activeActionId?.takeIf { PetMotionController.isPickupAction(it) }
                    PetMotionPhase.THROWN_FLIGHT -> PetMotionController.ACTION_AIRBORNE_LOOP
                    else -> null
                }
                actionId?.let { it to motion.actionRunId }
            }.distinctUntilChanged().collect { effect ->
                if (effect == null || _uiState.value.isSending) return@collect
                val playback = voicePlayer.state.value
                if (playback.isPlaying || playback.isPreparing) return@collect
                val line = interactionVoiceBank.next(effect.first) ?: return@collect
                petMotionController.showInteractionCaption(line.text, line.captionMs)
                voicePlayer.play("pet-interaction-${effect.second}-${effect.first}", line.audioUrl)
            }
        }
        if (autoInitialize) {
            viewModelScope.launch {
                val savedConfig = settingsRepo.configFlow.first()
                _uiState.update {
                    it.copy(
                        config = savedConfig,
                        isStageExpanded = !savedConfig.dragInteractionEnabled
                    )
                }
                if (savedConfig.useDemoMode || !savedConfig.hasEndpoint) {
                    activateDemoMode()
                }
                launch { backendRoutes.changes().collect { routeToBackend() } }
                while (true) {
                    delay(30_000)
                    if (backendRoutes.current().preferLan ||
                        _uiState.value.connectionStatus == ConnectionStatus.OFFLINE) routeToBackend()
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

    fun uploadDiagnostic() {
        val state = _uiState.value
        if (state.isUploadingDiagnostic) return
        val config = state.config
        if (!state.isUsingRealBackend || config.token.isBlank()) {
            _uiState.update { it.copy(diagnosticNotice = "请先配对电脑端") }
            return
        }
        _uiState.update { it.copy(isUploadingDiagnostic = true, diagnosticNotice = null) }
        viewModelScope.launch {
            val report = withContext(Dispatchers.IO) { AppDiagnostics.report(getApplication()) }
            val notice = apiClient.uploadDiagnostic(config.serverUrl, config.token, report).fold(
                onSuccess = { "已上传 · 编号 $it" },
                onFailure = { error ->
                    when ((error as? ApiBusinessException)?.httpStatus) {
                        404 -> "电脑端还未启用报告接口，请更新并重启奇奇莫拉 V3"
                        401 -> "配对失效，请重新配对后上传"
                        else -> "上传失败，请检查电脑端连接后重试"
                    }
                }
            )
            _uiState.update { it.copy(isUploadingDiagnostic = false, diagnosticNotice = notice) }
        }
    }

    private val heartbeatApi by lazy { (apiClient as? BackendApiClient) ?: BackendApiClient() }
    private val heartbeatLock = Mutex()
    private var heartbeatForeground = false
    private var heartbeatTarget: Pair<Long, String>? = null
    private val presentedHeartbeats = mutableSetOf<String>()

    fun setHeartbeatForeground(foreground: Boolean) {
        heartbeatForeground = foreground
        if (!foreground) return
        viewModelScope.launch {
            val keepalive = settingsRepo.heartbeatKeepalive.first()
            val config = settingsRepo.configFlow.first()
            _uiState.update { it.copy(heartbeatKeepalive = keepalive) }
            if (heartbeatForeground && keepalive && !config.useDemoMode && config.hasEndpoint) {
                runCatching { HeartbeatForegroundService.setRunning(getApplication(), true) }
                    .onFailure { _uiState.update { it.copy(heartbeatNotice = "实时陪伴未能启动，定时拉取仍可用") } }
            }
        }
    }

    fun openHeartbeat(seq: Long, id: String) {
        heartbeatTarget = seq to id
        syncHeartbeatInbox()
    }

    private fun syncHeartbeatInbox(event: HeartbeatItem? = null) {
        if (!heartbeatForeground || !_uiState.value.isUsingRealBackend) return
        viewModelScope.launch {
            heartbeatLock.withLock {
                val config = _uiState.value.config
                val target = heartbeatTarget
                try {
                    if (!heartbeatForeground || config.serverUrl.isBlank()) return@withLock
                    val items = when {
                        target != null -> heartbeatApi.heartbeatInbox(config.serverUrl, config.token,
                            target.first - 1, unreadOnly = false).items.filter {
                            it.seq == target.first && it.message.id == target.second
                        }
                        event != null -> listOf(event)
                        else -> heartbeatApi.heartbeatInbox(config.serverUrl, config.token, 0, unreadOnly = true)
                            .items.filter { it.kind != "test" }
                    }.filterNot { it.audioPending }.sortedBy { it.seq }
                    if (items.isEmpty() || !heartbeatForeground || !stillOn(config)) return@withLock
                    val latest = items.last()
                    val newlyPresented = items.filter { it.message.id !in presentedHeartbeats }
                    if (newlyPresented.isNotEmpty() || (target != null && _uiState.value.heartbeatFocusId != target.second)) {
                        if (!_uiState.value.isSending) syncBootstrap(config, _uiState.value.mode, silent = true)
                        if (!heartbeatForeground || !stillOn(config)) return@withLock
                        _uiState.update { state ->
                            val messages = state.messages.toMutableList()
                            items.forEach { item ->
                                val message = item.message
                                val index = messages.indexOfFirst {
                                    it.id == message.id || (message.turnId != null && it.turnId == message.turnId)
                                }
                                if (index < 0) messages += message
                                else messages[index] = message
                            }
                            state.copy(messages = messages, latestPetReply = latest.message,
                                heartbeatFocusId = target?.let { latest.message.id })
                        }
                        presentedHeartbeats += items.map { it.message.id }
                        if (!_uiState.value.isSending) {
                            latest.scene?.let(::setStageScene)
                            petMotionController.applyReplyExpression(latest.message.mood, latest.message.blush)
                            presentReplyActions(latest.message, syncStageAudio = false)
                            maybeAutoPlay(latest.message)
                        }
                    }
                    HeartbeatDelivery.acknowledge(getApplication(), heartbeatApi, config.serverUrl, config.token, items)
                    if (target != null && heartbeatTarget == target) heartbeatTarget = null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Keep unread items on the server for the next foreground sync.
                }
            }
        }
    }

    fun refreshHeartbeatConfig() = heartbeatSettings {
        val config = _uiState.value.config
        val heartbeat = heartbeatApi.heartbeatConfig(config.serverUrl, config.token)
        if (stillOn(config)) _uiState.update { it.copy(heartbeatConfig = heartbeat) }
    }

    fun setHeartbeatConfig(changes: JSONObject) = heartbeatSettings {
        val config = _uiState.value.config
        val heartbeat = heartbeatApi.heartbeatConfig(config.serverUrl, config.token, changes)
        if (stillOn(config)) _uiState.update { it.copy(heartbeatConfig = heartbeat) }
    }

    fun setHeartbeatKeepalive(enabled: Boolean) = heartbeatSettings {
        val context = getApplication<Application>()
        if (enabled) {
            check(HeartbeatNotifications(context).alertsAllowed()) { "请先允许自主唤醒通知" }
            check(heartbeatForeground) { "请在 App 前台开启实时陪伴" }
        }
        settingsRepo.setHeartbeatKeepalive(enabled)
        try {
            HeartbeatForegroundService.setRunning(context, enabled)
        } catch (e: RuntimeException) {
            settingsRepo.setHeartbeatKeepalive(!enabled)
            throw e
        }
        _uiState.update { it.copy(heartbeatKeepalive = enabled) }
    }

    fun testHeartbeat() = heartbeatSettings {
        val context = getApplication<Application>()
        check(HeartbeatNotifications(context).alertsAllowed()) { "请先允许自主唤醒通知" }
        val config = _uiState.value.config
        val test = heartbeatApi.testHeartbeat(config.serverUrl, config.token)
        val posted = HeartbeatDelivery.notifyInbox(context, heartbeatApi, config.serverUrl, config.token, test)
        _uiState.update { it.copy(heartbeatNotice = if (posted) "测试通知已发送，点按通知查看消息" else "测试已写入收件箱，等待通知投递") }
    }

    private fun heartbeatSettings(block: suspend () -> Unit) {
        if (_uiState.value.heartbeatBusy) return
        _uiState.update { it.copy(heartbeatBusy = true, heartbeatNotice = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(heartbeatNotice = e.message ?: "心跳请求失败") }
            } finally {
                _uiState.update { it.copy(heartbeatBusy = false) }
            }
        }
    }

    fun onAppResumed() {
        val current = _uiState.value
        if (!current.isUsingRealBackend) return
        viewModelScope.launch {
            // A notification tap refreshes history before presenting its inbox item.
            if (heartbeatTarget == null) syncBootstrap(current.config, current.mode, silent = true)
            refreshPendingAudio()
            if (!sseConnected || sseJob?.isActive != true) {
                startSseLoop(current.config)
            }
            syncHeartbeatInbox()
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
        val outfit = _uiState.value.activeOutfit.toggled()
        _uiState.update { it.copy(config = it.config.copy(stageOutfit = outfit)) }
        viewModelScope.launch {
            settingsRepo.setStageOutfit(outfit)
        }
    }

    fun setPetScale(scale: Float) {
        val clamped = scale.coerceIn(0.65f, 1.35f)
        _uiState.update { it.copy(config = it.config.copy(petScale = clamped)) }
        viewModelScope.launch {
            settingsRepo.setPetScale(clamped)
        }
    }

    fun setStageScene(scene: StageScene) {
        if (_uiState.value.config.stageSceneId == scene.id) return
        _uiState.update { it.copy(config = it.config.copy(stageSceneId = scene.id)) }
        viewModelScope.launch {
            settingsRepo.setStageSceneId(scene.id)
        }
    }

    fun setBedroomLightsOff(off: Boolean) {
        if (_uiState.value.config.bedroomLightsOff == off) return
        _uiState.update { it.copy(config = it.config.copy(bedroomLightsOff = off)) }
        viewModelScope.launch {
            settingsRepo.setBedroomLightsOff(off)
        }
    }

    fun toggleBedroomLights() {
        setBedroomLightsOff(!_uiState.value.config.bedroomLightsOff)
    }

    fun setDragInteractionEnabled(enabled: Boolean) {
        petMotionController.resetPosition()
        _uiState.update {
            it.copy(
                config = it.config.copy(dragInteractionEnabled = enabled),
                isStageExpanded = !enabled,
                bannerNotice = if (enabled) {
                    "已开启桌宠拖曳互动，可自由拎起、拖曳与甩飞"
                } else {
                    "已切换为日常大屏互动模式"
                }
            )
        }
        viewModelScope.launch {
            settingsRepo.setDragInteractionEnabled(enabled)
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
        _uiState.update {
            it.copy(
                config = it.config.copy(autoPlayVoice = enabled),
                bannerNotice = if (enabled) "已开启语音自动播报" else "已关闭语音自动播报（仍可手动点播）"
            )
        }
        if (!enabled) voicePlayer.stop()
        viewModelScope.launch {
            settingsRepo.setAutoPlayVoice(enabled)
        }
    }

    fun toggleAudioPlayback(message: ChatMessage, syncStageAudio: Boolean = false) {
        historyVoiceRequest?.cancel()
        val config = _uiState.value.config
        val current = _uiState.value.messages.firstOrNull { it.id == message.id } ?: message
        val audio = current.audioStream?.takeIf { !it.complete || it.clips.isNotEmpty() }
        if (audio != null) {
            if (voicePlayer.state.value.activeMessageId == message.id) {
                voicePlayer.stop()
            } else {
                voicePlayer.playStream(
                    message.id, audio, config.token, auto = false,
                    stageSegments = message.segments.takeIf { syncStageAudio }
                )
                if (!audio.complete) refreshAudioTurn(audio)
            }
            return
        }
        val audioUrl = current.audioUrl
        if (audioUrl == null) {
            if (current.historyVoice && _uiState.value.isUsingRealBackend) playHistoryVoice(current, config)
            return
        }
        voicePlayer.togglePlay(
            messageId = message.id,
            audioUrl = audioUrl,
            authToken = config.token
        )
    }

    private fun playHistoryVoice(message: ChatMessage, config: ConnectionConfig) {
        historyVoiceRequest = viewModelScope.launch {
            val body = org.json.JSONObject().put("op", "history_audio").put("message_id", message.id)
            apiClient.sendControl(config.serverUrl, config.token, body).onSuccess { result ->
                if (!stillOn(config) || _uiState.value.messages.none { it.id == message.id }) return@onSuccess
                val updated = message.copy(audioUrl = result.audioUrl, audioStream = result.audioStream)
                _uiState.update { state ->
                    state.copy(messages = state.messages.map { if (it.id == message.id) updated else it })
                }
                val audio = result.audioStream
                if (audio != null) {
                    voicePlayer.playStream(message.id, audio, config.token, auto = false)
                    if (!audio.complete) refreshAudioTurn(audio)
                } else if (result.audioUrl != null) {
                    voicePlayer.play(message.id, result.audioUrl, config.token)
                }
            }.onFailure { error ->
                if (stillOn(config)) _uiState.update { it.copy(bannerNotice = error.message ?: "这条语音暂时无法播放") }
            }
        }
    }

    fun refreshNotebook() {
        val current = _uiState.value
        if (!current.isUsingRealBackend) return
        val generation = notebookGeneration
        viewModelScope.launch {
            apiClient.fetchNotebook(current.config.serverUrl, current.config.token).onSuccess { snapshot ->
                if (notebookGeneration == generation && stillOn(current.config)) updateNotebook(snapshot)
            }
        }
    }

    private fun stillOn(config: ConnectionConfig): Boolean {
        val current = _uiState.value
        return current.isUsingRealBackend && current.config.serverUrl == config.serverUrl && current.config.token == config.token
    }

    private fun updateNotebook(snapshot: KikimoraStatusState) {
        notebookGeneration++
        _uiState.update { it.copy(statusState = snapshot) }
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
            val old = _uiState.value.config
            val token = parsed.token.ifBlank { old.token }
            val keep = token == old.token
            val lan = BackendRoutes.isLanAddress(parsed.serverUrl)
            saveConnection(
                if (lan) parsed.serverUrl else old.lanServerUrl.takeIf { keep }.orEmpty(),
                if (!lan) parsed.serverUrl else old.publicServerUrl.takeIf { keep }.orEmpty(),
                token, false
            )
        }
        return true
    }

    fun testConnection(serverUrl: String, token: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isPinging = true, pingResult = null) }
            val normalized = PairingLinkParser.normalizeServerUrl(serverUrl).orEmpty()
            val result = if (BackendRoutes.isLanAddress(normalized) &&
                (!backendRoutes.current().preferLan || !backendRoutes.verifyLan(normalized, token.trim()))
            ) PingResult(false, 0, "未在当前 Wi-Fi 找到配对的电脑")
            else apiClient.ping(normalized, token.trim())
            _uiState.update { it.copy(isPinging = false, pingResult = result) }
        }
    }

    fun discoverLan() {
        viewModelScope.launch {
            val config = settingsRepo.configFlow.first()
            _uiState.update { it.copy(isPinging = true, pingResult = null) }
            val address = backendRoutes.discoverAndSave(config.token)
            if (address != null) {
                val saved = settingsRepo.configFlow.first()
                _uiState.update { it.copy(config = saved.copy(serverUrl = it.config.serverUrl)) }
                routeToBackend()
            }
            val message = when {
                address != null -> "已找到并保存配对电脑"
                config.token.isBlank() -> "请先保存电脑配对令牌"
                else -> "当前网络未找到配对电脑，请确认已连接同一 Wi-Fi"
            }
            _uiState.update { it.copy(isPinging = false, pingResult = PingResult(address != null, 0, message)) }
        }
    }

    fun saveAndConnect(lanUrl: String, publicUrl: String, token: String, useDemoMode: Boolean) {
        viewModelScope.launch {
            val lan = PairingLinkParser.normalizeServerUrl(lanUrl).orEmpty()
            val remote = PairingLinkParser.normalizeServerUrl(publicUrl).orEmpty()
            if ((lanUrl.isNotBlank() && !BackendRoutes.isLanAddress(lan)) ||
                (publicUrl.isNotBlank() && (!remote.startsWith("https://", ignoreCase = true) || BackendRoutes.isLanAddress(remote)))
            ) {
                _uiState.update { it.copy(pingResult = PingResult(false, 0, "请填写局域网 IP 或 .local 地址，以及公网 HTTPS 地址")) }
                return@launch
            }
            saveConnection(lan, remote, token, useDemoMode)
        }
    }

    private suspend fun saveConnection(lan: String, remote: String, token: String, demo: Boolean) {
        routeJob?.cancel()
        bootstrapJob?.cancel()
        sseJob?.cancel()
        val config = _uiState.value.config.copy(
            serverUrl = "", lanServerUrl = lan, publicServerUrl = remote, token = token.trim(),
            useDemoMode = demo || (lan.isBlank() && remote.isBlank())
        )
        settingsRepo.saveConnection(config)
        val saved = settingsRepo.configFlow.first()
        _uiState.update { it.copy(config = saved, isSettingsOpen = false, pingResult = null) }
        if (config.useDemoMode) activateDemoMode("已切换至本地演示模式") else routeToBackend()
    }

    fun retryBackendConnection() {
        val cfg = _uiState.value.config
        if (cfg.hasEndpoint) {
            _uiState.update { it.copy(config = cfg.copy(useDemoMode = false)) }
            routeToBackend(force = true)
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

    fun sendMessage(rawText: String, overrideImageDataUrl: String? = null, syncStageAudio: Boolean = false): Boolean {
        val trimmed = rawText.trim()
        val image = _uiState.value.pendingImage
        val effectiveImageDataUrl = overrideImageDataUrl ?: image?.dataUrl
        val previewImage = image?.previewUri?.toString() ?: overrideImageDataUrl
        val state = _uiState.value
        if ((trimmed.isEmpty() && effectiveImageDataUrl == null) || state.isSending || state.isSwitchingMode) return false
        if (state.isUsingRealBackend && state.config.serverUrl.isBlank()) {
            _uiState.update { it.copy(bannerNotice = "当前没有可用连接") }
            return false
        }
        historyVoiceRequest?.cancel()
        if (voicePlayer.state.value.activeMessageId?.startsWith("pet-interaction-") == true) {
            voicePlayer.stop()
        }
        petMotionController.clearReactionWhisper()

        val displayText = if (trimmed.isEmpty()) "（分享了一张照片）" else trimmed
        _uiState.update { it.copy(heartbeatFocusId = null) }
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
                firstReplySegment = null,
                latestPetReply = null,
                toolStatusText = "奇奇莫拉正在想呢…",
                bannerNotice = null
            )
        }

        if (_uiState.value.isUsingRealBackend) {
            // Allow empty text when only an image is sent
            sendMessageToBackend(text = trimmed, imageB64 = effectiveImageDataUrl, syncStageAudio = syncStageAudio)
        } else {
            sendMessageInDemo(userMsg, displayText, hasImage = effectiveImageDataUrl != null)
        }
        return true
    }

    fun switchMode(targetMode: AppMode) {
        val current = _uiState.value
        if (current.mode == targetMode || current.isSwitchingMode || current.isSending) return

        if (!current.isUsingRealBackend) {
            val payload = demoEngine.switchMode(targetMode)
            applyBootstrap(payload)
            return
        }

        _uiState.update { it.copy(isSwitchingMode = true, bannerNotice = null) }
        viewModelScope.launch {
            val cfg = current.config
            try {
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
                            latestPetReply = null,
                            statusState = control.state ?: state.statusState
                        )
                    }
                    if (control.history == null) {
                        syncBootstrap(cfg, confirmedMode, silent = true)
                    }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(bannerNotice = "切换模式失败：${err.message ?: "请检查后端连接"}")
                    }
                }
            } finally {
                _uiState.update { it.copy(isSwitchingMode = false) }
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
                        latestPetReply = null,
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
        routeJob?.cancel()
        bootstrapJob?.cancel()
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

    private fun routeToBackend(force: Boolean = false) {
        val config = _uiState.value.config
        if (config.useDemoMode || !config.hasEndpoint) return
        routeJob?.cancel()
        routeJob = viewModelScope.launch {
            val selected = backendRoutes.select(config)
            val saved = settingsRepo.configFlow.first()
            val previous = _uiState.value
            if (previous.config.token != config.token || saved.token != config.token ||
                previous.config.useDemoMode) return@launch
            val next = previous.config.copy(serverUrl = selected, lanServerUrl = saved.lanServerUrl,
                savedLanUrls = saved.savedLanUrls, publicServerUrl = saved.publicServerUrl)
            _uiState.update { it.copy(config = next) }
            if (!force && selected.isNotBlank() && selected == previous.config.serverUrl &&
                previous.connectionStatus != ConnectionStatus.OFFLINE) return@launch
            if (selected.isBlank()) {
                bootstrapJob?.cancel()
                sseJob?.cancel()
                _uiState.update { it.copy(connectionStatus = ConnectionStatus.OFFLINE,
                    bannerNotice = "局域网未连到配对的电脑，请检查 Wi-Fi 或填写公网地址") }
            } else connectBackend(next, keepPresentation = previous.config.serverUrl.isNotBlank())
        }
    }

    private fun connectBackend(config: ConnectionConfig, keepPresentation: Boolean = false) {
        bootstrapJob?.cancel()
        sseJob?.cancel()
        sseConnected = false
        _uiState.update { it.copy(connectionStatus = ConnectionStatus.CONNECTING) }
        bootstrapJob = viewModelScope.launch {
            val ok = syncBootstrap(config, mode = null, silent = false, keepPresentation = keepPresentation)
            if (ok) {
                startSseLoop(config)
                syncHeartbeatInbox()
            }
        }
    }

    private suspend fun syncBootstrap(
        config: ConnectionConfig,
        mode: AppMode?,
        silent: Boolean,
        keepPresentation: Boolean = silent
    ): Boolean {
        val generation = notebookGeneration
        val res = apiClient.bootstrap(config.serverUrl, config.token, mode)
        return res.fold(
            onSuccess = { payload ->
                if (!stillOn(config)) return@fold false
                applyBootstrap(payload, updateNotebook = notebookGeneration == generation, preservePresentation = keepPresentation)
                _uiState.update {
                    it.copy(
                        connectionStatus = ConnectionStatus.CONNECTED,
                        bannerNotice = if (silent) it.bannerNotice else null
                    )
                }
                true
            },
            onFailure = { err ->
                if (!stillOn(config)) return@fold false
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
                    handleSseEvent(event)
                    if (event is SseEvent.Connected) {
                        retryDelayMs = 2000L
                    } else if (event is SseEvent.Disconnected && stillOn(config)) {
                        routeToBackend()
                    }
                }
                if (!_uiState.value.isUsingRealBackend) break
                delay(retryDelayMs)
                retryDelayMs = (retryDelayMs * 2).coerceAtMost(15000L)
            }
        }
    }

    internal fun handleSseEvent(event: SseEvent) {
        when (event) {
            is SseEvent.Connected -> {
                val reconnecting = _uiState.value.connectionStatus == ConnectionStatus.RECONNECTING
                sseConnected = true
                _uiState.update { it.copy(connectionStatus = ConnectionStatus.CONNECTED) }
                if (reconnecting) {
                    refreshNotebook()
                    syncHeartbeatInbox()
                }
                refreshPendingAudio()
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
                        heartbeatFocusId = null,
                        messages = if (exists) state.messages else state.messages + msg,
                        latestPetReply = if (exists) state.latestPetReply else msg,
                        bannerNotice = "奇奇莫拉主动发来了一条新消息"
                    )
                }
                petMotionController.applyReplyExpression(msg.mood, msg.blush)
                petMotionController.enqueueReplyActions(msg.turnId, msg.actionSequence)
                maybeAutoPlay(msg)
            }

            is SseEvent.HeartbeatReply -> {
                if (event.item.kind != "test") syncHeartbeatInbox(event.item)
            }

            is SseEvent.AudioUpdate -> applyAudioTurn(event.audio)
            is SseEvent.NotebookUpdate -> updateNotebook(event.state)

            is SseEvent.BotModeUpdate -> {
                _uiState.update { it.copy(mode = event.mode) }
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
                if (event.fields.isNotEmpty()) {
                    updateNotebook(BackendApiClient.mergeStatusState(_uiState.value.statusState, event.fields))
                }
                val moodVal = event.expressionMood ?: event.fields["mood"]?.toString()
                    ?: event.fields["心情"]?.toString()
                    ?: _uiState.value.statusState.mood
                val blushVal = event.fields["blush"] as? Boolean ?: false
                petMotionController.applyReplyExpression(moodVal, blushVal)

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

    private var audioPollJob: Job? = null

    private fun refreshPendingAudio() {
        _uiState.value.messages.mapNotNull { it.audioStream }.filterNot { it.complete }.forEach(::refreshAudioTurn)
    }

    private fun refreshAudioTurn(audio: MobileAudioTurn) {
        val config = _uiState.value.config
        audioPollJob?.cancel()
        audioPollJob = viewModelScope.launch {
            repeat(15) { attempt ->
                if (attempt > 0) delay(1800L)
                if (!stillOn(config)) return@launch
                val current = _uiState.value.messages.firstNotNullOfOrNull { msg ->
                    msg.audioStream?.takeIf { it.turnId == audio.turnId }
                } ?: return@launch
                if (current.complete) return@launch
                var stopPolling = false
                apiClient.fetchAudioTurn(config.serverUrl, config.token, audio.turnId)
                    .onSuccess { fetched ->
                        if (!stillOn(config)) {
                            stopPolling = true
                        } else {
                            applyAudioTurn(fetched)
                            if (fetched.complete) stopPolling = true
                        }
                    }
                    .onFailure { err ->
                        if (err is ApiBusinessException && err.httpStatus == 404 && stillOn(config)) {
                            val latest = _uiState.value.messages.firstNotNullOfOrNull { msg ->
                                msg.audioStream?.takeIf { it.turnId == audio.turnId }
                            }
                            if (latest != null) applyAudioTurn(latest.copy(complete = true))
                            stopPolling = true
                        }
                    }
                if (stopPolling) return@launch
            }
        }
    }

    private fun applyAudioTurn(audio: MobileAudioTurn) {
        val message = _uiState.value.messages.firstOrNull { it.audioStream?.turnId == audio.turnId } ?: return
        val previous = message.audioStream ?: return
        if (previous.complete || audio.clips.size < previous.clips.size || audio == previous) return
        val updated = message.copy(audioStream = audio)
        _uiState.update { state ->
            state.copy(
                messages = state.messages.map { if (it.id == message.id) updated else it },
                latestPetReply = if (state.latestPetReply?.id == message.id) updated else state.latestPetReply
            )
        }
        voicePlayer.updateStream(message.id, audio)
    }

    private fun handleSseChunk(event: SseEvent.ReplyChunk) {
        if (streamingBuffer.isEmpty()) AppDiagnostics.record(AppDiagnostics.Event.REPLY_FIRST_VISIBLE)
        if (event.replacesPreview) {
            if (event.chunk.endsWith("…") && streamingBuffer.length > event.chunk.length) {
                return
            }
            streamingBuffer.clear()
        }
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
                firstReplySegment = it.firstReplySegment ?: segments.firstOrNull()?.let { segment ->
                    val end = segment.text.indexOfFirst { char -> char in "。！？!?" }
                    if (end >= 0) segment.copy(text = segment.text.take(end + 1)) else null
                },
                toolStatusText = null
            )
        }
    }

    private fun sendMessageToBackend(text: String, imageB64: String?, syncStageAudio: Boolean) {
        val cfg = _uiState.value.config
        val generation = notebookGeneration
        streamingBuffer.clear()
        AppDiagnostics.record(AppDiagnostics.Event.CHAT_START)
        viewModelScope.launch {
            apiClient.sendChat(
                baseUrl = cfg.serverUrl,
                token = cfg.token,
                text = text,
                imageB64 = imageB64,
                tts = true,
                audioTiming = syncStageAudio,
                outfit = cfg.stageOutfit
            ).onSuccess { turn ->
                AppDiagnostics.record(AppDiagnostics.Event.REPLY_FINAL)
                streamingBuffer.clear()
                val replyMsg = turn.message
                _uiState.update { state ->
                    val alreadyAdded = state.messages.any {
                        it.id == replyMsg.id || (replyMsg.turnId != null && it.turnId == replyMsg.turnId)
                    }
                    val updatedStatus = when {
                        notebookGeneration != generation -> state.statusState
                        turn.fullState != null -> turn.fullState
                        turn.statePatch.isNotEmpty() -> BackendApiClient.mergeStatusState(state.statusState, turn.statePatch)
                        else -> state.statusState
                    }
                    state.copy(
                        messages = if (alreadyAdded) state.messages else state.messages + replyMsg,
                        latestPetReply = replyMsg,
                        mode = turn.mode ?: state.mode,
                        statusState = updatedStatus,
                        streamingMessage = null,
                        toolStatusText = null,
                        isSending = false
                    )
                }
                turn.stageScene?.let(::setStageScene)
                petMotionController.applyReplyExpression(replyMsg.mood, replyMsg.blush)
                maybeAutoPlay(replyMsg, syncStageAudio)
                presentReplyActions(replyMsg, syncStageAudio)
                replyMsg.audioStream?.let(::refreshAudioTurn)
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

    private fun presentReplyActions(reply: ChatMessage, syncStageAudio: Boolean) {
        val outfit = _uiState.value.activeOutfit
        val plan = buildReplyActionPlan(reply, outfit)
        if (plan.isEmpty()) return

        val previousStart = replyActionJob
        val waitForVoice = syncStageAudio && _uiState.value.config.autoPlayVoice && reply.canPlayAudio
        replyActionJob = viewModelScope.launch {
            previousStart?.join()
            if (waitForVoice) {
                withTimeoutOrNull(1500L) {
                    voicePlayer.state.first {
                        (it.activeMessageId == reply.id && it.isPlaying) || it.failedMessageId == reply.id
                    }
                }
            }
            petMotionController.enqueueReplyActions(reply.turnId, plan)
        }
    }

    private fun buildReplyActionPlan(reply: ChatMessage, outfit: StageOutfit): List<String> {
        val maxActions = 4
        val plan = mutableListOf<String>()
        val seenKeys = mutableSetOf<String>()

        fun tryAdd(candidate: String): Boolean {
            val trimmed = candidate.trim()
            if (trimmed.isEmpty()) return false
            val resolved = petAssetProvider.resolveAction(outfit, trimmed)
            val key = resolved?.actionId?.lowercase() ?: trimmed.lowercase()
            if (!seenKeys.add(key)) return false
            plan.add(trimmed)
            return true
        }

        for (action in reply.actionSequence) {
            if (plan.size >= maxActions) break
            tryAdd(action)
        }

        if (plan.isNotEmpty()) {
            val speechCount = reply.segments.count { it.kind == SegmentKind.SPEECH }
            val totalReadingMs = reply.segments.sumOf { it.readingDurationMs }
            val targetCount = when {
                speechCount >= 3 || totalReadingMs >= 16_000L -> 3
                speechCount >= 2 || totalReadingMs >= 9_500L -> 2
                else -> 1
            }.coerceAtMost(maxActions)
            if (plan.size < targetCount) {
                for (candidate in moodAccompanimentPool(reply.mood, reply.blush, outfit)) {
                    if (plan.size >= targetCount) break
                    if (petAssetProvider.resolveAction(outfit, candidate) != null) {
                        tryAdd(candidate)
                    }
                }
            }
        }
        return plan
    }

    private fun moodAccompanimentPool(mood: String, blush: Boolean, outfit: StageOutfit): List<String> {
        val emotion = mood.trim().lowercase()
        if (outfit == StageOutfit.CASUAL) {
            if (blush) return listOf("casual_poke_cheek_shy", "casual_shy_hold_clothes", "casual_poke_cheek", "casual_gentle_blush_idle")
            return when (emotion) {
                "happy", "smile" -> listOf("casual_happy_wave", "casual_breeze", "casual_pat_head", "casual_touch_ear")
                "shy", "blush" -> listOf("casual_poke_cheek_shy", "casual_shy_hold_clothes", "casual_poke_cheek", "casual_blush_avert_gaze")
                "playful" -> listOf("casual_poke_chest", "casual_touch_ear", "casual_touch_tail", "casual_happy_wave")
                "curious" -> listOf("casual_touch_ear", "casual_pat_head", "casual_gentle_idle", "casual_breeze")
                "sleepy" -> listOf("casual_stretch", "casual_sleepy_idle", "casual_gentle_idle", "casual_calm_idle_2")
                "lonely" -> listOf("casual_gentle_idle", "casual_blush_to_calm", "casual_shy_hold_clothes", "casual_happy_wave")
                else -> listOf("casual_breeze", "casual_happy_wave", "casual_gentle_idle", "casual_tidy_clothes")
            }
        }
        if (blush) {
            return listOf("cheek_blush", "shy_fidget", "cover_face_peek", "blush_fidget", "cute_head_tilt")
        }
        return when (emotion) {
            "happy", "smile" -> listOf("happy_sway", "cute_head_tilt", "heart_hands", "ear_wiggle", "soft_wave")
            "shy", "blush" -> listOf("cheek_blush", "shy_fidget", "cover_face_peek", "blush_fidget", "lean_clingy")
            "playful" -> listOf("paw_gesture", "ear_wiggle", "cute_head_tilt", "happy_jump", "tail_swish")
            "curious" -> listOf("cute_head_tilt", "ear_twitch", "shake_ears", "lean_clingy", "soft_wave")
            "sleepy" -> listOf("stretch_lazy", "sleepy_ears", "doze_nod", "lean_clingy")
            "lonely" -> listOf("lonely_down", "lean_clingy", "shy_guard", "soft_wave")
            else -> listOf("soft_wave", "cute_head_tilt", "lean_clingy", "happy_sway", "ear_wiggle")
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
                                latestPetReply = step.message,
                                statusState = step.updatedState,
                                usage = step.updatedUsage,
                                streamingMessage = null,
                                toolStatusText = null,
                                isSending = false
                            )
                        }
                        petMotionController.applyReplyExpression(step.message.mood, step.message.blush)
                        maybeAutoPlay(step.message)
                    }
                }
            }
        }
    }

    private fun maybeAutoPlay(message: ChatMessage, syncStageAudio: Boolean = false) {
        val config = _uiState.value.config
        if (!config.autoPlayVoice) return
        message.audioStream?.let { audio ->
            voicePlayer.playStream(
                message.id, audio, config.token, auto = true,
                stageSegments = message.segments.takeIf { syncStageAudio }
            )
            return
        }
        val audio = message.audioUrl ?: return
        if (!VoicePlayerManager.isPlayableAudioUrl(audio)) return
        voicePlayer.playAutoOnce(message.id, audio, config.token)
    }

    private fun applyBootstrap(payload: BootstrapPayload, updateNotebook: Boolean = true, preservePresentation: Boolean = false) {
        if (updateNotebook) notebookGeneration++
        _uiState.update {
            val preserve = preservePresentation && payload.mode == it.mode && (it.isSending || it.messages.any { msg ->
                msg.audioStream?.let { audio -> !audio.complete || it.playbackState.activeMessageId == msg.id } == true
            })
            it.copy(
                mode = payload.mode,
                draftEnabled = payload.draftEnabled,
                statusState = if (updateNotebook) payload.state else it.statusState,
                piModel = payload.piModel,
                usage = payload.usage,
                ttsAvailable = payload.ttsAvailable,
                avatars = payload.avatars,
                messages = if (preserve) it.messages else payload.messages,
                latestPetReply = if (preserve) it.latestPetReply else null
            )
        }
        petMotionController.applyReplyExpression(payload.state.mood, blush = false)
    }

    override fun onCleared() {
        super.onCleared()
        audioPollJob?.cancel()
        sseJob?.cancel()
        voicePlayer.release()
    }
}
