package com.mickstarify.zooforzotero.ZoteroStorage.Downloads

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import com.mickstarify.zooforzotero.R

/**
 * The notification the downloads' worker runs under (AttachmentDownloadWorker): a
 * foreground service's, so Android lets the round go on while the app is away, and the
 * user sees it there too. "Downloading attachments · 3 of 12", a progress bar, Stop.
 * A tap opens the app. Without the notification permission (Android 13+) the work still
 * runs; the notification just isn't shown.
 */
object DownloadNotification {
    private const val CHANNEL = "downloads"
    private const val ID = 4201

    /** What the worker passes to setForeground for [done] of [total] files (0 of 0: not counted yet). */
    fun foregroundInfo(context: Context, done: Int, total: Int): ForegroundInfo {
        createChannel(context)
        val stop = PendingIntent.getBroadcast(
            context, 0, Intent(context, StopDownloadsReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(context.getString(R.string.downloads_notification_title))
            .setContentText(if (total > 0) context.getString(R.string.downloads_notification_progress, minOf(done + 1, total), total) else null)
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, context.getString(R.string.stop_downloads), stop)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(ID, notification)
        }
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.downloads_channel), NotificationManager.IMPORTANCE_LOW).apply {
                description = context.getString(R.string.downloads_channel_description)
            }
        )
    }
}

/** The notification's Stop: as Stop downloads in the sync dialog (AttachmentDownloads.stop). */
class StopDownloadsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AttachmentDownloads.stop(context)
    }
}
