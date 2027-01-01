// Downloads a model, also while the user is in another app. It starts only when the user taps Download.
package app.munshi.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import app.munshi.core.Downloader
import app.munshi.core.MunshiException
import java.util.concurrent.TimeUnit

class DownloadService : Service() {
    private val app get() = application as MunshiApp
    private val notifications get() = getSystemService(NotificationManager::class.java)

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val current = app.download
        if (current == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Model download", NotificationManager.IMPORTANCE_LOW),
        )
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID, notification(current), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(ID, notification(current))
        }
        Thread { run(current) }.start()
        return START_NOT_STICKY
    }

    private fun run(current: MunshiApp.Download) {
        val awake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "munshi:download")
        awake.acquire(TimeUnit.HOURS.toMillis(6))
        var error: String? = null
        try {
            var shown = 0L
            Downloader.download(current.model, app.modelsFolder, { current.cancelled }) { received ->
                current.received = received
                val now = System.nanoTime()
                if (now - shown > 1_000_000_000L) {
                    shown = now
                    notifications.notify(ID, notification(current))
                }
            }
        } catch (e: MunshiException) {
            error = e.message
        } catch (e: Exception) {
            error = "Download failed: ${e.javaClass.simpleName}"
        } finally {
            if (awake.isHeld) awake.release()
        }
        app.main.post {
            app.download = null
            app.downloadError = error.takeUnless { current.cancelled }
            if (error == null) app.pick = current.model.id
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** Android ends downloads that run for too long in the background. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        app.download?.cancelled = true
        stopSelf()
    }

    private fun notification(current: MunshiApp.Download): Notification {
        val percent = (current.received * 100 / current.model.sizeBytes).toInt()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading ${current.model.name}")
            .setContentText("$percent%")
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    private companion object {
        const val CHANNEL = "download"
        const val ID = 1
    }
}
