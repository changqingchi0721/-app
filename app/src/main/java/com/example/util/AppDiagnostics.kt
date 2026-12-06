package com.example.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.AtomicFile
import com.example.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Only app lifecycle markers and stack locations. Exception messages and request data are excluded. */
object AppDiagnostics {
    enum class Event {
        ACTIVITY_START, STAGE_FULL, STAGE_SPLIT, CHAT_START, REPLY_FIRST_VISIBLE, REPLY_FINAL,
        REPLY_ACTION_QUEUED, REPLY_ACTION_FRAME, REPLY_ACTION_FALLBACK, AUDIO_PLAYING, AUDIO_FAILED, UNCAUGHT
    }

    private val lock = Any()
    private val events = ArrayDeque<JSONObject>()
    private var storage: AtomicFile? = null

    fun install(context: Context) = synchronized(lock) {
        if (storage != null) return@synchronized
        val file = AtomicFile(File(context.noBackupFilesDir, "mobile-diagnostics.json"))
        storage = file
        runCatching {
            val saved = JSONArray(file.readFully().toString(Charsets.UTF_8))
            for (index in maxOf(0, saved.length() - 24) until saved.length()) {
                saved.optJSONObject(index)?.let(events::addLast)
            }
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler() ?: return@synchronized
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                record(Event.UNCAUGHT, error)
            } finally {
                previous.uncaughtException(thread, error)
            }
        }
    }

    fun record(event: Event, error: Throwable? = null) = synchronized(lock) {
        val file = storage ?: return@synchronized
        runCatching {
            val entry = JSONObject()
                .put("event", event.name.lowercase())
                .put("at", System.currentTimeMillis())
            if (error != null) {
                val frames = JSONArray()
                error.stackTrace.take(16).forEach { frame ->
                    frames.put(JSONObject()
                        .put("class", stackName(frame.className))
                        .put("method", stackName(frame.methodName))
                        .put("line", frame.lineNumber.coerceIn(-2, 10_000_000)))
                }
                entry.put("error_type", stackName(error.javaClass.name)).put("frames", frames)
            }
            events.addLast(entry)
            val crashes = events.filter { it.optString("event") == "uncaught" }.takeLast(2)
            val recent = events.filter { it.optString("event") != "uncaught" }.takeLast(22)
            events.clear()
            events.addAll((crashes + recent).sortedBy { it.optLong("at") })
            val stream = file.startWrite()
            try {
                stream.write(JSONArray(events.toList()).toString().toByteArray(Charsets.UTF_8))
                file.finishWrite(stream)
            } catch (error: Exception) {
                file.failWrite(stream)
            }
        }
    }

    private val stackPattern = Regex("[A-Za-z_$][A-Za-z0-9_.$<>-]{0,159}")
    private fun stackName(value: String): String =
        if (value == "<init>" || value == "<clinit>" || stackPattern.matches(value)) value else "unknown"

    fun report(context: Context): JSONObject {
        val activityManager = context.getSystemService(ActivityManager::class.java)
        val exits = JSONArray()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                activityManager?.getHistoricalProcessExitReasons(context.packageName, 0, 6)?.forEach { exit ->
                    exits.put(JSONObject()
                        .put("at", exit.timestamp)
                        .put("reason", exit.reason)
                        .put("status", exit.status)
                        .put("pss_kb", exit.pss.coerceAtLeast(0L))
                        .put("rss_kb", exit.rss.coerceAtLeast(0L)))
                }
            }
        }
        return JSONObject()
            .put("schema", 1)
            .put("app_version", BuildConfig.VERSION_NAME)
            .put("sdk", Build.VERSION.SDK_INT)
            .put("heap_class_mb", activityManager?.largeMemoryClass ?: 0)
            .put("events", synchronized(lock) { JSONArray(events.toList()) })
            .put("exits", exits)
    }
}
