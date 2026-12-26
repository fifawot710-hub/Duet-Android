package app.duet.mobile.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import app.duet.mobile.MainActivity
import app.duet.mobile.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service keeping batch offline downloads alive when the screen turns off or the
 * user switches away from Duet. Stops itself immediately once the download queue drains.
 */
class DownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var observing = false

    override fun onCreate() {
        super.onCreate()
        DownloadManager.init(applicationContext)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                DownloadManager.pauseAll()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CANCEL -> {
                DownloadManager.cancelPendingAndFailed()
                stopSelf()
                return START_NOT_STICKY
            }
        }

        val initial = buildNotification(DownloadManager.state.value)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, initial)
            }
        } catch (_: RuntimeException) {
            DownloadManager.pauseWithReason("Android не разрешил загрузку в фоне. Повторите из приложения.")
            stopSelf()
            return START_NOT_STICKY
        }

        if (observing) return START_NOT_STICKY
        observing = true
        serviceScope.launch {
            val nm = getSystemService(NotificationManager::class.java)
            DownloadManager.state.collect { snap ->
                if (snap.workers == 0 && !snap.starting) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collect
                }
                nm?.notify(NOTIFICATION_ID, buildNotification(snap))
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        DownloadManager.pauseWithReason("Истекло время фоновой загрузки. Продолжите в приложении.")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Загрузки музыки",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Прогресс скачивания треков в оффлайн (Music/Duet)"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(snap: DownloadsSnapshot): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pausePending = PendingIntent.getService(
            this,
            11,
            Intent(this, DownloadService::class.java).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelPending = PendingIntent.getService(
            this,
            12,
            Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val current = snap.activeItems.firstOrNull { it.status == DOWNLOAD_STATUS_DOWNLOADING }
        val pct = current?.let { ((snap.progressByTrackKey[it.trackKey] ?: 0f) * 100f).toInt().coerceIn(0, 100) } ?: 0
        val title = when {
            snap.waitingForWifi -> "Ожидание Wi-Fi · осталось ${snap.activeCount}"
            current != null -> "Скачивание (${snap.activeCount} ост.): ${current.title}"
            else -> "Подготовка загрузок (${snap.activeCount})"
        }
        val subtitle = when {
            snap.waitingForWifi -> "Загрузки продолжатся автоматически по Wi-Fi"
            current != null && current.artist.isNotBlank() -> current.artist
            else -> "Сохранение в Music/Duet"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_duet_mono)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPending)
            .setProgress(100, pct, snap.waitingForWifi || current == null)
            .addAction(0, "Пауза", pausePending)
            .addAction(0, "Отмена", cancelPending)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "duet_downloads"
        private const val NOTIFICATION_ID = 4102
        const val ACTION_PAUSE = "app.duet.mobile.DOWNLOAD_PAUSE"
        const val ACTION_CANCEL = "app.duet.mobile.DOWNLOAD_CANCEL"
    }
}
