package com.example.data.model

import org.json.JSONObject

import java.util.UUID

enum class AppMode(val wireValue: String, val label: String, val subtitle: String) {
    CHAT("chat", "聊天模式", "长记忆 · 原预设"),
    ENTERTAINMENT("entertainment", "娱乐模式", "短会话 · 桌宠互动");

    companion object {
        fun fromWire(value: String?): AppMode {
            return when (value?.lowercase()) {
                "entertainment", "casual", "leisure" -> ENTERTAINMENT
                else -> CHAT
            }
        }
    }
}

enum class StageOutfit(val id: String, val label: String, val shortBadge: String) {
    MAID("maid", "经典女仆装", "女仆装"),
    CASUAL("casual", "居家白裙私服", "居家私服");

    fun toggled(): StageOutfit = if (this == MAID) CASUAL else MAID

    companion object {
        fun fromId(id: String?): StageOutfit {
            return when (id?.lowercase()) {
                "casual", "shirt", "home", "entertainment" -> CASUAL
                else -> MAID
            }
        }
    }
}

enum class SegmentKind {
    NARRATION,
    SPEECH
}

data class MessageSegment(
    val kind: SegmentKind,
    val text: String,
    val audioStartMs: Long? = null
) {
    val readingDurationMs: Long
        get() = (1800L + text.codePointCount(0, text.length) * 90L).coerceIn(2600L, 7200L)
}

data class MobileAudioClip(val segmentIndex: Int, val url: String)

data class MobileAudioTurn(
    val turnId: String,
    val segmentIndices: List<Int>,
    val clips: List<MobileAudioClip>,
    val complete: Boolean
)

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val turnId: String? = null,
    val isFromUser: Boolean,
    val segments: List<MessageSegment>,
    val mood: String = "neutral",
    val blush: Boolean = false,
    val avatarUrl: String? = null,
    val audioUrl: String? = null,
    val imageUriOrDataUrl: String? = null,
    val timestamp: String = "",
    val isWakeup: Boolean = false,
    val isStreaming: Boolean = false,
    val actionSequence: List<String> = emptyList(),
    val audioStream: MobileAudioTurn? = null,
    val historyVoice: Boolean = false
) {
    val canPlayAudio: Boolean
        get() = !audioUrl.isNullOrBlank() || audioStream?.let { !it.complete || it.clips.isNotEmpty() } == true
}

data class KikimoraStatusState(
    val scene: String = "暖阳客厅",
    val outfit: String = "经典黑白荷叶边女仆装",
    val mood: String = "乖巧期待",
    val physicalState: String = "精神满满 · 猫耳微微竖起",
    val activity: String = "泡好红茶等主人回来",
    val weather: String = "晴朗微风 · 22°C",
    val items: String = "银色茶盘、手账本",
    val thought: String = "主人今天在外面累不累呢…",
    val affection: Double = 86.0,
    val extraFields: Map<String, String> = emptyMap()
) {
    fun inferOutfit(mode: AppMode): StageOutfit {
        val casualKeywords = listOf("私服", "居家", "白裙", "外套", "便服", "睡衣", "休闲", "吊带", "casual")
        val maidKeywords = listOf("女仆", "围裙", "maid")
        val lower = outfit.lowercase()
        if (casualKeywords.any { lower.contains(it) }) return StageOutfit.CASUAL
        if (maidKeywords.any { lower.contains(it) }) return StageOutfit.MAID
        return if (mode == AppMode.ENTERTAINMENT) StageOutfit.CASUAL else StageOutfit.MAID
    }

    fun gridEntries(): List<Pair<String, String>> {
        val base = mutableListOf(
            "场景" to scene,
            "服装" to outfit,
            "心情" to mood,
            "身体状态" to physicalState,
            "正在做的事情" to activity,
            "天气" to weather,
            "物品" to items
        )
        if (thought.isNotBlank()) {
            base.add("此刻心声" to thought)
        }
        extraFields.forEach { (key, value) ->
            if (value.isNotBlank() && base.none { it.first == key } && key != "好感度") {
                base.add(key to value)
            }
        }
        return base.map { (label, value) -> label to value.ifBlank { "—" } }
    }
}

data class PiModelPreset(
    val label: String,
    val provider: String,
    val model: String,
    val thinking: String? = null
) {
    val key: String get() = "$provider::$model"
}

