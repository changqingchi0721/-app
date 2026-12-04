package com.example.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
    modifier: Modifier = Modifier
) {
    val colors = KikimoraColors.current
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
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to colors.paperBackground.copy(alpha = 0.18f),
                        0.28f to Color.Transparent,
                        0.56f to Color.Transparent,
                        1f to colors.paperBackground.copy(alpha = 0.42f)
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

/**
 * The stage as ONE fixed-ratio layer: the scene picture and the sprite (plus its shadow) share the
 * same box, so their relative scale and position never depend on how tall the visible card is.
 *
 * anchorTop = false: full screen, the whole layer shows and her feet rest on the floor.
 * anchorTop = true: the collapsed chat card crops the very same layer into a near shot with
 * 12-15% headroom above the ears and a cut below the knee, instead of shrinking her into the card.
 */
@Composable
fun StageViewport(
    scene: StageScene,
    controller: PetMotionController,
    assetProvider: PetAssetProvider,
    outfit: StageOutfit,
    petScale: Float,
    modifier: Modifier = Modifier,
    anchorTop: Boolean = false
) {
    BoxWithConstraints(modifier = modifier.clipToBounds()) {
        // Width drives the scale; the layer is simply taller (or wider) than the visible card.
        val layerWidth = maxOf(maxWidth, maxHeight / STAGE_HEIGHT_OVER_WIDTH)
        val layerHeight = layerWidth * STAGE_HEIGHT_OVER_WIDTH
        val headroom = maxHeight * STAGE_NEAR_SHOT_HEADROOM
        Box(
            modifier = Modifier
                .align(if (anchorTop) Alignment.TopCenter else Alignment.BottomCenter)
                // Near shot: drop the whole layer by the headroom so the ear tips clear the card
                // top instead of being sliced by the rounded corner.
                .then(if (anchorTop) Modifier.offset(y = headroom) else Modifier)
                // required* ignores the card's own bounds: the layer must be allowed to overflow
                // so the card can crop it into a near shot instead of squashing the whole body in.
                .requiredWidth(layerWidth)
                .requiredHeight(layerHeight)
        ) {
            StageSceneBackdrop(scene = scene, modifier = Modifier.matchParentSize())
            InteractivePetOverlay(
                controller = controller,
                assetProvider = assetProvider,
                outfit = outfit,
                petScale = petScale,
                centerByDefault = true,
                dragEnabled = false,
                heroHeightFraction = STAGE_HERO_FRACTION,
                bottomInsetFraction = STAGE_FOOT_INSET,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
