package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.audio.VoicePlaybackState
import com.example.data.model.ChatMessage
import com.example.data.model.MessageSegment
import com.example.data.model.SegmentKind
import com.example.ui.theme.KikimoraColors
import kotlinx.coroutines.delay

internal data class ReplyBubblePage(
    val segments: List<MessageSegment>, val voice: MessageSegment? = null, val voiceIndex: Int? = null
)

internal fun replyBubblePages(segments: List<MessageSegment>, hasAudio: Boolean, queued: List<Int>? = null): List<ReplyBubblePage> {
    if (!hasAudio) return segments.map { ReplyBubblePage(listOf(it)) }
    val hasTiming = segments.any { it.audioStartMs != null }
    val allReadAloud = segments.none { it.kind == SegmentKind.SPEECH }
    val pending = mutableListOf<MessageSegment>()
    return buildList {
        for ((index, segment) in segments.withIndex()) {
            pending.add(segment)
            val voiced = when {
                queued != null -> index in queued
                hasTiming -> segment.audioStartMs != null
                else -> allReadAloud || segment.kind == SegmentKind.SPEECH
            }
            if (voiced) {
                add(ReplyBubblePage(pending.toList(), voice = segment, voiceIndex = index))
                pending.clear()
            }
        }
        pending.forEach { add(ReplyBubblePage(listOf(it))) }
    }
}

internal fun voicedPageAt(pages: List<ReplyBubblePage>, positionMs: Long, durationMs: Long): Int? {
    val voiced = pages.mapIndexedNotNull { index, page -> page.voice?.let { index to it } }
    if (voiced.isEmpty()) return null
    if (voiced.first().second.audioStartMs != null) {
        return voiced.lastOrNull { (_, segment) -> (segment.audioStartMs ?: Long.MAX_VALUE) <= positionMs }?.first
            ?: voiced.first().first
    }
    val total = voiced.sumOf { (_, segment) -> segment.text.length.coerceAtLeast(1) }
    val estimatedDuration = (total * 210L).coerceAtLeast(1000L)
    val spokenChars = positionMs.toDouble() / (durationMs.takeIf { it > 0 } ?: estimatedDuration) * total
    var boundary = 0
    return voiced.firstOrNull { (_, segment) ->
        boundary += segment.text.length.coerceAtLeast(1)
        spokenChars < boundary
    }?.first ?: voiced.last().first
}

