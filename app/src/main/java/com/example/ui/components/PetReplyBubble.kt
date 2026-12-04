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

@Composable
fun PetReplyBubble(
    reply: ChatMessage?,
    preview: ChatMessage?,
    workStatus: String?,
    playbackState: VoicePlaybackState,
    onToggleAudio: (String, String) -> Unit
) {
    val message = preview ?: reply
    val statusOnly = message == null
    if (statusOnly && workStatus.isNullOrBlank()) return

    val colors = KikimoraColors.current
    val replyStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 19.sp)
    val finalReply = reply?.takeIf { preview == null }
    var dismissed by remember(finalReply?.id) { mutableStateOf(false) }
    if (dismissed && finalReply != null) return

    key(message?.id) {
        val scrollState = rememberScrollState()
        val segments = message?.segments.orEmpty()
        var activeSegIndex by remember(finalReply?.id) { mutableIntStateOf(0) }
        val safeIndex = activeSegIndex.coerceIn(0, (segments.size - 1).coerceAtLeast(0))
        val audioActive = finalReply != null && playbackState.activeMessageId == finalReply.id &&
            (playbackState.isPreparing || playbackState.isPlaying)

        LaunchedEffect(preview?.segments?.size, preview?.segments?.lastOrNull()?.text?.length) {
            if (preview != null && scrollState.maxValue > 0) {
                scrollState.scrollTo(scrollState.maxValue)
            }
        }

        LaunchedEffect(finalReply?.id, safeIndex) {
            if (finalReply != null) {
                scrollState.scrollTo(0)
            }
        }

        LaunchedEffect(
            finalReply?.id,
            safeIndex,
            segments.size,
            audioActive,
            playbackState.durationMs,
            scrollState.isScrollInProgress
        ) {
            if (finalReply == null || scrollState.isScrollInProgress) return@LaunchedEffect
            if (segments.isEmpty()) {
                delay(2600L)
                dismissed = true
                return@LaunchedEffect
            }
            val seg = segments[safeIndex]
            val hasMore = safeIndex < segments.lastIndex
            if (hasMore) {
                val baseMs = (seg.text.length * 90L + 1800L).coerceIn(2600L, 7200L)
                val totalChars = segments.sumOf { it.text.length }.coerceAtLeast(1)
                val waitMs = if (audioActive && playbackState.durationMs > 0L) {
                    ((playbackState.durationMs * seg.text.length.toFloat() / totalChars).toLong())
                        .coerceIn(2200L, playbackState.durationMs.coerceAtLeast(2200L))
                } else {
                    baseMs
                }
                delay(waitMs)
                activeSegIndex = safeIndex + 1
            } else {
                if (audioActive) return@LaunchedEffect
                val holdMs = (seg.text.length * 115L + 3600L).coerceIn(4500L, 12000L)
                delay(holdMs)
                dismissed = true
            }
        }

        val canTapAdvance = finalReply != null && safeIndex < segments.lastIndex
        Surface(
            color = colors.postcardSurface.copy(alpha = 0.97f),
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, colors.sakuraAccent.copy(alpha = 0.42f)),
            shadowElevation = 2.dp,
            modifier = Modifier
                .testTag("full_stage_reply_bubble")
                .then(
                    if (canTapAdvance) {
                        Modifier.clickable { activeSegIndex = safeIndex + 1 }
                    } else {
                        Modifier
                    }
                )
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                if (finalReply != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (segments.size > 1) {
                                Surface(
                                    shape = RoundedCornerShape(99.dp),
                                    color = colors.creamSurface,
                                    border = BorderStroke(1.dp, colors.cardBorder),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(99.dp))
                                        .clickable {
                                            activeSegIndex = (safeIndex + 1) % segments.size
                                        }
                                        .testTag("full_stage_bubble_step")
                                ) {
                                    Text(
                                        text = "${safeIndex + 1}/${segments.size}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = colors.narrationText,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            segments.getOrNull(safeIndex)
                                ?.takeIf { it.kind == SegmentKind.NARRATION }
                                ?.let { NarrationKindChip() }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            finalReply.audioUrl?.let { audioUrl ->
                                IconButton(
                                    onClick = { onToggleAudio(finalReply.id, audioUrl) },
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
                }
                Column(
                    modifier = Modifier.verticalScroll(scrollState).padding(bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (message == null) {
                        Text(
                            text = workStatus.orEmpty(),
                            style = replyStyle,
                            color = colors.warmBrownTitle
                        )
                    } else if (preview != null) {
                        segments.forEachIndexed { idx, segment ->
                            BubbleSegmentRow(
                                segment = segment,
                                replyStyle = replyStyle,
                                showCursor = idx == segments.lastIndex
                            )
                        }
                    } else {
                        val currentSeg = segments.getOrNull(safeIndex)
                        if (currentSeg != null) {
                            AnimatedContent(
                                targetState = safeIndex to currentSeg,
                                transitionSpec = {
                                    fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                                },
                                label = "pet_bubble_segment"
                            ) { (_, seg) ->
                                BubbleSegmentRow(
                                    segment = seg,
                                    replyStyle = replyStyle
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Narration and spoken lines must read as two clearly different things inside the same card,
 * but both stay inside the warm stationery palette: narration is a quiet beige block behind a
 * brown rule in muted ink, spoken lines are a very light sakura wash in full ink. Only
 * narration carries a small neutral tag; spoken lines stay unlabelled.
 */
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

/**
 * Small neutral tag shown only while a narration segment is on screen. Spoken lines carry no
 * tag at all: the sakura wash already tells them apart from the beige narration block.
 */
@Composable
private fun NarrationKindChip() {
    val colors = KikimoraColors.current
    Surface(
        shape = RoundedCornerShape(99.dp),
        color = colors.creamSurface,
        border = BorderStroke(1.dp, colors.cardBorder)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(colors.warmBrownTitle)
            )
            Text(
                text = "旁白",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = colors.narrationText
            )
        }
    }
}
