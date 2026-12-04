package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.model.StageScene
import com.example.ui.theme.KikimoraColors

/**
 * Manual scene switcher. Tapping the top-bar scene pill opens it; picking a row switches the
 * stage backdrop immediately and remembers the choice.
 */
@Composable
fun StageScenePickerDialog(
    current: StageScene,
    onSelect: (StageScene) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = KikimoraColors.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = colors.paperBackground,
            border = BorderStroke(1.dp, colors.cardBorder),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "选择场景",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.warmBrownTitle
                )
                Text(
                    text = "目前只支持手动切换",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.narrationText
                )
                StageScene.values().forEach { scene ->
                    val selected = scene == current
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (selected) colors.userBubble else colors.postcardSurface,
                        border = BorderStroke(
                            if (selected) 1.5.dp else 1.dp,
                            if (selected) colors.sakuraAccent else colors.cardBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onSelect(scene) }
                            .testTag("scene_option_" + scene.id)
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            AsyncImage(
                                model = ImageRequest.Builder(LocalContext.current)
                                    .data(stageSceneBackdropRes(scene))
                                    .build(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 46.dp, height = 68.dp)
                                    .clip(RoundedCornerShape(10.dp))
                            )
                            Text(
                                text = scene.label,
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.inkText,
                                modifier = Modifier.weight(1f)
                            )
                            if (selected) {
                                Surface(
                                    shape = RoundedCornerShape(99.dp),
                                    color = colors.sakuraAccent
                                ) {
                                    Text(
                                        text = "当前",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.postcardSurface,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(text = "关闭", color = colors.warmBrownTitle)
                }
            }
        }
    }
}