data class PiModelConfig(
    val currentProvider: String = "demo",
    val currentModel: String = "kimi-companion-v2",
    val currentLabel: String = "kimi-companion-v2",
    val currentThinking: String? = null,
    val presets: List<PiModelPreset> = listOf(
        PiModelPreset("Kimi Companion V2", "moonshot", "kimi-companion-v2"),
        PiModelPreset("Gemini 2.5 Pro", "google", "gemini-2.5-pro", thinking = "medium"),
        PiModelPreset("Claude Sonnet", "anthropic", "claude-sonnet-4"),
        PiModelPreset("Local Qwen Fast", "ollama", "qwen2.5-14b")
    )
) {
    val displayLabel: String
        get() = presets.firstOrNull {
            it.provider == currentProvider && it.model == currentModel
        }?.label ?: currentLabel.ifBlank { currentModel.ifBlank { "默认模型" } }
}

data class UsageSummary(
    val calls: Int = 0,
    val tokens: Long = 0L,
    val costCny: Double = 0.0
)

data class ConnectionConfig(
    val serverUrl: String = "",
    val token: String = "",
    val useDemoMode: Boolean = true,
    val autoPlayVoice: Boolean = true,
    val petScale: Float = 1.0f,
    val dragInteractionEnabled: Boolean = false,
    val stageSceneId: String = StageScene.BEDROOM.id,
    val bedroomLightsOff: Boolean = false,
    val stageOutfit: StageOutfit = StageOutfit.MAID,
    val lanServerUrl: String = "",
    val publicServerUrl: String = "",
    val savedLanUrls: List<String> = emptyList()
) {
    val hasEndpoint: Boolean
        get() = serverUrl.isNotBlank() || lanServerUrl.isNotBlank() || publicServerUrl.isNotBlank() || savedLanUrls.isNotEmpty()
}

enum class ConnectionStatus {
    DEMO,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    OFFLINE
}

data class PingResult(
    val ok: Boolean,
    val latencyMs: Long,
    val message: String
)

data class BootstrapPayload(
    val mode: AppMode,
    val draftEnabled: Boolean,
    val state: KikimoraStatusState,
    val piModel: PiModelConfig,
    val usage: UsageSummary,
    val ttsAvailable: Boolean = false,
    val avatars: Map<String, String> = emptyMap(),
    val messages: List<ChatMessage> = emptyList()
)

data class ChatTurnResponse(
    val message: ChatMessage,
    val mode: AppMode? = null,
    val statePatch: Map<String, Any?> = emptyMap(),
    val fullState: KikimoraStatusState? = null,
    val stageScene: StageScene? = null
)

data class ControlResponse(
    val mode: AppMode? = null,
    val draftEnabled: Boolean? = null,
    val piModel: PiModelConfig? = null,
    val history: List<ChatMessage>? = null,
    val state: KikimoraStatusState? = null,
    val needsBootstrapRefresh: Boolean = false,
    val audioUrl: String? = null,
    val audioStream: MobileAudioTurn? = null
)

sealed interface SseEvent {
    data object Connected : SseEvent
    data class ToolStatus(val text: String) : SseEvent
    data class ReplyChunk(
        val messageId: String?,
        val chunk: String,
        val kind: SegmentKind? = null,
        val mood: String? = null,
        val replacesPreview: Boolean = false
    ) : SseEvent

    data class WakeupReply(
        val message: ChatMessage
    ) : SseEvent

    data class HeartbeatReply(val item: HeartbeatItem) : SseEvent

    data class AudioUpdate(val audio: MobileAudioTurn) : SseEvent
    data class NotebookUpdate(val state: KikimoraStatusState) : SseEvent

    data class BotModeUpdate(val mode: AppMode) : SseEvent
    data class ChatOptionUpdate(val draftEnabled: Boolean) : SseEvent
    data class PiModelUpdate(
        val provider: String?,
        val model: String?,
        val label: String?,
        val thinking: String?,
        val presets: List<PiModelPreset>?
    ) : SseEvent

    data class PartialStateUpdate(
        val fields: Map<String, Any?>,
        val expressionMood: String? = null
    ) : SseEvent

    data class UsageUpdate(val usage: UsageSummary) : SseEvent
    data class Disconnected(val reason: String) : SseEvent
}

data class HeartbeatConfig(
    val enabled: Boolean,
    val quietStart: String,
    val quietEnd: String,
    val dailyMin: Int,
    val dailyMax: Int
) {
    companion object {
        fun parse(data: JSONObject): HeartbeatConfig = data.getJSONObject("config").let {
            HeartbeatConfig(
                it.getBoolean("enabled"), it.getString("quiet_start"), it.getString("quiet_end"),
                it.getInt("spontaneous_daily_min"), it.getInt("spontaneous_daily_max")
            )
        }
    }
}

data class HeartbeatItem(
    val seq: Long,
    val title: String,
    val body: String,
    val kind: String,
    val scene: StageScene?,
    val message: ChatMessage,
    val audioPending: Boolean
)

data class HeartbeatInbox(val cursor: Long, val unreadCount: Int, val items: List<HeartbeatItem>)
