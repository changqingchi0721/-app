package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.model.StageMediaSource
import com.example.data.model.StageOutfit
import com.example.ui.theme.KikimoraColors

/**
 * Dual-outfit character showcase component (<KikimoraStage>).
 * Stacks the pixel-aligned maid and casual full-body transparent sprites with a silky
 * 500ms opacity cross-fade and subtle gentle breathing motion.
 * Accepts StageMediaSource so looping blink video playback can plug straight in later.
 */
@Composable
fun KikimoraStage(
    mediaSource: StageMediaSource,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    alignment: Alignment = Alignment.BottomCenter,
    showAmbientGlow: Boolean = true,
    enableBreathing: Boolean = true
) {
    val colors = KikimoraColors.current
    val outfit = mediaSource.outfit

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

    val breathingOffsetY = if (enableBreathing) {
        val infinite = rememberInfiniteTransition(label = "kikimora_breathing")
        val y by infinite.animateFloat(
            initialValue = 0f,
            targetValue = -3.5f,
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

    Box(
        modifier = modifier
            .then(
                if (showAmbientGlow) {
                    Modifier.drawBehind {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    colors.sakuraGlow,
                                    Color.Transparent
                                ),
                                center = Offset(size.width * 0.5f, size.height * 0.44f),
                                radius = size.minDimension * 0.62f
                            )
                        )
                    }
                } else {
                    Modifier
                }
            ),
        contentAlignment = alignment
    ) {
        // Both sprites share identical 2894x4093 pose/face framing -> seamless in-place outfit swap
        if (maidAlpha > 0.005f) {
            Image(
                painter = painterResource(id = R.drawable.kikimora_maid_full),
                contentDescription = stringResource(R.string.cd_character_sprite),
                contentScale = contentScale,
                alignment = alignment,
                modifier = Modifier
                    .fillMaxSize()
                    .offset(y = breathingOffsetY.dp)
                    .alpha(maidAlpha)
            )
        }
        if (casualAlpha > 0.005f) {
            Image(
                painter = painterResource(id = R.drawable.kikimora_casual_full),
                contentDescription = stringResource(R.string.cd_character_sprite),
                contentScale = contentScale,
                alignment = alignment,
                modifier = Modifier
                    .fillMaxSize()
                    .offset(y = breathingOffsetY.dp)
                    .alpha(casualAlpha)
            )
        }
    }
}

/**
 * Rounded-square stationery bust avatar for header & postcard speech cards.
 * Loads backend `/api/mobile/avatar/{mood}` when connected, falling back gracefully
 * to the local warm-paper bust crop matched to the active outfit + subtle mood micro-badge.
 */
@Composable
fun KikimoraAvatar(
    outfit: StageOutfit,
    remoteAvatarUrl: String?,
    mood: String = "neutral",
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

        if (showMoodBadge && mood.isNotBlank() && mood.lowercase() != "neutral") {
            val lowerMood = mood.lowercase()
            val badgeIcon = when {
                lowerMood.contains("blush") || lowerMood.contains("shy") || lowerMood.contains("love") ->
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
