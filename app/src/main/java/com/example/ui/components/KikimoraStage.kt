package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.NightlightRound
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.model.StageOutfit
import com.example.pet.PetActionClip
import com.example.pet.PetAssetProvider
import com.example.pet.PetFrameRef
import com.example.pet.PetLoopMode
import com.example.pet.PetMotionPhase
import com.example.pet.PetMotionController
import com.example.ui.theme.KikimoraColors
import com.example.util.AppDiagnostics
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Unified dual-outfit character renderer (<KikimoraStage>) backed by PetAssetProvider.
 * Locks both outfits, expressions, and frame clips to the same PetCanvasSpec aspect ratio &
 * bottom-center anchor so face and feet never jump during cross-fades or expression swaps.
 */
@Composable
fun KikimoraStage(
    outfit: StageOutfit,
    assetProvider: PetAssetProvider,
    modifier: Modifier = Modifier,
    expressionId: String = "neutral",
    blushActive: Boolean = false,
    activeActionId: String? = null,
    actionRunId: Long = 0,
    isReplyAction: Boolean = false,
    showAmbientGlow: Boolean = true,
    enableBreathing: Boolean = true,
    motionPhase: PetMotionPhase = PetMotionPhase.IDLE,
    onActionStarted: ((String, Long) -> Unit)? = null,
    onDragReleaseFinished: ((Long) -> Unit)? = null,
    onActionFinished: ((String, Long) -> Unit)? = null
) {
    val colors = KikimoraColors.current
    val canvasSpec = remember(outfit) { assetProvider.getCanvasSpec(outfit) }

    val maidAlpha by animateFloatAsState(
        targetValue = if (outfit == StageOutfit.MAID) 1f else 0f,
        animationSpec = tween(durationMillis = 500, easing = FastOutSlowInEasing),
        label = "maid_outfit_alpha"
    )
    val casualAlpha by animateFloatAsState(
        targetValue = if (outfit == StageOutfit.CASUAL) 1f else 0f,
        animationSpec = tween(durationMillis = 500, easing = FastOutSlowInEasing),
        label = "casual_outfit_alpha"
    )

    val blushAlpha by animateFloatAsState(
        targetValue = if (blushActive || expressionId == "blush") 0.65f else 0f,
        animationSpec = tween(durationMillis = 280),
        label = "blush_overlay_alpha"
    )

    val breathingOffsetY = if (enableBreathing) {
        val infinite = rememberInfiniteTransition(label = "kikimora_breathing")
        val y by infinite.animateFloat(
            initialValue = 0f,
            targetValue = -3.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "breathing_y"
        )
        y
    } else {
        0f
    }

    val targetActionId = remember(activeActionId, expressionId, blushActive, outfit) {
        activeActionId ?: when {
            blushActive || expressionId == "blush" ->
                if (assetProvider.resolveAction(outfit, "idle_blush") != null) {
                    "idle_blush"
                } else {
                    PetMotionController.ACTION_IDLE_BLINK
                }
            else -> PetMotionController.ACTION_IDLE_BLINK
        }
    }
    val actionClip: PetActionClip? = remember(assetProvider, outfit, targetActionId) {
        assetProvider.resolveAction(outfit, targetActionId)
    }
    val fallbackActionProgress = remember { Animatable(1f) }
    val useFallbackAction = isReplyAction && activeActionId != null && actionClip == null
    LaunchedEffect(useFallbackAction, actionRunId) {
        if (useFallbackAction) {
            AppDiagnostics.record(AppDiagnostics.Event.REPLY_ACTION_FALLBACK)
            fallbackActionProgress.snapTo(0f)
            fallbackActionProgress.animateTo(1f, tween(1050))
        }
    }

    val maidSprite = remember(assetProvider, expressionId) {
        assetProvider.resolveSprite(StageOutfit.MAID, expressionId)
    }
    val casualSprite = remember(assetProvider, expressionId) {
        assetProvider.resolveSprite(StageOutfit.CASUAL, expressionId)
    }

    val blendDurationMs = remember(activeActionId, targetActionId, actionClip, isReplyAction) {
        when (activeActionId) {
            PetMotionController.ACTION_PICKUP -> 70
            PetMotionController.ACTION_AIRBORNE_LOOP -> 60
            PetMotionController.ACTION_LANDING, "casual_drag_cover_face_land", "casual_drag_sleeves_land" -> 180
            "casual_drag_cover_face_loop", "casual_drag_sleeves_loop" -> 60
            null -> if (actionClip != null) 240 else 180
            else -> if (isReplyAction) 260 else 140
        }
    }

    val idlePoseTag = remember(actionClip, targetActionId, expressionId, blushActive) {
        if (actionClip != null) "idle:$targetActionId" else "idle:$expressionId:$blushActive"
    }

    val maidPose = remember(outfit, actionClip, activeActionId, idlePoseTag, actionRunId, maidSprite, expressionId, blendDurationMs, isReplyAction) {
        val activeForOutfit = outfit == StageOutfit.MAID
        val clip = if (activeForOutfit) actionClip else null
        StagePoseTarget(
            poseKey = if (activeForOutfit) {
                (activeActionId ?: idlePoseTag) to actionRunId
            } else {
                "idle:$expressionId" to 0L
            },
            actionId = if (activeForOutfit) activeActionId else null,
            actionRunId = if (activeForOutfit) actionRunId else 0L,
            clip = clip,
            staticFrame = maidSprite.frame,
            fallback = PetFrameRef.DrawableResRef(R.drawable.kikimora_maid_full),
            blendDurationMs = blendDurationMs,
            playSingleCycle = activeForOutfit && isReplyAction
        )
    }
    val casualPose = remember(outfit, actionClip, activeActionId, idlePoseTag, actionRunId, casualSprite, expressionId, blendDurationMs, isReplyAction) {
        val activeForOutfit = outfit == StageOutfit.CASUAL
        val clip = if (activeForOutfit) actionClip else null
        StagePoseTarget(
            poseKey = if (activeForOutfit) {
                (activeActionId ?: idlePoseTag) to actionRunId
            } else {
                "idle:$expressionId" to 0L
            },
            actionId = if (activeForOutfit) activeActionId else null,
            actionRunId = if (activeForOutfit) actionRunId else 0L,
            clip = clip,
            staticFrame = casualSprite.frame,
            fallback = PetFrameRef.DrawableResRef(R.drawable.kikimora_casual_full),
            blendDurationMs = blendDurationMs,
            playSingleCycle = activeForOutfit && isReplyAction
        )
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                if (useFallbackAction) {
                    val lift = sin(fallbackActionProgress.value * Math.PI).toFloat()
                    val sway = sin(fallbackActionProgress.value * 2 * Math.PI).toFloat()
                    transformOrigin = TransformOrigin(0.5f, 0.88f)
                    when (activeActionId) {
                        "lean_clingy", "互动_粘人前倾" -> {
                            scaleX = 1f + lift * 0.085f
                            scaleY = scaleX
                            rotationZ = -lift * 5f
                            translationY = lift * size.height * 0.018f
                        }
                        "bow_greet", "礼仪_鞠躬问好", "doze_nod", "待机_打瞌睡点头" -> {
                            scaleY = 1f - lift * 0.13f
                            rotationZ = lift * 8f
                            translationY = lift * size.height * 0.03f
                        }
                        else -> {
                            val cheerful = expressionId == "smile"
                            translationY = -lift * size.height * if (cheerful) 0.06f else 0.024f
                            rotationZ = sway * if (expressionId == "blush") 3.5f else 5f
                        }
                    }
                }
            }
            .then(
                if (showAmbientGlow) {
                    Modifier.drawBehind {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(colors.sakuraGlow, Color.Transparent),
                                center = Offset(size.width * 0.5f, size.height * 0.44f),
                                radius = size.minDimension * 0.60f
                            )
                        )
                    }
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        Box(
            modifier = Modifier
                .aspectRatio(canvasSpec.aspectRatio, matchHeightConstraintsFirst = true)
                .graphicsLayer {
                    if (actionClip == null) translationY = breathingOffsetY * density
                },
            contentAlignment = Alignment.BottomCenter
        ) {
            if (maidAlpha > 0.005f) {
                PetCanvasLayer(
                    target = maidPose,
                    motionPhase = if (outfit == StageOutfit.MAID) motionPhase else PetMotionPhase.IDLE,
                    assetProvider = assetProvider,
                    onActionStarted = if (outfit == StageOutfit.MAID && !useFallbackAction) onActionStarted else null,
                    onActionFinished = if (outfit == StageOutfit.MAID) onActionFinished else null,
                    onDragReleaseFinished = if (outfit == StageOutfit.MAID) onDragReleaseFinished else null,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(maidAlpha)
                )
            }
            if (casualAlpha > 0.005f) {
                PetCanvasLayer(
                    target = casualPose,
                    motionPhase = if (outfit == StageOutfit.CASUAL) motionPhase else PetMotionPhase.IDLE,
                    assetProvider = assetProvider,
                    onActionStarted = if (outfit == StageOutfit.CASUAL && !useFallbackAction) onActionStarted else null,
                    onActionFinished = if (outfit == StageOutfit.CASUAL) onActionFinished else null,
                    onDragReleaseFinished = if (outfit == StageOutfit.CASUAL) onDragReleaseFinished else null,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(casualAlpha)
                )
            }

            // Soft cheek blush indicator when using placeholder sprites and blush is active
            if (blushAlpha > 0.01f && ((outfit == StageOutfit.MAID && maidSprite.isPlaceholder) ||
                    (outfit == StageOutfit.CASUAL && casualSprite.isPlaceholder))
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val leftCheek = Offset(size.width * 0.445f, size.height * 0.198f)
                    val rightCheek = Offset(size.width * 0.535f, size.height * 0.198f)
                    val r = size.width * 0.055f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                colors.sakuraAccent.copy(alpha = 0.50f * blushAlpha),
                                Color.Transparent
                            ),
                            center = leftCheek,
                            radius = r
                        ),
                        radius = r,
                        center = leftCheek
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                colors.sakuraAccent.copy(alpha = 0.50f * blushAlpha),
                                Color.Transparent
                            ),
                            center = rightCheek,
                            radius = r
                        ),
                        radius = r,
                        center = rightCheek
                    )
                }
            }
        }
    }
}

