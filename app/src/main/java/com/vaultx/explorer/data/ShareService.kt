package com.vaultx.explorer.data

import android.annotation.SuppressLint
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.vaultx.explorer.MainActivity
import com.vaultx.explorer.R
import com.vaultx.explorer.VaultXApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps sharing over Wi-Fi going while the screen is off, and shows that it is on.
 * The phone stays awake for it, which is why WifiShare ends by itself when nobody uses it.
 */
@SuppressLint("NotificationPermission")
class ShareService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val share get() = (application as VaultXApp).container.share
    private val awake by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "filepitara:share").apply { setReferenceCounted(false) }
    }

    // The replacement for this mode only works while the screen is on.
    @Suppress("DEPRECATION")
    private val fastWifi by lazy {
        getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "filepitara:share").apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout")
    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.channel_share), NotificationManager.IMPORTANCE_LOW))
        startForeground(ID, notification(share.state.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        awake.acquire()
        fastWifi.acquire()
        scope.launch {
            share.state.collect { state ->
                if (state is ShareState.Off) stopSelf() else manager.notify(ID, notification(state))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) share.stop()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        awake.release()
        fastWifi.release()
        super.onDestroy()
    }

    /** Without the code, because a notification can show on a locked phone. */
    private fun notification(state: ShareState): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ShareService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val guests = (state as? ShareState.On)?.guests.orEmpty()
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_devices)
            .setContentTitle(getString(R.string.share_notification))
            .setContentText(
                if (guests.isEmpty()) getString(R.string.share_nobody) else resources.getQuantityString(R.plurals.share_guests, guests.size, guests.size),
            )
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.share_stop), stop).build())
            .build()
    }

    companion object {
        private const val CHANNEL = "share"
        private const val ID = 2
        private const val ACTION_STOP = "com.vaultx.explorer.STOP_SHARING"

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, ShareService::class.java))
            } catch (e: IllegalStateException) {
                // The user left the app in the same moment. Sharing goes on for as long as Android lets it.
                if (Build.VERSION.SDK_INT >= 31 && e !is ForegroundServiceStartNotAllowedException) throw e
            }
        }
    }
}
