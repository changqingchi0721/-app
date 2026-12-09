package com.example.audio

import android.content.Context
import com.example.BuildConfig
import com.example.R
import org.json.JSONObject
import kotlin.random.Random

enum class DemoVoiceLine(val speech: String, val resourceId: Int) {
    PHOTO("谢谢主人把眼前的风景分享给我，我会好好记在今天的观察手账里的。", R.raw.demo_photo),
    CASUAL("呼……换好居家私服啦，主人觉得这身白裙配黑外套怎么样？感觉整个人都放松下来了呢，您也可以直接拎起或轻拍立绘和我互动哦。", R.raw.demo_casual),
    MAID("已经重新换回经典女仆装啦。请问主人今天有什么需要奇奇莫拉效劳的吗？红茶已经温好了，随时都可以为您端上来呢。", R.raw.demo_maid),
    COMFORT("主人今天辛苦了呢……先什么都别想，靠下来歇一会儿吧。奇奇莫拉会安静地守在这里，等您缓过气来再慢慢聊也没关系的。", R.raw.demo_comfort),
    CASUAL_CHAT("嗯嗯，我正认真听着呢。主人想再多聊一会儿的话，我就在这儿陪您。", R.raw.demo_casual_chat),
    CHAT("我在听，主人。您慢慢说，我陪着您。", R.raw.demo_chat);

    val audioUrl: String
        get() = LocalPetAudio.url(resourceId)
}

object LocalPetAudio {
    private val demoResources = DemoVoiceLine.entries.map { it.resourceId }.toSet()
    private val prefix = "android.resource://${BuildConfig.APPLICATION_ID}/"
    private val interactionPath = Regex("raw/pet_voice_[a-z][a-z0-9_]*_[0-9]{2}")

    fun url(resourceId: Int): String = prefix + resourceId

    fun interactionUrl(name: String): String? =
        "raw/$name".takeIf(interactionPath::matches)?.let { prefix + it }

    fun isLocalAudio(url: String): Boolean {
        if (!url.startsWith(prefix)) return false
        val path = url.substring(prefix.length)
        return path.toIntOrNull() in demoResources || interactionPath.matches(path)
    }
}

data class InteractionVoiceLine(
    val id: String,
    val text: String,
    val audioUrl: String,
    val weight: Double,
    val captionMs: Long
)

class InteractionVoiceBank(context: Context) {
    private val recent = mutableMapOf<String, String>()
    private val pools = runCatching {
        val data = context.assets.open("pet_assets/interaction_voices.json")
            .bufferedReader().use { JSONObject(it.readText()) }
        data.keys().asSequence().associateWith { key ->
            val rows = data.getJSONArray(key)
            (0 until rows.length()).mapNotNull { index ->
                val row = rows.optJSONObject(index) ?: return@mapNotNull null
                val url = LocalPetAudio.interactionUrl(row.optString("resource")) ?: return@mapNotNull null
                val duration = row.optDouble("duration", 1.2).takeIf(Double::isFinite) ?: 1.2
                val short = row.optBoolean("is_interjection")
                val weight = (row.optDouble("weight", 1.0).takeIf(Double::isFinite) ?: 1.0).coerceAtLeast(0.1)
                InteractionVoiceLine(
                    row.optString("id"), row.optString("text"), url, weight,
                    maxOf(if (short) 1400L else 3200L, ((duration + if (short) 0.9 else 1.0) * 1000).toLong())
                )
            }
        }
    }.getOrDefault(emptyMap())

    fun next(actionId: String): InteractionVoiceLine? {
        val entries = pools[actionId].orEmpty()
        if (entries.isEmpty()) return null
        val eligible = entries.filterNot { it.id == recent[actionId] }.ifEmpty { entries }
        var cursor = Random.nextDouble(eligible.sumOf { it.weight })
        val line = eligible.firstOrNull {
            cursor -= it.weight
            cursor < 0.0
        } ?: eligible.last()
        recent[actionId] = line.id
        return line
    }
}
