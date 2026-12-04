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
    val durationLabel: String = ""
)

/**
 * Single shared native MediaPlayer manager for Kikimora voice clips.
 * Immune to mobile browser autoplay restrictions; ensures clean mutual exclusion between cards.
 */
class VoicePlayerManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaPlayer: MediaPlayer? = null
    private var tickerJob: Job? = null

    private val _state = MutableStateFlow(VoicePlaybackState())
    val state: StateFlow<VoicePlaybackState> = _state.asStateFlow()

    fun togglePlay(messageId: String, audioUrl: String, authToken: String = "") {
        val current = _state.value
        if (current.activeMessageId == messageId && (current.isPlaying || current.isPreparing)) {
            stop()
            return
        }
        play(messageId, audioUrl, authToken)
    }

    fun play(messageId: String, audioUrl: String, authToken: String = "") {
        stop()
        if (audioUrl.startsWith("demo://")) {
            playDemoVoiceProgress(messageId)
            return
        }

        _state.value = VoicePlaybackState(
            activeMessageId = messageId,
            isPlaying = false,
            isPreparing = true,
            progress = 0f,
            durationLabel = "加载中"
        )

        runCatching {
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                val headers = if (authToken.isNotBlank()) {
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
                        durationLabel = formatSeconds(totalMs)
                    )
                    startRealProgressTicker(messageId, mp)
                }
                setOnCompletionListener {
                    stop()
                }
                setOnErrorListener { _, _, _ ->
                    stop()
                    true
                }
                prepareAsync()
            }
            mediaPlayer = player
        }.onFailure {
            stop()
        }
    }

    fun stop() {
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
        _state.value = VoicePlaybackState()
    }

    fun release() {
        stop()
        scope.cancel()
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
                    durationLabel = formatSeconds(dur - pos)
                )
                delay(80L)
            }
        }
    }

    private fun playDemoVoiceProgress(messageId: String) {
        val totalMs = 3600
        tickerJob?.cancel()
        tickerJob = scope.launch {
            var elapsed = 0
            while (isActive && elapsed <= totalMs) {
                val p = (elapsed.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
                _state.value = VoicePlaybackState(
                    activeMessageId = messageId,
                    isPlaying = true,
                    isPreparing = false,
                    progress = p,
                    durationLabel = formatSeconds((totalMs - elapsed).coerceAtLeast(0))
                )
                delay(75L)
                elapsed += 75
            }
            _state.value = VoicePlaybackState()
        }
    }

    private fun formatSeconds(ms: Int): String {
        val secs = ((ms + 500) / 1000).coerceAtLeast(0)
        val m = secs / 60
        val s = secs % 60
        return if (m > 0) "$m:${s.toString().padStart(2, '0')}" else "${secs}″"
    }
}
