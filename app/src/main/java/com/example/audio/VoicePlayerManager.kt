package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.SystemClock
import com.example.data.model.MessageSegment
import com.example.data.model.MobileAudioTurn
import com.example.util.AppDiagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class VoicePlaybackState(
    val activeMessageId: String? = null,
    val isPlaying: Boolean = false,
    val isPreparing: Boolean = false,
    val progress: Float = 0f,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val segmentIndex: Int? = null,
    val durationLabel: String = "",
    val failedMessageId: String? = null,
    val errorMessage: String? = null
)

interface VoicePlayer {
    val state: StateFlow<VoicePlaybackState>
    fun togglePlay(messageId: String, audioUrl: String, authToken: String = "")
    fun play(messageId: String, audioUrl: String, authToken: String = "")
    fun playAutoOnce(messageId: String, audioUrl: String, authToken: String = "")
    fun playStream(
        messageId: String, audio: MobileAudioTurn, authToken: String, auto: Boolean,
        stageSegments: List<MessageSegment>? = null
    )
    fun updateStream(messageId: String, audio: MobileAudioTurn)
    fun stop()
    fun release()
}

/**
 * Single shared native MediaPlayer manager for V3 PC-synthesized TTS audio.
 * Supports Bearer auth headers, mutual exclusion, single-shot auto-play tracking per message,
 * manual replay regardless of auto-play toggle, and retry on playback errors.
 */
class VoicePlayerManager(private val context: Context) : VoicePlayer {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val clipCacheDir: File by lazy {
        File(context.cacheDir, "voice_clips").apply { mkdirs() }
    }
    private var mediaPlayer: MediaPlayer? = null
    private var tickerJob: Job? = null
    private var stageHoldJob: Job? = null
    private var prepareJob: Job? = null
    private var prepareTimeoutJob: Job? = null
    private var playbackToken: Long = 0L
    private val autoPlayedMessageIds = mutableSetOf<String>()
    private data class StreamPlayback(
        val messageId: String,
        val authToken: String,
        var audio: MobileAudioTurn,
        val stageSegments: List<MessageSegment>?,
        var nextClip: Int = 0,
        var stageIndex: Int = 0,
        var voicedPageStartedAt: Long? = null
    )
    private val prefetchedUrls = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private var stream: StreamPlayback? = null

    private val _state = MutableStateFlow(VoicePlaybackState())
    override val state: StateFlow<VoicePlaybackState> = _state.asStateFlow()

    override fun togglePlay(messageId: String, audioUrl: String, authToken: String) {
        if (!isPlayableAudioUrl(audioUrl)) return
        val current = _state.value
        if (current.activeMessageId == messageId && (current.isPlaying || current.isPreparing)) {
            stop()
            return
        }
        play(messageId, audioUrl, authToken)
    }

    override fun playAutoOnce(messageId: String, audioUrl: String, authToken: String) {
        if (!isPlayableAudioUrl(audioUrl)) return
        if (!autoPlayedMessageIds.add(messageId)) return
        play(messageId, audioUrl, authToken)
    }

    override fun play(messageId: String, audioUrl: String, authToken: String) {
        if (!isPlayableAudioUrl(audioUrl)) return
        stop()
        prepareClip(messageId, audioUrl, authToken)
    }

    override fun playStream(
        messageId: String, audio: MobileAudioTurn, authToken: String, auto: Boolean,
        stageSegments: List<MessageSegment>?
    ) {
        if (auto && !autoPlayedMessageIds.add(messageId)) return
        stop()
        stream = StreamPlayback(messageId, authToken, audio, stageSegments?.takeIf { it.isNotEmpty() })
        _state.value = VoicePlaybackState(activeMessageId = messageId)
        advanceStream()
    }

    override fun updateStream(messageId: String, audio: MobileAudioTurn) {
        val current = stream?.takeIf { it.messageId == messageId && it.audio.turnId == audio.turnId } ?: return
        current.audio = audio
        prefetchUpcomingClips(current)
        if (mediaPlayer == null) advanceStream()
    }

    private fun prefetchUpcomingClips(current: StreamPlayback) {
        val upcoming = current.audio.clips.drop(current.nextClip).take(2)
        for (clip in upcoming) {
            if (!isRemoteHttpUrl(clip.url)) continue
            if (!prefetchedUrls.add(clip.url)) continue
            scope.launch(Dispatchers.IO) {
                runCatching { downloadToCache(clip.url, current.authToken) }
                    .onFailure { prefetchedUrls.remove(clip.url) }
            }
        }
    }

    private fun advanceStream() {
        val current = stream ?: return
        if (stageHoldJob != null) return
        val stage = current.stageSegments
        if (stage != null) {
            advanceStageStream(current, stage)
            return
        }
        val clip = current.audio.clips.getOrNull(current.nextClip)
        if (clip != null) {
            current.nextClip++
            prefetchUpcomingClips(current)
            prepareClip(current.messageId, clip.url, current.authToken, clip.segmentIndex)
        } else if (current.audio.complete) {
            if (current.nextClip == 0) fail(current.messageId, "本轮没有可播放的语音") else stop()
        } else {
            _state.value = _state.value.copy(isPlaying = false, isPreparing = true, durationLabel = "等待语音…")
        }
    }

