package com.example.data

import com.example.data.model.StageOutfit
import com.example.data.model.AppMode
import com.example.data.model.BootstrapPayload
import com.example.data.model.ChatMessage
import com.example.data.model.ChatTurnResponse
import com.example.data.model.ControlResponse
import com.example.data.model.KikimoraStatusState
import com.example.data.model.MessageSegment
import com.example.data.model.MobileAudioClip
import com.example.data.model.MobileAudioTurn
import com.example.data.model.PiModelConfig
import com.example.data.model.PiModelPreset
import com.example.data.model.PingResult
import com.example.data.model.SegmentKind
import com.example.data.model.SseEvent
import com.example.data.model.StageScene
import com.example.data.model.UsageSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import com.example.data.model.HeartbeatConfig
import com.example.data.model.HeartbeatInbox
import com.example.data.model.HeartbeatItem
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

class ApiBusinessException(message: String, val httpStatus: Int? = null) : IOException(message)

interface CompanionBackendClient {
    suspend fun ping(baseUrl: String, token: String): PingResult
    suspend fun bootstrap(baseUrl: String, token: String, mode: AppMode? = null): Result<BootstrapPayload>
    suspend fun sendChat(
        baseUrl: String,
        token: String,
        text: String,
        imageB64: String?,
        tts: Boolean = true,
        audioTiming: Boolean = false,
        outfit: StageOutfit = StageOutfit.MAID
    ): Result<ChatTurnResponse>

    suspend fun sendControl(
        baseUrl: String,
        token: String,
        payload: JSONObject
    ): Result<ControlResponse>

    suspend fun uploadDiagnostic(baseUrl: String, token: String, payload: JSONObject): Result<String> =
        Result.failure(UnsupportedOperationException())

    fun openEventStream(baseUrl: String, token: String): Flow<SseEvent>
    suspend fun fetchAudioTurn(baseUrl: String, token: String, turnId: String): Result<MobileAudioTurn>
    suspend fun fetchNotebook(baseUrl: String, token: String): Result<KikimoraStatusState>
    fun buildAvatarUrl(baseUrl: String, token: String, mood: String): String?
    fun resolveResourceUrl(baseUrl: String, token: String, rawUrl: String?): String?
}

class BackendApiClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(125, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val sseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
) : CompanionBackendClient {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun fetchAudioTurn(baseUrl: String, token: String, turnId: String): Result<MobileAudioTurn> =
        getMobileData(baseUrl, token, "audio-turn?id=${URLEncoder.encode(turnId, "UTF-8")}")
            .mapCatching { parseAudioTurn(it, baseUrl) ?: throw ApiBusinessException("语音状态无效") }

    override suspend fun fetchNotebook(baseUrl: String, token: String): Result<KikimoraStatusState> =
        getMobileData(baseUrl, token, "notebook").map(::parseStatusState)

    suspend fun heartbeatConfig(baseUrl: String, token: String, changes: JSONObject? = null): HeartbeatConfig =
        HeartbeatConfig.parse(heartbeatRequest(baseUrl, token, "heartbeat/config", changes))

    suspend fun heartbeatInbox(baseUrl: String, token: String, since: Long, unreadOnly: Boolean): HeartbeatInbox =
        parseHeartbeatInbox(
            heartbeatRequest(baseUrl, token, "inbox?since=$since&unread_only=${if (unreadOnly) 1 else 0}"),
            baseUrl, token
        )

    suspend fun ackHeartbeat(baseUrl: String, token: String, ids: List<String>): Int =
        parseHeartbeatAck(heartbeatRequest(baseUrl, token, "heartbeat/ack", JSONObject().put("ids", JSONArray(ids))))

    suspend fun testHeartbeat(baseUrl: String, token: String): HeartbeatItem =
        parseHeartbeatItem(heartbeatRequest(baseUrl, token, "heartbeat/test",
            JSONObject().put("persist_to_chat", false)), baseUrl, token)

    private suspend fun heartbeatRequest(baseUrl: String, token: String, route: String, body: JSONObject? = null): JSONObject {
        val url = PairingLinkParser.normalizeServerUrl(baseUrl) ?: throw IOException("服务器地址无效")
        val builder = buildRequest("$url/api/mobile/$route", token)
        if (body != null) builder.post(body.toString().toRequestBody(jsonMediaType))
        return pollResponse(builder.build(), timeoutSeconds = if (route == "heartbeat/test") 125 else 8)
    }

    fun openHeartbeatPoll(baseUrl: String, token: String): Flow<SseEvent> = openPolledEvents(baseUrl, token)

    private suspend fun getMobileData(baseUrl: String, token: String, route: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val url = PairingLinkParser.normalizeServerUrl(baseUrl) ?: throw IOException("服务器地址无效")
            val request = buildRequest("$url/api/mobile/$route", token).get().build()
            val call = httpClient.newCall(request)
            call.timeout().timeout(8, TimeUnit.SECONDS)
            call.execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw ApiBusinessException(extractErrorMessage(body) ?: "获取失败 (${response.code})", response.code)
                unwrapEnvelope(body)
            }
        }
    }

    override suspend fun ping(baseUrl: String, token: String): PingResult = withContext(Dispatchers.IO) {
        val cleanUrl = PairingLinkParser.normalizeServerUrl(baseUrl)
            ?: return@withContext PingResult(false, 0L, "服务器地址格式无效，请以 http:// 或 https:// 开头")

        val startMs = System.currentTimeMillis()
        val request = buildRequest("$cleanUrl/api/mobile/ping", token).get().build()
        runCatching {
            httpClient.newCall(request).execute().use { response ->
                val elapsed = System.currentTimeMillis() - startMs
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errMsg = extractErrorMessage(bodyStr) ?: "服务器返回 ${response.code}，请检查 Token"
                    return@use PingResult(false, elapsed, errMsg)
                }
                if (bodyStr.isNotBlank()) {
                    val unwrapped = runCatching { unwrapEnvelope(bodyStr) }
                    unwrapped.exceptionOrNull()?.let { err ->
                        return@use PingResult(false, elapsed, err.message ?: "服务返回业务错误")
                    }
                }
                PingResult(true, elapsed, "连接成功 · 延迟 ${elapsed}ms")
            }
        }.getOrElse { err ->
            PingResult(false, 0L, "无法连接服务器：${err.localizedMessage ?: "网络超时"}")
        }
    }

    override suspend fun bootstrap(
        baseUrl: String,
        token: String,
        mode: AppMode?
    ): Result<BootstrapPayload> = withContext(Dispatchers.IO) {
        val cleanUrl = PairingLinkParser.normalizeServerUrl(baseUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("无效的服务器地址"))

        val query = if (mode != null) "?mode=${mode.wireValue}" else ""
        val request = buildRequest("$cleanUrl/api/mobile/bootstrap$query", token).get().build()
        runCatching {
            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw ApiBusinessException(
                        extractErrorMessage(bodyStr) ?: "Bootstrap 请求失败 (${response.code})"
                    )
                }
                val data = unwrapEnvelope(bodyStr)
                parseBootstrapData(data, cleanUrl, token)
            }
        }
    }

    override suspend fun sendChat(
        baseUrl: String,
        token: String,
        text: String,
        imageB64: String?,
        tts: Boolean,
        audioTiming: Boolean,
        outfit: StageOutfit
    ): Result<ChatTurnResponse> = withContext(Dispatchers.IO) {
        val cleanUrl = PairingLinkParser.normalizeServerUrl(baseUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("无效的服务器地址"))

        val payload = buildChatRequestBody(text, imageB64, tts, audioTiming, outfit)
        val request = buildRequest("$cleanUrl/api/mobile/chat", token)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        runCatching {
            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw ApiBusinessException(
                        extractErrorMessage(bodyStr) ?: "对话请求失败 (${response.code})"
                    )
                }
                val data = unwrapEnvelope(bodyStr)
                parseChatTurnData(data, cleanUrl, token)
            }
        }
    }

    override suspend fun uploadDiagnostic(baseUrl: String, token: String, payload: JSONObject): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = PairingLinkParser.normalizeServerUrl(baseUrl) ?: throw IOException("服务器地址无效")
                val request = buildRequest("$url/api/mobile/diagnostics", token)
                    .post(payload.toString().toRequestBody(jsonMediaType))
                    .build()
                val call = httpClient.newCall(request)
                call.timeout().timeout(10, TimeUnit.SECONDS)
                call.execute().use { response ->
                    if (!response.isSuccessful) throw ApiBusinessException("诊断报告上传失败", response.code)
                    val id = unwrapEnvelope(response.body?.string().orEmpty()).optString("report_id")
                    if (!id.matches(Regex("[a-f0-9]{12}"))) throw IOException("诊断报告回执无效")
                    id
                }
            }
        }

    override suspend fun sendControl(
        baseUrl: String,
        token: String,
        payload: JSONObject
    ): Result<ControlResponse> = withContext(Dispatchers.IO) {
        val cleanUrl = PairingLinkParser.normalizeServerUrl(baseUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("无效的服务器地址"))

        val request = buildRequest("$cleanUrl/api/mobile/control", token)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        runCatching {
            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw ApiBusinessException(
                        extractErrorMessage(bodyStr) ?: "控制指令失败 (${response.code})"
                    )
                }
                val data = if (bodyStr.isBlank()) JSONObject() else unwrapEnvelope(bodyStr)
                parseControlData(data, cleanUrl, token)
            }
        }
    }

    override fun openEventStream(baseUrl: String, token: String): Flow<SseEvent> {
        val url = PairingLinkParser.normalizeServerUrl(baseUrl)
            ?: return flow { emit(SseEvent.Disconnected("服务器地址无效")) }
        return if (url.toHttpUrlOrNull()?.host.orEmpty().endsWith(".trycloudflare.com", ignoreCase = true)) {
            openPolledEvents(url, token)
        } else {
            openSse(url, token)
        }
    }

    private fun openSse(cleanUrl: String, token: String): Flow<SseEvent> = callbackFlow {
        val request = buildRequest("$cleanUrl/api/mobile/events", token)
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

    private fun openPolledEvents(url: String, token: String): Flow<SseEvent> = flow {
        var cursor = ""
        while (currentCoroutineContext().isActive) {
            val request = buildRequest("$url/api/mobile/events-poll?cursor=${URLEncoder.encode(cursor, "UTF-8")}", token)
                .get()
                .build()
            val data = pollResponse(request)
            if (cursor.isEmpty()) emit(SseEvent.Connected)
            cursor = data.getString("cursor")
            val events = data.getJSONArray("events")
            for (index in 0 until events.length()) {
                val event = events.getJSONObject(index)
                parseSseEvent(event.getString("event"), event.getJSONObject("data").toString(), url, token)?.let { emit(it) }
            }
        }
    }.catch { emit(SseEvent.Disconnected("远程事件连接中断")) }

    private suspend fun pollResponse(request: Request, timeoutSeconds: Long = 30): JSONObject = suspendCancellableCoroutine { continuation ->
        val call = httpClient.newCall(request)
        call.timeout().timeout(timeoutSeconds, TimeUnit.SECONDS)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        val raw = it.body?.string().orEmpty()
                        if (!it.isSuccessful) {
                            throw ApiBusinessException(extractErrorMessage(raw) ?: "请求失败 (${it.code})", it.code)
                        }
                        unwrapEnvelope(raw)
                    }
                }
                continuation.resumeWith(result)
            }
        })
    }

    override fun buildAvatarUrl(baseUrl: String, token: String, mood: String): String? {
        val cleanUrl = PairingLinkParser.normalizeServerUrl(baseUrl) ?: return null
        val safeMood = URLEncoder.encode(mood.ifBlank { "neutral" }, StandardCharsets.UTF_8.name())
        val encodedToken = URLEncoder.encode(token, StandardCharsets.UTF_8.name())
        return "$cleanUrl/api/mobile/avatar/$safeMood?token=$encodedToken"
    }

    override fun resolveResourceUrl(baseUrl: String, token: String, rawUrl: String?): String? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isBlank()) return null
        if (trimmed.startsWith("data:")) return trimmed
        val full = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            val cleanBase = baseUrl.trimEnd('/')
            if (cleanBase.isBlank()) return null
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

    companion object {

        fun buildChatRequestBody(
            text: String,
            imageB64: String?,
            tts: Boolean = true,
            audioTiming: Boolean = false,
            outfit: StageOutfit = StageOutfit.MAID
        ): JSONObject {
            return JSONObject().apply {
                put("text", text)
                put("outfit", outfit.id)
                put("image_b64", if (imageB64.isNullOrBlank()) JSONObject.NULL else imageB64)
                put("tts", tts)
                if (tts) {
                    put("audio_stream", true)
                    put("early_tts", true)
                }
                if (tts && audioTiming) put("audio_timing", true)
            }
        }

        fun buildModeControlBody(mode: AppMode): JSONObject = JSONObject().apply {
            put("op", "mode")
            put("mode", mode.wireValue)
        }

        fun buildDraftControlBody(enabled: Boolean): JSONObject = JSONObject().apply {
            put("op", "draft")
            put("enabled", enabled)
        }

        fun buildPiModelControlBody(preset: PiModelPreset): JSONObject = JSONObject().apply {
            put("op", "pi_model")
            put("provider", preset.provider)
            put("model", preset.model)
            if (!preset.thinking.isNullOrBlank()) {
                put("thinking", preset.thinking)
            }
        }

        fun buildResetControlBody(): JSONObject = JSONObject().apply {
            put("op", "reset")
        }

        /**
         * Unwraps V3 envelope `{"ok": true, "data": {...}, "error": null}`.
         * When `ok == false`, throws ApiBusinessException carrying `error.message`.
         */
        fun unwrapEnvelope(rawBody: String): JSONObject {
            val trimmed = rawBody.trim()
            if (trimmed.isEmpty()) return JSONObject()
            val root = JSONObject(trimmed)
            if (root.has("ok")) {
                val ok = root.optBoolean("ok", false)
                if (!ok) {
                    val errMsg = extractErrorMessage(root) ?: "服务器返回业务错误"
                    throw ApiBusinessException(errMsg)
                }
                return root.optJSONObject("data") ?: JSONObject()
            }
            return root.optJSONObject("data") ?: root
        }

        fun extractErrorMessage(rawBody: String): String? {
            return runCatching { extractErrorMessage(JSONObject(rawBody)) }.getOrNull()
        }

        private fun extractErrorMessage(root: JSONObject): String? {
            val errObj = root.optJSONObject("error")
            if (errObj != null) {
                val msg = errObj.optString("message").ifBlank { errObj.optString("detail") }
                if (msg.isNotBlank()) return msg
            }
            val errStr = root.optString("error").takeIf { it.isNotBlank() && it != "null" }
            if (errStr != null && !errStr.startsWith("{")) return errStr
            val msgStr = root.optString("message").takeIf { it.isNotBlank() && it != "null" }
            return msgStr
        }

        fun parseBootstrapData(data: JSONObject, baseUrl: String, token: String): BootstrapPayload {
            val mode = AppMode.fromWire(
                data.optString("mode").ifBlank { data.optString("bot_mode") }
            )
            val draftEnabled = data.optBoolean("draft_enabled", data.optBoolean("draft", false))
            val state = data.optJSONObject("state")?.let { parseStatusState(it) } ?: KikimoraStatusState()
            val piModel = parsePiModel(data.optJSONObject("pi_model"))
            val usage = data.optJSONObject("usage")?.let { parseUsage(it) } ?: UsageSummary()
            val ttsAvailable = data.optBoolean("tts_available", true)

            val avatars = mutableMapOf<String, String>()
            data.optJSONObject("avatars")?.let { avObj ->
                val keys = avObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = avObj.optString(k).trim()
                    if (v.isNotBlank() && v != "null") {
                        resolveUrlStatic(baseUrl, token, v)?.let { avatars[k.lowercase()] = it }
                    }
                }
            }

            val rawHistory = data.optJSONArray("history")
                ?: data.optJSONArray("messages")
                ?: JSONArray()
            val messages = mutableListOf<ChatMessage>()
            for (i in 0 until rawHistory.length()) {
                rawHistory.optJSONObject(i)?.let {
                    messages.add(parseMessageObject(it, baseUrl, token))
                }
            }

            return BootstrapPayload(
                mode = mode,
                draftEnabled = draftEnabled,
                state = state,
                piModel = piModel,
                usage = usage,
                ttsAvailable = ttsAvailable,
                avatars = avatars,
                messages = messages
            )
        }

        fun parseChatTurnData(data: JSONObject, baseUrl: String, token: String): ChatTurnResponse {
            val message = parseAssistantReplyObject(data, baseUrl, token, isWakeup = false)
            val mode = data.optString("mode").takeIf { it.isNotBlank() && it != "null" }
                ?.let { AppMode.fromWire(it) }
            val stateObj = data.optJSONObject("state")
            val patch = stateObj?.let { jsonObjectToMap(it) } ?: emptyMap()
            val fullState = if (stateObj != null && stateObj.length() >= 4) {
                parseStatusState(stateObj)
            } else {
                null
            }
            val stageScene = StageScene.fromWire(data.optString("stage_scene"))
            return ChatTurnResponse(
                message = message,
                mode = mode,
                statePatch = patch,
                fullState = fullState,
                stageScene = stageScene
            )
        }

        fun parseControlData(data: JSONObject, baseUrl: String, token: String): ControlResponse {
            val mode = data.optString("mode")
                .ifBlank { data.optString("bot_mode") }
                .takeIf { it.isNotBlank() && it != "null" }
                ?.let { AppMode.fromWire(it) }

            val draftEnabled = when {
                data.has("draft_enabled") -> data.optBoolean("draft_enabled")
                data.has("draft") -> data.optBoolean("draft")
                data.has("enabled") -> data.optBoolean("enabled")
                else -> null
            }

            val piModel = data.optJSONObject("pi_model")?.let { parsePiModel(it) }

            val rawHistory = data.optJSONArray("history") ?: data.optJSONArray("messages")
            val history = rawHistory?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(parseMessageObject(it, baseUrl, token)) }
                    }
                }
            }

            val state = data.optJSONObject("state")?.let { parseStatusState(it) }

            return ControlResponse(
                mode = mode,
                draftEnabled = draftEnabled,
                piModel = piModel,
                history = history,
                state = state,
                needsBootstrapRefresh = history == null && mode != null,
                audioUrl = resolveUrlStatic(baseUrl, token, data.optString("audio_url")),
                audioStream = data.optJSONObject("audio_stream")?.let { parseAudioTurn(it, baseUrl) }
            )
        }

        fun parseSseEvent(
            eventName: String,
            rawData: String,
            baseUrl: String,
            token: String
        ): SseEvent? {
            val root = runCatching { JSONObject(rawData) }.getOrNull()
            // Some SSE payloads wrap payload in `data` or send flat JSON
            val json = root?.optJSONObject("data") ?: root
            val type = (root?.optString("type").orEmpty()
                .ifBlank { json?.optString("type").orEmpty() }
                .ifBlank { eventName }).lowercase()

            return when (type) {
                "tool_status", "status" -> {
                    val label = json?.optString("label")
                        ?.takeIf { it.isNotBlank() && it != "null" }
                        ?: json?.optString("text")?.takeIf { it.isNotBlank() && it != "null" }
                        ?: json?.optString("status")?.takeIf { it.isNotBlank() && it != "null" }
                        ?: json?.optString("message")?.takeIf { it.isNotBlank() && it != "null" }
                        ?: rawData
                    SseEvent.ToolStatus(label)
                }

                "reply_chunk", "mobile_reply_chunk", "chunk", "delta" -> {
                    val delta = json?.optString("chunk")
                        ?.takeIf { it.isNotEmpty() && it != "null" }
                        ?: json?.optString("delta")?.takeIf { it.isNotEmpty() && it != "null" }
                    val chunk = delta ?: json?.optString("text")?.takeIf { it.isNotEmpty() && it != "null" }
                        ?: return null
                    val kind = when (json?.optString("kind")?.lowercase()) {
                        "narration" -> SegmentKind.NARRATION
                        "speech" -> SegmentKind.SPEECH
                        else -> null
                    }
                    SseEvent.ReplyChunk(
                        messageId = json?.optString("turn_id")?.ifBlank { json.optString("id") }?.ifBlank { null },
                        chunk = chunk,
                        kind = kind,
                        mood = json?.optString("mood")?.ifBlank { null },
                        replacesPreview = (type == "reply_chunk" || type == "mobile_reply_chunk") && delta == null
                    )
                }

                "heartbeat_reply" -> json?.let {
                    runCatching { SseEvent.HeartbeatReply(parseHeartbeatItem(it, baseUrl, token)) }.getOrNull()
                }

                "wakeup_reply", "wakeup" -> {
                    val msgObj = json?.optJSONObject("message") ?: json ?: return null
                    SseEvent.WakeupReply(
                        parseAssistantReplyObject(msgObj, baseUrl, token, isWakeup = true)
                    )
                }

                "mobile_audio_update" -> json?.let { parseAudioTurn(it, baseUrl) }?.let { SseEvent.AudioUpdate(it) }
                "mobile_notebook_update" -> json?.optJSONObject("state")?.let { SseEvent.NotebookUpdate(parseStatusState(it)) }

                "bot_mode_update", "mode_update" -> {
                    val modeStr = json?.optString("bot_mode")
                        ?.ifBlank { json.optString("mode") }
                        ?.takeIf { it.isNotBlank() && it != "null" } ?: return null
                    SseEvent.BotModeUpdate(AppMode.fromWire(modeStr))
                }

                "chat_option_update", "draft_update" -> {
                    if (json == null) return null
                    val enabled = when {
                        json.has("draft_enabled") -> json.optBoolean("draft_enabled")
                        json.has("draft") -> json.optBoolean("draft")
                        json.has("enabled") -> json.optBoolean("enabled")
                        else -> return null
                    }
                    SseEvent.ChatOptionUpdate(enabled)
                }

                "pi_model_update" -> {
                    if (json == null) return null
                    val modelObj = json.optJSONObject("pi_model") ?: json
                    val parsedPresets = modelObj.optJSONArray("presets")?.let { parsePresetsArray(it) }
                    SseEvent.PiModelUpdate(
                        provider = modelObj.optString("provider").takeIf { it.isNotBlank() && it != "null" },
                        model = modelObj.optString("model")
                            .ifBlank { modelObj.optString("current") }
                            .takeIf { it.isNotBlank() && it != "null" },
                        label = modelObj.optString("label").takeIf { it.isNotBlank() && it != "null" },
                        thinking = modelObj.optString("thinking").takeIf { it.isNotBlank() && it != "null" },
                        presets = parsedPresets?.takeIf { it.isNotEmpty() }
                    )
                }

                "state", "state_update" -> {
                    if (json == null) return null
                    val stateObj = json.optJSONObject("state") ?: json
                    val runtime = json.has("companion")
                    val fields = jsonObjectToMap(stateObj).filterKeys { key ->
                        key != "companion" && !(runtime && json === stateObj && key == "mood")
                    }
                    SseEvent.PartialStateUpdate(fields, json.optString("mood").ifBlank { null })
                }

                "usage", "usage_update" -> {
                    val usageObj = json?.optJSONObject("usage") ?: json ?: return null
                    SseEvent.UsageUpdate(parseUsage(usageObj))
                }

                else -> null
            }
        }

        fun mergeStatusState(
            current: KikimoraStatusState,
            fields: Map<String, Any?>
        ): KikimoraStatusState {
            if (fields.isEmpty()) return current
            var next = current
            val extra = current.extraFields.toMutableMap()

            // If a nested `companion` JSONObject is present, flatten its keys first
            val flattened = linkedMapOf<String, Any?>()
            fields.forEach { (k, v) ->
                if (k.equals("companion", ignoreCase = true) && v is JSONObject) {
                    flattened.putAll(jsonObjectToMap(v))
                } else {
                    flattened[k] = v
                }
            }

            flattened.forEach { (key, rawVal) ->
                if (rawVal == null || rawVal == JSONObject.NULL) return@forEach
                val strVal = if (rawVal is JSONArray) {
                    (0 until rawVal.length()).mapNotNull { rawVal.optString(it).takeIf(String::isNotBlank) }.joinToString("、")
                } else rawVal.toString().trim()

                when (key) {
                    "场景", "scene" -> next = next.copy(scene = strVal)
                    "服装", "outfit" -> next = next.copy(outfit = strVal)
                    "心情", "mood" -> next = next.copy(mood = strVal)
                    "身体状态", "body", "physical_state" -> next = next.copy(physicalState = strVal)
                    "正在做的事情", "activity", "doing" -> next = next.copy(activity = strVal)
                    "天气", "weather" -> next = next.copy(weather = strVal)
                    "物品", "items" -> next = next.copy(items = strVal.ifBlank { "无" })
                    "此刻心声", "想法", "内心想法", "thought" -> next = next.copy(thought = strVal)
                    "好感度", "affection" -> {
                        val value = when (rawVal) {
                            is Number -> rawVal.toDouble()
                            else -> Regex("""\d+(?:\.\d+)?""").find(strVal)?.value?.toDoubleOrNull()
                        }
                        if (value != null && value.isFinite()) {
                            next = next.copy(affection = value.coerceIn(0.0, 100.0))
                        }
                    }
                    else -> {
                        if (key !in setOf("blush", "mode", "bot_mode", "type", "companion")) {
                            extra[key] = strVal
                        }
                    }
                }
            }

            return next.copy(extraFields = extra)
        }

        private fun parsePiModel(piObj: JSONObject?): PiModelConfig {
            if (piObj == null) return PiModelConfig()
            val presets = piObj.optJSONArray("presets")?.let { parsePresetsArray(it) }.orEmpty()
            val currentObj = piObj.optJSONObject("current")
            val provider = currentObj?.optString("provider")?.ifBlank { null }
                ?: piObj.optString("provider").ifBlank { null }
                ?: presets.firstOrNull()?.provider
                ?: "default"
            val model = currentObj?.optString("model")?.ifBlank { null }
                ?: piObj.optString("model").ifBlank { null }
                ?: piObj.optString("current").takeIf { it.isNotBlank() && !it.startsWith("{") }
                ?: presets.firstOrNull()?.model
                ?: "default"
            val thinking = currentObj?.optString("thinking")?.takeIf { it.isNotBlank() && it != "null" }
                ?: piObj.optString("thinking").takeIf { it.isNotBlank() && it != "null" }
                ?: presets.firstOrNull { it.provider == provider && it.model == model }?.thinking
            val label = currentObj?.optString("label")?.ifBlank { null }
                ?: piObj.optString("label").ifBlank { null }
                ?: presets.firstOrNull { it.provider == provider && it.model == model }?.label
                ?: model

            val effectivePresets = if (presets.isEmpty()) {
                listOf(PiModelPreset(label = label, provider = provider, model = model, thinking = thinking))
            } else {
                presets
            }
            return PiModelConfig(
                currentProvider = provider,
                currentModel = model,
                currentLabel = label,
                currentThinking = thinking,
                presets = effectivePresets
            )
        }

        private fun parsePresetsArray(arr: JSONArray): List<PiModelPreset> {
            val out = mutableListOf<PiModelPreset>()
            for (i in 0 until arr.length()) {
                when (val item = arr.opt(i)) {
                    is JSONObject -> {
                        val model = item.optString("model").ifBlank { item.optString("id") }
                        val provider = item.optString("provider").ifBlank { "default" }
                        val label = item.optString("label")
                            .ifBlank { item.optString("name") }
                            .ifBlank { model }
                        val thinking = item.optString("thinking")
                            .takeIf { it.isNotBlank() && it != "null" }
                        if (model.isNotBlank()) {
                            out.add(PiModelPreset(label, provider, model, thinking))
                        }
                    }
                    is String -> {
                        if (item.isNotBlank()) {
                            out.add(PiModelPreset(label = item, provider = "default", model = item))
                        }
                    }
                }
            }
            return out
        }

        private fun parseStatusState(obj: JSONObject): KikimoraStatusState {
            val empty = KikimoraStatusState(
                scene = "", outfit = "", mood = "", physicalState = "", activity = "",
                weather = "", items = "无", thought = "", affection = 80.0
            )
            return mergeStatusState(empty, jsonObjectToMap(obj))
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

        internal fun parseHeartbeatInbox(data: JSONObject, baseUrl: String, token: String): HeartbeatInbox {
            val items = data.getJSONArray("items")
            return HeartbeatInbox(data.getLong("cursor"), data.getInt("unread_count"),
                List(items.length()) { parseHeartbeatItem(items.getJSONObject(it), baseUrl, token) })
        }

        internal fun parseHeartbeatAck(data: JSONObject): Int = data.getInt("unread_count")

        internal fun parseHeartbeatItem(data: JSONObject, baseUrl: String, token: String): HeartbeatItem {
            require(data.getLong("seq") > 0 && data.getString("id").isNotBlank())
            return HeartbeatItem(
                seq = data.getLong("seq"),
                title = data.getString("title"),
                body = data.getString("body"),
                kind = data.getString("kind"),
                scene = StageScene.fromWire(data.optString("stage_scene")),
                message = parseAssistantReplyObject(data, baseUrl, token, isWakeup = true),
                audioPending = data.optBoolean("audio_pending")
            )
        }

        private fun parseAssistantReplyObject(
            obj: JSONObject,
            baseUrl: String,
            token: String,
            isWakeup: Boolean
        ): ChatMessage {
            val segments = parseSegments(obj, isFromUser = false)
            val audioRaw = obj.optString("audio_url", obj.optString("audioUrl"))
                .takeIf { it.isNotBlank() && it != "null" }
            val avatarRaw = obj.optString("avatar_url", obj.optString("avatarUrl"))
                .takeIf { it.isNotBlank() && it != "null" }
            val turnId = obj.optString("turn_id").takeIf { it.isNotBlank() && it != "null" }
            val msgId = obj.optString("id").takeIf { it.isNotBlank() && it != "null" }
                ?: turnId
                ?: UUID.randomUUID().toString()
            val actions = parseActionSequence(obj.optJSONArray("action_sequence")).ifEmpty {
                listOfNotNull(obj.optString("action").takeIf { it.isNotBlank() && it != "null" })
            }

            return ChatMessage(
                id = msgId,
                turnId = turnId,
                isFromUser = false,
                segments = segments,
                mood = obj.optString("mood").takeIf { it.isNotBlank() && it != "null" } ?: "neutral",
                blush = obj.optBoolean("blush", false),
                avatarUrl = resolveUrlStatic(baseUrl, token, avatarRaw),
                audioUrl = resolveUrlStatic(baseUrl, token, audioRaw),
                timestamp = obj.optString("timestamp").takeIf { it.isNotBlank() && it != "null" }
                    ?: currentTimeLabel(),
                isWakeup = isWakeup || obj.optBoolean("is_wakeup", false),
                actionSequence = actions,
                audioStream = obj.optJSONObject("audio_stream")?.let { parseAudioTurn(it, baseUrl) },
                historyVoice = obj.optBoolean("history_voice")
            )
        }

        private fun parseAudioTurn(obj: JSONObject, baseUrl: String): MobileAudioTurn? {
            val turnId = obj.optString("turn_id").takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,80}")) } ?: return null
            val expected = obj.optJSONArray("segment_indices") ?: return null
            val indices = (0 until expected.length()).map { expected.optInt(it, -1) }.filter { it >= 0 }.distinct().sorted()
            val rawClips = obj.optJSONArray("clips") ?: return null
            val clips = buildList {
                for (i in 0 until rawClips.length()) {
                    val entry = rawClips.optJSONObject(i) ?: continue
                    val index = entry.optInt("segment_index", -1)
                    val path = entry.optString("audio_url")
                    if (index in indices && path.matches(Regex("/api/mobile/audio/[a-f0-9]{32}\\.(wav|ogg)"))) {
                        add(MobileAudioClip(index, baseUrl.trimEnd('/') + path))
                    }
                }
            }.distinctBy { it.url }.sortedBy { it.segmentIndex }
            return MobileAudioTurn(turnId, indices, clips, obj.optBoolean("complete"))
        }

        private fun parseMessageObject(
            obj: JSONObject,
            baseUrl: String,
            token: String
        ): ChatMessage {
            val role = obj.optString("role").lowercase()
            val isFromUser = role == "user" || role == "master" || obj.optBoolean("is_user", false)
            if (!isFromUser) {
                return parseAssistantReplyObject(obj, baseUrl, token, isWakeup = obj.optBoolean("is_wakeup", false))
            }

            val segments = parseSegments(obj, isFromUser = true)
            val imgRaw = obj.optString("image_url")
                .ifBlank { obj.optString("image_b64") }
                .ifBlank { obj.optString("image") }
                .takeIf { it.isNotBlank() && it != "null" }

            return ChatMessage(
                id = obj.optString("id").takeIf { it.isNotBlank() && it != "null" }
                    ?: UUID.randomUUID().toString(),
                isFromUser = true,
                segments = segments,
                imageUriOrDataUrl = resolveUrlStatic(baseUrl, token, imgRaw),
                timestamp = obj.optString("timestamp").takeIf { it.isNotBlank() && it != "null" }
                    ?: currentTimeLabel()
            )
        }

        private fun parseSegments(obj: JSONObject, isFromUser: Boolean): List<MessageSegment> {
            val out = mutableListOf<MessageSegment>()
            val segArr = obj.optJSONArray("segments") ?: obj.optJSONArray("reply_segments") ?: obj.optJSONArray("blocks")
            if (segArr != null && segArr.length() > 0) {
                for (i in 0 until segArr.length()) {
                    val segObj = segArr.optJSONObject(i) ?: continue
                    val kindStr = segObj.optString("kind", segObj.optString("type")).lowercase()
                    val segText = segObj.optString("text", segObj.optString("content")).trim()
                    if (segText.isNotEmpty()) {
                        val kind = if (kindStr == "narration" || kindStr == "action") {
                            SegmentKind.NARRATION
                        } else {
                            SegmentKind.SPEECH
                        }
                        val startMs = segObj.optLong("audio_start_ms", -1L).takeIf { it >= 0L }
                        out.add(MessageSegment(kind, segText, startMs))
                    }
                }
            }
            if (out.isEmpty()) {
                val replyText = obj.optString("reply_text")
                    .ifBlank { obj.optString("text") }
                    .ifBlank { obj.optString("content") }
                    .trim()
                if (replyText.isNotEmpty()) {
                    out.addAll(splitNaturalSegments(replyText, isFromUser))
                }
            }
            return out
        }

        private fun parseActionSequence(arr: JSONArray?): List<String> {
            if (arr == null || arr.length() == 0) return emptyList()
            val out = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val item = arr.opt(i)
                when (item) {
                    is String -> if (item.isNotBlank()) out.add(item.trim())
                    is JSONObject -> {
                        val id = item.optString("action")
                            .ifBlank { item.optString("id") }
                            .ifBlank { item.optString("name") }
                            .trim()
                        if (id.isNotBlank()) out.add(id)
                    }
                }
            }
            return out
        }

        private fun jsonObjectToMap(obj: JSONObject): Map<String, Any?> {
            val map = linkedMapOf<String, Any?>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                map[key] = obj.opt(key)
            }
            return map
        }

        private fun resolveUrlStatic(baseUrl: String, token: String, rawUrl: String?): String? {
            val trimmed = rawUrl?.trim().orEmpty()
            if (trimmed.isBlank() || trimmed == "null") return null
            if (trimmed.startsWith("data:")) return trimmed
            val full = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                trimmed
            } else {
                val cleanBase = baseUrl.trimEnd('/')
                if (cleanBase.isBlank()) return null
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

        fun splitNaturalSegments(rawText: String, isFromUser: Boolean): List<MessageSegment> {
            if (isFromUser) {
                return listOf(MessageSegment(SegmentKind.SPEECH, rawText))
            }
            val trimmedRaw = rawText.trim()
            if (trimmedRaw.isEmpty()) {
                return emptyList()
            }
            val quoteRegex = Regex("""“([^“”]*)”|「([^「」]*)」|『([^『』]*)』""")
            if (quoteRegex.containsMatchIn(trimmedRaw)) {
                val out = mutableListOf<MessageSegment>()
                var cursor = 0
                quoteRegex.findAll(trimmedRaw).forEach { match ->
                    if (match.range.first > cursor) {
                        val plain = trimmedRaw.substring(cursor, match.range.first).trim()
                        if (plain.isNotEmpty()) {
                            splitBySentenceChunks(plain, limit = 88).forEach { chunk ->
                                out.add(MessageSegment(SegmentKind.NARRATION, chunk))
                            }
                        }
                    }
                    val speechInner = (match.groupValues[1].ifBlank {
                        match.groupValues[2].ifBlank { match.groupValues[3] }
                    }).trim()
                    if (speechInner.isNotEmpty()) {
                        val opener = match.value.first()
                        val closer = match.value.last()
                        splitBySentenceChunks(speechInner, limit = 86).forEach { chunk ->
                            out.add(MessageSegment(SegmentKind.SPEECH, "$opener$chunk$closer"))
                        }
                    }
                    cursor = match.range.last + 1
                }
                if (cursor < trimmedRaw.length) {
                    val tail = trimmedRaw.substring(cursor).trim()
                    if (tail.isNotEmpty()) {
                        splitBySentenceChunks(tail, limit = 88).forEach { chunk ->
                            out.add(MessageSegment(SegmentKind.NARRATION, chunk))
                        }
                    }
                }
                if (out.isNotEmpty()) return out
            }
            val regex = Regex("""（([^）]+)）|\(([^)]+)\)|\*([^*]+)\*""")
            val results = mutableListOf<MessageSegment>()
            var lastIdx = 0
            regex.findAll(trimmedRaw).forEach { match ->
                if (match.range.first > lastIdx) {
                    val speech = trimmedRaw.substring(lastIdx, match.range.first).trim()
                    if (speech.isNotEmpty()) {
                        splitBySentenceChunks(speech, limit = 88).forEach { chunk ->
                            results.add(MessageSegment(SegmentKind.SPEECH, chunk))
                        }
                    }
                }
                val narration = (match.groupValues[1].ifBlank {
                    match.groupValues[2].ifBlank { match.groupValues[3] }
                }).trim()
                if (narration.isNotEmpty()) {
                    splitBySentenceChunks(narration, limit = 88).forEach { chunk ->
                        results.add(MessageSegment(SegmentKind.NARRATION, chunk))
                    }
                }
                lastIdx = match.range.last + 1
            }
            if (lastIdx < trimmedRaw.length) {
                val tail = trimmedRaw.substring(lastIdx).trim()
                if (tail.isNotEmpty()) {
                    splitBySentenceChunks(tail, limit = 88).forEach { chunk ->
                        results.add(MessageSegment(SegmentKind.SPEECH, chunk))
                    }
                }
            }
            return if (results.isEmpty()) {
                splitBySentenceChunks(trimmedRaw, limit = 88).map { MessageSegment(SegmentKind.SPEECH, it) }
            } else {
                results
            }
        }

        private fun splitBySentenceChunks(text: String, limit: Int = 88): List<String> {
            val cleaned = text.trim()
            if (cleaned.isEmpty()) return emptyList()
            if (cleaned.length <= limit) return listOf(cleaned)
            val sentenceRegex = Regex(""".+?(?:[。！？!?…]+[”」』"']*|\n\s*\n|\z)""", RegexOption.DOT_MATCHES_ALL)
            val sentences = sentenceRegex.findAll(cleaned).map { it.value }.toList()
            if (sentences.isEmpty()) return listOf(cleaned)
            val chunks = mutableListOf<String>()
            val current = StringBuilder()
            for (sentence in sentences) {
                if (current.isNotEmpty() && current.length + sentence.length > limit) {
                    val part = current.toString().trim()
                    if (part.isNotEmpty()) chunks.add(part)
                    current.clear()
                }
                current.append(sentence)
            }
            val tail = current.toString().trim()
            if (tail.isNotEmpty()) chunks.add(tail)
            return chunks.ifEmpty { listOf(cleaned) }
        }

        fun currentTimeLabel(): String {
            return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        }
    }
}
