package com.inkflow.reader.sync

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.inkflow.reader.MainActivity
import com.inkflow.reader.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Android Foreground Service (`foregroundServiceType="dataSync"`) that keeps cloud sync
 * running continuously when Readify is switched to the launcher desktop or another app,
 * preventing Android 13–16's Cached App Freezer from pausing active network transfers and
 * displaying real-time progress in the system notification bar.
 */
class CloudSyncForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var sawActiveSync = false

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val coordinator = CloudSyncCoordinator.getInstance(applicationContext)
        val currentState = coordinator.state.value
        val initialText = currentState.statusMessage ?: "正在準備雲端雙向同步…"

        runCatching {
            val notification = buildProgressNotification(this, initialText)
            startForeground(
                NOTIFICATION_ID_PROGRESS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        }

        if (!currentState.isSyncing && !coordinator.hasPendingOrActiveWork()) {
            finishAndStop(startId)
            return START_NOT_STICKY
        }

        acquireWakeLock()
        startObservingCoordinator(coordinator, startId)
        return START_NOT_STICKY
    }

    private fun startObservingCoordinator(coordinator: CloudSyncCoordinator, startId: Int) {
        observerJob?.cancel()
        observerJob = serviceScope.launch {
            coordinator.state.collectLatest { st ->
                if (st.isSyncing) {
                    sawActiveSync = true
                    val msg = st.statusMessage ?: "正在背景雙向同步…"
                    postNotificationSafely(
                        this@CloudSyncForegroundService,
                        NOTIFICATION_ID_PROGRESS,
                        buildProgressNotification(this@CloudSyncForegroundService, msg)
                    )
                } else if (!coordinator.hasPendingOrActiveWork()) {
                    if (sawActiveSync && st.shouldShowCompletionNotification) {
                        val summaryText = st.lastCompletedSummary ?: "雲端同步已完成"
                        postNotificationSafely(
                            this@CloudSyncForegroundService,
                            NOTIFICATION_ID_SUMMARY,
                            buildCompletionNotification(
                                context = this@CloudSyncForegroundService,
                                summary = summaryText,
                                isError = st.isError
                            )
                        )
                    }
                    finishAndStop(startId)
                }
            }
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "Readify:CloudSyncWakeLock"
            ).apply {
                setReferenceCounted(false)
                acquire(15 * 60 * 1000L)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    private fun finishAndStop(startId: Int) {
        observerJob?.cancel()
        observerJob = null
        releaseWakeLock()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf(startId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        finishAndStop(startId)
    }

    override fun onDestroy() {
        observerJob?.cancel()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "readify_cloud_sync_channel"
        const val NOTIFICATION_ID_PROGRESS = 4101
        const val NOTIFICATION_ID_SUMMARY = 4102
        private val STEP_COUNTER_REGEX = Regex("""\(\s*(\d+)\s*/\s*(\d+)\s*\)""")

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "雲端背景同步進度",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "顯示 Readify 雲端書庫、閱讀進度與各裝置排版設定的背景同步進度"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }

        fun startOrUpdate(context: Context, statusMessage: String) {
            val appCtx = context.applicationContext
            ensureChannel(appCtx)
            val startedFgs = runCatching {
                val intent = Intent(appCtx, CloudSyncForegroundService::class.java)
                ContextCompat.startForegroundService(appCtx, intent)
                true
            }.getOrDefault(false)

            if (!startedFgs) {
                // Fallback if OS restricted background FGS promotion: still update progress notification directly
                postNotificationSafely(
                    appCtx,
                    NOTIFICATION_ID_PROGRESS,
                    buildProgressNotification(appCtx, statusMessage)
                )
            }
        }

        fun dismissProgressFallback(context: Context) {
            runCatching {
                NotificationManagerCompat.from(context.applicationContext).cancel(NOTIFICATION_ID_PROGRESS)
            }
        }

        private fun canPostNotifications(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }

        fun postNotificationSafely(context: Context, id: Int, notification: Notification) {
            if (!canPostNotifications(context)) return
            runCatching {
                NotificationManagerCompat.from(context).notify(id, notification)
            }
        }

        private fun createLaunchPendingIntent(context: Context): PendingIntent {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(
                context,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun buildProgressNotification(context: Context, message: String): Notification {
            ensureChannel(context)
            val match = STEP_COUNTER_REGEX.find(message)
            val cur = match?.groupValues?.getOrNull(1)?.toIntOrNull()
            val total = match?.groupValues?.getOrNull(2)?.toIntOrNull()
            val hasDeterminate = cur != null && total != null && total > 0

            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_cloud_sync)
                .setContentTitle("Readify 雲端背景同步中")
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentIntent(createLaunchPendingIntent(context))

            if (hasDeterminate && cur != null && total != null) {
                val clamped = cur.coerceIn(0, total)
                val pct = ((clamped * 100f) / total.toFloat()).toInt().coerceIn(0, 100)
                builder.setProgress(total, clamped, false)
                builder.setSubText("$pct%")
            } else {
                builder.setProgress(0, 0, true)
            }

            return builder.build()
        }

        fun buildCompletionNotification(context: Context, summary: String, isError: Boolean): Notification {
            ensureChannel(context)
            val title = if (isError) "Readify 雲端同步未完成" else "Readify 雲端同步完成"
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_cloud_sync)
                .setContentTitle(title)
                .setContentText(summary)
                .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
                .setOngoing(false)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setTimeoutAfter(if (isError) 0L else 12_000L)
                .setContentIntent(createLaunchPendingIntent(context))
                .build()
        }
    }
}
