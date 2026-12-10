package com.example.pet

import androidx.annotation.DrawableRes
import org.json.JSONArray
import org.json.JSONObject

enum class PetBodyPart(
    val id: String,
    val label: String,
    val defaultActionId: String,
    val reactionHint: String
) {
    EARS("ears", "猫耳", "ear_twitch", "喵呜…耳朵很敏感的啦！"),
    HEAD("head", "头部", "head_pat", "主人摸摸头，感觉好安心…"),
    CHEEK("cheek", "脸颊", "cheek_blush", "唔…脸颊有点发烫了呢"),
    CHEST("chest", "胸前", "shy_guard", "主、主人别乱戳蝴蝶结呀！"),
    BELLY("belly", "肚子", "tickle_wiggle", "好痒呀…奇奇莫拉要躲开了哦"),
    TAIL("tail", "尾巴", "tail_swish", "呀！尾巴不可以随便捏的！");

    companion object {
        fun fromId(raw: String?): PetBodyPart? {
            val lower = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == lower }
        }
    }
}

enum class PetLoopMode {
    NONE,
    LOOP,
    PING_PONG;

    companion object {
        fun fromString(raw: String?): PetLoopMode {
            return when (raw?.trim()?.lowercase()) {
                "loop", "repeat", "true" -> LOOP
                "ping_pong", "pingpong", "bounce" -> PING_PONG
                else -> NONE
            }
        }
    }
}

/**
 * Unified sprite canvas and anchor point so face & feet stay locked across
 * outfit cross-fades and expression / action transitions.
 */
data class PetCanvasSpec(
    val width: Int = 2894,
    val height: Int = 4093,
    val anchorX: Float = 0.5f,
    val anchorY: Float = 1.0f
) {
    val aspectRatio: Float
        get() = if (height > 0) width.toFloat() / height.toFloat() else (2894f / 4093f)
}

/**
 * Normalized hit box in [0f..1f] relative to the sprite's unified canvas rect.
 */
data class PetHitZone(
    val part: PetBodyPart,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val reactionActionId: String = part.defaultActionId,
    val label: String = part.label
) {
    fun containsNormalized(nx: Float, ny: Float): Boolean {
        return nx >= x && nx <= (x + width) && ny >= y && ny <= (y + height)
    }
}

sealed interface PetFrameRef {
    data class DrawableResRef(@DrawableRes val resId: Int) : PetFrameRef
    data class AssetPathRef(val assetPath: String) : PetFrameRef
}

data class PetActionClip(
    val actionId: String,
    val frames: List<PetFrameRef>,
    val fps: Double = 24.0,
    val loopMode: PetLoopMode = PetLoopMode.NONE,
    val releaseFrameCosts: List<Int> = emptyList()
) {
    // Costs are measured against the landing head on premultiplied RGBA frames.
    fun releaseStep(currentStep: Int): Int {
        if (releaseFrameCosts.size != frames.size || loopMode != PetLoopMode.LOOP) return currentStep
        val horizon = minOf(frames.lastIndex, (fps * 1.2).toInt())
        return (currentStep..currentStep + horizon).minBy { step ->
            releaseFrameCosts[step % frames.size] + 12 * (step - currentStep)
        }
    }

    val durationMs: Long
        get() = kotlin.math.ceil(frames.size * 1000.0 / fps).toLong()

    val cycleFrameCount: Int
        get() = if (loopMode == PetLoopMode.PING_PONG && frames.size > 1) {
            (frames.size - 1) * 2
        } else {
            frames.size
        }
}

data class PetVisualSprite(
    val outfitId: String,
    val expressionId: String,
    val frame: PetFrameRef,
    val canvas: PetCanvasSpec,
    val isPlaceholder: Boolean
)

data class PetOutfitManifest(
    val id: String,
    val label: String,
    val defaultExpression: String,
    val canvas: PetCanvasSpec,
    val expressions: Map<String, PetFrameRef.AssetPathRef>,
    val actions: Map<String, PetActionClip>,
    val hitZones: List<PetHitZone>,
    val actionFallbacks: Map<String, String> = emptyMap(),
    val interactionPools: Map<String, List<String>> = emptyMap(),
    val blushAfterActions: Set<String>? = null,
    val blushIdlePool: Map<String, Double>? = null,
    val idlePool: Map<String, Double> = emptyMap()
)

