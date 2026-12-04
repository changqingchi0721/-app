package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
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

data class VoicePlaybackState(
    val activeMessageId: String? = null,
    val isPlaying: Boolean = false,
    val isPreparing: Boolean = false,
    val progress: Float = 0f,
    val durationMs: Long = 0L,
    val durationLabel: String = "",
    val failedMessageId: String? = null,
    val errorMessage: String? = null
)

interface VoicePlayer {
    val state: StateFlow<VoicePlaybackState>
    fun togglePlay(messageId: String, audioUrl: String, authToken: String = "")
    fun play(messageId: String, audioUrl: String, authToken: String = "")
    fun playAutoOnce(messageId: String, audioUrl: String, authToken: String = "")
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
    private var mediaPlayer: MediaPlayer? = null
    private var tickerJob: Job? = null
    private val autoPlayedMessageIds = mutableSetOf<String>()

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
        releasePlayerInternal()

        _state.value = VoicePlaybackState(
            activeMessageId = messageId,
            isPlaying = false,
            isPreparing = true,
            progress = 0f,
            durationLabel = "加载中…",
            failedMessageId = null,
            errorMessage = null
        )

        runCatching {
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                val headers = if (authToken.isNotBlank() && !LocalPetAudio.isLocalAudio(audioUrl)) {
                    mapOf("Authorization" to "Bearer $authToken")
                } else {
                    emptyMap()
                }
                setDataSource(context, Uri.parse(audioUrl), headers)
                setOnPreparedListener { mp ->
                    mp.start()
                    val totalMs = mp.duration.coerceAtLeast(1)
                    _state.value = VoicePlaybackState(
                        activeMessageId = messageId,
                        isPlaying = true,
                        isPreparing = false,
                        progress = 0f,
                        durationMs = totalMs.toLong(),
                        durationLabel = formatSeconds(totalMs)
                    )
                    startRealProgressTicker(messageId, mp)
                }
                setOnCompletionListener {
                    releasePlayerInternal()
                    _state.value = VoicePlaybackState()
                }
                setOnErrorListener { _, what, extra ->
                    releasePlayerInternal()
                    _state.value = VoicePlaybackState(
                        failedMessageId = messageId,
                        errorMessage = "语音播放失败 ($what/$extra)，点按重试"
                    )
                    true
                }
                prepareAsync()
            }
            mediaPlayer = player
        }.onFailure { err ->
            releasePlayerInternal()
            _state.value = VoicePlaybackState(
                failedMessageId = messageId,
                errorMessage = "无法加载语音：${err.localizedMessage ?: "点按重试"}"
            )
        }
    }

    override fun stop() {
        releasePlayerInternal()
        _state.value = VoicePlaybackState()
    }

    override fun release() {
        releasePlayerInternal()
        autoPlayedMessageIds.clear()
        scope.cancel()
    }

    private fun releasePlayerInternal() {
        tickerJob?.cancel()
        tickerJob = null
        mediaPlayer?.let { mp ->
            runCatching {
                if (mp.isPlaying) mp.stop()
                mp.reset()
                mp.release()
            }
        }
        mediaPlayer = null
    }

    private fun startRealProgressTicker(messageId: String, player: MediaPlayer) {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                val playing = runCatching { player.isPlaying }.getOrDefault(false)
                if (!playing) break
                val pos = runCatching { player.currentPosition }.getOrDefault(0)
                val dur = runCatching { player.duration }.getOrDefault(1).coerceAtLeast(1)
                _state.value = _state.value.copy(
                    activeMessageId = messageId,
                    isPlaying = true,
                    isPreparing = false,
                    progress = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f),
                    durationMs = dur.toLong(),
                    durationLabel = formatSeconds((dur - pos).coerceAtLeast(0))
                )
                delay(80L)
            }
        }
    }

    companion object {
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