@Stable
private data class StagePoseTarget(
    val poseKey: Pair<String, Long>,
    val actionId: String?,
    val actionRunId: Long,
    val clip: PetActionClip?,
    val staticFrame: PetFrameRef,
    val fallback: PetFrameRef,
    val blendDurationMs: Int,
    val playSingleCycle: Boolean
)

@Stable
private class PetCanvasPlaybackState {
    var drawTick by mutableIntStateOf(0)
    var currentBitmap: ImageBitmap? = null
    var outgoingBitmap: ImageBitmap? = null
    var blendProgress: Float = 1f

    var activePoseKey: Pair<String, Long>? = null
    var releasingDrag = false
    var activeClip: PetActionClip? = null
    var activeStartNanos: Long = 0L

    var outgoingClip: PetActionClip? = null
    var outgoingStartNanos: Long = 0L
}

private fun resolveClipFrameIndex(clip: PetActionClip, step: Int): Int {
    val count = clip.frames.size
    if (count <= 1) return 0
    return when (clip.loopMode) {
        PetLoopMode.NONE -> step.coerceIn(0, count - 1)
        PetLoopMode.LOOP -> step % count
        PetLoopMode.PING_PONG -> {
            val period = (count - 1) * 2
            val position = step % period
            minOf(position, period - position)
        }
    }
}

