package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.StageOutfit
import com.example.pet.PawFeedbackState
import com.example.pet.PetAssetProvider
import com.example.pet.PetMotionController
import com.example.pet.PetMotionPhase
import com.example.ui.theme.KikimoraColors
import kotlinx.coroutines.delay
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
    modifier: Modifier = Modifier
) {
    val petState by controller.state.collectAsStateWithLifecycle()
    val colors = KikimoraColors.current
    val density = LocalDensity.current
    val currentOutfit by rememberUpdatedState(outfit)

    val canvasSpec = remember(outfit) { assetProvider.getCanvasSpec(outfit) }

    // Physics step loop during airborne inertial flight
    LaunchedEffect(petState.motionPhase) {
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
            PetMotionPhase.LANDING -> {
                delay(240L)
                controller.finishLanding()
            }
            PetMotionPhase.PART_REACTION -> {
                delay(900L)
                controller.finishReactionOrAction()
            }
            PetMotionPhase.REPLY_ACTION -> {
                delay(950L)
                controller.finishReactionOrAction()
            }
            else -> Unit
        }
    }

    // Auto-clear reaction whisper bubble cleanly
    LaunchedEffect(petState.reactionWhisper) {
        if (!petState.reactionWhisper.isNullOrBlank()) {
            delay(2200L)
            controller.clearReactionWhisper()
        }
    }

    val animatedRotation by animateFloatAsState(
        targetValue = petState.rotationDeg,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.65f),
        label = "pet_rotation"
    )
    val animatedSquashX by animateFloatAsState(
        targetValue = petState.squashX,
        animationSpec = spring(stiffness = Spring.StiffnessMedium, dampingRatio = 0.55f),
        label = "pet_squash_x"
    )
    val animatedSquashY by animateFloatAsState(
        targetValue = petState.squashY,
        animationSpec = spring(stiffness = Spring.StiffnessMedium, dampingRatio = 0.55f),
        label = "pet_squash_y"
    )

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val viewportW = constraints.maxWidth.toFloat()
        val viewportH = constraints.maxHeight.toFloat()

        val baseHeightDp = if (centerByDefault) 280.dp else 210.dp
        val clampedScale = petScale.coerceIn(0.65f, 1.35f)
        val petHeightDp = (baseHeightDp * clampedScale).coerceIn(136.dp, maxHeight * 0.78f)
        val petWidthDp = (petHeightDp * canvasSpec.aspectRatio).coerceAtMost(maxWidth * 0.85f)

        val petWidthPx = with(density) { petWidthDp.toPx() }
        val petHeightPx = with(density) { petHeightDp.toPx() }

        LaunchedEffect(viewportW, viewportH, petWidthPx, petHeightPx, centerByDefault) {
            controller.updateBounds(
                viewportWidthPx = viewportW,
                viewportHeightPx = viewportH,
                petWidthPx = petWidthPx,
                petHeightPx = petHeightPx,
                centerHorizontallyByDefault = centerByDefault
            )
        }

        // Only this positioned sprite Box has pointerInput — outside area scrolls chat smoothly!
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = petState.offsetX.roundToInt(),
                        y = petState.offsetY.roundToInt()
                    )
                }
                .size(width = petWidthDp, height = petHeightDp)
                .testTag("interactive_pet_sprite")
                .pointerInput(controller) {
                    val touchSlop = viewConfiguration.touchSlop
                    val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
                    var lastTapTimeMs = 0L
                    var lastTapPos = Offset.Zero

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downPos = down.position
                        var totalMoved = 0f
                        var dragging = false
                        val velocityTracker = VelocityTracker()
                        velocityTracker.addPosition(down.uptimeMillis, down.position)

                        // If pet is mid-flight, touching immediately catches her in mid-air!
                        val caughtInFlight = controller.state.value.motionPhase == PetMotionPhase.THROWN_FLIGHT
                        if (caughtInFlight) {
                            down.consume()
                            dragging = true
                            controller.onGrabStart()
                        }

                        var pointerId = down.id
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId }
                                ?: event.changes.firstOrNull()
                                ?: break
                            pointerId = change.id

                            if (!change.pressed) {
                                if (dragging) {
                                    change.consume()
                                    val vel = velocityTracker.calculateVelocity()
                                    controller.onDragRelease(vel.x, vel.y)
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

                            val delta = change.positionChange()
                            if (delta != Offset.Zero) {
                                totalMoved += hypot(delta.x, delta.y)
                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                if (!dragging && totalMoved > touchSlop) {
                                    dragging = true
                                    controller.onGrabStart()
                                }
                                if (dragging) {
                                    change.consume()
                                    controller.onDragDelta(delta.x, delta.y)
                                }
                            }
                        }
                    }
                }
        ) {
            KikimoraStage(
                outfit = outfit,
                assetProvider = assetProvider,
                expressionId = petState.expressionId,
                blushActive = petState.blushActive,
                activeActionId = petState.activeActionId,
                rotationDeg = animatedRotation,
                squashX = animatedSquashX,
                squashY = animatedSquashY,
                showAmbientGlow = centerByDefault,
                enableBreathing = petState.motionPhase == PetMotionPhase.IDLE,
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

            // Live subtle phase pill while actively interacting or reacting (validates state machine on placeholders)
            AnimatedVisibility(
                visible = petState.motionPhase != PetMotionPhase.IDLE || !petState.reactionWhisper.isNullOrBlank(),
                enter = fadeIn(tween(140)),
                exit = fadeOut(tween(240)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (-8).dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = colors.postcardSurface.copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Text(
                        text = petState.reactionWhisper
                            ?: buildString {
                                append(petState.motionPhase.badgeLabel)
                                petState.activeActionId?.let { act ->
                                    append(" · ")
                                    append(act)
                                }
                            },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.warmBrownTitle,
                        modifier = Modifier
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                            .testTag("pet_motion_status_badge")
                    )
                }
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
