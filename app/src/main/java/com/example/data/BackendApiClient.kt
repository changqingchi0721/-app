package com.example.data

import com.example.data.model.AppMode
import com.example.data.model.BootstrapPayload
import com.example.data.model.ChatMessage
import com.example.data.model.KikimoraStatusState
import com.example.data.model.MessageSegment
import com.example.data.model.PiModelConfig
import com.example.data.model.PingResult
import com.example.data.model.SegmentKind
import com.example.data.model.SseEvent
import com.example.data.model.UsageSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

class BackendApiClient {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val sseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // Long-lived SSE stream
        .retryOnConnectionFailure(true)
        .build()

    suspend fun ping(baseUrl: String, token: String): PingResult = withContext(Dispatchers.IO) {
        val cleanUrl = PairingLinkParser.normalizeServerUrl(baseUrl)
            ?: return@withContext PingResult(false, 0L, "服务器地址格式无效，请以 http:// 或 https:// 开头")

        val startMs = System.currentTimeMillis()
        val request = buildRequest("$cleanUrl/api/mobile/ping", token).get().build()
        runCatching {
            httpClient.newCall(request).execute().use { response ->
                val elapsed = System.currentTimeMillis() - startMs
                if (response.isSuccessful) {
                    PingResult(true, elapsed, "连接成功 · 延迟 ${elapsed}ms")
                } else {
                    PingResult(false, elapsed, "服务器返回 ${response.code}，请检查 Token 是否正确")
                }
            }
        }.getOrElse { err ->
            PingResult(false, 0L, "无法连接服务器：${err.localizedMessage ?: "网络超时"}")
        }
    }

