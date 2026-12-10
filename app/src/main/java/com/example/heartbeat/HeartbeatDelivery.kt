package com.example.heartbeat

import android.content.Context
import com.example.data.BackendApiClient
import com.example.data.model.HeartbeatItem
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object HeartbeatDelivery {
    private val lock = Mutex()

    // Inbox sequences belong to the pairing, and both routes use the same token.
    private fun cursorKey(token: String): String = "lastNotifiedSeq:" +
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }

    internal fun nextItems(items: List<HeartbeatItem>, lastNotifiedSeq: Long): List<HeartbeatItem> =
        items.sortedBy { it.seq }.filter { it.seq > lastNotifiedSeq }.distinctBy { it.seq }
            .takeWhile { !it.audioPending }

    suspend fun notifyInbox(context: Context, api: BackendApiClient, base: String, token: String,
                            test: HeartbeatItem? = null): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val notifications = HeartbeatNotifications(context)
            notifications.createChannels()
            if (!notifications.alertsAllowed()) return@withLock false
            val prefs = context.getSharedPreferences("heartbeat_delivery", Context.MODE_PRIVATE)
            val key = cursorKey(token)
            var last = prefs.getLong(key, 0)
            val items = api.heartbeatInbox(base, token, last, unreadOnly = true).items
            var testPosted = test != null && test.seq <= last
            for (item in nextItems(items, last)) {
                if (!notifications.post(item)) break
                last = item.seq
                check(prefs.edit().putLong(key, last).commit()) { "无法保存通知游标" }
                if (test?.seq == last) testPosted = true
            }
            testPosted
        }
    }

    suspend fun acknowledge(context: Context, api: BackendApiClient, base: String, token: String,
                            items: List<HeartbeatItem>) = lock.withLock {
        api.ackHeartbeat(base, token, items.map { it.message.id })
        val notifications = HeartbeatNotifications(context)
        items.forEach { notifications.dismiss(it.message.id) }
    }
}
