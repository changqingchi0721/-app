package com.example.data

import com.example.data.model.AppMode
import com.example.data.model.BootstrapPayload
import com.example.data.model.ChatMessage
import com.example.data.model.KikimoraStatusState
import com.example.data.model.MessageSegment
import com.example.data.model.PiModelConfig
import com.example.data.model.PiModelPreset
import com.example.data.model.SegmentKind
import com.example.data.model.UsageSummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.util.UUID

sealed interface DemoStreamStep {
    data class ToolStatus(val status: String) : DemoStreamStep
    data class StreamingPreview(val segments: List<MessageSegment>, val mood: String) : DemoStreamStep
    data class Completed(
        val message: ChatMessage,
        val updatedState: KikimoraStatusState,
        val updatedUsage: UsageSummary
    ) : DemoStreamStep
}

/**
 * Local offline demo companion engine.
 * Preserves multi-segment narration/speech streaming, photo appreciation, 9-item status,
 * and dual-outfit switching without emitting fake simulated audio URLs.
 */
class LocalDemoEngine {

    private var currentMode: AppMode = AppMode.CHAT
    private var draftEnabled: Boolean = false
    private var piModel = PiModelConfig()
    private var usage = UsageSummary(calls = 6, tokens = 9420L, costCny = 0.14)

    private var chatState = KikimoraStatusState(
        scene = "暖阳客厅",
        outfit = "经典黑白荷叶边女仆装",
        mood = "乖巧期待",
        physicalState = "精神饱满 · 猫耳轻轻晃动",
        activity = "整理红茶茶具，等主人回来",
        weather = "晴朗微风 · 22°C",
        items = "手账本、白瓷红茶杯",
        thought = "主人在外面累不累呀……回来就递上温热的茶吧。",
        affection = 88
    )

    private var entertainmentState = KikimoraStatusState(
        scene = "柔软懒人沙发角落",
        outfit = "居家白裙与黑色拉链外套（私服）",
        mood = "慵懒惬意",
        physicalState = "舒舒服服蜷起尾巴",
        activity = "刷着有趣视频，随时陪主人闲聊",
        weather = "微暖午后 · 23°C",
        items = "草莓牛奶、抱枕、平板电脑",
        thought = "换上轻松的私服果然自在多啦，想和主人一起看点好玩的～",
        affection = 90
    )

    private val chatHistory = mutableListOf<ChatMessage>()
    private val entertainmentHistory = mutableListOf<ChatMessage>()

    fun bootstrap(mode: AppMode = currentMode): BootstrapPayload {
        currentMode = mode
        return BootstrapPayload(
            mode = currentMode,
            draftEnabled = draftEnabled,
            state = activeState(),
            piModel = piModel,
            usage = usage,
            ttsAvailable = false,
            avatars = emptyMap(),
            messages = activeHistory().toList()
        )
    }

    fun switchMode(mode: AppMode): BootstrapPayload {
        currentMode = mode
        return bootstrap(mode)
    }

    fun setDraftEnabled(enabled: Boolean): BootstrapPayload {
        draftEnabled = enabled
        return bootstrap(currentMode)
    }

    fun selectPiModel(preset: PiModelPreset): BootstrapPayload {
        piModel = piModel.copy(
            currentProvider = preset.provider,
            currentModel = preset.model,
            currentLabel = preset.label,
            currentThinking = preset.thinking
        )
        return bootstrap(currentMode)
    }

    fun clearEntertainmentSession(): BootstrapPayload {
        if (currentMode == AppMode.ENTERTAINMENT) {
            entertainmentHistory.clear()
        }
        return bootstrap(currentMode)
    }

    fun recordUserMessage(message: ChatMessage) {
        activeHistory().add(message)
    }

