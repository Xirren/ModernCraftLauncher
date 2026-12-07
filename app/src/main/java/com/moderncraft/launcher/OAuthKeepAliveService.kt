package com.moderncraft.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat

/**
 * Short-lived foreground service (`shortService`) active only while waiting for the
 * system browser to redirect back to `http://127.0.0.1:<port>/callback`.
 * Prevents Android Cached Apps Freezer / OEM app freezers (e.g. ColorOS HANS)
 * from freezing the loopback ServerSocket thread while the user signs in.
 */
class OAuthKeepAliveService : Service() {
    companion object {
        private const val CHANNEL_ID = "mcl_oauth_login"
        private const val NOTIFICATION_ID = 11451

        fun start(context: Context) {
            runCatching {
                val appCtx = context.applicationContext
                val intent = Intent(appCtx, OAuthKeepAliveService::class.java)
                ContextCompat.startForegroundService(appCtx, intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                val appCtx = context.applicationContext
                appCtx.stopService(Intent(appCtx, OAuthKeepAliveService::class.java))
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureNotificationChannel()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("ModernCraftLauncher")
            .setContentText("正在等待浏览器完成微软正版登录回调...")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .build()

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf(startId)
    }

    override fun onDestroy() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "微软正版登录",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "浏览器登录回调期间保持本地监听服务活跃"
            }
            nm.createNotificationChannel(channel)
        }
    }
}
