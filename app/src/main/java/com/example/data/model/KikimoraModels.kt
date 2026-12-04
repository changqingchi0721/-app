package com.example.data.model

import java.util.UUID

enum class AppMode(val wireValue: String, val label: String, val subtitle: String) {
    CHAT("chat", "日常女仆", "贴身陪伴 · 长期记忆"),
    ENTERTAINMENT("entertainment", "轻松私服", "居家闲聊 · 短会话");

    companion object {
        fun fromWire(value: String?): AppMode {
            return when (value?.lowercase()) {
                "entertainment", "casual", "leisure" -> ENTERTAINMENT
                else -> CHAT
            }
        }
    }
}

enum class StageOutfit(val label: String, val shortBadge: String) {
    MAID("经典女仆装", "女仆装"),
    CASUAL("居家白裙私服", "居家私服");

    fun toggled(): StageOutfit = if (this == MAID) CASUAL else MAID
}

/**
 * Architectural extension hook for <KikimoraStage>:
 * Currently renders high-res transparent dual PNG sprites; ready to swap in
 * looping 1.4s anime_6B blink videos (LoopingVideo) seamlessly later.
 */
sealed interface StageMediaSource {
    val outfit: StageOutfit

    data class StaticSprite(override val outfit: StageOutfit) : StageMediaSource
    data class LoopingVideo(
        override val outfit: StageOutfit,
        val videoUri: String
    ) : StageMediaSource
}

enum class SegmentKind {
    NARRATION,
    SPEECH
}

data class MessageSegment(
    val kind: SegmentKind,
    val text: String
)

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isFromUser: Boolean,
    val segments: List<MessageSegment>,
    val mood: String = "neutral",
    val audioUrl: String? = null,
    val imageUriOrDataUrl: String? = null,
    val timestamp: String = "",
    val isWakeup: Boolean = false,
    val isStreaming: Boolean = false
)

data class KikimoraStatusState(
    val scene: String = "暖阳客厅",
    val outfit: String = "经典黑白荷叶边女仆装",
    val mood: String = "乖巧期待",
    val physicalState: String = "精神满满 · 猫耳微微竖起",
    val activity: String = "泡好红茶等主人回来",
    val weather: String = "晴朗微风 · 22°C",
    val items: String = "银色茶盘、手账本",
    val thought: String = "主人今天在外面累不累呢…",
    val affection: Int = 86,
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

    /**
     * Ordered 8 grid cards + 9th item (affection progress bar) = full 9-item observation notebook.
     */
    fun gridEntries(): List<Pair<String, String>> {
        val base = mutableListOf(
            "场景" to scene,
            "服装" to outfit,
            "心情" to mood,
            "身体状态" to physicalState,
            "正在做的事情" to activity,
            "天气" to weather,
            "物品" to items,
            "此刻心声" to thought
        )
        extraFields.forEach { (key, value) ->
            if (value.isNotBlank() && base.none { it.first == key } && key != "好感度") {
                base.add(key to value)
            }
        }
        return base
    }
}

data class PiModelConfig(
    val current: String = "kimi-companion-v2",
    val presets: List<String> = listOf(
        "kimi-companion-v2",
        "gemini-2.5-pro-roleplay",
        "claude-sonnet-maid",
        "local-qwen-fast"
    )
)

data class UsageSummary(
    val calls: Int = 12,
    val tokens: Long = 18420L,
    val costCny: Double = 0.24
)

data class ConnectionConfig(
    val serverUrl: String = "",
    val token: String = "",
    val useDemoMode: Boolean = true,
    val autoPlayVoice: Boolean = true
)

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
    val messages: List<ChatMessage>
)

sealed interface SseEvent {
    data object Connected : SseEvent
    data class ToolStatus(val text: String) : SseEvent
    data class ReplyChunk(
        val messageId: String?,
        val chunk: String,
        val kind: SegmentKind? = null,
        val mood: String? = null
    ) : SseEvent

    data class MessageDone(
        val message: ChatMessage
    ) : SseEvent

    data class WakeupReply(
        val message: ChatMessage
    ) : SseEvent

    data class StateUpdate(
        val state: KikimoraStatusState,
        val mode: AppMode? = null,
        val draftEnabled: Boolean? = null
    ) : SseEvent

    data class UsageUpdate(val usage: UsageSummary) : SseEvent
    data class Disconnected(val reason: String) : SseEvent
}