data class PetAssetManifest(
    val version: Int = 1,
    val defaultCanvas: PetCanvasSpec = PetCanvasSpec(),
    val actionAliases: Map<String, String> = emptyMap(),
    val outfits: Map<String, PetOutfitManifest> = emptyMap(),
    val interactionPools: Map<String, List<String>> = emptyMap(),
    val blushAfterActions: Set<String> = emptySet(),
    val blushIdlePool: Map<String, Double> = emptyMap()
)

object PetManifestParser {

    const val ASSET_BASE_DIR = "pet_assets"
    const val MANIFEST_ASSET_PATH = "$ASSET_BASE_DIR/manifest.json"

    fun parse(jsonText: String): PetAssetManifest {
        val root = JSONObject(jsonText)
        val version = root.optInt("version", 1)
        val defaultCanvas = parseCanvas(root.optJSONObject("canvas"), PetCanvasSpec())

        val aliases = mutableMapOf<String, String>()
        root.optJSONObject("action_aliases")?.let { aliasObj ->
            val keys = aliasObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = aliasObj.optString(k).trim()
                if (k.isNotBlank() && v.isNotBlank()) {
                    aliases[k.lowercase()] = v
                }
            }
        }

        fun actionIds(array: JSONArray?): List<String> =
            if (array == null) emptyList() else List(array.length()) { array.optString(it) }.filter { it.isNotBlank() }

        fun interactionPools(obj: JSONObject?): Map<String, List<String>> =
            obj?.keys()?.asSequence()?.associateWith { actionIds(obj.optJSONArray(it)) }.orEmpty()

        fun weightedPool(obj: JSONObject?): Map<String, Double> =
            obj?.keys()?.asSequence()?.associateWith { obj.optDouble(it, 1.0) }
                ?.filterValues { it.isFinite() && it > 0 }.orEmpty()

