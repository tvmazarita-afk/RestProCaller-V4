package com.restpro.caller.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.restpro.caller.R
import com.restpro.caller.RestProCallerApp
import com.restpro.caller.sync.SyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps the paired phone/desktop link alive while the display is off.
 * The persistent notification is intentional: Android requires a visible
 * foreground service for a user-noticeable ongoing device connection.
 */
class PersistentConnectionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification("جارٍ الحفاظ على الاتصال"))
        acquireWifiLock()
        scope.launch {
            while (isActive) {
                val app = application as RestProCallerApp
                if (app.keystoreManager.loadPairing() == null) {
                    stopSelf()
                    break
                }
                val result = runCatching { SyncEngine.runFullSync(app) }.getOrNull()
                if (result?.revoked == true || app.keystoreManager.loadPairing() == null) {
                    stopSelf()
                    break
                }
                val label = if (result?.connected == true) "متصل بالكمبيوتر" else "يحاول إعادة الاتصال بالكمبيوتر"
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification(label))
                delay(SYNC_INTERVAL_MS)
            }
        }
    }

    private fun acquireWifiLock() {
        runCatching {
            val manager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val lock = manager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "SafeGuardCaller:PairedLink")
            lock.setReferenceCounted(false)
            lock.acquire()
            wifiLock = lock
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "اتصال SafeGuard المستمر", NotificationManager.IMPORTANCE_LOW)
            channel.description = "إبقاء الاتصال بالكمبيوتر أثناء قفل شاشة الهاتف"
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(status: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("SafeGuard Caller")
            .setContentText(status)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if ((application as RestProCallerApp).keystoreManager.loadPairing() == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { wifiLock?.let { if (it.isHeld) it.release() } }
        wifiLock = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "safeguard_persistent_connection"
        private const val NOTIFICATION_ID = 7401
        private const val SYNC_INTERVAL_MS = 60_000L

        fun start(context: Context) {
            val intent = Intent(context, PersistentConnectionService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                else context.startService(intent)
            }
        }
    }
}
