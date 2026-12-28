package yos.music.player.data.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import yos.music.player.MainActivity
import yos.music.player.R

class DownloadForegroundService : Service() {

    @Volatile private var inForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        inForeground = false
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel(this)
        when (intent?.action) {
            ACTION_PAUSE_ALL, ACTION_CANCEL_ALL -> {
                if (!inForeground) {
                    startForegroundSafe(buildProgressNotification(this, null, 1, 0, 1, 0))
                }
                // The batch may still be queued behind startup reconciliation. Keep the
                // service alive until it is actually stopped. Do not stop a newer request.
                OfflineDownloadManager.stopFromNotification(intent.action == ACTION_CANCEL_ALL) {
                    if (inForeground && OfflineDownloadManager.summary.value.activeCount == 0) {
                        stopSelfResult(startId)
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                val completed = intent.getIntExtra(EXTRA_COMPLETED_IN_BATCH, 0)
                if (!inForeground) {
                    startForegroundSafe(buildProgressNotification(this, null, 1, 0, 1, 0))
                }
                stopForegroundAndSelf()
                if (completed > 0) {
                    postCompletionNotification(this, completed)
                }
                return START_NOT_STICKY
            }
            else -> {
                val activeCount = intent?.getIntExtra(EXTRA_ACTIVE_COUNT, 1)?.coerceAtLeast(1) ?: 1
                val title = intent?.getStringExtra(EXTRA_CURRENT_TITLE)
                val progressPct = intent?.getIntExtra(EXTRA_PROGRESS_PCT, 0)?.coerceIn(0, 100) ?: 0
                val completed = intent?.getIntExtra(EXTRA_COMPLETED_IN_BATCH, 0) ?: 0
                val total = intent?.getIntExtra(EXTRA_TOTAL_IN_BATCH, activeCount) ?: activeCount
                val notification = buildProgressNotification(
                    context = this,
                    title = title,
                    activeCount = activeCount,
                    completed = completed,
                    total = total,
                    progressPct = progressPct
                )
                startForegroundSafe(notification)
                return START_NOT_STICKY
            }
        }
    }

    private fun startForegroundSafe(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        inForeground = true
    }

    private fun stopForegroundAndSelf() {
        isRunning = false
        inForeground = false
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        stopSelf()
    }

    companion object {
        private const val CHANNEL_ID = "flamingo_downloads"
        private const val NOTIFICATION_ID = 2145
        private const val COMPLETED_NOTIFICATION_ID = 2146

        const val ACTION_UPDATE = "yos.music.player.download.UPDATE"
        const val ACTION_STOP = "yos.music.player.download.STOP"
        const val ACTION_PAUSE_ALL = "yos.music.player.download.PAUSE_ALL"
        const val ACTION_CANCEL_ALL = "yos.music.player.download.CANCEL_ALL"

        private const val EXTRA_ACTIVE_COUNT = "active_count"
        private const val EXTRA_CURRENT_TITLE = "current_title"
        private const val EXTRA_COMPLETED_IN_BATCH = "completed_in_batch"
        private const val EXTRA_TOTAL_IN_BATCH = "total_in_batch"
        private const val EXTRA_PROGRESS_PCT = "progress_pct"

        @Volatile private var isRunning = false

        fun updateProgress(
            context: Context,
            activeCount: Int,
            currentTitle: String?,
            completedInBatch: Int,
            totalInBatch: Int,
            progressPct: Int
        ) {
            val appCtx = context.applicationContext
            if (activeCount <= 0) {
                if (isRunning) {
                    isRunning = false
                    val stopIntent = Intent(appCtx, DownloadForegroundService::class.java).apply {
                        action = ACTION_STOP
                        putExtra(EXTRA_COMPLETED_IN_BATCH, completedInBatch)
                    }
                    runCatching { appCtx.startService(stopIntent) }
                }
                return
            }
            val intent = Intent(appCtx, DownloadForegroundService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_ACTIVE_COUNT, activeCount)
                putExtra(EXTRA_CURRENT_TITLE, currentTitle)
                putExtra(EXTRA_COMPLETED_IN_BATCH, completedInBatch)
                putExtra(EXTRA_TOTAL_IN_BATCH, totalInBatch)
                putExtra(EXTRA_PROGRESS_PCT, progressPct)
            }
            if (!isRunning) {
                isRunning = true
                runCatching { ContextCompat.startForegroundService(appCtx, intent) }
                    .onFailure { isRunning = false }
            } else {
                ensureChannel(appCtx)
                val manager = ContextCompat.getSystemService(appCtx, NotificationManager::class.java)
                val notification = buildProgressNotification(
                    context = appCtx,
                    title = currentTitle,
                    activeCount = activeCount,
                    completed = completedInBatch,
                    total = totalInBatch,
                    progressPct = progressPct
                )
                runCatching { manager?.notify(NOTIFICATION_ID, notification) }
            }
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = ContextCompat.getSystemService(context, NotificationManager::class.java) ?: return
                if (manager.getNotificationChannel(CHANNEL_ID) != null) return
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.download_notification_channel),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.download_notification_channel_desc)
                    enableVibration(false)
                    setSound(null, null)
                }
                manager.createNotificationChannel(channel)
            }
        }

        private fun buildProgressNotification(
            context: Context,
            title: String?,
            activeCount: Int,
            completed: Int,
            total: Int,
            progressPct: Int
        ): Notification {
            val contentIntent = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val pauseIntent = PendingIntent.getService(
                context,
                1,
                Intent(context, DownloadForegroundService::class.java).apply { action = ACTION_PAUSE_ALL },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val cancelIntent = PendingIntent.getService(
                context,
                2,
                Intent(context, DownloadForegroundService::class.java).apply { action = ACTION_CANCEL_ALL },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val displayTitle = title?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.download_notification_downloading)
            val contentText = if (total > 1) {
                context.getString(R.string.download_notification_batch_progress, completed, total, progressPct)
            } else {
                context.getString(R.string.download_notification_single_progress, progressPct)
            }
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.flamingo_icon_notification)
                .setContentTitle(displayTitle)
                .setContentText(contentText)
                .setContentIntent(contentIntent)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setSilent(true)
                .setProgress(100, progressPct, progressPct == 0 && activeCount > 0)
                .addAction(0, context.getString(R.string.download_action_pause), pauseIntent)
                .addAction(0, context.getString(R.string.download_action_cancel), cancelIntent)
                .build()
        }

        private fun postCompletionNotification(context: Context, completedCount: Int) {
            ensureChannel(context)
            val manager = ContextCompat.getSystemService(context, NotificationManager::class.java) ?: return
            val contentIntent = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.flamingo_icon_notification)
                .setContentTitle(context.getString(R.string.download_notification_completed_title))
                .setContentText(context.getString(R.string.download_notification_completed_text, completedCount))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setSilent(true)
                .build()
            runCatching { manager.notify(COMPLETED_NOTIFICATION_ID, notification) }
        }
    }
}
