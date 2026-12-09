package com.example.pet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.R
import com.example.data.model.StageOutfit
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.random.Random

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
    fun chooseInteraction(outfit: StageOutfit, hit: PetHitZone?): String? = hit?.reactionActionId
    fun blushesAfter(actionId: String, outfit: StageOutfit = StageOutfit.MAID): Boolean = false
    fun chooseBlushIdle(outfit: StageOutfit): String? = null
    fun chooseIdle(outfit: StageOutfit, previous: String?): String? = null
    fun getCanvasSpec(outfit: StageOutfit): PetCanvasSpec
    fun getDecodedBitmap(frame: PetFrameRef): ImageBitmap?
    fun getCachedBitmap(frame: PetFrameRef): ImageBitmap? = null
    suspend fun decodeBitmapAsync(frame: PetFrameRef): ImageBitmap? = getDecodedBitmap(frame)
    suspend fun preloadFrames(frames: List<PetFrameRef>, startIndex: Int, count: Int) = Unit
    suspend fun preloadCommonAssets()
    fun hasExternalManifest(): Boolean
}

class AssetManagerPetAssetProvider(
    private val context: Context,
    explicitManifest: PetAssetManifest? = loadOptionalManifest(context)
) : PetAssetProvider {

    private data class CachedBitmapEntry(
        val image: ImageBitmap,
        val sizeKb: Int
    )

    private val manifest = explicitManifest
    private val validatedActions = mutableMapOf<Pair<StageOutfit, String>, PetActionClip?>()
    private val assetExistsCache = ConcurrentHashMap<String, Boolean>()
    private val pinnedFrames = ConcurrentHashMap<PetFrameRef, ImageBitmap>()
    private val inFlightDecodes = ConcurrentHashMap<PetFrameRef, CompletableDeferred<ImageBitmap?>>()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val decodeDispatcher = Dispatchers.IO.limitedParallelism(2)

    // The renderer can still hold frames after eviction. Their pixels must stay immutable.
    private val bitmapBudgetKb = (Runtime.getRuntime().maxMemory() / (8 * 1024))
        .coerceIn(12L * 1024, 72L * 1024).toInt()
    private val bitmapCache = object : LruCache<PetFrameRef, CachedBitmapEntry>(bitmapBudgetKb) {
        override fun sizeOf(key: PetFrameRef, value: CachedBitmapEntry): Int = value.sizeKb
    }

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
        val outfitEntry = manifest?.outfits?.get(outfit.id) ?: return null
        val mappedId = manifest.actionAliases[rawKey]?.lowercase() ?: rawKey
        val actions = outfitEntry.actions
        val clip = (
            if (outfit == StageOutfit.CASUAL) actions[rawKey] ?: actions[mappedId]
            else actions[mappedId] ?: actions[rawKey]
        ) ?: actions[outfitEntry.actionFallbacks[rawKey] ?: outfitEntry.actionFallbacks[mappedId]]
            ?: return null
        return synchronized(validatedActions) {
            val cacheKey = outfit to clip.actionId
            if (validatedActions.containsKey(cacheKey)) return@synchronized validatedActions[cacheKey]
            val validated = clip.let { action ->
                val existing = action.frames.distinct().filter { ref ->
                    ref !is PetFrameRef.AssetPathRef || assetExists(ref.assetPath)
                }.toSet()
                val validFrames = action.frames.filter { it in existing }
                if (validFrames.isEmpty()) null else action.copy(frames = validFrames)
            }
            validatedActions[cacheKey] = validated
            validated
        }
    }

    override fun chooseInteraction(outfit: StageOutfit, hit: PetHitZone?): String? {
        val part = hit?.part?.id ?: "body"
        val pools = if (outfit == StageOutfit.CASUAL) manifest?.outfits?.get(outfit.id)?.interactionPools
                    else manifest?.interactionPools
        val candidates = pools?.get(part) ?: listOfNotNull(hit?.reactionActionId)
        return candidates.filter { resolveAction(outfit, it) != null }.randomOrNull()
    }

    override fun blushesAfter(actionId: String, outfit: StageOutfit): Boolean {
        manifest?.outfits?.get(outfit.id)?.blushAfterActions?.let { actions ->
            return resolveAction(outfit, actionId)?.actionId in actions
        }
        val key = actionId.trim().lowercase()
        val canonical = manifest?.actionAliases?.get(key) ?: key
        return canonical in manifest?.blushAfterActions.orEmpty()
    }

    override fun chooseBlushIdle(outfit: StageOutfit): String? {
        val pool = if (outfit == StageOutfit.CASUAL) manifest?.outfits?.get(outfit.id)?.blushIdlePool
                   else manifest?.blushIdlePool
        return chooseWeightedAction(outfit, pool.orEmpty())
    }

    override fun chooseIdle(outfit: StageOutfit, previous: String?): String? {
        val pool = manifest?.outfits?.get(outfit.id)?.idlePool.orEmpty()
        return chooseWeightedAction(outfit, pool - previous.orEmpty())
    }

    private fun chooseWeightedAction(outfit: StageOutfit, pool: Map<String, Double>): String? {
        val available = pool.filterKeys { resolveAction(outfit, it) != null }
        if (available.isEmpty()) return null
        var value = Random.nextDouble(available.values.sum())
        for ((action, weight) in available) {
            value -= weight
            if (value < 0.0) return action
        }
        return available.keys.last()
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

    override fun getCachedBitmap(frame: PetFrameRef): ImageBitmap? {
        pinnedFrames[frame]?.let { return it }
        return bitmapCache[frame]?.image
    }

    override fun getDecodedBitmap(frame: PetFrameRef): ImageBitmap? {
        getCachedBitmap(frame)?.let { return it }
        val decoded = decodeFrame(frame) ?: return null
        bitmapCache.put(frame, decoded)
        return decoded.image
    }

    override suspend fun decodeBitmapAsync(frame: PetFrameRef): ImageBitmap? {
        getCachedBitmap(frame)?.let { return it }
        val created = CompletableDeferred<ImageBitmap?>()
        val existing = inFlightDecodes.putIfAbsent(frame, created)
        if (existing != null) {
            return existing.await()
        }
        var result: ImageBitmap? = null
        try {
            result = withContext(decodeDispatcher + NonCancellable) {
                getCachedBitmap(frame) ?: decodeFrame(frame)?.also { entry ->
                    bitmapCache.put(frame, entry)
                }?.image
            }
            return result
        } finally {
            inFlightDecodes.remove(frame, created)
            created.complete(result)
        }
    }

    override suspend fun preloadFrames(frames: List<PetFrameRef>, startIndex: Int, count: Int) {
        if (frames.isEmpty() || count <= 0) return
        val size = frames.size
        val limit = minOf(count, size)
        val targets = LinkedHashSet<PetFrameRef>(limit)
        for (offset in 0 until limit) {
            val frame = frames[(startIndex + offset) % size]
            if (getCachedBitmap(frame) == null) {
                targets.add(frame)
            }
        }
        if (targets.isEmpty()) return
        withContext(decodeDispatcher) {
            for (frame in targets) {
                if (!currentCoroutineContext().isActive) break
                if (getCachedBitmap(frame) == null) {
                    decodeBitmapAsync(frame)
                }
            }
        }
    }

    override suspend fun preloadCommonAssets() {
        val activeManifest = manifest
        if (activeManifest == null) {
            withContext(decodeDispatcher) {
                getDecodedBitmap(PetFrameRef.DrawableResRef(R.drawable.kikimora_maid_full))
                getDecodedBitmap(PetFrameRef.DrawableResRef(R.drawable.kikimora_casual_full))
            }
            return
        }

        val toPin = LinkedHashSet<PetFrameRef>()
        activeManifest.outfits.values.forEach { outfit ->
            outfit.expressions.values.forEach { toPin.add(it) }
        }
        listOf("pickup", "airborne_loop", "landing").forEach { key ->
            resolveAction(StageOutfit.MAID, key)?.frames?.take(8)?.forEach { toPin.add(it) }
        }

        val toWarm = LinkedHashSet<PetFrameRef>()
        resolveAction(StageOutfit.MAID, "idle_blink")?.frames?.take(16)?.forEach { toWarm.add(it) }
        resolveAction(StageOutfit.MAID, "pickup")?.frames?.drop(8)?.forEach { toWarm.add(it) }

        withContext(decodeDispatcher) {
            for (frame in toPin) {
                if (!currentCoroutineContext().isActive) break
                pinDecodedBitmap(frame)
            }
            for (frame in toWarm) {
                if (!currentCoroutineContext().isActive) break
                if (getCachedBitmap(frame) == null) {
                    decodeBitmapAsync(frame)
                }
            }
            val interactionActions = activeManifest.interactionPools.values.flatten().toSet() +
                activeManifest.blushIdlePool.keys
            for (action in interactionActions) {
                if (!currentCoroutineContext().isActive) break
                resolveAction(StageOutfit.MAID, action)
            }
        }
    }

    private fun pinDecodedBitmap(frame: PetFrameRef): ImageBitmap? {
        pinnedFrames[frame]?.let { return it }
        bitmapCache[frame]?.image?.let { cached ->
            pinnedFrames[frame] = cached
            return cached
        }
        val entry = decodeFrame(frame) ?: return null
        pinnedFrames[frame] = entry.image
        return entry.image
    }

    private fun defaultDrawableFor(outfit: StageOutfit): PetFrameRef.DrawableResRef {
        return if (outfit == StageOutfit.CASUAL) {
            PetFrameRef.DrawableResRef(R.drawable.kikimora_casual_full)
        } else {
            PetFrameRef.DrawableResRef(R.drawable.kikimora_maid_full)
        }
    }

    private fun assetExists(path: String): Boolean {
        return assetExistsCache.getOrPut(path) {
            runCatching {
                context.assets.open(path).use { true }
            }.getOrDefault(false)
        }
    }

    private fun decodeFrame(frame: PetFrameRef): CachedBitmapEntry? {
        return runCatching {
            val rawBytes = when (frame) {
                is PetFrameRef.AssetPathRef -> readAssetBytes(frame.assetPath) ?: return@runCatching null
                is PetFrameRef.DrawableResRef -> null
            }

            val boundsOptions = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
                inScaled = false
                inSampleSize = 1
            }
            if (rawBytes != null) {
                BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOptions)
            } else {
                val resRef = frame as PetFrameRef.DrawableResRef
                BitmapFactory.decodeResource(context.resources, resRef.resId, boundsOptions)
            }
            if (boundsOptions.outWidth <= 0 || boundsOptions.outHeight <= 0) return@runCatching null

            var sampleSize = 1
            val longEdge = maxOf(boundsOptions.outWidth, boundsOptions.outHeight)
            while (longEdge / sampleSize > 2048) {
                sampleSize *= 2
            }

            val decodeOptions = BitmapFactory.Options().apply {
                inJustDecodeBounds = false
                inScaled = false
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }

            val bitmap = if (rawBytes != null) {
                BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOptions)
            } else {
                val resRef = frame as PetFrameRef.DrawableResRef
                BitmapFactory.decodeResource(context.resources, resRef.resId, decodeOptions)
            } ?: return@runCatching null

            val sizeKb = ((bitmap.allocationByteCount.takeIf { it > 0 }
                ?: (bitmap.width * bitmap.height * 4)) / 1024).coerceAtLeast(1)
            CachedBitmapEntry(bitmap.asImageBitmap(), sizeKb)
        }.getOrNull()
    }

    private fun readAssetBytes(path: String): ByteArray? = runCatching {
        context.assets.open(path).use { it.readBytes() }
    }.getOrNull()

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
