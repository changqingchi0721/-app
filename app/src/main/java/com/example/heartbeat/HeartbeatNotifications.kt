package com.example.heartbeat

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.MainActivity
import com.example.R
import com.example.data.model.HeartbeatItem
import kotlinx.coroutines.withTimeoutOrNull

internal class HeartbeatNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        manager.createNotificationChannel(NotificationChannel(ALERTS, "自主唤醒提醒", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
        })
        manager.createNotificationChannel(NotificationChannel(KEEPALIVE, "实时陪伴状态", NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        })
    }

    fun alertsAllowed(): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) && NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 26 || manager.getNotificationChannel(ALERTS)?.importance != NotificationManager.IMPORTANCE_NONE)

    suspend fun post(item: HeartbeatItem): Boolean {
        if (!alertsAllowed()) return false
        val message = item.message
        val intent = Intent(context, MainActivity::class.java).apply {
            action = OPEN_HEARTBEAT
            data = Uri.Builder().scheme("qiqi-heartbeat").authority("inbox").appendPath(message.id).build()
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("seq", item.seq)
            putExtra("id", message.id)
            putExtra("turn_id", message.turnId)
        }
        val tap = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val avatar = message.avatarUrl?.let { url ->
            withTimeoutOrNull(900) {
                val request = ImageRequest.Builder(context).data(url).size(128).allowHardware(false).build()
                (Coil.imageLoader(context).execute(request) as? SuccessResult)?.drawable
            }
        } ?: ContextCompat.getDrawable(context, R.mipmap.ic_launcher)
        val alert = NotificationCompat.Builder(context, ALERTS)
            .setSmallIcon(R.drawable.ic_heartbeat_notification)
            .setContentTitle(item.title)
            .setContentText(item.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(item.body))
            .setLargeIcon(avatar?.toBitmap(128, 128))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_VIBRATE)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        return try {
            if (!alertsAllowed()) return false
            manager.notify(message.id, ALERT_ID, alert)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun dismiss(id: String) = manager.cancel(id, ALERT_ID)

    fun ongoing(): Notification = NotificationCompat.Builder(context, KEEPALIVE)
        .setSmallIcon(R.drawable.ic_heartbeat_notification)
        .setContentTitle("奇奇莫拉陪伴中")
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setSilent(true)
        .setOngoing(true)
        .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
        .build()

    companion object {
        const val ALERTS = "qiqi_heartbeat_alerts"
        const val KEEPALIVE = "qiqi_heartbeat_keepalive"
        const val KEEPALIVE_ID = 1402
        const val OPEN_HEARTBEAT = "com.example.action.OPEN_HEARTBEAT"
        private const val ALERT_ID = 1401
    }
}