@Composable
private fun PetCanvasLayer(
    target: StagePoseTarget,
    motionPhase: PetMotionPhase,
    assetProvider: PetAssetProvider,
    onActionStarted: ((String, Long) -> Unit)?,
    onActionFinished: ((String, Long) -> Unit)?,
    onDragReleaseFinished: ((Long) -> Unit)?,
    modifier: Modifier = Modifier
) {
    val player = remember(assetProvider) { PetCanvasPlaybackState() }
    val latestMotionPhase by rememberUpdatedState(motionPhase)
    val latestOnActionStarted by rememberUpdatedState(onActionStarted)
    val latestOnDragReleaseFinished by rememberUpdatedState(onDragReleaseFinished)
    val latestOnActionFinished by rememberUpdatedState(onActionFinished)
    val layerPaint = remember { Paint() }
    val spriteDescription = stringResource(R.string.cd_character_sprite)

    // An expression update can replace the idle sprite during a reply clip.
    val staticTarget = target.takeIf { it.clip == null }
    LaunchedEffect(assetProvider, target.poseKey, target.clip, target.playSingleCycle, staticTarget) {
        val isNewPose = player.activePoseKey != target.poseKey
        val blushTransition = listOfNotNull(target.clip?.actionId, player.activeClip?.actionId).any {
            it.startsWith("idle_blush") || it in setOf("casual_blush_idle", "casual_blush_avert_gaze", "casual_gentle_blush_idle")
        }
        val blendDurationNanos = (if (blushTransition) 160 else target.blendDurationMs).coerceAtLeast(1) * 1_000_000L
        if (isNewPose) {
            val prevBitmap = player.currentBitmap
            if (prevBitmap != null && player.activePoseKey != null) {
                player.outgoingBitmap = prevBitmap
                player.outgoingClip = player.activeClip.takeUnless { player.releasingDrag }
                player.releasingDrag = false
                player.outgoingStartNanos = player.activeStartNanos
                player.blendProgress = 0f
            } else {
                player.outgoingBitmap = null
                player.outgoingClip = null
                player.blendProgress = 1f
            }
            player.activePoseKey = target.poseKey
            player.activeClip = target.clip?.let {
                if (target.playSingleCycle) it.copy(loopMode = PetLoopMode.NONE) else it
            }
        }

        val clip = target.clip
        if (clip == null || clip.frames.isEmpty()) {
            val resolved = assetProvider.getCachedBitmap(target.staticFrame)
                ?: assetProvider.decodeBitmapAsync(target.staticFrame)
                ?: assetProvider.getCachedBitmap(target.fallback)
                ?: assetProvider.decodeBitmapAsync(target.fallback)
            if (resolved != null) {
                if (resolved === player.outgoingBitmap) {
                    player.outgoingBitmap = null
                    player.outgoingClip = null
                    player.blendProgress = 1f
                }
                player.currentBitmap = resolved
                player.drawTick++
                if (isNewPose) target.actionId?.let { latestOnActionStarted?.invoke(it, target.actionRunId) }
            }
            if (player.outgoingBitmap != null && player.blendProgress < 1f) {
                val blendStart = withFrameNanos { it }
                while (true) {
                    val now = withFrameNanos { it }
                    val p = ((now - blendStart).toDouble() / blendDurationNanos.toDouble())
                        .toFloat()
                        .coerceIn(0f, 1f)
                    val smooth = p * p * (3f - 2f * p)
                    player.blendProgress = smooth
                    val outClip = player.outgoingClip
                    if (p >= 1f) {
                        player.outgoingBitmap = null
                        player.outgoingClip = null
                        player.drawTick++
                        break
                    } else if (outClip != null && outClip.frames.size > 1 && outClip.loopMode != PetLoopMode.NONE) {
                        val outStep = ((now - player.outgoingStartNanos).coerceAtLeast(0L) *
                            outClip.fps / 1_000_000_000.0).toInt().coerceAtLeast(0)
                        val outIdx = resolveClipFrameIndex(outClip, outStep)
                        assetProvider.getCachedBitmap(outClip.frames[outIdx])?.let {
                            player.outgoingBitmap = it
                        }
                    }
                    player.drawTick++
                }
            }
            return@LaunchedEffect
        }

        // Ensure first frame is ready so animations never drop or flash blank at t=0
        val firstFrame = clip.frames[0]
        val decodedFirst = assetProvider.getCachedBitmap(firstFrame)
            ?: assetProvider.decodeBitmapAsync(firstFrame)
        val firstBitmap = decodedFirst
            ?: assetProvider.getCachedBitmap(target.fallback)
            ?: assetProvider.decodeBitmapAsync(target.fallback)
        var presentedActionFrame = decodedFirst != null
        if (firstBitmap != null) {
            if (firstBitmap === player.outgoingBitmap) {
                player.outgoingBitmap = null
                player.outgoingClip = null
                player.blendProgress = 1f
            }
            player.currentBitmap = firstBitmap
            player.drawTick++
            if (presentedActionFrame) target.actionId?.let { latestOnActionStarted?.invoke(it, target.actionRunId) }
        }

        val prefetchChannel = Channel<Int>(Channel.CONFLATED)
        val urgentChannel = Channel<PetFrameRef>(Channel.CONFLATED)

        val prefetchJob = launch {
            for (startIdx in prefetchChannel) {
                assetProvider.preloadFrames(clip.frames, startIdx, 16)
            }
        }
        val urgentJob = launch {
            for (frameRef in urgentChannel) {
                assetProvider.decodeBitmapAsync(frameRef)
            }
        }

        try {
            prefetchChannel.trySend(0)

            val clipStartNanos = withFrameNanos { it }
            player.activeStartNanos = clipStartNanos
            var blendStartNanos = clipStartNanos
            var lastPresentedIdx = 0
            var lastPrefetchStart = -16
            var urgentPendingRef: PetFrameRef? = null
            var firstIteration = true
            val singleCycle = target.playSingleCycle || clip.loopMode == PetLoopMode.NONE
            val cycleFrameCount = clip.cycleFrameCount
            var releaseStartNanos = 0L
            var releaseStartIdx = 0
            var exitStep = 0
            var completionSent = false

            while (true) {
                val now = if (firstIteration) {
                    firstIteration = false
                    clipStartNanos
                } else {
                    withFrameNanos { it }
                }

                var dirty = false

                // Advance smoothstep crossfade and keep outgoing looping clip alive
                val hasOutgoing = player.outgoingBitmap != null
                if (hasOutgoing) {
                    val p = ((now - blendStartNanos).toDouble() / blendDurationNanos.toDouble())
                        .toFloat()
                        .coerceIn(0f, 1f)
                    val smooth = p * p * (3f - 2f * p)
                    if (smooth != player.blendProgress) {
                        player.blendProgress = smooth
                        dirty = true
                    }
                    if (p >= 1f) {
                        player.outgoingBitmap = null
                        player.outgoingClip = null
                        player.blendProgress = 1f
                        dirty = true
                    } else {
                        val outClip = player.outgoingClip
                        if (outClip != null && outClip.frames.size > 1 && outClip.loopMode != PetLoopMode.NONE) {
                            val outStep = ((now - player.outgoingStartNanos).coerceAtLeast(0L) *
                                outClip.fps / 1_000_000_000.0).toInt().coerceAtLeast(0)
                            val outIdx = resolveClipFrameIndex(outClip, outStep)
                            val nextOut = assetProvider.getCachedBitmap(outClip.frames[outIdx])
                            if (nextOut != null && nextOut !== player.outgoingBitmap) {
                                player.outgoingBitmap = nextOut
                                dirty = true
                            }
                        }
                    }
                }

                val elapsedNanos = (now - clipStartNanos).coerceAtLeast(0L)
                val step = (elapsedNanos * clip.fps / 1_000_000_000.0).toInt().coerceAtLeast(0)
                val finishingLoop = latestMotionPhase == PetMotionPhase.FINISHING_DRAG_LOOP && !singleCycle
                val rewinding = latestMotionPhase == PetMotionPhase.REWINDING_PICKUP && singleCycle
                if ((finishingLoop || rewinding) && !player.releasingDrag) {
                    player.releasingDrag = true
                    releaseStartNanos = now
                    releaseStartIdx = lastPresentedIdx
                    if (finishingLoop) exitStep = clip.releaseStep(lastPresentedIdx)
                }
                val releaseElapsedNanos = now - releaseStartNanos
                val releaseStep = releaseStartIdx + (releaseElapsedNanos * clip.fps / 1_000_000_000.0).toInt()
                val rewindFps = maxOf(clip.fps, minOf(clip.fps * 2, (releaseStartIdx + 1) / 1.2))
                val rewindSteps = (releaseElapsedNanos * rewindFps / 1_000_000_000.0).toInt()
                val reachedEnd = when {
                    rewinding -> rewindSteps > releaseStartIdx
                    finishingLoop -> releaseStep > exitStep
                    else -> singleCycle && step >= cycleFrameCount
                }
                val displayStep = when {
                    rewinding -> (releaseStartIdx - rewindSteps).coerceAtLeast(0)
                    finishingLoop -> minOf(releaseStep, exitStep)
                    reachedEnd -> cycleFrameCount - 1
                    else -> step
                }
                val idx = resolveClipFrameIndex(clip, displayStep)

                val distance = if (idx >= lastPrefetchStart) {
                    idx - lastPrefetchStart
                } else {
                    (clip.frames.size - lastPrefetchStart) + idx
                }
                if (distance >= 4 || lastPrefetchStart < 0) {
                    lastPrefetchStart = idx
                    prefetchChannel.trySend(if (rewinding) (idx - 12).coerceAtLeast(0) else idx)
                }

                val desiredRef = clip.frames[idx]
                val resolved = assetProvider.getCachedBitmap(desiredRef)
                    ?: if (reachedEnd) assetProvider.decodeBitmapAsync(desiredRef) else null
                if (resolved != null) {
                    if (!presentedActionFrame) {
                        presentedActionFrame = true
                        target.actionId?.let { latestOnActionStarted?.invoke(it, target.actionRunId) }
                    }
                    urgentPendingRef = null
                    if (resolved !== player.currentBitmap || idx != lastPresentedIdx) {
                        player.currentBitmap = resolved
                        lastPresentedIdx = idx
                        dirty = true
                    }
                } else if (urgentPendingRef != desiredRef) {
                    urgentPendingRef = desiredRef
                    urgentChannel.trySend(desiredRef)
                }

                if (dirty) {
                    player.drawTick++
                }

                val clipFinished = reachedEnd && player.blendProgress >= 1f
                if (clipFinished) {
                    if (finishingLoop || rewinding) {
                        latestOnDragReleaseFinished?.invoke(target.actionRunId)
                        break
                    }
                    if (!completionSent) {
                        completionSent = true
                        target.actionId?.let { latestOnActionFinished?.invoke(it, target.actionRunId) }
                    }
                    // Keep the final pickup frame available if release races the completion callback.
                    if (!PetMotionController.isPickupAction(target.actionId)) break
                }
                if (!singleCycle && clip.frames.size <= 1 && player.blendProgress >= 1f) {
                    break
                }
            }
        } finally {
            prefetchChannel.close()
            urgentChannel.close()
            prefetchJob.cancel()
            urgentJob.cancel()
        }
    }

    Canvas(
        modifier = modifier.semantics { contentDescription = spriteDescription }
    ) {
        if (player.drawTick < 0) return@Canvas
        val current = player.currentBitmap ?: return@Canvas
        val destination = IntSize(size.width.roundToInt(), size.height.roundToInt())
        if (destination.width <= 0 || destination.height <= 0) return@Canvas

        val outgoing = player.outgoingBitmap
        val progress = player.blendProgress
        if (outgoing == null || progress >= 0.999f) {
            drawImage(current, dstSize = destination, filterQuality = FilterQuality.High)
        } else {
            drawIntoCanvas { canvas ->
                canvas.saveLayer(Rect(Offset.Zero, size), layerPaint)
                try {
                    drawImage(outgoing, dstSize = destination, alpha = 1f - progress, filterQuality = FilterQuality.High)
                    drawImage(current, dstSize = destination, alpha = progress, blendMode = BlendMode.Plus, filterQuality = FilterQuality.High)
                } finally {
                    canvas.restore()
                }
            }
        }
    }
}