        val outfits = linkedMapOf<String, PetOutfitManifest>()
        val outfitsArr = root.optJSONArray("outfits") ?: JSONArray()
        for (i in 0 until outfitsArr.length()) {
            val o = outfitsArr.optJSONObject(i) ?: continue
            val id = o.optString("id").trim().lowercase()
            if (id.isBlank()) continue
            val label = o.optString("label").ifBlank { id }
            val defaultExpr = o.optString("default_expression").ifBlank { "neutral" }.lowercase()
            val canvas = parseCanvas(o.optJSONObject("canvas"), defaultCanvas)

            val exprMap = linkedMapOf<String, PetFrameRef.AssetPathRef>()
            o.optJSONObject("expressions")?.let { exprObj ->
                val keys = exprObj.keys()
                while (keys.hasNext()) {
                    val exprId = keys.next().trim().lowercase()
                    val item = exprObj.opt(exprId)
                    val relPath = when (item) {
                        is String -> item.trim()
                        is JSONObject -> item.optString("image").ifBlank { item.optString("path") }.trim()
                        else -> ""
                    }
                    if (exprId.isNotBlank() && relPath.isNotBlank()) {
                        exprMap[exprId] = PetFrameRef.AssetPathRef(resolveAssetPath(relPath))
                    }
                }
            }

            val actionMap = linkedMapOf<String, PetActionClip>()
            o.optJSONObject("actions")?.let { actObj ->
                val keys = actObj.keys()
                while (keys.hasNext()) {
                    val actId = keys.next().trim().lowercase()
                    val item = actObj.optJSONObject(actId) ?: continue
                    val fps = (item.optDouble("fps", 24.0).takeIf { it.isFinite() } ?: 24.0).coerceIn(1.0, 60.0)
                    val loop = PetLoopMode.fromString(item.optString("loop_mode", item.optString("loop")))
                    val frames = mutableListOf<PetFrameRef>()
                    val framesArr = item.optJSONArray("frames")
                    if (framesArr != null) {
                        for (f in 0 until framesArr.length()) {
                            val rel = framesArr.optString(f).trim()
                            if (rel.isNotBlank()) {
                                frames.add(PetFrameRef.AssetPathRef(resolveAssetPath(rel)))
                            }
                        }
                    } else {
                        val single = item.optString("image").trim()
                        if (single.isNotBlank()) {
                            frames.add(PetFrameRef.AssetPathRef(resolveAssetPath(single)))
                        }
                    }
                    if (actId.isNotBlank() && frames.isNotEmpty()) {
                        actionMap[actId] = PetActionClip(
                            actionId = actId,
                            frames = frames.take(item.optInt("playback_frame_count", frames.size).coerceIn(1, frames.size)),
                            fps = fps,
                            loopMode = loop,
                            releaseFrameCosts = item.optJSONArray("release_frame_costs")?.let { costs ->
                                List(costs.length()) { costs.getInt(it) }
                            }.orEmpty()
                        )
                    }
                }
            }

            val hitZones = mutableListOf<PetHitZone>()
            val zonesArr = o.optJSONArray("hit_zones") ?: JSONArray()
            for (z in 0 until zonesArr.length()) {
                val zObj = zonesArr.optJSONObject(z) ?: continue
                val part = PetBodyPart.fromId(zObj.optString("part")) ?: continue
                val x = zObj.optDouble("x", 0.0).toFloat().coerceIn(0f, 1f)
                val y = zObj.optDouble("y", 0.0).toFloat().coerceIn(0f, 1f)
                val w = zObj.optDouble("w", zObj.optDouble("width", 0.0)).toFloat().coerceIn(0f, 1f)
                val h = zObj.optDouble("h", zObj.optDouble("height", 0.0)).toFloat().coerceIn(0f, 1f)
                if (w > 0f && h > 0f) {
                    val reaction = zObj.optString("reaction_action").ifBlank { part.defaultActionId }
                    val zoneLabel = zObj.optString("label").ifBlank { part.label }
                    hitZones.add(
                        PetHitZone(
                            part = part,
                            x = x,
                            y = y,
                            width = w,
                            height = h,
                            reactionActionId = reaction,
                            label = zoneLabel
                        )
                    )
                }
            }

            outfits[id] = PetOutfitManifest(
                id = id,
                label = label,
                defaultExpression = defaultExpr,
                canvas = canvas,
                expressions = exprMap,
                actions = actionMap,
                hitZones = hitZones,
                actionFallbacks = o.optJSONObject("action_fallbacks")?.let { fallbacks ->
                    fallbacks.keys().asSequence().associateWith { fallbacks.getString(it) }
                }.orEmpty(),
                interactionPools = interactionPools(o.optJSONObject("interaction_pools")),
                blushAfterActions = o.optJSONArray("blush_after_actions")?.let { actionIds(it).toSet() },
                blushIdlePool = o.optJSONObject("blush_idle_pool")?.let(::weightedPool),
                idlePool = weightedPool(o.optJSONObject("idle_pool"))
            )
        }

        val interactionPools = mapOf("body" to actionIds(root.optJSONArray("fallback_interactions"))) +
            interactionPools(root.optJSONObject("interaction_pools"))
        return PetAssetManifest(
            version = version,
            defaultCanvas = defaultCanvas,
            actionAliases = aliases,
            outfits = outfits,
            interactionPools = interactionPools,
            blushAfterActions = actionIds(root.optJSONArray("blush_after_actions")).toSet(),
            blushIdlePool = weightedPool(root.optJSONObject("blush_idle_pool"))
        )
    }

    private fun parseCanvas(obj: JSONObject?, fallback: PetCanvasSpec): PetCanvasSpec {
        if (obj == null) return fallback
        return PetCanvasSpec(
            width = obj.optInt("width", fallback.width).coerceAtLeast(1),
            height = obj.optInt("height", fallback.height).coerceAtLeast(1),
            anchorX = obj.optDouble("anchor_x", fallback.anchorX.toDouble()).toFloat().coerceIn(0f, 1f),
            anchorY = obj.optDouble("anchor_y", fallback.anchorY.toDouble()).toFloat().coerceIn(0f, 1f)
        )
    }

    private fun resolveAssetPath(relPath: String): String {
        val clean = relPath.trim().removePrefix("/")
        return if (clean.startsWith("$ASSET_BASE_DIR/")) clean else "$ASSET_BASE_DIR/$clean"
    }
}
