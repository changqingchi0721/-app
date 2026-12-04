package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.model.StageOutfit
import com.example.pet.PetActionClip
import com.example.pet.PetAssetProvider
import com.example.pet.PetFrameRef
import com.example.pet.PetLoopMode
import com.example.pet.PetMotionController
import com.example.ui.theme.KikimoraColors
import kotlinx.coroutines.delay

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
    rotationDeg: Float = 0f,
    squashX: Float = 1f,
    squashY: Float = 1f,
    showAmbientGlow: Boolean = true,
    enableBreathing: Boolean = true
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

    // Resolve optional frame clip from PetAssetProvider (falls back gracefully to static sprite)
    val actionClip: PetActionClip? = remember(outfit, activeActionId) {
        val targetAction = activeActionId ?: PetMotionController.ACTION_IDLE_BLINK
        assetProvider.resolveAction(outfit, targetAction)
    }

    var currentFrameIndex by remember(actionClip) { mutableIntStateOf(0) }
    LaunchedEffect(actionClip) {
        currentFrameIndex = 0
        val clip = actionClip ?: return@LaunchedEffect
        if (clip.frames.size <= 1) return@LaunchedEffect
        var direction = 1
        while (true) {
            delay(clip.frameDurationMs)
            when (clip.loopMode) {
                PetLoopMode.NONE -> {
                    if (currentFrameIndex < clip.frames.lastIndex) {
                        currentFrameIndex += 1
                    } else {
                        break
                    }
                }
                PetLoopMode.LOOP -> {
                    currentFrameIndex = (currentFrameIndex + 1) % clip.frames.size
                }
                PetLoopMode.PING_PONG -> {
                    val next = currentFrameIndex + direction
                    if (next >= clip.frames.lastIndex) {
                        currentFrameIndex = clip.frames.lastIndex
                        direction = -1
                    } else if (next <= 0) {
                        currentFrameIndex = 0
                        direction = 1
                    } else {
                        currentFrameIndex = next
                    }
                }
            }
        }
    }

    val maidSprite = remember(expressionId) { assetProvider.resolveSprite(StageOutfit.MAID, expressionId) }
    val casualSprite = remember(expressionId) { assetProvider.resolveSprite(StageOutfit.CASUAL, expressionId) }

    val activeOverrideFrame: PetFrameRef? = actionClip?.frames?.getOrNull(currentFrameIndex)

    Box(
        modifier = modifier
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
                    transformOrigin = TransformOrigin(canvasSpec.anchorX, canvasSpec.anchorY)
                    rotationZ = rotationDeg
                    scaleX = squashX
                    scaleY = squashY
                    translationY = breathingOffsetY * density
                },
            contentAlignment = Alignment.BottomCenter
        ) {
            if (maidAlpha > 0.005f) {
                val frame = if (outfit == StageOutfit.MAID && activeOverrideFrame != null) {
                    activeOverrideFrame
                } else {
                    maidSprite.frame
                }
                PetFrameImage(
                    frame = frame,
                    assetProvider = assetProvider,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(maidAlpha)
                )
            }
            if (casualAlpha > 0.005f) {
                val frame = if (outfit == StageOutfit.CASUAL && activeOverrideFrame != null) {
                    activeOverrideFrame
                } else {
                    casualSprite.frame
                }
                PetFrameImage(
                    frame = frame,
                    assetProvider = assetProvider,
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

@Composable
private fun PetFrameImage(
    frame: PetFrameRef,
    assetProvider: PetAssetProvider,
    modifier: Modifier = Modifier
) {
    val cached = remember(frame) { assetProvider.getDecodedBitmap(frame) }
    when {
        cached != null -> {
            Image(
                bitmap = cached,
                contentDescription = stringResource(R.string.cd_character_sprite),
                contentScale = ContentScale.FillBounds,
                modifier = modifier
            )
        }
        frame is PetFrameRef.DrawableResRef -> {
            Image(
                painter = painterResource(id = frame.resId),
                contentDescription = stringResource(R.string.cd_character_sprite),
                contentScale = ContentScale.FillBounds,
                modifier = modifier
            )
        }
        else -> {
            // Safe fallback to maid placeholder if an external asset bitmap failed to decode
            Image(
                painter = painterResource(id = R.drawable.kikimora_maid_full),
                contentDescription = stringResource(R.string.cd_character_sprite),
                contentScale = ContentScale.FillBounds,
                modifier = modifier
            )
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
