package com.example.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.model.StageOutfit
import com.example.data.model.StageScene
import com.example.pet.PetAssetProvider
import com.example.pet.PetMotionController
import com.example.ui.theme.KikimoraColors

/** Drawable that carries each scene's backdrop. */
fun stageSceneBackdropRes(scene: StageScene): Int = when (scene) {
    StageScene.BEDROOM -> R.drawable.qiqi_scene_bedroom
    StageScene.BATHROOM -> R.drawable.qiqi_scene_bathroom
    StageScene.KITCHEN -> R.drawable.qiqi_scene_kitchen
    StageScene.ENTRYWAY -> R.drawable.qiqi_scene_entryway
    StageScene.PARK -> R.drawable.qiqi_scene_park
}

/**
 * Scene backdrop for the stage card: the chosen illustration fills the card and the sprite is
 * drawn on top of it by the stage itself.
 *
 * The pictures already carry the approved colour grade (see prep_scene_assets.py), so only the
 * two paper washes are added here: a light one at the top for the corner pills, and a stronger
 * one at the bottom that melts the floor into the input dock.
 */
@Composable
fun StageSceneBackdrop(
    scene: StageScene,
    modifier: Modifier = Modifier,
    bedroomLightsOff: Boolean = false
) {
    val colors = KikimoraColors.current
    val darkness by animateFloatAsState(
        targetValue = if (scene == StageScene.BEDROOM && bedroomLightsOff) 1f else 0f,
        animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
        label = "bedroom_lights_darkness"
    )
    val paperWashScale = 1f - 0.85f * darkness
    Box(modifier = modifier.background(colors.postcardSurface)) {
        Crossfade(
            targetState = scene,
            modifier = Modifier.matchParentSize(),
            animationSpec = tween(360),
            label = "stage_scene_backdrop"
        ) { current ->
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(stageSceneBackdropRes(current))
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        if (darkness > 0.005f) {
            Canvas(modifier = Modifier.matchParentSize()) {
                // Cool moonlit room-darkening scrim
                drawRect(color = Color(0xFF0A0F24).copy(alpha = 0.68f * darkness))
                // Soft silver-blue moonlight streaming from the upper-right arched window
                val windowCenter = Offset(size.width * 0.90f, size.height * 0.16f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFA7C4F2).copy(alpha = 0.24f * darkness),
                            Color(0xFF5673A8).copy(alpha = 0.08f * darkness),
                            Color.Transparent
                        ),
                        center = windowCenter,
                        radius = size.maxDimension * 0.62f
                    ),
                    radius = size.maxDimension * 0.62f,
                    center = windowCenter
                )
                // Cozy deep vignette at the bottom & corners
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color(0xFF040712).copy(alpha = 0.24f * darkness),
                        0.45f to Color.Transparent,
                        1f to Color(0xFF040712).copy(alpha = 0.42f * darkness)
                    )
                )
            }
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to colors.paperBackground.copy(alpha = 0.18f * paperWashScale),
                        0.28f to Color.Transparent,
                        0.56f to Color.Transparent,
                        1f to colors.paperBackground.copy(alpha = 0.42f * paperWashScale)
                    )
                )
        )
    }
}

/** Stage geometry: one fixed-ratio composition, cropped differently by the two cards. */
private const val STAGE_HEIGHT_OVER_WIDTH = 1.69f  // stage layer height / width
private const val STAGE_HERO_FRACTION = 0.91f      // sprite height as a share of the stage height
private const val STAGE_FOOT_INSET = 0.02f         // floor left below her feet (rug / mat)
private const val STAGE_NEAR_SHOT_HEADROOM = 0.28f // measured: ~12% visible air above the ears

/** A fixed-ratio composition cropped to a near shot in the split chat card. */
@Composable
fun StageViewport(
    scene: StageScene,
    controller: PetMotionController,
    assetProvider: PetAssetProvider,
    outfit: StageOutfit,
    petScale: Float,
    modifier: Modifier = Modifier,
    minimumHeadroom: Dp = 0.dp,
    showFullBody: Boolean = false,
    bedroomLightsOff: Boolean = false
) {
    val spriteNightAlpha by animateFloatAsState(
        targetValue = if (scene == StageScene.BEDROOM && bedroomLightsOff) 0.34f else 0f,
        animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
        label = "bedroom_sprite_night_tint"
    )
    BoxWithConstraints(modifier = modifier.clipToBounds()) {
        if (maxWidth <= 0.dp || maxHeight <= 0.dp) return@BoxWithConstraints
        val layerWidth = if (showFullBody) maxWidth else maxOf(maxWidth, maxHeight / STAGE_HEIGHT_OVER_WIDTH)
        val layerHeight = if (showFullBody) maxHeight else layerWidth * STAGE_HEIGHT_OVER_WIDTH
        val headroom = maxOf(maxHeight * STAGE_NEAR_SHOT_HEADROOM, minimumHeadroom)
        val rawOffset = if (showFullBody) 0.dp else headroom - layerHeight * 0.10f
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = rawOffset.coerceAtMost(0.dp))
                .wrapContentSize(align = Alignment.TopCenter, unbounded = true)
                .size(layerWidth, layerHeight)
        ) {
            StageSceneBackdrop(
                scene = scene,
                bedroomLightsOff = bedroomLightsOff,
                modifier = Modifier.matchParentSize()
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = rawOffset)
                .wrapContentSize(align = Alignment.TopCenter, unbounded = true)
                .size(layerWidth, layerHeight)
        ) {
            InteractivePetOverlay(
                controller = controller,
                assetProvider = assetProvider,
                outfit = outfit,
                petScale = petScale,
                centerByDefault = true,
                dragEnabled = false,
                heroHeightFraction = if (showFullBody) (0.94f * petScale).coerceIn(0.65f, 0.94f) else STAGE_HERO_FRACTION,
                bottomInsetFraction = if (showFullBody) 0.015f else STAGE_FOOT_INSET,
                modifier = Modifier.fillMaxSize().then(
                    if (showFullBody) {
                        Modifier.padding(
                            start = 8.dp, end = 8.dp,
                            top = (minimumHeadroom + 6.dp).coerceAtMost(layerHeight * 0.6f),
                            bottom = minOf(30.dp, layerHeight * 0.12f)
                        )
                    } else Modifier
                )
            )
        }
        if (spriteNightAlpha > 0.005f) {
            // Subtle non-touch-blocking ambient night veil so the sprite blends naturally into the dark room.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color(0xFF080D20).copy(alpha = spriteNightAlpha))
            )
        }
    }
}