    private fun advanceStageStream(current: StreamPlayback, segments: List<MessageSegment>) {
        val index = current.stageIndex
        val segment = segments.getOrNull(index)
        if (segment == null) {
            stop()
            return
        }

        val clip = current.audio.clips.getOrNull(current.nextClip)
        _state.value = VoicePlaybackState(activeMessageId = current.messageId, isPreparing = true, segmentIndex = index)
        if (clip?.segmentIndex == index) {
            if (current.voicedPageStartedAt == null) current.voicedPageStartedAt = SystemClock.elapsedRealtime()
            current.nextClip++
            prefetchUpcomingClips(current)
            prepareClip(current.messageId, clip.url, current.authToken, index)
            return
        }
        // Clips arrive in segment order. A later clip or the final snapshot closes this segment.
        if (clip == null && !current.audio.complete && index in current.audio.segmentIndices) return

        val startedAt = current.voicedPageStartedAt
        val hasUpcomingSpeech = current.audio.segmentIndices.any { it > index }
        val holdMs = when {
            startedAt != null -> (1450L - (SystemClock.elapsedRealtime() - startedAt)).coerceAtLeast(550L)
            index == segments.lastIndex -> 550L
            index == 0 && hasUpcomingSpeech -> segment.readingDurationMs.coerceAtMost(2400L)
            hasUpcomingSpeech -> segment.readingDurationMs.coerceAtMost(3400L)
            else -> segment.readingDurationMs
        }
        stageHoldJob = scope.launch {
            delay(holdMs)
            stageHoldJob = null
            current.stageIndex++
            current.voicedPageStartedAt = null
            advanceStream()
        }
    }

    private fun prepareClip(messageId: String, audioUrl: String, authToken: String, segmentIndex: Int? = null) {
        releasePlayerInternal()
        val token = ++playbackToken
        val previousSegment = _state.value.segmentIndex.takeIf { _state.value.activeMessageId == messageId }

        _state.value = VoicePlaybackState(
            activeMessageId = messageId,
            isPlaying = false,
            isPreparing = true,
            progress = 0f,
            segmentIndex = previousSegment,
            durationLabel = "加载中…",
            failedMessageId = null,
            errorMessage = null
        )

        val isRemote = isRemoteHttpUrl(audioUrl)
        if (isRemote) {
            prepareJob = scope.launch {
                val cached = try {
                    withContext(Dispatchers.IO) { downloadToCache(audioUrl, authToken) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    if (token == playbackToken) {
                        AppDiagnostics.record(AppDiagnostics.Event.AUDIO_FAILED, error)
                        fail(messageId, "语音下载失败，点按重试")
                    }
                    return@launch
                }
                if (token != playbackToken) return@launch
                startMediaPlayer(
                    token = token,
                    messageId = messageId,
                    segmentIndex = segmentIndex,
                    isRemote = true,
                    cachedFile = cached
                ) { mp -> mp.setDataSource(cached.absolutePath) }
            }
        } else {
            startMediaPlayer(
                token = token,
                messageId = messageId,
                segmentIndex = segmentIndex,
                isRemote = false,
                cachedFile = null
            ) { mp -> mp.setDataSource(context, Uri.parse(audioUrl)) }
        }
    }

    private fun startMediaPlayer(
        token: Long,
        messageId: String,
        segmentIndex: Int?,
        isRemote: Boolean,
        cachedFile: File?,
        bindDataSource: (MediaPlayer) -> Unit
    ) {
        runCatching {
            MediaPlayer().also { mediaPlayer = it }.apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                bindDataSource(this)
                setOnPreparedListener { mp ->
                    if (token != playbackToken || mediaPlayer !== mp) return@setOnPreparedListener
                    prepareTimeoutJob?.cancel()
                    prepareTimeoutJob = null
                    val totalMs = runCatching {
                        mp.start()
                        mp.duration.coerceAtLeast(0)
                    }.getOrElse { error ->
                        if (isRemote) AppDiagnostics.record(AppDiagnostics.Event.AUDIO_FAILED, error)
                        fail(messageId, "语音启动失败，点按重试")
                        return@setOnPreparedListener
                    }
                    if (isRemote) AppDiagnostics.record(AppDiagnostics.Event.AUDIO_PLAYING)
                    _state.value = VoicePlaybackState(
                        activeMessageId = messageId,
                        isPlaying = true,
                        isPreparing = false,
                        progress = 0f,
                        durationMs = totalMs.toLong(),
                        segmentIndex = segmentIndex,
                        durationLabel = if (totalMs > 0) formatSeconds(totalMs) else ""
                    )
                    startRealProgressTicker(messageId, mp)
                }
                setOnCompletionListener { mp ->
                    if (token != playbackToken || mediaPlayer !== mp) return@setOnCompletionListener
                    prepareTimeoutJob?.cancel()
                    prepareTimeoutJob = null
                    if (stream == null) {
                        // Inside MediaPlayer.apply, an unqualified stop() targets the native player.
                        this@VoicePlayerManager.stop()
                    } else {
                        releasePlayerInternal()
                        advanceStream()
                    }
                }
                setOnErrorListener { mp, what, extra ->
                    if (token == playbackToken && mediaPlayer === mp) {
                        prepareTimeoutJob?.cancel()
                        prepareTimeoutJob = null
                        cachedFile?.delete()
                        if (isRemote) AppDiagnostics.record(AppDiagnostics.Event.AUDIO_FAILED)
                        fail(messageId, "语音播放失败 ($what/$extra)，点按重试")
                    }
                    true
                }
                prepareTimeoutJob = scope.launch {
                    delay(PREPARE_TIMEOUT_MS)
                    if (token == playbackToken && mediaPlayer === this@apply) {
                        if (isRemote) AppDiagnostics.record(AppDiagnostics.Event.AUDIO_FAILED)
                        fail(messageId, "语音加载超时，点按重试")
                    }
                }
                prepareAsync()
            }
        }.onFailure { error ->
            if (isRemote) AppDiagnostics.record(AppDiagnostics.Event.AUDIO_FAILED, error)
            fail(messageId, "无法加载语音，点按重试")
        }
    }