    fun streamReply(userText: String, hasImage: Boolean): Flow<DemoStreamStep> = flow {
        val lower = userText.lowercase()
        val wantsCasual = listOf("私服", "白裙", "外套", "居家", "便服", "轻松", "换装").any { lower.contains(it) }
        val wantsMaid = listOf("女仆", "围裙", "工作", "正式").any { lower.contains(it) }

        val toolHint = when {
            hasImage -> "奇奇莫拉正凑近仔细看主人发来的照片…"
            wantsCasual || wantsMaid -> "奇奇莫拉去衣帽间轻轻整理了一下衣角…"
            draftEnabled -> "正在 <draft> 草稿纸上认真思索回复…"
            else -> "奇奇莫拉正在翻看手账并想您的话…"
        }
        emit(DemoStreamStep.ToolStatus(toolHint))
        delay(450L)

        val current = activeState()
        data class DemoOutcome(
            val segments: List<MessageSegment>,
            val mood: String,
            val blush: Boolean,
            val nextState: KikimoraStatusState
        )

        val outcome = when {
            hasImage -> DemoOutcome(
                segments = listOf(
                    MessageSegment(
                        SegmentKind.NARRATION,
                        "奇奇莫拉微微俯身凑近屏幕，浅绿色的眸子亮了起来，猫耳也因为好奇轻轻向前倾了一点。"
                    ),
                    MessageSegment(
                        SegmentKind.SPEECH,
                        "哇，这张照片拍得真好看呢，主人！光线柔和得像明信片一样……谢谢主人特地把眼前的风景分享给奇奇莫拉，我会好好记在今天的观察手账里的。"
                    )
                ),
                mood = "blush",
                blush = true,
                nextState = current.copy(
                    mood = "欣喜害羞",
                    activity = "珍藏主人刚分享的照片",
                    thought = "主人愿意把看到的风景分享给我，心里暖暖的～",
                    affection = (current.affection + 2).coerceAtMost(100)
                )
            )

            wantsCasual -> DemoOutcome(
                segments = listOf(
                    MessageSegment(
                        SegmentKind.NARRATION,
                        "她轻快地转了个身，将黑白女仆围裙仔细叠好放回椅背，换上了轻盈的白色连衣裙并松松披上黑色拉链外套，柔顺的长发垂在肩头。"
                    ),
                    MessageSegment(
                        SegmentKind.SPEECH,
                        "呼……换好居家私服啦，主人觉得这身白裙配黑外套怎么样？感觉整个人都放松下来了呢，您也可以直接拎起或轻拍立绘和我互动哦。"
                    )
                ),
                mood = "smile",
                blush = false,
                nextState = current.copy(
                    scene = "阳光午后窗边",
                    outfit = "居家白裙与黑色拉链外套（私服）",
                    mood = "轻松愉悦",
                    physicalState = "微微歪头 · 尾巴轻晃",
                    activity = "穿着私服陪主人放松聊天",
                    thought = "主人喜欢看我穿私服的样子吗？",
                    affection = (current.affection + 2).coerceAtMost(100)
                )
            )

            wantsMaid -> DemoOutcome(
                segments = listOf(
                    MessageSegment(
                        SegmentKind.NARRATION,
                        "奇奇莫拉认真理平黑白荷叶边围裙与领口蝴蝶结，双脚并拢向主人行了一个标准的轻礼，猫耳精神地立起。"
                    ),
                    MessageSegment(
                        SegmentKind.SPEECH,
                        "已经重新换回经典女仆装啦。请问主人今天有什么需要奇奇莫拉效劳的吗？红茶已经温好了，随时都可以为您端上来呢。"
                    )
                ),
                mood = "smile",
                blush = false,
                nextState = current.copy(
                    scene = "暖阳客厅",
                    outfit = "经典黑白荷叶边女仆装",
                    mood = "认真乖巧",
                    physicalState = "精神饱满 · 站姿端庄",
                    activity = "端着茶盘侍奉主人",
                    thought = "果然穿上女仆装就会自然进入贴身照顾主人的状态呢。",
                    affection = (current.affection + 1).coerceAtMost(100)
                )
            )

            lower.contains("累") || lower.contains("辛苦") || lower.contains("忙") -> DemoOutcome(
                segments = listOf(
                    MessageSegment(
                        SegmentKind.NARRATION,
                        "听到主人的话，她轻轻抿了抿唇，放轻脚步走到您身旁，端起温热的白瓷杯递到您手边，尾巴安抚般缓慢摆动着。"
                    ),
                    MessageSegment(
                        SegmentKind.SPEECH,
                        "主人今天辛苦了呢……先什么都别想，靠下来歇一会儿吧。奇奇莫拉会安静地守在这里，等您缓过气来再慢慢聊也没关系的。"
                    )
                ),
                mood = "blush",
                blush = true,
                nextState = current.copy(
                    mood = "温柔心疼",
                    activity = "端来温热红茶陪伴主人休息",
                    thought = "希望能让主人在我身边彻底卸下疲惫呀。",
                    affection = (current.affection + 2).coerceAtMost(100)
                )
            )

            else -> {
                val replySpeech = if (currentMode == AppMode.ENTERTAINMENT) {
                    "嗯嗯，我正认真听着呢！主人刚刚说的「$userText」听起来好有意思，要不我们顺着这个再多聊两句吧？"
                } else {
                    "明白了，主人。关于您提到的「$userText」，奇奇莫拉已经记在心里啦——您也可以试着拖动我或者双击我的猫耳和尾巴互动哦。"
                }
                val narration = if (currentMode == AppMode.ENTERTAINMENT) {
                    "奇奇莫拉抱着软乎乎的抱枕轻轻晃了晃腿，外套袖口微微滑落，一双浅绿色的眼睛亮晶晶地看着主人。"
                } else {
                    "奇奇莫拉轻轻偏了偏头，发丝随着猫耳的微微颤动轻拂过脸颊，嘴角浮现出一抹温柔的弧度。"
                }
                DemoOutcome(
                    segments = listOf(
                        MessageSegment(SegmentKind.NARRATION, narration),
                        MessageSegment(SegmentKind.SPEECH, replySpeech)
                    ),
                    mood = "smile",
                    blush = false,
                    nextState = current.copy(
                        mood = if (currentMode == AppMode.ENTERTAINMENT) "轻松开心" else "温柔专注",
                        activity = "专心陪主人聊天",
                        thought = "只要能和主人说话，时间就变得软绵绵的呢。",
                        affection = (current.affection + 1).coerceAtMost(100)
                    )
                )
            }
        }

        val builtSegments = mutableListOf<MessageSegment>()
        for (segment in outcome.segments) {
            val acc = StringBuilder()
            var idx = 0
            while (idx < segment.text.length) {
                val end = (idx + 3).coerceAtMost(segment.text.length)
                acc.append(segment.text.substring(idx, end))
                val preview = builtSegments + MessageSegment(segment.kind, acc.toString())
                emit(DemoStreamStep.StreamingPreview(preview, outcome.mood))
                delay(36L)
                idx = end
            }
            builtSegments.add(segment)
        }

        if (currentMode == AppMode.ENTERTAINMENT) {
            entertainmentState = outcome.nextState
        } else {
            chatState = outcome.nextState
        }

        val addedTokens = (userText.length * 4 + outcome.segments.sumOf { it.text.length } * 3 + 120).toLong()
        usage = usage.copy(
            calls = usage.calls + 1,
            tokens = usage.tokens + addedTokens,
            costCny = usage.costCny + 0.02
        )

        // Demo mode has no synthesized TTS audio -> audioUrl stays null (no fake audio bar!)
        val finalMessage = ChatMessage(
            id = UUID.randomUUID().toString(),
            isFromUser = false,
            segments = outcome.segments,
            mood = outcome.mood,
            blush = outcome.blush,
            audioUrl = null,
            timestamp = BackendApiClient.currentTimeLabel()
        )
        activeHistory().add(finalMessage)

        emit(
            DemoStreamStep.Completed(
                message = finalMessage,
                updatedState = outcome.nextState,
                updatedUsage = usage
            )
        )
    }

    private fun activeState(): KikimoraStatusState {
        return if (currentMode == AppMode.ENTERTAINMENT) entertainmentState else chatState
    }

    private fun activeHistory(): MutableList<ChatMessage> {
        return if (currentMode == AppMode.ENTERTAINMENT) entertainmentHistory else chatHistory
    }
}