@Composable
fun PetReplyBubble(
    reply: ChatMessage?,
    preview: ChatMessage?,
    workStatus: String?,
    playbackState: VoicePlaybackState,
    onToggleAudio: (ChatMessage) -> Unit
) {
    val message = preview ?: reply
    if (message == null && workStatus.isNullOrBlank()) return

    val colors = KikimoraColors.current
    val replyStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 19.sp)
    val finalReply = reply?.takeIf { preview == null }
    var dismissed by remember(finalReply?.id) { mutableStateOf(false) }
    if (dismissed && finalReply != null) return

    key(message?.id) {
        val scrollState = rememberScrollState()
        val segments = message?.segments.orEmpty()
        val audio = finalReply?.audioStream
        val queued = remember(audio) {
            audio?.let {
                val ready = it.clips.map { clip -> clip.segmentIndex }.distinct()
                val newest = ready.lastOrNull() ?: -1
                if (it.complete) ready else ready + it.segmentIndices.filter { index -> index > newest }
            }
        }
        val hasAudio = finalReply?.canPlayAudio == true
        val pages = remember(segments, hasAudio, queued) { replyBubblePages(segments, hasAudio, queued) }
        var activePage by remember(finalReply?.id) { mutableIntStateOf(0) }
        val sameAudio = finalReply != null && playbackState.activeMessageId == finalReply.id
        val preparing = sameAudio && playbackState.isPreparing
        val playing = sameAudio && playbackState.isPlaying
        val audioActive = preparing || playing
        val initialPreparation = preparing && playbackState.segmentIndex == null
        val hideSpeechDuringPrepare = initialPreparation && audio == null
        val voicePage = if (playing) {
            val index = playbackState.segmentIndex
            if (index == null) voicedPageAt(pages, playbackState.positionMs, playbackState.durationMs)
            else pages.indexOfFirst { it.voiceIndex == index }.takeIf { it >= 0 }
        } else null
        val currentIndex = (voicePage ?: if (initialPreparation) 0 else activePage).coerceIn(0, pages.lastIndex.coerceAtLeast(0))

        LaunchedEffect(voicePage, initialPreparation) {
            if (initialPreparation) activePage = 0
            if (voicePage != null) activePage = voicePage
        }
        LaunchedEffect(preview?.segments?.size, preview?.segments?.lastOrNull()?.text?.length) {
            if (preview != null && scrollState.maxValue in 1 until Int.MAX_VALUE) {
                scrollState.scrollTo(scrollState.maxValue)
            }
        }
        LaunchedEffect(finalReply?.id, currentIndex, playing, if (playing) scrollState.maxValue else 0) {
            if (finalReply != null && (!playing || scrollState.maxValue != Int.MAX_VALUE)) {
                scrollState.scrollTo(if (playing) scrollState.maxValue else 0)
            }
        }

        LaunchedEffect(finalReply?.id, currentIndex, pages, audioActive, scrollState.isScrollInProgress) {
            if (finalReply == null || audioActive || scrollState.isScrollInProgress) return@LaunchedEffect
            val page = pages.getOrNull(currentIndex)
            if (page == null) {
                delay(2600L)
                dismissed = true
                return@LaunchedEffect
            }
            val chars = page.segments.sumOf { it.text.length }
            if (currentIndex < pages.lastIndex) {
                delay((chars * 90L + 1800L).coerceIn(2600L, 7200L))
                activePage = currentIndex + 1
            } else {
                delay((chars * 115L + 3600L).coerceIn(4500L, 12000L))
                dismissed = true
            }
        }

        val canTapAdvance = finalReply != null && !audioActive && currentIndex < pages.lastIndex
        Surface(
            color = colors.postcardSurface.copy(alpha = 0.97f),
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, colors.sakuraAccent.copy(alpha = 0.42f)),
            shadowElevation = 2.dp,
            modifier = Modifier.testTag("full_stage_reply_bubble").then(
                if (canTapAdvance) Modifier.clickable { activePage = currentIndex + 1 } else Modifier
            )
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                if (finalReply != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End
                    ) {
                        if (finalReply.canPlayAudio) {
                            IconButton(
                                onClick = { onToggleAudio(finalReply) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = if (audioActive) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = stringResource(R.string.cd_play_audio),
                                    tint = colors.sakuraDeep,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                        IconButton(onClick = { dismissed = true }, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭回复气泡",
                                tint = colors.warmBrownTitle,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier.verticalScroll(scrollState).padding(bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (message == null) {
                        Text(workStatus.orEmpty(), style = replyStyle, color = colors.warmBrownTitle)
                    } else if (preview != null) {
                        segments.forEachIndexed { index, segment ->
                            BubbleSegmentRow(segment, replyStyle, showCursor = index == segments.lastIndex)
                        }
                    } else {
                        val page = pages.getOrNull(currentIndex)
                        val shown = if (hideSpeechDuringPrepare) page?.segments.orEmpty().takeWhile { it != page?.voice } else page?.segments.orEmpty()
                        if (shown.isEmpty() && hideSpeechDuringPrepare) {
                            Text("正在准备语音…", style = replyStyle, color = colors.narrationText)
                        } else if (shown.isNotEmpty()) {
                            AnimatedContent(
                                targetState = shown,
                                transitionSpec = {
                                    if (playing) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                                    else fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                                },
                                label = "pet_bubble_segment"
                            ) { display ->
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    display.forEach { BubbleSegmentRow(it, replyStyle) }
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
private fun BubbleSegmentRow(
    segment: MessageSegment,
    replyStyle: androidx.compose.ui.text.TextStyle,
    showCursor: Boolean = false
) {
    val colors = KikimoraColors.current
    if (segment.kind == SegmentKind.NARRATION) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.warmBrownSoftBg.copy(alpha = 0.55f))
                .padding(horizontal = 9.dp, vertical = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(colors.warmBrownTitle.copy(alpha = 0.32f))
            )
            Spacer(modifier = Modifier.width(8.dp))
            StreamingCursorText(
                text = segment.text,
                style = replyStyle,
                color = colors.narrationText,
                showCursor = showCursor,
                cursorColor = colors.sakuraAccent
            )
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.userBubble.copy(alpha = 0.34f))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            StreamingCursorText(
                text = segment.text,
                style = replyStyle,
                color = colors.inkText,
                showCursor = showCursor,
                cursorColor = colors.sakuraDeep
            )
        }
    }
}