    private fun downloadToCache(audioUrl: String, authToken: String): File {
        val ext = if (audioUrl.substringBefore('?').endsWith(".wav", ignoreCase = true)) "wav" else "ogg"
        val target = File(clipCacheDir, "${sha256Hex(audioUrl)}.$ext")
        if (target.isFile && target.length() > 0L) {
            target.setLastModified(System.currentTimeMillis())
            return target
        }
        val reqBuilder = Request.Builder().url(audioUrl).get()
        if (authToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $authToken")
        }
        val temp = File(clipCacheDir, "${target.name}.${System.nanoTime()}.tmp")
        try {
            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code}")
                }
                val body = response.body ?: throw IOException("Empty audio response")
                body.byteStream().use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                }
            }
            if (!temp.isFile || temp.length() <= 0L) {
                throw IOException("Empty audio file")
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            pruneClipCache()
            return target
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }

    private fun pruneClipCache() {
        val files = clipCacheDir.listFiles { f -> f.isFile && !f.name.endsWith(".tmp") } ?: return
        if (files.size <= MAX_CACHED_CLIPS) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_CACHED_CLIPS)
            .forEach { it.delete() }
    }

    private fun fail(messageId: String, message: String) {
        stop()
        _state.value = VoicePlaybackState(failedMessageId = messageId, errorMessage = message)
    }

    override fun stop() {
        stream = null
        prefetchedUrls.clear()
        stageHoldJob?.cancel()
        stageHoldJob = null
        releasePlayerInternal()
        _state.value = VoicePlaybackState()
    }

    override fun release() {
        stop()
        autoPlayedMessageIds.clear()
        scope.cancel()
    }

    private fun releasePlayerInternal() {
        playbackToken++
        prepareJob?.cancel()
        prepareJob = null
        prepareTimeoutJob?.cancel()
        prepareTimeoutJob = null
        tickerJob?.cancel()
        tickerJob = null
        val player = mediaPlayer
        mediaPlayer = null
        if (player != null) runCatching { player.release() }
    }

    private fun startRealProgressTicker(messageId: String, player: MediaPlayer) {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive && mediaPlayer === player) {
                val pos = runCatching { player.currentPosition }.getOrNull() ?: break
                val dur = runCatching { player.duration }.getOrDefault(0).coerceAtLeast(0)
                _state.value = _state.value.copy(
                    activeMessageId = messageId,
                    isPlaying = true,
                    isPreparing = false,
                    progress = if (dur > 0) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f,
                    durationMs = dur.toLong(),
                    positionMs = pos.toLong().coerceAtLeast(0),
                    durationLabel = if (dur > 0) formatSeconds((dur - pos).coerceAtLeast(0)) else ""
                )
                delay(80L)
            }
        }
    }

    companion object {
        private const val PREPARE_TIMEOUT_MS = 12_000L
        private const val MAX_CACHED_CLIPS = 60

        fun isRemoteHttpUrl(url: String): Boolean {
            val trimmed = url.trim()
            return trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
        }

        private fun sha256Hex(input: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        fun isPlayableAudioUrl(url: String?): Boolean {
            val trimmed = url?.trim().orEmpty()
            if (trimmed.isBlank()) return false
            if (trimmed.startsWith("demo://", ignoreCase = true)) return false
            return LocalPetAudio.isLocalAudio(trimmed) ||
                trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) ||
                trimmed.startsWith("content://", ignoreCase = true) ||
                trimmed.startsWith("file://", ignoreCase = true)
        }

        private fun formatSeconds(ms: Int): String {
            val secs = ((ms + 500) / 1000).coerceAtLeast(0)
            val m = secs / 60
            val s = secs % 60
            return if (m > 0) "$m:${s.toString().padStart(2, '0')}" else "${secs}″"
        }
    }
}
