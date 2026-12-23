package io.github.davidggjg.patchwork.run

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import io.github.davidggjg.patchwork.MainActivity
import io.github.davidggjg.patchwork.PatchworkApp
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.data.RunResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch

object Notifications {
    const val RUN = "run"
    const val RESULT = "result"
    const val UPDATES = "updates"

    fun createChannels(context: Context) {
        val manager = NotificationManagerCompat.from(context)
        listOf(
            NotificationChannelCompat.Builder(RUN, NotificationManagerCompat.IMPORTANCE_LOW).setName(context.getString(R.string.channel_run)),
            NotificationChannelCompat.Builder(RESULT, NotificationManagerCompat.IMPORTANCE_DEFAULT).setName(context.getString(R.string.channel_result)),
            NotificationChannelCompat.Builder(UPDATES, NotificationManagerCompat.IMPORTANCE_LOW).setName(context.getString(R.string.channel_updates))
        ).forEach { manager.createNotificationChannel(it.build()) }
    }

    fun open(context: Context, route: String): PendingIntent = PendingIntent.getActivity(
        context, route.hashCode(),
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, route),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun post(context: Context, id: Int, notification: Notification) {
        val manager = NotificationManagerCompat.from(context)
        if (manager.areNotificationsEnabled()) try {
            manager.notify(id, notification)
        } catch (_: SecurityException) {
            // The permission was taken back in between
        }
    }
}

/** Keeps the app and its engine alive while a run is on, and says how it goes. */
class PatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val runner get() = (application as PatchworkApp).container.runner
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val run = runner.flow.value
        ServiceCompat.startForeground(
            this, ID_RUN, progress(run),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        )
        if (intent?.action == ACTION_CANCEL) runner.cancel()
        if (run == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "patchwork:run").apply { acquire(60 * 60 * 1000L) }
            scope.launch { follow() }
        }
        return START_NOT_STICKY
    }

    private suspend fun follow() {
        runner.flow.transformWhile { emit(it); it?.isRunning == true }.conflate().collect { run ->
            if (run?.isRunning == true) {
                Notifications.post(this, ID_RUN, progress(run))
                delay(700) // The system drops updates that come faster
            }
        }
        val finished = runner.flow.value?.finished
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (finished != null && finished.result != RunResult.CANCELLED && !MainActivity.isInFront) {
            val succeeded = finished.result == RunResult.SUCCESS
            Notifications.post(
                this, ID_RESULT,
                NotificationCompat.Builder(this, Notifications.RESULT)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(getString(if (succeeded) R.string.notify_done else R.string.notify_failed, finished.appName))
                    .setContentText(getString(if (succeeded) R.string.notify_done_text else R.string.notify_failed_text))
                    .setContentIntent(Notifications.open(this, "run"))
                    .setAutoCancel(true)
                    .build()
            )
        }
        stopSelf()
    }

    private fun progress(run: RunState?): Notification = NotificationCompat.Builder(this, Notifications.RUN)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(getString(R.string.notify_running, run?.plan?.appName.orEmpty()))
        .setContentText(run?.detail)
        .setProgress(100, ((run?.overall ?: 0f) * 100).toInt(), run == null)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .setContentIntent(Notifications.open(this, "run"))
        .addAction(
            0, getString(R.string.cancel),
            PendingIntent.getService(
                this, 1, Intent(this, PatchService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        .build()

    override fun onDestroy() {
        wakeLock?.takeIf { it.isHeld }?.release()
        scope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private companion object {
        const val ACTION_CANCEL = "cancel"
        const val ID_RUN = 1
        const val ID_RESULT = 2
    }
}
