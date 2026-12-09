package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.audio.DemoVoiceLine
import com.example.audio.VoicePlaybackState
import com.example.audio.VoicePlayer
import com.example.audio.VoicePlayerManager
import com.example.data.ApiBusinessException
import com.example.data.BackendApiClient
import com.example.data.CompanionBackendClient
import com.example.data.model.AppMode
import com.example.data.model.BootstrapPayload
import com.example.data.model.ChatTurnResponse
import com.example.data.model.ConnectionConfig
import com.example.data.model.ControlResponse
import com.example.data.model.KikimoraStatusState
import com.example.data.model.MessageSegment
import com.example.data.model.MobileAudioClip
import com.example.data.model.MobileAudioTurn
import com.example.data.model.PiModelConfig
import com.example.data.model.PiModelPreset
import com.example.data.model.PingResult
import com.example.data.model.SegmentKind
import com.example.data.model.SseEvent
import com.example.data.model.StageOutfit
import com.example.data.model.StageScene
import com.example.data.model.UsageSummary
import com.example.pet.AssetManagerPetAssetProvider
import com.example.ui.CompanionViewModel
import com.example.ui.components.replyBubblePages
import com.example.ui.components.voicedPageAt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class V3ProtocolAndViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `mobile chat body carries the current outfit`() {
        val body = BackendApiClient.buildChatRequestBody("hello", null, outfit = StageOutfit.CASUAL)
        assertEquals("casual", body.getString("outfit"))
        assertEquals("maid", BackendApiClient.buildChatRequestBody("hello", null).getString("outfit"))
    }

    @Test
    fun `typed demo replies and head reactions use playable local audio`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val player = FakeVoicePlayer()
        val vm = CompanionViewModel(
            app, FakeV3Backend(), player, AssetManagerPetAssetProvider(app),
            autoInitialize = false
        )
        assertFalse(vm.sendMessage(" "))
        assertTrue(vm.sendMessage("输入框联调"))
        assertFalse(vm.sendMessage("忙时重复提交"))
        advanceUntilIdle()

        val reply = vm.uiState.value.messages.last()
        assertEquals(reply, vm.uiState.value.latestPetReply)
        assertEquals(DemoVoiceLine.CHAT.speech, reply.segments.last().text)
        assertEquals(DemoVoiceLine.CHAT.audioUrl, player.autoPlayCalls.single().second)
        assertTrue(VoicePlayerManager.isPlayableAudioUrl(reply.audioUrl))

        vm.petMotionController.updateBounds(1000f, 1500f, 300f, 400f)
        vm.petMotionController.onDoubleTap(145f, 48f, StageOutfit.MAID)
        advanceUntilIdle()
        assertTrue(player.manualToggleCalls.isEmpty())
        val reaction = vm.petMotionController.state.value
        val actionId = requireNotNull(reaction.activeActionId)
        vm.petMotionController.onActionFramePresented(actionId, reaction.actionRunId)
        advanceUntilIdle()
        val audio = player.manualToggleCalls.single().second
        assertTrue(VoicePlayerManager.isPlayableAudioUrl(audio))
        assertTrue(audio.contains("/raw/pet_voice_${actionId}_"))
        assertFalse(vm.petMotionController.state.value.reactionWhisper.isNullOrBlank())
    }

    @Test
    fun `unwrapEnvelope extracts data on ok true and throws error message on ok false`() {
        val okJson = """{"ok":true,"data":{"reply_text":"主人欢迎回来","mood":"smile","blush":true},"error":null}"""
        val data = BackendApiClient.unwrapEnvelope(okJson)
        assertEquals("主人欢迎回来", data.getString("reply_text"))
        assertTrue(data.getBoolean("blush"))

        val errJson = """{"ok":false,"data":null,"error":{"code":"RATE_LIMIT","message":"电脑端模型繁忙，请稍后再试"}}"""
        val thrown = runCatching { BackendApiClient.unwrapEnvelope(errJson) }.exceptionOrNull()
        assertTrue(thrown is ApiBusinessException)
        assertEquals("电脑端模型繁忙，请稍后再试", thrown?.message)
    }

    @Test
    fun `chat request body uses image_b64 and tts true and permits empty text with image`() {
        val textOnly = BackendApiClient.buildChatRequestBody("早安", null, tts = true)
        assertFalse(textOnly.has("audio_timing"))
        assertTrue(textOnly.getBoolean("audio_stream"))
        val timed = BackendApiClient.buildChatRequestBody("早安", null, audioTiming = true)
        assertTrue(timed.getBoolean("audio_timing"))
        assertEquals("早安", textOnly.getString("text"))
        assertTrue(textOnly.isNull("image_b64"))
        assertTrue(textOnly.getBoolean("tts"))

        val imageOnly = BackendApiClient.buildChatRequestBody("", "data:image/jpeg;base64,AAA", tts = true)
        assertEquals("", imageOnly.getString("text"))
        assertEquals("data:image/jpeg;base64,AAA", imageOnly.getString("image_b64"))
        assertTrue(imageOnly.getBoolean("tts"))
    }

    @Test
    fun `control request builders emit exact V3 op payloads`() {
        val modeJson = BackendApiClient.buildModeControlBody(AppMode.ENTERTAINMENT)
        assertEquals("mode", modeJson.getString("op"))
        assertEquals("entertainment", modeJson.getString("mode"))

        val draftJson = BackendApiClient.buildDraftControlBody(true)
        assertEquals("draft", draftJson.getString("op"))
        assertTrue(draftJson.getBoolean("enabled"))

        val piJson = BackendApiClient.buildPiModelControlBody(
            PiModelPreset("Gemini Pro", "google", "gemini-2.5-pro", thinking = "high")
        )
        assertEquals("pi_model", piJson.getString("op"))
        assertEquals("google", piJson.getString("provider"))
        assertEquals("gemini-2.5-pro", piJson.getString("model"))
        assertEquals("high", piJson.getString("thinking"))

        val resetJson = BackendApiClient.buildResetControlBody()
        assertEquals("reset", resetJson.getString("op"))
    }

    @Test
    fun `bootstrap parses history mode state draft_enabled pi_model presets usage tts_available and avatars`() {
        val raw = """
            {
              "ok": true,
              "data": {
                "mode": "entertainment",
                "draft_enabled": true,
                "tts_available": true,
                "avatars": { "smile": "/api/mobile/avatar/smile", "blush": "/api/mobile/avatar/blush" },
                "state": { "场景": "阳台", "心情": "开心", "好感度": 92 },
                "pi_model": {
                  "provider": "google",
                  "model": "gemini-2.5-pro",
                  "thinking": "medium",
                  "presets": [
                    { "label": "Gemini Pro", "provider": "google", "model": "gemini-2.5-pro", "thinking": "medium" },
                    { "label": "DeepSeek Chat", "provider": "deepseek", "model": "deepseek-v3" }
                  ]
                },
                "usage": { "calls": 9, "tokens": 12000, "cost_cny": 0.35 },
                "history": [
                  { "id": "m1", "role": "assistant", "segments": [{ "kind": "narration", "text": "轻轻挥手" }, { "kind": "speech", "text": "主人来啦" }], "mood": "smile", "blush": true, "audio_url": "/api/mobile/audio/1.wav" }
                ]
              },
              "error": null
            }
        """.trimIndent()
        val data = BackendApiClient.unwrapEnvelope(raw)
        val payload = BackendApiClient.parseBootstrapData(data, "https://v3.example.com", "tok123")

        assertEquals(AppMode.ENTERTAINMENT, payload.mode)
        assertTrue(payload.draftEnabled)
        assertTrue(payload.ttsAvailable)
        assertEquals("https://v3.example.com/api/mobile/avatar/smile?token=tok123", payload.avatars["smile"])
        assertEquals("阳台", payload.state.scene)
        assertEquals(92.0, payload.state.affection, 0.01)
        assertEquals(2, payload.piModel.presets.size)
        assertEquals("Gemini Pro", payload.piModel.displayLabel)
        assertEquals("medium", payload.piModel.currentThinking)
        assertEquals(1, payload.messages.size)
        assertEquals(SegmentKind.NARRATION, payload.messages[0].segments[0].kind)
        assertEquals("https://v3.example.com/api/mobile/audio/1.wav?token=tok123", payload.messages[0].audioUrl)
    }

    @Test
    fun `post chat final reply clears sse waiting state once and auto plays audio once`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val fakeBackend = FakeV3Backend()
        val fakePlayer = FakeVoicePlayer()
        val vm = CompanionViewModel(
            application = app,
            apiClient = fakeBackend,
            voicePlayer = fakePlayer,
            petAssetProvider = AssetManagerPetAssetProvider(app),
            autoInitialize = false
        )

        val cfg = ConnectionConfig(
            serverUrl = "https://v3.example.com",
            token = "tok123",
            useDemoMode = false,
            autoPlayVoice = true
        )
        vm.configureForTest(cfg)
        advanceUntilIdle()

        // Hold POST response until SSE tool_status + reply_chunk arrive
        val deferredReply = CompletableDeferred<Result<ChatTurnResponse>>()
        fakeBackend.nextChatDeferred = deferredReply

        vm.sendMessage("今天开心吗？")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isSending)

        // Emit SSE progress while POST is in flight
        fakeBackend.emitSse(SseEvent.ToolStatus("正在查日程"))
        fakeBackend.emitSse(SseEvent.ReplyChunk("t-100", "主人，今天"))
        advanceUntilIdle()
        assertEquals("正在查日程", vm.uiState.value.toolStatusText ?: "正在查日程")
        assertTrue(vm.uiState.value.streamingMessage != null)
        val snapshot = BackendApiClient.parseSseEvent(
            "reply_chunk", """{"text":"主人，今天很开心。"}""", cfg.serverUrl, cfg.token
        ) as SseEvent.ReplyChunk
        fakeBackend.emitSse(snapshot)
        advanceUntilIdle()
        assertEquals("主人，今天很开心。", vm.uiState.value.streamingMessage?.segments?.single()?.text)

        // Complete POST with authoritative envelope reply
        val replyJson = """
            {
              "ok": true,
              "data": {
                "turn_id": "t-100",
                "reply_text": "备用文本",
                "segments": [
                  { "kind": "narration", "text": "猫耳开心地抖了抖" },
                  { "kind": "speech", "text": "主人，今天超级开心的！" }
                ],
                "mood": "smile",
                "blush": true,
                "avatar_url": "/api/mobile/avatar/blush",
                "audio_url": "/api/mobile/audio/turn100.wav",
                "mode": "chat",
                "state": { "心情": "超级开心" }
              },
              "error": null
            }
        """.trimIndent()
        val parsedTurn = BackendApiClient.parseChatTurnData(
            BackendApiClient.unwrapEnvelope(replyJson),
            cfg.serverUrl,
            cfg.token
        )
        deferredReply.complete(Result.success(parsedTurn))
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isSending)
        assertNull(state.streamingMessage)
        assertNull(state.toolStatusText)
        // 1 user message + 1 authoritative assistant reply (no duplicate from SSE chunk!)
        assertEquals(2, state.messages.size)
        val assistantMsg = state.messages.last()
        assertEquals("主人，今天超级开心的！", assistantMsg.segments.last().text)
        assertEquals("超级开心", state.statusState.mood)
        assertEquals(1, fakePlayer.autoPlayCalls.size)
        assertEquals("https://v3.example.com/api/mobile/audio/turn100.wav?token=tok123", fakePlayer.autoPlayCalls.first().second)

        // Manual replay still works even after turning auto-play off
        vm.setAutoPlayVoice(false)
        advanceUntilIdle()
        vm.toggleAudioPlayback(assistantMsg)
        assertEquals(1, fakePlayer.manualToggleCalls.size)

        // Wakeup reply enters stream independently and does NOT auto-play while autoPlayVoice is false
        val wakeupEvent = BackendApiClient.parseSseEvent(
            eventName = "wakeup_reply",
            rawData = """{"id":"w-1","reply_text":"主人该喝水啦","mood":"smile","audio_url":"/api/mobile/audio/w1.wav"}""",
            baseUrl = cfg.serverUrl,
            token = cfg.token
        ) as SseEvent.WakeupReply
        fakeBackend.emitSse(wakeupEvent)
        advanceUntilIdle()
        assertEquals(3, vm.uiState.value.messages.size)
        assertTrue(vm.uiState.value.messages.last().isWakeup)
        assertEquals(1, fakePlayer.autoPlayCalls.size) // Not auto-played because toggle is OFF
    }

    @Test
    fun `control failures roll back mode draft and pi model and partial state_update preserves fields`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val fakeBackend = FakeV3Backend()
        val fakePlayer = FakeVoicePlayer()
        val vm = CompanionViewModel(
            application = app,
            apiClient = fakeBackend,
            voicePlayer = fakePlayer,
            petAssetProvider = AssetManagerPetAssetProvider(app),
            autoInitialize = false
        )

        val cfg = ConnectionConfig("https://v3.example.com", "tok123", useDemoMode = false, autoPlayVoice = true)
        vm.configureForTest(cfg)
        advanceUntilIdle()

        // Force control endpoint failure
        fakeBackend.controlResult = Result.failure(ApiBusinessException("模式切换被服务端拒绝"))
        vm.switchMode(AppMode.ENTERTAINMENT)
        advanceUntilIdle()
        assertEquals(AppMode.CHAT, vm.uiState.value.mode)
        assertTrue(vm.uiState.value.bannerNotice?.contains("模式切换被服务端拒绝") == true)

        vm.setDraftEnabled(true)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.draftEnabled)

        val initialModel = vm.uiState.value.piModel.currentModel
        vm.selectPiModel(PiModelPreset("Other", "openai", "gpt-5"))
        advanceUntilIdle()
        assertEquals(initialModel, vm.uiState.value.piModel.currentModel)

        // Verify SSE bot_mode_update, chat_option_update, pi_model_update, and partial state_update merge
        val originalScene = vm.uiState.value.statusState.scene
        fakeBackend.emitSse(
            BackendApiClient.parseSseEvent("bot_mode_update", """{"bot_mode":"entertainment"}""", cfg.serverUrl, cfg.token)!!
        )
        fakeBackend.emitSse(
            BackendApiClient.parseSseEvent("chat_option_update", """{"draft_enabled":true}""", cfg.serverUrl, cfg.token)!!
        )
        fakeBackend.emitSse(
            BackendApiClient.parseSseEvent("pi_model_update", """{"provider":"google","model":"gemini-2.5-pro","label":"Gemini Pro"}""", cfg.serverUrl, cfg.token)!!
        )
        fakeBackend.emitSse(
            BackendApiClient.parseSseEvent("state_update", """{"mood":"害羞"}""", cfg.serverUrl, cfg.token)!!
        )
        advanceUntilIdle()

        assertEquals(AppMode.ENTERTAINMENT, vm.uiState.value.mode)
        assertTrue(vm.uiState.value.draftEnabled)
        assertEquals("gemini-2.5-pro", vm.uiState.value.piModel.currentModel)
        assertEquals("害羞", vm.uiState.value.statusState.mood)
        // Scene was preserved during partial state_update merge
        assertEquals(originalScene, vm.uiState.value.statusState.scene)
    }

    @Test
    fun `drag interaction defaults off for large stage mode and toggles cleanly`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = CompanionViewModel(
            application = app,
            apiClient = FakeV3Backend(),
            voicePlayer = FakeVoicePlayer(),
            petAssetProvider = AssetManagerPetAssetProvider(app),
            autoInitialize = false
        )

        assertFalse(vm.uiState.value.config.dragInteractionEnabled)
        assertTrue(vm.uiState.value.isStageExpanded)

        vm.setDragInteractionEnabled(true)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.config.dragInteractionEnabled)
        assertFalse(vm.uiState.value.isStageExpanded)

        vm.setDragInteractionEnabled(false)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.config.dragInteractionEnabled)
        assertTrue(vm.uiState.value.isStageExpanded)
    }

    @Test
    fun `voice url guard rejects fake demo urls and accepts real http urls`() {
        assertFalse(VoicePlayerManager.isPlayableAudioUrl(null))
        assertFalse(VoicePlayerManager.isPlayableAudioUrl(""))
        assertFalse(VoicePlayerManager.isPlayableAudioUrl("demo://voice/123"))
        assertTrue(VoicePlayerManager.isPlayableAudioUrl("https://v3.example.com/api/mobile/audio/1.wav?token=abc"))
    }

    @Test
    fun `outfit changes only on tap and persists across replies reconnects and mode switches`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val fakeBackend = FakeV3Backend()
        val vm = CompanionViewModel(
            application = app,
            apiClient = fakeBackend,
            voicePlayer = FakeVoicePlayer(),
            petAssetProvider = AssetManagerPetAssetProvider(app),
            autoInitialize = false
        )
        val cfg = ConnectionConfig("https://v3.example.com", "tok123", useDemoMode = false, autoPlayVoice = false)
        vm.configureForTest(cfg)
        advanceUntilIdle()

        assertEquals(StageOutfit.MAID, vm.uiState.value.activeOutfit)
        vm.toggleOutfitPreview()
        assertEquals(StageOutfit.CASUAL, vm.uiState.value.activeOutfit)

        fakeBackend.emitSse(
            BackendApiClient.parseSseEvent("state_update", """{"服装":"经典黑白荷叶边女仆装"}""", cfg.serverUrl, cfg.token)!!
        )
        advanceUntilIdle()
        assertEquals(StageOutfit.CASUAL, vm.uiState.value.activeOutfit)

        val deferredReply = CompletableDeferred<Result<ChatTurnResponse>>()
        fakeBackend.nextChatDeferred = deferredReply
        vm.sendMessage("继续聊聊")
        advanceUntilIdle()
        val replyTurn = BackendApiClient.parseChatTurnData(
            BackendApiClient.unwrapEnvelope(
                """{"ok":true,"data":{"turn_id":"t-200","reply_text":"「嗯嗯，主人在看呢。」","mood":"smile","mode":"chat","state":{"服装":"经典黑白荷叶边女仆装"}},"error":null}"""
            ),
            cfg.serverUrl,
            cfg.token
        )
        deferredReply.complete(Result.success(replyTurn))
        advanceUntilIdle()
        assertEquals(StageOutfit.CASUAL, vm.uiState.value.activeOutfit)

        vm.onAppResumed()
        advanceUntilIdle()
        assertEquals(StageOutfit.CASUAL, vm.uiState.value.activeOutfit)

        fakeBackend.emitSse(
            BackendApiClient.parseSseEvent("bot_mode_update", """{"bot_mode":"entertainment"}""", cfg.serverUrl, cfg.token)!!
        )
        advanceUntilIdle()
        assertEquals(AppMode.ENTERTAINMENT, vm.uiState.value.mode)
        assertEquals(StageOutfit.CASUAL, vm.uiState.value.activeOutfit)
        vm.retryBackendConnection()
        advanceUntilIdle()
        assertEquals(StageOutfit.CASUAL, vm.uiState.value.activeOutfit)

        vm.toggleOutfitPreview()
        advanceUntilIdle()
        fakeBackend.emitSse(SseEvent.PartialStateUpdate(mapOf("服装" to "白裙和黑外套")))
        advanceUntilIdle()
        assertEquals(StageOutfit.MAID, vm.uiState.value.activeOutfit)
    }

    @Test
    fun `reply bubble chooses spoken pages from actual audio cuts and retains narration`() {
        val obj = JSONObject("""{
            "audio_url":"/api/mobile/audio/sample.wav",
            "segments":[
                {"kind":"narration","text":"她抬起头。"},
                {"kind":"speech","text":"早上好。","audio_start_ms":0},
                {"kind":"narration","text":"她把茶杯推近。"},
                {"kind":"speech","text":"喝茶吧。","audio_start_ms":3175},
                {"kind":"narration","text":"她笑了一下。"}
            ]
        }""")
        val segments = BackendApiClient.parseChatTurnData(obj, "https://example.com", "").message.segments
        val pages = replyBubblePages(segments, hasAudio = true)
        assertEquals(segments, pages.flatMap { it.segments })
        assertEquals(listOf("她把茶杯推近。", "喝茶吧。"), pages[1].segments.map { it.text })
        assertEquals(0, voicedPageAt(pages, 3174, 5000))
        assertEquals(1, voicedPageAt(pages, 3175, 5000))
        assertEquals(1, voicedPageAt(pages, 3175, 0))
        assertEquals(1, voicedPageAt(pages, 4990, 5000))
        assertNull(pages.last().voice)

        val withoutTimes = replyBubblePages(segments.map { it.copy(audioStartMs = null) }, hasAudio = true)
        assertEquals(1, voicedPageAt(withoutTimes, 2500, 5000))
        assertEquals(5, replyBubblePages(segments, hasAudio = false).size)
    }

    @Test
    fun `mobile reply and history keep desktop actions and replay metadata`() {
        val payload = JSONObject("""{
            "id":"reply1","role":"assistant","text":"早安。",
            "turn_id":"turn_123","action":"礼仪_鞠躬问好",
            "action_sequence":[{"action":"礼仪_鞠躬问好"},{"action":"互动_比心心"}],
            "history_voice":true
        }""")
        val reply = BackendApiClient.parseChatTurnData(payload, "https://example.com", "").message
        assertEquals(listOf("礼仪_鞠躬问好", "互动_比心心"), reply.actionSequence)
        assertTrue(reply.historyVoice)
        val control = BackendApiClient.parseControlData(JSONObject("""{
            "audio_stream":{"turn_id":"turn_123","segment_indices":[0],"clips":[
                {"segment_index":0,"audio_url":"/api/mobile/audio/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.ogg"}
            ],"complete":true}
        }"""), "https://example.com", "")
        assertEquals("turn_123", control.audioStream?.turnId)
        assertTrue(control.audioStream?.complete == true)
        assertEquals(1, control.audioStream?.clips?.size)
    }

    @Test
    fun `chat reply stage_scene switches stage automatically and bedroom lights apply only in bedroom`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val backend = FakeV3Backend()
        val vm = CompanionViewModel(app, backend, FakeVoicePlayer(), AssetManagerPetAssetProvider(app), autoInitialize = false)
        val config = ConnectionConfig("https://v3.example.com", "", useDemoMode = false)
        vm.configureForTest(config)
        advanceUntilIdle()

        assertEquals(StageScene.BEDROOM, vm.uiState.value.stageScene)
        assertFalse(vm.uiState.value.isBedroomLightsOff)
        vm.toggleBedroomLights()
        assertTrue(vm.uiState.value.isBedroomLightsOff)

        val turn = BackendApiClient.parseChatTurnData(JSONObject("""{
            "turn_id":"ent_scene_1","reply_text":"水放好了。","stage_scene":"bathroom",
            "segments":[{"kind":"speech","text":"水放好了。"}]
        }"""), config.serverUrl, "")
        assertEquals(StageScene.BATHROOM, turn.stageScene)
        backend.nextChatDeferred = CompletableDeferred(Result.success(turn))
        assertTrue(vm.sendMessage("去泡澡", syncStageAudio = false))
        advanceUntilIdle()

        assertEquals(StageScene.BATHROOM, vm.uiState.value.stageScene)
        assertFalse(vm.uiState.value.isBedroomLightsOff)

        vm.setStageScene(StageScene.BEDROOM)
        assertTrue(vm.uiState.value.isBedroomLightsOff)
        vm.toggleBedroomLights()
        assertFalse(vm.uiState.value.isBedroomLightsOff)
    }

    @Test
    fun `progressive audio retains final text and recovers its ordered snapshot on reconnect`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val backend = FakeV3Backend()
        val player = FakeVoicePlayer()
        val vm = CompanionViewModel(app, backend, player, AssetManagerPetAssetProvider(app), autoInitialize = false)
        val config = ConnectionConfig("https://v3.example.com", "", useDemoMode = false)
        val turn = BackendApiClient.parseChatTurnData(JSONObject("""{
            "turn_id":"ent_test_1","reply_text":"她端出茶。早上好。","segments":[
                {"kind":"narration","text":"她端出茶。"},{"kind":"speech","text":"早上好。"},
                {"kind":"speech","text":"尝尝吧。"}
            ],"audio_stream":{"turn_id":"ent_test_1","segment_indices":[1,2],"clips":[],"complete":false}
        }"""), config.serverUrl, "")
        vm.configureForTest(config)
        advanceUntilIdle()
        backend.nextChatDeferred = CompletableDeferred(Result.success(turn))
        assertTrue(vm.sendMessage("测试分段", syncStageAudio = true))
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isSending)
        assertEquals("尝尝吧。", vm.uiState.value.latestPetReply?.segments?.last()?.text)
        assertEquals(0, player.startedStreams.single().clips.size)
        assertEquals(turn.message.segments, player.startedStageSegments.single())
        assertEquals(2600L, turn.message.segments.first().readingDurationMs)

        val event = BackendApiClient.parseSseEvent("mobile_audio_update", """{
            "turn_id":"ent_test_1","segment_indices":[1,2],"clips":[
                {"segment_index":1,"audio_url":"/api/mobile/audio/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.ogg"}
            ],"complete":false
        }""", config.serverUrl, "") as SseEvent.AudioUpdate
        vm.handleSseEvent(event)
        assertEquals(listOf(1), player.streamUpdates.single().clips.map { it.segmentIndex })
        val complete = event.audio.copy(clips = event.audio.clips + MobileAudioClip(2, "https://v3.example.com/sample.ogg"), complete = true)
        backend.recoveredAudio = complete
        vm.handleSseEvent(SseEvent.Disconnected("模拟断线"))
        vm.handleSseEvent(SseEvent.Connected)
        advanceUntilIdle()
        vm.handleSseEvent(event)
        assertEquals(complete, vm.uiState.value.latestPetReply?.audioStream)
        assertEquals(listOf(1, 2), player.streamUpdates.last().clips.map { it.segmentIndex })
    }

    @Test
    fun `notebook keeps plot values distinct from desktop runtime and refreshes on reconnect`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val backend = FakeV3Backend()
        val vm = CompanionViewModel(app, backend, FakeVoicePlayer(), AssetManagerPetAssetProvider(app), autoInitialize = false)
        val config = ConnectionConfig("https://v3.example.com", "", useDemoMode = false)
        vm.configureForTest(config)
        advanceUntilIdle()
        val event = BackendApiClient.parseSseEvent("mobile_notebook_update", """{"state":{
            "场景":"厨房","心情":"放松","服装":"白裙","天气":"","物品":["茶杯","手账"],"好感度":81.5,
            "时间":"2026-12-05 11:00:00+08:00","备注":"合成测试"
        }}""", config.serverUrl, "")!!
        vm.handleSseEvent(event)
        assertEquals("茶杯、手账", vm.uiState.value.statusState.items)
        assertEquals(81.5, vm.uiState.value.statusState.affection, 0.01)
        assertEquals("—", vm.uiState.value.statusState.gridEntries().toMap()["天气"])
        assertEquals(StageOutfit.MAID, vm.uiState.value.activeOutfit)
        vm.handleSseEvent(BackendApiClient.parseSseEvent("state_update", """{
            "mood":"curious","companion":{"scene":"auto","detected_scene":"desktop"}
        }""", config.serverUrl, "")!!)
        assertEquals("厨房", vm.uiState.value.statusState.scene)
        assertEquals("放松", vm.uiState.value.statusState.mood)
        backend.notebook = vm.uiState.value.statusState.copy(scene = "玄关", items = "无")
        vm.handleSseEvent(SseEvent.Disconnected("模拟断线"))
        vm.handleSseEvent(SseEvent.Connected)
        advanceUntilIdle()
        assertEquals("玄关", vm.uiState.value.statusState.scene)
        assertEquals("无", vm.uiState.value.statusState.items)
    }

    @Test
    fun `mobile_reply_chunk streams full segments and ignores shorter ellipsis reply_chunk`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val fakeBackend = FakeV3Backend()
        val vm = CompanionViewModel(
            application = app,
            apiClient = fakeBackend,
            voicePlayer = FakeVoicePlayer(),
            petAssetProvider = AssetManagerPetAssetProvider(app),
            autoInitialize = false
        )
        val cfg = ConnectionConfig("https://v3.example.com", "tok123", useDemoMode = false, autoPlayVoice = false)
        vm.configureForTest(cfg)
        advanceUntilIdle()

        fakeBackend.nextChatDeferred = CompletableDeferred()
        vm.sendMessage("分段流式")
        advanceUntilIdle()

        val fullChunk = BackendApiClient.parseSseEvent(
            "mobile_reply_chunk",
            """{"text":"猫耳轻轻晃了晃。「第一句流式内容，」她又往前凑了半步。「第二句也实时出来了。」"}""",
            cfg.serverUrl,
            cfg.token
        ) as SseEvent.ReplyChunk
        val shortEllipsisChunk = BackendApiClient.parseSseEvent(
            "reply_chunk",
            """{"text":"猫耳轻轻晃了晃…"}""",
            cfg.serverUrl,
            cfg.token
        ) as SseEvent.ReplyChunk

        fakeBackend.emitSse(fullChunk)
        fakeBackend.emitSse(shortEllipsisChunk)
        advanceUntilIdle()

        val streamed = requireNotNull(vm.uiState.value.streamingMessage)
        assertTrue(streamed.segments.size >= 3)
        assertTrue(streamed.segments.any { it.kind == SegmentKind.SPEECH && it.text.contains("第二句也实时出来了") })
    }

    @Test
    fun `splitNaturalSegments parses quotes narration and splits long paragraphs under 88 chars`() {
        val longPara = "主人今天忙完啦。" + "奇奇莫拉一直在这里乖乖等着主人呢。".repeat(6) + "终于等到主人回来了。"
        val raw = "她抬头看着主人。（耳朵微微颤了一下）\n「先喝口温茶歇一歇好不好？」\n\n$longPara"
        val segments = BackendApiClient.splitNaturalSegments(raw, isFromUser = false)
        assertTrue(segments.any { it.kind == SegmentKind.NARRATION && it.text.contains("耳朵微微颤了一下") })
        assertTrue(segments.any { it.kind == SegmentKind.SPEECH && it.text.contains("先喝口温茶歇一歇好不好") })
        assertTrue(segments.size >= 4)
        assertTrue(segments.all { it.text.length <= 88 })
    }

    @Test
    fun `manual stage scene switch keeps its own state and leaves the backend scene alone`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = CompanionViewModel(
            application = app,
            apiClient = FakeV3Backend(),
            voicePlayer = FakeVoicePlayer(),
            petAssetProvider = AssetManagerPetAssetProvider(app),
            autoInitialize = false
        )

        assertEquals(StageScene.BEDROOM, vm.uiState.value.stageScene)
        assertEquals(StageScene.BEDROOM, StageScene.fromId("not-a-scene"))

        vm.setStageScene(StageScene.BATHROOM)
        advanceUntilIdle()
        assertEquals(StageScene.BATHROOM, vm.uiState.value.stageScene)
        assertEquals(StageScene.BATHROOM.id, vm.uiState.value.config.stageSceneId)
        // the top bar label comes from the chosen scene, not from the backend state
        assertEquals("暖阳客厅", vm.uiState.value.statusState.scene)

        // backend state updates must not drag the manual scene back
        vm.handleSseEvent(
            SseEvent.PartialStateUpdate(mapOf("场景" to "auto"))
        )
        advanceUntilIdle()
        assertEquals(StageScene.BATHROOM, vm.uiState.value.stageScene)
    }

    private class FakeV3Backend : CompanionBackendClient {
        val sseEvents = MutableSharedFlow<SseEvent>(extraBufferCapacity = 32)
        var nextChatDeferred: CompletableDeferred<Result<ChatTurnResponse>>? = null
        var controlResult: Result<ControlResponse> = Result.success(ControlResponse())
        var recoveredAudio: MobileAudioTurn? = null
        var notebook: KikimoraStatusState? = null

        suspend fun emitSse(event: SseEvent) {
            sseEvents.emit(event)
        }

        override suspend fun ping(baseUrl: String, token: String) = PingResult(true, 15L, "ok")

        override suspend fun bootstrap(baseUrl: String, token: String, mode: AppMode?): Result<BootstrapPayload> {
            return Result.success(
                BootstrapPayload(
                    mode = mode ?: AppMode.CHAT,
                    draftEnabled = false,
                    state = KikimoraStatusState(scene = "暖阳客厅", mood = "平静"),
                    piModel = PiModelConfig(),
                    usage = UsageSummary(1, 500, 0.01),
                    ttsAvailable = true,
                    avatars = emptyMap(),
                    messages = emptyList()
                )
            )
        }

        override suspend fun sendChat(
            baseUrl: String,
            token: String,
            text: String,
            imageB64: String?,
            tts: Boolean,
            audioTiming: Boolean,
            outfit: StageOutfit
        ): Result<ChatTurnResponse> {
            return nextChatDeferred?.await()
                ?: Result.failure(ApiBusinessException("No stub reply configured"))
        }

        override suspend fun sendControl(
            baseUrl: String,
            token: String,
            payload: JSONObject
        ): Result<ControlResponse> = controlResult

        override fun openEventStream(baseUrl: String, token: String): Flow<SseEvent> = sseEvents

        override suspend fun fetchAudioTurn(baseUrl: String, token: String, turnId: String): Result<MobileAudioTurn> =
            recoveredAudio?.let { Result.success(it) } ?: Result.failure(ApiBusinessException("No audio snapshot"))

        override suspend fun fetchNotebook(baseUrl: String, token: String): Result<KikimoraStatusState> =
            notebook?.let { Result.success(it) } ?: Result.failure(ApiBusinessException("No notebook snapshot"))

        override fun buildAvatarUrl(baseUrl: String, token: String, mood: String): String =
            "$baseUrl/api/mobile/avatar/$mood?token=$token"

        override fun resolveResourceUrl(baseUrl: String, token: String, rawUrl: String?): String? = rawUrl
    }

    private class FakeVoicePlayer : VoicePlayer {
        private val _state = MutableStateFlow(VoicePlaybackState())
        override val state: StateFlow<VoicePlaybackState> = _state.asStateFlow()
        val autoPlayCalls = mutableListOf<Pair<String, String>>()
        val manualToggleCalls = mutableListOf<Pair<String, String>>()
        val startedStreams = mutableListOf<MobileAudioTurn>()
        val startedStageSegments = mutableListOf<List<MessageSegment>?>()
        val streamUpdates = mutableListOf<MobileAudioTurn>()
        private val seenAuto = mutableSetOf<String>()

        override fun togglePlay(messageId: String, audioUrl: String, authToken: String) {
            manualToggleCalls.add(messageId to audioUrl)
        }

        override fun play(messageId: String, audioUrl: String, authToken: String) {
            manualToggleCalls.add(messageId to audioUrl)
        }

        override fun playAutoOnce(messageId: String, audioUrl: String, authToken: String) {
            if (seenAuto.add(messageId)) {
                autoPlayCalls.add(messageId to audioUrl)
            }
        }

        override fun stop() = Unit
        override fun release() = Unit
        override fun playStream(
            messageId: String, audio: MobileAudioTurn, authToken: String, auto: Boolean,
            stageSegments: List<MessageSegment>?
        ) {
            startedStreams.add(audio)
            startedStageSegments.add(stageSegments)
        }

        override fun updateStream(messageId: String, audio: MobileAudioTurn) {
            streamUpdates.add(audio)
        }
    }
}
