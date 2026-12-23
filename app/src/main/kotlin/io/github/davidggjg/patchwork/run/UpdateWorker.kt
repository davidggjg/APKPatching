package io.github.davidggjg.patchwork.run

import android.content.Context
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.davidggjg.patchwork.PatchworkApp
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.data.HistoryEntry
import io.github.davidggjg.patchwork.data.RunResult
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The apps that are patched and installed now, each by its last run. */
fun List<HistoryEntry>.currentlyInstalled(): List<HistoryEntry> =
    filter { it.result == RunResult.SUCCESS && it.installedAt > 0 }.distinctBy { it.outputPackage }

/** Looks for new patches, a new catalog and a new version of this app twice a day. */
class UpdateWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as PatchworkApp).container
        container.sources.loaded.first { it }

        val outdatedBefore = container.outdated()
        container.sources.refresh()
        quietly { container.catalog.refresh() }
        quietly { container.translations.refresh() }
        val update = quietly { container.selfUpdate.check() }

        val outdated = container.outdated() - outdatedBefore.toSet()
        if (outdated.isNotEmpty()) notify(3, R.string.notify_patches, outdated.joinToString(), "home")
        if (update != null && update.versionCode != container.settings.value.skippedUpdate) {
            notify(4, R.string.notify_update, update.versionName, "home")
        }
        return Result.success()
    }

    private fun io.github.davidggjg.patchwork.Container.outdated() =
        history.value.currentlyInstalled().filter { apks.installed(it.outputPackage) != null && updatesFor(it).isNotEmpty() }.map { it.appName }

    private suspend fun <T> quietly(block: suspend () -> T): T? = try {
        block()
    } catch (e: IOException) {
        Log.i("UpdateWorker", "Not now", e)
        null
    }

    private fun notify(id: Int, title: Int, text: String, route: String) = Notifications.post(
        applicationContext, id,
        NotificationCompat.Builder(applicationContext, Notifications.UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(applicationContext.getString(title))
            .setContentText(text)
            .setContentIntent(Notifications.open(applicationContext, route))
            .setAutoCancel(true)
            .build()
    )

    companion object {
        private const val NAME = "updates"

        fun schedule(context: Context, enabled: Boolean) {
            val manager = WorkManager.getInstance(context)
            if (!enabled) {
                manager.cancelUniqueWork(NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS)
                .setInitialDelay(3, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build())
                .build()
            manager.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
