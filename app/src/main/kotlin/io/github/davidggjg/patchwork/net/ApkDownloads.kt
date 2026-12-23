package io.github.davidggjg.patchwork.net

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.URLUtil
import io.github.davidggjg.patchwork.apk.ApkFile
import io.github.davidggjg.patchwork.apk.Apks
import io.github.davidggjg.patchwork.data.ApkSite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What the browser of the app is fetching. */
sealed interface DownloadState {
    data object None : DownloadState
    data class Running(val name: String, val done: Long, val total: Long) : DownloadState

    /** Downloaded and read, but another app or another version than what was asked for. */
    data class Unexpected(val apk: ApkFile) : DownloadState
    data class Finished(val apk: ApkFile) : DownloadState
    data class Failed(val message: String) : DownloadState
}

/**
 * Takes over the downloads of the built-in browser: the file comes straight into the app, is checked,
 * and the user is back where they left without looking for it in a folder.
 */
class ApkDownloads(private val http: Http, private val apks: Apks, private val scope: CoroutineScope) {
    private val state = MutableStateFlow<DownloadState>(DownloadState.None)
    val flow: StateFlow<DownloadState> = state
    private var job: Job? = null

    fun start(
        url: String, userAgent: String, disposition: String?, mimeType: String?, referer: String?,
        packageName: String, isWanted: (version: String) -> Boolean
    ) {
        job?.cancel()
        val name = URLUtil.guessFileName(url, disposition, mimeType)
        state.value = DownloadState.Running(name, 0, -1)
        job = scope.launch {
            val headers = buildMap {
                put("User-Agent", userAgent)
                CookieManager.getInstance().getCookie(url)?.let { put("Cookie", it) }
                referer?.let { put("Referer", it) }
            }
            state.value = try {
                val file = apks.incomingFile(name)
                http.download(url, file, headers) { done, total -> state.value = DownloadState.Running(name, done, total) }
                val apk = apks.accept(file)
                if (apk.packageName == packageName && isWanted(apk.version)) DownloadState.Finished(apk) else DownloadState.Unexpected(apk)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DownloadState.Failed(e.message ?: e.toString())
            }
        }
    }

    fun reset() {
        job?.cancel()
        state.value = DownloadState.None
    }

    companion object {
        /** Where [site] has [version] of an app, or as close to it as an address can get. */
        fun pageFor(site: ApkSite, packageName: String, appName: String, version: String?): String {
            val wanted = listOfNotNull(appName, version).joinToString(" ")
            return when (site) {
                ApkSite.APKMIRROR -> "https://www.apkmirror.com/?post_type=app_release&searchtype=apk&s=${Uri.encode(wanted)}"
                ApkSite.APKPURE -> "https://apkpure.com/search?q=${Uri.encode(packageName)}"
                ApkSite.UPTODOWN -> "https://en.uptodown.com/android/search?q=${Uri.encode(appName)}"
                ApkSite.GOOGLE -> "https://www.google.com/search?q=" +
                    Uri.encode("\"$packageName\" ${version.orEmpty()} apk (site:apkmirror.com OR site:uptodown.com OR site:apkpure.com)")
            }
        }
    }
}
