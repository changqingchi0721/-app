package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.StageOutfit
import com.example.pet.PawFeedbackState
import com.example.pet.PetAssetProvider
import com.example.pet.PetMotionController
import com.example.pet.PetMotionPhase
import com.example.ui.theme.KikimoraColors
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Interactive desktop-pet sprite layer floating inside the chat viewport (above the input dock).
 * Only the pet's positioned bounding box intercepts touch gestures — everything outside passes
 * straight through to the chat LazyColumn so scrolling never fights with the pet.
 */
@Composable
fun InteractivePetOverlay(
    controller: PetMotionController,
    assetProvider: PetAssetProvider,
    outfit: StageOutfit,
    petScale: Float,
    centerByDefault: Boolean,
    modifier: Modifier = Modifier,
    dragEnabled: Boolean = true,
    maxHeroHeightRatio: Float = 0.90f,
    // Stage-locked geometry: when set, the sprite is a fixed fraction of the layer height and its
    // feet sit a fixed fraction above the layer bottom, so the picture and the sprite always scale
    // together no matter how the card is resized or cropped.
    heroHeightFraction: Float? = null,
    bottomInsetFraction: Float = 0f
) {
    val motionState = controller.state.collectAsStateWithLifecycle()
    val petState by remember(motionState) {
        derivedStateOf {
            motionState.value.copy(offsetX = 0f, offsetY = 0f, velocityX = 0f, velocityY = 0f)
        }
    }
    val colors = KikimoraColors.current
    val density = LocalDensity.current
    val replyOutfit = remember(petState.actionRunId) { outfit }
    val displayOutfit = if (petState.motionPhase == PetMotionPhase.REPLY_ACTION) replyOutfit else outfit
    val currentOutfit by rememberUpdatedState(displayOutfit)
    var spriteCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val canvasSpec = remember(displayOutfit) { assetProvider.getCanvasSpec(displayOutfit) }
    var casualIdle by remember(outfit) { mutableStateOf("casual_calm_idle") }
    LaunchedEffect(outfit, petState.motionPhase) {
        if (outfit == StageOutfit.CASUAL && petState.motionPhase == PetMotionPhase.IDLE) {
            while (true) {
                delay(kotlin.random.Random.nextLong(18_000L, 32_001L))
                casualIdle = assetProvider.chooseIdle(outfit, casualIdle) ?: "casual_calm_idle"
            }
        }
    }

    LaunchedEffect(petState.activeActionId, petState.actionRunId, petState.motionPhase, displayOutfit) {
        val id = petState.activeActionId
        if (id != null && assetProvider.resolveAction(displayOutfit, id) != null) return@LaunchedEffect
        when (petState.motionPhase) {
            PetMotionPhase.PICKED_UP -> controller.finishPickup(petState.actionRunId)
            PetMotionPhase.FINISHING_DRAG_LOOP, PetMotionPhase.REWINDING_PICKUP ->
                controller.finishDragRelease(displayOutfit, petState.actionRunId)
            else -> Unit
        }
    }

    LaunchedEffect(petState.upcomingReplyActionId, outfit) {
        val nextId = petState.upcomingReplyActionId ?: return@LaunchedEffect
        val nextClip = assetProvider.resolveAction(outfit, nextId) ?: return@LaunchedEffect
        assetProvider.preloadFrames(nextClip.frames, 0, 10)
    }

    val blushHasStarted = petState.activeActionId == null || petState.presentedActionRunId == petState.actionRunId
    LaunchedEffect(petState.motionPhase, petState.actionRunId, blushHasStarted) {
        if (petState.motionPhase == PetMotionPhase.BLUSH_IDLE) {
            // The guard also allows the state to expire if a frame cannot be displayed.
            delay(petState.blushIdleMs + if (blushHasStarted) 0L else 1000L)
            controller.finishBlushIdle(currentOutfit)
        }
    }

    LaunchedEffect(displayOutfit, petState.motionPhase, petState.actionRunId) {
        when (petState.motionPhase) {
            PetMotionPhase.THROWN_FLIGHT -> {
                var lastNanos = withFrameNanos { it }
                while (true) {
                    val now = withFrameNanos { it }
                    val dt = (now - lastNanos) / 1_000_000_000f
                    lastNanos = now
                    val stillFlying = controller.stepPhysics(dt)
                    if (!stillFlying) break
                }
            }
            PetMotionPhase.LANDING, PetMotionPhase.PART_REACTION, PetMotionPhase.REPLY_ACTION,
            PetMotionPhase.BLUSH_TRANSITION -> {
                val phase = petState.motionPhase
                val fallbackMs = when (phase) {
                    PetMotionPhase.LANDING -> 240L
                    PetMotionPhase.PART_REACTION -> 900L
                    else -> 1250L
                }
                val clip = petState.activeActionId?.let { assetProvider.resolveAction(currentOutfit, it) }
                if (clip != null && (phase == PetMotionPhase.REPLY_ACTION || phase == PetMotionPhase.LANDING)) return@LaunchedEffect
                val runId = petState.actionRunId
                delay(if (clip == null) fallbackMs else clip.durationMs + 250L)
                if (phase == PetMotionPhase.LANDING) {
                    controller.finishLanding(currentOutfit, runId)
                } else {
                    controller.finishReactionOrAction(currentOutfit, runId)
                }
            }
            else -> Unit
        }
    }

    // Auto-clear reaction whisper bubble cleanly
    LaunchedEffect(petState.reactionWhisper, petState.reactionWhisperMs) {
        if (!petState.reactionWhisper.isNullOrBlank()) {
            delay(petState.reactionWhisperMs)
            controller.clearReactionWhisper()
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize().clipToBounds()) {
        val viewportW = constraints.maxWidth.toFloat()
        val viewportH = constraints.maxHeight.toFloat()

        val petHeightDp: Dp
        val petWidthDp: Dp
        val clampedScale = petScale.coerceIn(0.65f, 1.35f)
        if (dragEnabled) {
            val baseHeightDp = if (centerByDefault) 280.dp else 210.dp
            petHeightDp = (baseHeightDp * clampedScale).coerceAtLeast(136.dp).coerceAtMost(maxHeight * 0.78f)
            petWidthDp = (petHeightDp * canvasSpec.aspectRatio).coerceAtMost(maxWidth * 0.85f)
        } else if (heroHeightFraction != null) {
            // Locked stage layer: the sprite keeps a constant fraction of the stage height, so the
            // split card crops a near shot out of the very same composition full screen shows.
            val lockedHeight = maxHeight * heroHeightFraction
            val lockedWidth = (lockedHeight * canvasSpec.aspectRatio).coerceAtMost(maxWidth * 0.98f)
            petWidthDp = lockedWidth
            petHeightDp = (lockedWidth / canvasSpec.aspectRatio).coerceAtMost(lockedHeight)
        } else {
            // Only fall back to the oversized hero when the soft keyboard really shrank the
            // viewport. Without the keyboard the sprite always scales to fit, so a short stage
            // (split screen, small window) shows the whole body instead of cropping the head.
            val imeVisible = WindowInsets.ime.getBottom(density) > 0
            val isCompactStage = maxHeight < 480.dp && imeVisible
            val heroScale = (0.76f + 0.24f * clampedScale).coerceIn(0.84f, 1.04f)
            val minHeroHeight = if (isCompactStage) 356.dp else 220.dp
            val maxAllowedHeight = if (isCompactStage) {
                maxOf(maxHeight * 0.98f, 356.dp)
            } else {
                maxHeight * 0.96f
            }
            val desiredHeight = (maxHeight * maxHeroHeightRatio * heroScale)
                .coerceAtLeast(minHeroHeight)
                .coerceAtMost(maxAllowedHeight)
            val fittedWidth = (desiredHeight * canvasSpec.aspectRatio).coerceAtMost(maxWidth * 0.98f)
            petWidthDp = fittedWidth
            petHeightDp = (fittedWidth / canvasSpec.aspectRatio).coerceAtMost(maxAllowedHeight)
        }

        val petWidthPx = with(density) { petWidthDp.toPx() }
        val petHeightPx = with(density) { petHeightDp.toPx() }
        val anchorTopWhenOverflow = !dragEnabled && heroHeightFraction == null && petHeightDp > maxHeight

        LaunchedEffect(viewportW, viewportH, petWidthPx, petHeightPx, centerByDefault, dragEnabled) {
            controller.updateBounds(
                viewportWidthPx = viewportW,
                viewportHeightPx = viewportH,
                petWidthPx = petWidthPx,
                petHeightPx = petHeightPx,
                centerHorizontallyByDefault = centerByDefault || !dragEnabled,
                density = density.density
            )
        }

        // Only this positioned sprite Box has pointerInput — outside area scrolls chat smoothly!
        val anchorModifier = if (dragEnabled) {
            Modifier
                .offset {
                    val position = motionState.value
                    IntOffset(
                        x = position.offsetX.roundToInt(),
                        y = position.offsetY.roundToInt()
                    )
                }
                .size(width = petWidthDp, height = petHeightDp)
        } else if (anchorTopWhenOverflow) {
            // Overflowing hero: measure the sprite at its full size with unbounded constraints and
            // pin it to the top, so the extra height only extends downwards (legs get clipped by
            // the parent) instead of being centred, which used to push the head out of the frame.
            Modifier
                .align(Alignment.TopCenter)
                .offset(y = 8.dp)
                .wrapContentSize(align = Alignment.TopCenter, unbounded = true)
                .size(width = petWidthDp, height = petHeightDp)
        } else if (heroHeightFraction != null) {
            Modifier
                .align(Alignment.BottomCenter)
                .offset(y = -(maxHeight * bottomInsetFraction))
                .size(width = petWidthDp, height = petHeightDp)
        } else {
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 4.dp)
                .size(width = petWidthDp, height = petHeightDp)
        }

        Box(
            modifier = anchorModifier
                .onGloballyPositioned { spriteCoordinates = it }
                .testTag("interactive_pet_sprite")
                .pointerInput(controller, dragEnabled) {
                    val touchSlop = viewConfiguration.touchSlop
                    val dragSlop = 6.dp.toPx()
                    val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
                    var lastTapTimeMs = 0L
                    var lastTapPos = Offset.Zero

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val coordinates = spriteCoordinates ?: return@awaitEachGesture
                        if (!coordinates.isAttached) return@awaitEachGesture
                        val downPos = coordinates.localToRoot(down.position)
                        val origin = controller.state.value.let { Offset(it.offsetX, it.offsetY) }
                        val samples = ArrayDeque<Pair<Long, Offset>>()
                        samples.addLast(down.uptimeMillis to downPos)
                        var dragging = false

                        // Catch mid-air ONLY when drag mode is active
                        val caughtInFlight = dragEnabled &&
                            controller.state.value.motionPhase == PetMotionPhase.THROWN_FLIGHT
                        if (caughtInFlight) {
                            down.consume()
                            dragging = true
                            controller.onGrabStart(currentOutfit)
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break

                            if (!change.pressed) {
                                if (dragging) {
                                    change.consume()
                                    val recent = samples.filter { change.uptimeMillis - it.first <= 140 }
                                    val first = recent.firstOrNull()
                                    val last = recent.lastOrNull()
                                    val elapsed = if (first != null && last != null) last.first - first.first else 0L
                                    val velocity = if (first != null && last != null && elapsed >= 12L) {
                                        (last.second - first.second) * (1000f / elapsed)
                                    } else {
                                        Offset.Zero
                                    }
                                    controller.onDragRelease(velocity.x, velocity.y, currentOutfit)
                                } else {
                                    // Tap within touchSlop: distinguish single tap vs double tap
                                    val now = change.uptimeMillis
                                    val distFromPrev = hypot(
                                        change.position.x - lastTapPos.x,
                                        change.position.y - lastTapPos.y
                                    )
                                    val isDoubleTap = (now - lastTapTimeMs) <= doubleTapTimeout &&
                                        distFromPrev <= (touchSlop * 4f)

                                    if (isDoubleTap) {
                                        lastTapTimeMs = 0L
                                        controller.onDoubleTap(
                                            localX = change.position.x,
                                            localY = change.position.y,
                                            outfit = currentOutfit
                                        )
                                    } else {
                                        lastTapTimeMs = now
                                        lastTapPos = change.position
                                        controller.onSingleTap(
                                            localX = change.position.x,
                                            localY = change.position.y
                                        )
                                    }
                                    change.consume()
                                }
                                break
                            }

                            val frameCoordinates = spriteCoordinates ?: break
                            if (!frameCoordinates.isAttached) break
                            val pointer = frameCoordinates.localToRoot(change.position)
                            if (pointer != samples.last().second) {
                                val delta = pointer - downPos
                                if (!dragEnabled) {
                                    // Large-stage mode: cancel tap recognition cleanly on scroll/drag without trapping pointer
                                    if (hypot(delta.x, delta.y) > touchSlop) {
                                        break
                                    }
                                    continue
                                }
                                if (!dragging && abs(delta.x) + abs(delta.y) > dragSlop) {
                                    dragging = true
                                    lastTapTimeMs = 0L
                                    controller.onGrabStart(currentOutfit)
                                }
                                if (dragging) {
                                    change.consume()
                                    controller.onDragTo(origin.x + delta.x, origin.y + delta.y, currentOutfit)
                                }
                                samples.addLast(change.uptimeMillis to pointer)
                                while (samples.size > 2 && change.uptimeMillis - samples.first().first > 140) {
                                    samples.removeFirst()
                                }
                            }
                        }
                    }
                }
        ) {
            KikimoraStage(
                outfit = displayOutfit,
                assetProvider = assetProvider,
                expressionId = petState.expressionId,
                blushActive = petState.blushActive,
                activeActionId = petState.activeActionId ?: casualIdle.takeIf {
                    outfit == StageOutfit.CASUAL && !petState.blushActive
                },
                actionRunId = petState.actionRunId,
                isReplyAction = petState.motionPhase == PetMotionPhase.REPLY_ACTION,
                showAmbientGlow = centerByDefault || !dragEnabled,
                enableBreathing = petState.motionPhase == PetMotionPhase.IDLE,
                motionPhase = petState.motionPhase,
                onActionStarted = controller::onActionFramePresented,
                onDragReleaseFinished = { runId -> controller.finishDragRelease(currentOutfit, runId) },
                onActionFinished = { finishedId, finishedRunId ->
                    val cur = controller.state.value
                    if (cur.actionRunId != finishedRunId || cur.activeActionId != finishedId) return@KikimoraStage
                    when {
                        cur.motionPhase == PetMotionPhase.PICKED_UP && PetMotionController.isPickupAction(finishedId) ->
                            controller.finishPickup(finishedRunId)
                        cur.motionPhase == PetMotionPhase.LANDING -> controller.finishLanding(currentOutfit, finishedRunId)
                        cur.motionPhase == PetMotionPhase.PART_REACTION ||
                            cur.motionPhase == PetMotionPhase.REPLY_ACTION ||
                            cur.motionPhase == PetMotionPhase.BLUSH_TRANSITION -> controller.finishReactionOrAction(currentOutfit, finishedRunId)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            // Single-tap paw print ripple feedback
            petState.pawFeedback?.let { paw ->
                PawPrintRipple(
                    paw = paw,
                    color = colors.sakuraAccent,
                    onFinished = { controller.clearPawFeedback(paw.id) }
                )
            }
        }

        var whisperSize by remember { mutableStateOf(IntSize.Zero) }
        val fallbackWhisperW = with(density) { 112.dp.roundToPx() }
        val fallbackWhisperH = with(density) { 28.dp.roundToPx() }
        val marginPx = with(density) { 8.dp.toPx() }
        val gapPx = with(density) { 6.dp.toPx() }
        val minTopPx = with(density) { 2.dp.toPx() }
        val topAnchorOffsetPx = with(density) { 8.dp.toPx() }
        val bottomAnchorPadPx = with(density) { 4.dp.toPx() }
        val earTopRatio = 72f / 1536f

        AnimatedVisibility(
            visible = !petState.reactionWhisper.isNullOrBlank(),
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(240)),
            modifier = Modifier.offset {
                val (spriteLeftPx, spriteTopPx) = if (dragEnabled) {
                    val pos = motionState.value
                    pos.offsetX to pos.offsetY
                } else {
                    val left = (viewportW - petWidthPx) / 2f
                    val top = if (anchorTopWhenOverflow) {
                        topAnchorOffsetPx
                    } else {
                        (viewportH - petHeightPx - bottomAnchorPadPx).coerceAtLeast(0f)
                    }
                    left to top
                }
                val pillW = if (whisperSize.width > 0) whisperSize.width else fallbackWhisperW
                val pillH = if (whisperSize.height > 0) whisperSize.height else fallbackWhisperH
                val earTopPx = spriteTopPx + petHeightPx * earTopRatio
                val maxPillX = (viewportW - pillW - marginPx).coerceAtLeast(marginPx)
                val pillX = (spriteLeftPx + petWidthPx / 2f - pillW / 2f).coerceIn(marginPx, maxPillX)
                val pillY = (earTopPx - pillH - gapPx).coerceAtLeast(minTopPx)
                IntOffset(pillX.roundToInt(), pillY.roundToInt())
            }
        ) {
            Surface(
                shape = RoundedCornerShape(99.dp),
                color = colors.postcardSurface.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier
                    .onSizeChanged { whisperSize = it }
                    .testTag("pet_motion_status_badge")
            ) {
                Text(
                    text = petState.reactionWhisper.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.warmBrownTitle,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun PawPrintRipple(
    paw: PawFeedbackState,
    color: Color,
    onFinished: () -> Unit
) {
    val progress = remember(paw.id) { Animatable(0f) }

    LaunchedEffect(paw.id) {
        progress.animateTo(1f, animationSpec = tween(durationMillis = 520))
        onFinished()
    }

    val p = progress.value
    val alpha = (1f - p).coerceIn(0f, 1f)
    val scale = 0.72f + p * 0.48f

    Canvas(
        modifier = Modifier
            .offset {
                IntOffset(
                    x = (paw.localX - 24.dp.toPx()).roundToInt(),
                    y = (paw.localY - 24.dp.toPx() - p * 14.dp.toPx()).roundToInt()
                )
            }
            .size(48.dp)
            .testTag("pet_paw_feedback")
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val padColor = color.copy(alpha = alpha * 0.85f)

        // Main paw pad
        drawCircle(
            color = padColor,
            radius = 7.5.dp.toPx() * scale,
            center = Offset(cx, cy + 4.dp.toPx() * scale)
        )
        // Four cute cat toe beans
        val toeRadius = 3.2.dp.toPx() * scale
        drawCircle(padColor, toeRadius, Offset(cx - 9.dp.toPx() * scale, cy - 3.dp.toPx() * scale))
        drawCircle(padColor, toeRadius, Offset(cx - 3.5.dp.toPx() * scale, cy - 8.5.dp.toPx() * scale))
        drawCircle(padColor, toeRadius, Offset(cx + 3.5.dp.toPx() * scale, cy - 8.5.dp.toPx() * scale))
        drawCircle(padColor, toeRadius, Offset(cx + 9.dp.toPx() * scale, cy - 3.dp.toPx() * scale))
    }
}
