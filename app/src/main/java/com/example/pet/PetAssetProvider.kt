package com.example.pet

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.R
import com.example.data.model.StageOutfit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Central abstraction for local desktop-pet assets.
 * UI & motion state machine query sprites, action animations, unified canvas specs,
 * and normalized body hit zones exclusively through this interface.
 */
interface PetAssetProvider {
    fun resolveExpressionId(mood: String, blush: Boolean): String
    fun resolveSprite(outfit: StageOutfit, expressionId: String): PetVisualSprite
    fun resolveAction(outfit: StageOutfit, actionId: String): PetActionClip?
    fun getHitZones(outfit: StageOutfit): List<PetHitZone>
    fun hitTest(outfit: StageOutfit, normalizedX: Float, normalizedY: Float): PetHitZone?
    fun getCanvasSpec(outfit: StageOutfit): PetCanvasSpec
    fun getDecodedBitmap(frame: PetFrameRef): ImageBitmap?
    suspend fun preloadCommonAssets()
    fun hasExternalManifest(): Boolean
}

class AssetManagerPetAssetProvider(
    private val context: Context,
    explicitManifest: PetAssetManifest? = null
) : PetAssetProvider {

    private val manifest: PetAssetManifest? = explicitManifest ?: loadOptionalManifest(context)
    private val bitmapCache = ConcurrentHashMap<PetFrameRef, ImageBitmap>()

    private val defaultCanvas = PetCanvasSpec(width = 2894, height = 4093, anchorX = 0.5f, anchorY = 1.0f)

    // Calibrated normalized hit zones for the built-in 2894x4093 maid & casual full-body sprites.
    // Ears precede head so double-tapping cat ears reliably hits EARS first.
    private val maidDefaultHitZones = listOf(
        PetHitZone(PetBodyPart.EARS, x = 0.34f, y = 0.035f, width = 0.29f, height = 0.088f),
        PetHitZone(PetBodyPart.HEAD, x = 0.35f, y = 0.095f, width = 0.27f, height = 0.095f),
        PetHitZone(PetBodyPart.CHEEK, x = 0.40f, y = 0.175f, width = 0.17f, height = 0.060f),
        PetHitZone(PetBodyPart.CHEST, x = 0.36f, y = 0.240f, width = 0.25f, height = 0.125f),
        PetHitZone(PetBodyPart.BELLY, x = 0.34f, y = 0.365f, width = 0.29f, height = 0.130f),
        PetHitZone(PetBodyPart.TAIL, x = 0.56f, y = 0.535f, width = 0.37f, height = 0.190f)
    )

    private val casualDefaultHitZones = listOf(
        PetHitZone(PetBodyPart.EARS, x = 0.34f, y = 0.035f, width = 0.29f, height = 0.088f),
        PetHitZone(PetBodyPart.HEAD, x = 0.35f, y = 0.095f, width = 0.27f, height = 0.095f),
        PetHitZone(PetBodyPart.CHEEK, x = 0.40f, y = 0.175f, width = 0.17f, height = 0.060f),
        PetHitZone(PetBodyPart.CHEST, x = 0.37f, y = 0.235f, width = 0.24f, height = 0.130f),
        PetHitZone(PetBodyPart.BELLY, x = 0.36f, y = 0.365f, width = 0.25f, height = 0.145f),
        PetHitZone(PetBodyPart.TAIL, x = 0.56f, y = 0.545f, width = 0.37f, height = 0.185f)
    )

    override fun hasExternalManifest(): Boolean = manifest != null

    override fun resolveExpressionId(mood: String, blush: Boolean): String {
        if (blush) return "blush"
        val lower = mood.trim().lowercase()
        return when {
            lower.contains("blush") || lower.contains("shy") || lower.contains("害羞") || lower.contains("脸红") -> "blush"
            lower.contains("pout") || lower.contains("angry") || lower.contains("生气") || lower.contains("委屈") || lower.contains("鼓嘴") -> "pout"
            lower.contains("sleep") || lower.contains("tired") || lower.contains("困") || lower.contains("慵懒") -> "sleepy"
            lower.contains("smile") || lower.contains("happy") || lower.contains("开心") || lower.contains("愉悦") || lower.contains("欣喜") -> "smile"
            else -> "neutral"
        }
    }

    override fun resolveSprite(outfit: StageOutfit, expressionId: String): PetVisualSprite {
        val normalizedExpr = expressionId.trim().lowercase().ifBlank { "neutral" }
        val outfitEntry = manifest?.outfits?.get(outfit.id)
        if (outfitEntry != null) {
            val assetFrame = outfitEntry.expressions[normalizedExpr]
                ?: outfitEntry.expressions[outfitEntry.defaultExpression]
                ?: outfitEntry.expressions.values.firstOrNull()
            if (assetFrame != null && assetExists(assetFrame.assetPath)) {
                return PetVisualSprite(
                    outfitId = outfit.id,
                    expressionId = normalizedExpr,
                    frame = assetFrame,
                    canvas = outfitEntry.canvas,
                    isPlaceholder = false
                )
            }
        }
        return PetVisualSprite(
            outfitId = outfit.id,
            expressionId = normalizedExpr,
            frame = defaultDrawableFor(outfit),
            canvas = getCanvasSpec(outfit),
            isPlaceholder = true
        )
    }

    override fun resolveAction(outfit: StageOutfit, actionId: String): PetActionClip? {
        val rawKey = actionId.trim().lowercase()
        if (rawKey.isBlank()) return null
        val mappedId = manifest?.actionAliases?.get(rawKey)?.lowercase() ?: rawKey
        val outfitEntry = manifest?.outfits?.get(outfit.id) ?: return null
        val clip = outfitEntry.actions[mappedId] ?: outfitEntry.actions[rawKey] ?: return null
        val validFrames = clip.frames.filter { ref ->
            when (ref) {
                is PetFrameRef.DrawableResRef -> true
                is PetFrameRef.AssetPathRef -> assetExists(ref.assetPath)
            }
        }
        return if (validFrames.isEmpty()) null else clip.copy(frames = validFrames)
    }

    override fun getHitZones(outfit: StageOutfit): List<PetHitZone> {
        val manifestZones = manifest?.outfits?.get(outfit.id)?.hitZones
        if (!manifestZones.isNullOrEmpty()) return manifestZones
        return if (outfit == StageOutfit.CASUAL) casualDefaultHitZones else maidDefaultHitZones
    }

    override fun hitTest(outfit: StageOutfit, normalizedX: Float, normalizedY: Float): PetHitZone? {
        return getHitZones(outfit).firstOrNull { it.containsNormalized(normalizedX, normalizedY) }
    }

    override fun getCanvasSpec(outfit: StageOutfit): PetCanvasSpec {
        return manifest?.outfits?.get(outfit.id)?.canvas
            ?: manifest?.defaultCanvas
            ?: defaultCanvas
    }

    override fun getDecodedBitmap(frame: PetFrameRef): ImageBitmap? {
        bitmapCache[frame]?.let { return it }
        val decoded = decodeFrameSync(frame) ?: return null
        bitmapCache[frame] = decoded
        return decoded
    }

    override suspend fun preloadCommonAssets() = withContext(Dispatchers.IO) {
        val toPreload = linkedSetOf<PetFrameRef>(
            PetFrameRef.DrawableResRef(R.drawable.kikimora_maid_full),
            PetFrameRef.DrawableResRef(R.drawable.kikimora_casual_full)
        )
        manifest?.outfits?.values?.forEach { outfit ->
            outfit.expressions.values.forEach { toPreload.add(it) }
            // Preload idle blink / pickup / landing first frames if declared in manifest
            listOf("idle_blink", "blush", "pickup", "airborne_loop", "landing").forEach { key ->
                outfit.actions[key]?.frames?.take(6)?.forEach { toPreload.add(it) }
            }
        }
        toPreload.forEach { frame ->
            if (!bitmapCache.containsKey(frame)) {
                decodeFrameSync(frame)?.let { bitmapCache[frame] = it }
            }
        }
    }

    private fun defaultDrawableFor(outfit: StageOutfit): PetFrameRef.DrawableResRef {
        return if (outfit == StageOutfit.CASUAL) {
            PetFrameRef.DrawableResRef(R.drawable.kikimora_casual_full)
        } else {
            PetFrameRef.DrawableResRef(R.drawable.kikimora_maid_full)
        }
    }

    private fun assetExists(path: String): Boolean {
        return runCatching {
            context.assets.open(path).use { true }
        }.getOrDefault(false)
    }

    private fun decodeFrameSync(frame: PetFrameRef): ImageBitmap? {
        return runCatching {
            when (frame) {
                is PetFrameRef.DrawableResRef -> {
                    BitmapFactory.decodeResource(context.resources, frame.resId)?.asImageBitmap()
                }
                is PetFrameRef.AssetPathRef -> {
                    context.assets.open(frame.assetPath).use { stream ->
                        BitmapFactory.decodeStream(stream)?.asImageBitmap()
                    }
                }
            }
        }.getOrNull()
    }

    companion object {
        private fun loadOptionalManifest(context: Context): PetAssetManifest? {
            return runCatching {
                context.assets.open(PetManifestParser.MANIFEST_ASSET_PATH).bufferedReader().use { reader ->
                    PetManifestParser.parse(reader.readText())
                }
            }.getOrNull()
        }
    }
}