    suspend fun bootstrap(
        baseUrl: String,
        token: String,
        mode: AppMode? = null
    ): Result<BootstrapPayload> = withContext(Dispatchers.IO) {
        val cleanUrl = PairingLinkParser.normalizeServerUrl(baseUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("无效的服务器地址"))

        val query = if (mode != null) "?mode=${mode.wireValue}" else ""
        val request = buildRequest("$cleanUrl/api/mobile/bootstrap$query", token).get().build()
        runCatching {
            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException("Bootstrap 请求失败 (${response.code})")
                }
                parseBootstrap(JSONObject(bodyStr), cleanUrl, token)
            }
        }
    }

    suspend fun sendMessage(
        baseUrl: String,
        token: String,
        text: String,
        imageBase64: String?,
        mode: AppMode
    ): Result<ChatMessage?> = withContext(Dispatchers.IO) {
        val cleanUrl = PairingLinkParser.normalizeServerUrl(baseUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("无效的服务器地址"))

        val payload = JSONObject().apply {
            put("text", text)
            put("message", text)
            put("mode", mode.wireValue)
            if (!imageBase64.isNullOrBlank()) {
                put("image_base64", imageBase64)
                put("image", imageBase64)
            }
        }
        val request = buildRequest("$cleanUrl/api/mobile/chat", token)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        runCatching {
            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException("发送失败 (${response.code})")
                }
                if (bodyStr.isBlank()) return@use null
                val json = JSONObject(bodyStr)
                val msgObj = json.optJSONObject("reply")
                    ?: json.optJSONObject("message")
                    ?: if (json.has("segments") || json.has("text") || json.has("content")) json else null
                msgObj?.let { parseMessage(it, cleanUrl, token) }
            }
        }
    }

    suspend fun sendControl(
        baseUrl: String,
        token: String,
        action: String,
        params: Map<String, Any>
    ): Result<BootstrapPayload?> = withContext(Dispatchers.IO) {
        val cleanUrl = PairingLinkParser.normalizeServerUrl(baseUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("无效的服务器地址"))

        val payload = JSONObject().apply {
            put("action", action)
            params.forEach { (k, v) -> put(k, v) }
        }
        val request = buildRequest("$cleanUrl/api/mobile/control", token)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        runCatching {
            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException("控制指令失败 (${response.code})")
                }
                if (bodyStr.isBlank()) return@use null
                val json = JSONObject(bodyStr)
                if (json.has("state") || json.has("messages") || json.has("history")) {
                    parseBootstrap(json, cleanUrl, token)
                } else {
                    null
                }
            }
        }
    }

    fun openEventStream(baseUrl: String, token: String): Flow<SseEvent> = callbackFlow {
        val cleanUrl = PairingLinkParser.normalizeServerUrl(baseUrl)
        if (cleanUrl == null) {
            trySend(SseEvent.Disconnected("服务器地址无效"))
            close()
            return@callbackFlow
        }

        val encodedToken = URLEncoder.encode(token, StandardCharsets.UTF_8.name())
        val sseUrl = "$cleanUrl/api/mobile/events?token=$encodedToken"
        val request = buildRequest(sseUrl, token)
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")
            .get()
            .build()

        val call = sseClient.newCall(request)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) {
                    trySend(SseEvent.Disconnected(e.localizedMessage ?: "连接中断"))
                }
                close()
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (!resp.isSuccessful) {
                        trySend(SseEvent.Disconnected("SSE 连接失败 (${resp.code})"))
                        close()
                        return
                    }
                    trySend(SseEvent.Connected)
                    val source = resp.body?.source() ?: run {
                        trySend(SseEvent.Disconnected("空响应流"))
                        close()
                        return
                    }

                    var currentEventName = "message"
                    val dataBuilder = StringBuilder()

                    try {
                        while (!source.exhausted()) {
                            val line = source.readUtf8Line() ?: break
                            when {
                                line.startsWith("event:") -> {
                                    currentEventName = line.removePrefix("event:").trim()
                                }
                                line.startsWith("data:") -> {
                                    if (dataBuilder.isNotEmpty()) dataBuilder.append('\n')
                                    dataBuilder.append(line.removePrefix("data:").trim())
                                }
                                line.isEmpty() -> {
                                    if (dataBuilder.isNotEmpty()) {
                                        parseSseEvent(
                                            eventName = currentEventName,
                                            rawData = dataBuilder.toString(),
                                            baseUrl = cleanUrl,
                                            token = token
                                        )?.let { trySend(it) }
                                        dataBuilder.clear()
                                        currentEventName = "message"
                                    }
                                }
                            }
                        }
                        trySend(SseEvent.Disconnected("服务端关闭了事件流"))
                    } catch (e: Exception) {
                        if (!call.isCanceled()) {
                            trySend(SseEvent.Disconnected(e.localizedMessage ?: "流读取中断"))
                        }
                    } finally {
                        close()
                    }
                }
            }
        })

        awaitClose {
            call.cancel()
        }
    }

    fun buildAvatarUrl(baseUrl: String, token: String, mood: String): String? {
        val cleanUrl = PairingLinkParser.normalizeServerUrl(baseUrl) ?: return null
        val safeMood = URLEncoder.encode(mood.ifBlank { "neutral" }, StandardCharsets.UTF_8.name())
        val encodedToken = URLEncoder.encode(token, StandardCharsets.UTF_8.name())
        return "$cleanUrl/api/mobile/avatar/$safeMood?token=$encodedToken"
    }

    fun resolveResourceUrl(baseUrl: String, token: String, rawUrl: String?): String? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isBlank()) return null
        if (trimmed.startsWith("demo://") || trimmed.startsWith("data:")) return trimmed
        val full = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            val cleanBase = baseUrl.trimEnd('/')
            val path = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
            "$cleanBase$path"
        }
        return if (token.isNotBlank() && !full.contains("token=")) {
            val sep = if (full.contains("?")) "&" else "?"
            "$full${sep}token=${URLEncoder.encode(token, StandardCharsets.UTF_8.name())}"
        } else {
            full
        }
    }

    private fun buildRequest(url: String, token: String): Request.Builder {
        return Request.Builder()
            .url(url)
            .apply {
                if (token.isNotBlank()) {
                    header("Authorization", "Bearer $token")
                }
            }
    }

    private fun parseSseEvent(
        eventName: String,
        rawData: String,
        baseUrl: String,
        token: String
    ): SseEvent? {
        val json = runCatching { JSONObject(rawData) }.getOrNull()
        val type = (json?.optString("type").orEmpty().ifBlank { eventName }).lowercase()

        return when (type) {
            "tool_status", "status" -> {
                val text = json?.optString("text")
                    ?.ifBlank { json.optString("status") }
                    ?.ifBlank { json.optString("message") }
                    ?: rawData
                SseEvent.ToolStatus(text)
            }
            "reply_chunk", "chunk", "delta" -> {
                val chunk = json?.optString("chunk")
                    ?.ifBlank { json.optString("delta") }
                    ?.ifBlank { json.optString("text") }
                    ?: rawData
                val kind = when (json?.optString("kind")?.lowercase()) {
                    "narration" -> SegmentKind.NARRATION
                    "speech" -> SegmentKind.SPEECH
                    else -> null
                }
                SseEvent.ReplyChunk(
                    messageId = json?.optString("id")?.ifBlank { null },
                    chunk = chunk,
                    kind = kind,
                    mood = json?.optString("mood")?.ifBlank { null }
                )
            }
            "wakeup_reply", "wakeup" -> {
                val msgObj = json?.optJSONObject("message") ?: json ?: return null
                SseEvent.WakeupReply(parseMessage(msgObj, baseUrl, token, isWakeup = true))
            }
            "reply_done", "done", "message_done" -> {
                val msgObj = json?.optJSONObject("message") ?: json ?: return null
                SseEvent.MessageDone(parseMessage(msgObj, baseUrl, token))
            }
            "state", "state_update" -> {
                val stateObj = json?.optJSONObject("state") ?: json ?: return null
                SseEvent.StateUpdate(
                    state = parseStatusState(stateObj),
                    mode = json?.optString("mode")?.takeIf { it.isNotBlank() }?.let { AppMode.fromWire(it) },
                    draftEnabled = if (json?.has("draft") == true) json.optBoolean("draft") else null
                )
            }
            "usage", "usage_update" -> {
                val usageObj = json?.optJSONObject("usage") ?: json ?: return null
                SseEvent.UsageUpdate(parseUsage(usageObj))
            }
            else -> null
        }
    }

    private fun parseBootstrap(json: JSONObject, baseUrl: String, token: String): BootstrapPayload {
        val mode = AppMode.fromWire(json.optString("mode"))
        val draftEnabled = json.optBoolean("draft", json.optBoolean("draft_enabled", false))
        val state = json.optJSONObject("state")?.let { parseStatusState(it) } ?: KikimoraStatusState()

        val piObj = json.optJSONObject("pi_model")
        val piPresets = mutableListOf<String>()
        val presetsArr = piObj?.optJSONArray("presets") ?: JSONArray()
        for (i in 0 until presetsArr.length()) {
            val item = presetsArr.opt(i)
            when (item) {
                is String -> if (item.isNotBlank()) piPresets.add(item)
                is JSONObject -> {
                    val name = item.optString("id").ifBlank { item.optString("name") }
                    if (name.isNotBlank()) piPresets.add(name)
                }
            }
        }
        val currentPi = piObj?.optString("current")
            ?.ifBlank { piObj.optString("active") }
            ?.ifBlank { piPresets.firstOrNull().orEmpty() }
            ?: "default"
        val piConfig = PiModelConfig(
            current = currentPi,
            presets = if (piPresets.isEmpty()) listOf(currentPi) else piPresets
        )

        val usage = json.optJSONObject("usage")?.let { parseUsage(it) } ?: UsageSummary(0, 0L, 0.0)

        val rawMessages = json.optJSONArray("messages")
            ?: json.optJSONArray("history")
            ?: JSONArray()
        val messages = mutableListOf<ChatMessage>()
        for (i in 0 until rawMessages.length()) {
            rawMessages.optJSONObject(i)?.let { messages.add(parseMessage(it, baseUrl, token)) }
        }

        return BootstrapPayload(
            mode = mode,
            draftEnabled = draftEnabled,
            state = state,
            piModel = piConfig,
            usage = usage,
            messages = messages
        )
    }

    private fun parseStatusState(obj: JSONObject): KikimoraStatusState {
        val defaults = KikimoraStatusState()
        val extra = linkedMapOf<String, String>()
        val knownKeys = setOf(
            "场景", "scene", "服装", "outfit", "心情", "mood",
            "身体状态", "body", "physical_state",
            "正在做的事情", "activity", "doing",
            "天气", "weather", "物品", "items",
            "此刻心声", "想法", "thought", "好感度", "affection"
        )
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key !in knownKeys) {
                val v = obj.opt(key)?.toString().orEmpty().trim()
                if (v.isNotBlank() && v != "null") {
                    extra[key] = v
                }
            }
        }

        val affectionRaw = obj.opt("好感度") ?: obj.opt("affection")
        val affectionInt = when (affectionRaw) {
            is Number -> affectionRaw.toInt()
            is String -> Regex("""\d+""").find(affectionRaw)?.value?.toIntOrNull() ?: defaults.affection
            else -> defaults.affection
        }.coerceIn(0, 100)

        return KikimoraStatusState(
            scene = pickString(obj, listOf("场景", "scene"), defaults.scene),
            outfit = pickString(obj, listOf("服装", "outfit"), defaults.outfit),
            mood = pickString(obj, listOf("心情", "mood"), defaults.mood),
            physicalState = pickString(obj, listOf("身体状态", "body", "physical_state"), defaults.physicalState),
            activity = pickString(obj, listOf("正在做的事情", "activity", "doing"), defaults.activity),
            weather = pickString(obj, listOf("天气", "weather"), defaults.weather),
            items = pickString(obj, listOf("物品", "items"), defaults.items),
            thought = pickString(obj, listOf("此刻心声", "想法", "内心想法", "thought"), defaults.thought),
            affection = affectionInt,
            extraFields = extra
        )
    }

    private fun parseUsage(obj: JSONObject): UsageSummary {
        val calls = obj.optInt("calls", obj.optInt("today_calls", obj.optInt("requests", 0)))
        val tokens = obj.optLong("tokens", obj.optLong("total_tokens", 0L))
        val cost = obj.optDouble("cost_cny", obj.optDouble("cost", 0.0))
        return UsageSummary(
            calls = calls,
            tokens = tokens,
            costCny = if (cost.isNaN()) 0.0 else cost
        )
    }

    private fun parseMessage(
        obj: JSONObject,
        baseUrl: String,
        token: String,
        isWakeup: Boolean = false
    ): ChatMessage {
        val role = obj.optString("role").lowercase()
        val isFromUser = role == "user" || role == "master" || obj.optBoolean("is_user", false)
        val segments = mutableListOf<MessageSegment>()

        val segArray = obj.optJSONArray("segments") ?: obj.optJSONArray("blocks")
        if (segArray != null && segArray.length() > 0) {
            for (i in 0 until segArray.length()) {
                val segObj = segArray.optJSONObject(i) ?: continue
                val kindStr = segObj.optString("kind", segObj.optString("type")).lowercase()
                val segText = segObj.optString("text", segObj.optString("content")).trim()
                if (segText.isNotEmpty()) {
                    val kind = if (kindStr == "narration" || kindStr == "action") {
                        SegmentKind.NARRATION
                    } else {
                        SegmentKind.SPEECH
                    }
                    segments.add(MessageSegment(kind, segText))
                }
            }
        } else {
            val rawText = obj.optString("text", obj.optString("content")).trim()
            if (rawText.isNotEmpty()) {
                segments.addAll(splitNaturalSegments(rawText, isFromUser))
            }
        }

        val audioRaw = obj.optString("audio_url", obj.optString("audioUrl")).ifBlank { null }
        val imgRaw = obj.optString("image_url", obj.optString("image", obj.optString("image_base64")))
            .ifBlank { null }

        return ChatMessage(
            id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
            isFromUser = isFromUser,
            segments = segments,
            mood = obj.optString("mood").ifBlank { "neutral" },
            audioUrl = resolveResourceUrl(baseUrl, token, audioRaw),
            imageUriOrDataUrl = resolveResourceUrl(baseUrl, token, imgRaw),
            timestamp = obj.optString("timestamp").ifBlank { currentTimeLabel() },
            isWakeup = isWakeup || obj.optBoolean("is_wakeup", false)
        )
    }

    private fun pickString(obj: JSONObject, keys: List<String>, fallback: String): String {
        for (key in keys) {
            val v = obj.optString(key).trim()
            if (v.isNotBlank() && v != "null") return v
        }
        return fallback
    }

    companion object {
        fun splitNaturalSegments(rawText: String, isFromUser: Boolean): List<MessageSegment> {
            if (isFromUser) {
                return listOf(MessageSegment(SegmentKind.SPEECH, rawText))
            }
            // Splits parenthesized light-novel narration like （轻轻整理围裙） or *narration* from speech
            val regex = Regex("""（([^）]+)）|\(([^)]+)\)|\*([^*]+)\*""")
            val results = mutableListOf<MessageSegment>()
            var lastIdx = 0
            regex.findAll(rawText).forEach { match ->
                if (match.range.first > lastIdx) {
                    val speech = rawText.substring(lastIdx, match.range.first).trim()
                    if (speech.isNotEmpty()) {
                        results.add(MessageSegment(SegmentKind.SPEECH, speech))
                    }
                }
                val narration = (match.groupValues[1].ifBlank {
                    match.groupValues[2].ifBlank { match.groupValues[3] }
                }).trim()
                if (narration.isNotEmpty()) {
                    results.add(MessageSegment(SegmentKind.NARRATION, narration))
                }
                lastIdx = match.range.last + 1
            }
            if (lastIdx < rawText.length) {
                val tail = rawText.substring(lastIdx).trim()
                if (tail.isNotEmpty()) {
                    results.add(MessageSegment(SegmentKind.SPEECH, tail))
                }
            }
            return if (results.isEmpty()) {
                listOf(MessageSegment(SegmentKind.SPEECH, rawText))
            } else {
                results
            }
        }

        fun currentTimeLabel(): String {
            return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        }
    }
}
