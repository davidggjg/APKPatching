package io.github.davidggjg.patchwork.apk

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

sealed interface InstallResult {
    data object Success : InstallResult

    /** The user said no. */
    data object Cancelled : InstallResult

    /** The app is there with another signature, so it has to go first. */
    data class Conflict(val packageName: String) : InstallResult
    data class Failed(val message: String) : InstallResult
}

/** Installs and removes apps through the system, which asks the user each time it has to. */
class Installer(private val context: Context) {
    private val installer: PackageInstaller = context.packageManager.packageInstaller

    /** @param packageName The package of [apk], which the system does not name when it refuses. */
    suspend fun install(apk: File, packageName: String): InstallResult = withContext(Dispatchers.IO) {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setSize(apk.length())
            setAppPackageName(packageName)
            // An update of an app this app installed itself then goes through without a question
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            if (Build.VERSION.SDK_INT >= 33) setPackageSource(PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE)
        }
        val id = try {
            installer.createSession(params)
        } catch (e: Exception) {
            return@withContext InstallResult.Failed(e.message ?: e.toString())
        }
        val answer = CompletableDeferred<InstallResult>().also { waiting[id] = it }
        try {
            installer.openSession(id).use { session ->
                session.openWrite("app.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output, 256 * 1024) }
                    session.fsync(output)
                }
                session.commit(statusIntent(id, packageName))
            }
            answer.await()
        } catch (e: java.io.IOException) {
            runCatching { installer.abandonSession(id) }
            InstallResult.Failed(e.message ?: e.toString())
        } finally {
            waiting.remove(id)
        }
    }

    suspend fun uninstall(packageName: String): InstallResult {
        val id = uninstallId--
        val answer = CompletableDeferred<InstallResult>().also { waiting[id] = it }
        return try {
            installer.uninstall(packageName, statusIntent(id, packageName))
            answer.await()
        } finally {
            waiting.remove(id)
        }
    }

    private fun statusIntent(id: Int, packageName: String) = PendingIntent.getBroadcast(
        context, id,
        Intent(context, InstallReceiver::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_PACKAGE, packageName),
        // The system fills in how it went
        PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
    ).intentSender

    companion object {
        const val EXTRA_ID = "patchwork.id"
        const val EXTRA_PACKAGE = "patchwork.package"
        internal val waiting = ConcurrentHashMap<Int, CompletableDeferred<InstallResult>>()

        // Sessions count up from zero
        private var uninstallId = -1
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val waiting = Installer.waiting[intent.getIntExtra(Installer.EXTRA_ID, 0)]
        val packageName = intent.getStringExtra(Installer.EXTRA_PACKAGE).orEmpty()
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                try {
                    context.startActivity(checkNotNull(question).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    Log.w("Installer", "Cannot ask the user", e)
                    waiting?.complete(InstallResult.Failed(e.message ?: e.toString()))
                }
            }
            PackageInstaller.STATUS_SUCCESS -> waiting?.complete(InstallResult.Success)
            PackageInstaller.STATUS_FAILURE_ABORTED -> waiting?.complete(InstallResult.Cancelled)
            else -> waiting?.complete(
                if (status == PackageInstaller.STATUS_FAILURE_CONFLICT || CONFLICTS.any { it in message }) {
                    InstallResult.Conflict(packageName)
                } else InstallResult.Failed(message.ifEmpty { "Status $status" })
            )
        }
    }

    private companion object {
        // Removing the installed app solves all of these. They are not always reported as a conflict
        val CONFLICTS = listOf("INSTALL_FAILED_UPDATE_INCOMPATIBLE", "INSTALL_FAILED_VERSION_DOWNGRADE", "signatures do not match")
    }
}