/**
 * Rounded-square stationery bust avatar for header & postcard speech cards.
 */
@Composable
fun KikimoraAvatar(
    outfit: StageOutfit,
    remoteAvatarUrl: String?,
    mood: String = "neutral",
    blush: Boolean = false,
    size: Dp = 44.dp,
    cornerRadius: Dp = 14.dp,
    showMoodBadge: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = KikimoraColors.current
    val fallbackRes = if (outfit == StageOutfit.CASUAL) {
        R.drawable.kikimora_casual_avatar
    } else {
        R.drawable.kikimora_maid_avatar
    }
    val shape = RoundedCornerShape(cornerRadius)

    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
                .background(colors.creamSurface)
                .border(BorderStroke(1.dp, colors.cardBorder), shape)
        ) {
            if (!remoteAvatarUrl.isNullOrBlank()) {
                SubcomposeAsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(remoteAvatarUrl)
                        .crossfade(true)
                        .build(),
                    contentDescription = stringResource(R.string.cd_character_avatar),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    loading = {
                        Image(
                            painter = painterResource(id = fallbackRes),
                            contentDescription = stringResource(R.string.cd_character_avatar),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    },
                    error = {
                        Image(
                            painter = painterResource(id = fallbackRes),
                            contentDescription = stringResource(R.string.cd_character_avatar),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                )
            } else {
                Image(
                    painter = painterResource(id = fallbackRes),
                    contentDescription = stringResource(R.string.cd_character_avatar),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        if (showMoodBadge && (blush || (mood.isNotBlank() && mood.lowercase() != "neutral"))) {
            val lowerMood = mood.lowercase()
            val badgeIcon = when {
                blush || lowerMood.contains("blush") || lowerMood.contains("shy") || lowerMood.contains("love") ->
                    Icons.Rounded.Favorite
                lowerMood.contains("sleep") || lowerMood.contains("tired") ->
                    Icons.Rounded.NightlightRound
                else -> Icons.Rounded.AutoAwesome
            }
            Surface(
                shape = CircleShape,
                color = colors.postcardSurface,
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 3.dp, y = 3.dp)
                    .size(16.dp)
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    Icon(
                        imageVector = badgeIcon,
                        contentDescription = null,
                        tint = colors.sakuraAccent,
                        modifier = Modifier
                            .size(10.dp)
                            .padding(0.5.dp)
                    )
                }
            }
        }
    }
}
