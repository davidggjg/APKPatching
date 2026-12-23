package io.github.davidggjg.patchwork.net

import android.content.Context
import io.github.davidggjg.patchwork.BuildConfig
import io.github.davidggjg.patchwork.engine.PatchworkJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** The `update.json` the release workflow puts next to the APK. */
@Serializable
data class Update(val versionCode: Int, val versionName: String, val url: String, val sha256: String, val notes: String = "")

/** Updates this app from the releases of its own repository. */
class SelfUpdate(private val context: Context, private val http: Http) {
    private val state = MutableStateFlow<Update?>(null)

    /** The update there is, if there is one. */
    val flow: StateFlow<Update?> = state

    suspend fun check(): Update? {
        val text = try {
            http.text("https://github.com/${BuildConfig.REPOSITORY}/releases/latest/download/update.json")
        } catch (e: HttpException) {
            if (e.code == 404) return null // Nothing was released yet
            throw e
        }
        val update = PatchworkJson.decodeFromString<Update>(text).takeIf { it.versionCode > BuildConfig.VERSION_CODE }
        state.value = update
        return update
    }

    suspend fun download(update: Update, onProgress: (Long, Long) -> Unit): File {
        val file = File(context.cacheDir, "update/${update.versionCode}.apk")
        if (!file.isFile) http.download(update.url, file, onProgress = onProgress)
        val digest = withContext(Dispatchers.IO) {
            val sha = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(128 * 1024)
                generateSequence { input.read(buffer).takeIf { it >= 0 } }.forEach { sha.update(buffer, 0, it) }
            }
            sha.digest().joinToString("") { "%02x".format(it) }
        }
        if (!digest.equals(update.sha256, ignoreCase = true)) {
            file.delete()
            throw IOException("The download is damaged")
        }
        return file
    }
}
