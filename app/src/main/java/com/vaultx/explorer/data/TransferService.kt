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
import android.os.Build
import android.os.IBinder
import android.text.format.Formatter
import com.vaultx.explorer.MainActivity
import com.vaultx.explorer.R
import com.vaultx.explorer.VaultXApp
import com.vaultx.explorer.core.JobKind
import com.vaultx.explorer.core.Running
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps the app awake while the OperationRunner works on a long job.
 *
 * From Android 13 the notification shows only if the user allows notifications. FilePitara will ask when it gets the
 * weekly cleanup reminder. The service works either way, and progress always shows inside the app.
 */
@SuppressLint("NotificationPermission")
class TransferService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val runner get() = (application as VaultXApp).container.runner

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_transfers), NotificationManager.IMPORTANCE_LOW),
        )
        // Android requires this even if the job has ended in the meantime.
        startForeground(ID, notification(runner.running.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        scope.launch {
            runner.running.collect { running ->
                if (running == null) {
                    stopSelf()
                } else {
                    manager.notify(ID, notification(running))
                    delay(500)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) runner.cancel()
        return START_NOT_STICKY
    }

    /** Android 15 and later stop this kind of service after six hours. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(running: Running?): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val cancel = PendingIntent.getService(
            this, 0, Intent(this, TransferService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE,
        )
        val progress = running?.progress
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_folder)
            .setContentTitle(getString((running?.kind ?: JobKind.COPY).label))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.cancel), cancel).build())
        if (progress != null && progress.totalBytes > 0) {
            builder.setProgress(1000, (progress.bytesDone * 1000 / progress.totalBytes).toInt(), false)
            builder.setContentText(progressText(this, running))
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    companion object {
        private const val CHANNEL = "transfers"
        private const val ID = 1
        private const val ACTION_CANCEL = "com.vaultx.explorer.CANCEL"

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, TransferService::class.java))
            } catch (e: IllegalStateException) {
                // The user left the app before the job got this far. It goes on for as long as Android lets it.
                if (Build.VERSION.SDK_INT >= 31 && e !is ForegroundServiceStartNotAllowedException) throw e
            }
        }
    }
}

val JobKind.label: Int
    get() = when (this) {
        JobKind.COPY -> R.string.job_copy
        JobKind.MOVE -> R.string.job_move
        JobKind.DELETE -> R.string.job_delete
        JobKind.RESTORE -> R.string.job_restore
        JobKind.COMPRESS -> R.string.job_compress
        JobKind.EXTRACT -> R.string.job_extract
        JobKind.VAULT_ADD -> R.string.job_vault_add
        JobKind.VAULT_TAKE_OUT -> R.string.job_vault_take_out
        JobKind.ARCHIVE -> R.string.job_archive
        JobKind.ARCHIVE_RESTORE -> R.string.job_restore
        JobKind.DOWNLOAD -> R.string.job_download
        JobKind.UPLOAD -> R.string.job_upload
        JobKind.REMOTE_DELETE,
        JobKind.VAULT_DELETE,
        JobKind.DELETE_FOREVER -> R.string.job_delete_forever
    }

/** "12 MB of 80 MB" for copies, "3 of 8" for jobs that count files. Null when there is no total yet. */
fun progressText(context: Context, running: Running): String? {
    val p = running.progress?.takeIf { it.totalBytes > 0 } ?: return null
    return if (running.kind.countsBytes) {
        context.getString(
            R.string.job_progress,
            Formatter.formatShortFileSize(context, p.bytesDone),
            Formatter.formatShortFileSize(context, p.totalBytes),
        )
    } else {
        context.getString(R.string.job_progress, p.bytesDone.toString(), p.totalBytes.toString())
    }
}
