package io.github.davidggjg.patchwork.data

import android.content.Context
import android.util.Log
import io.github.davidggjg.patchwork.BuildConfig
import io.github.davidggjg.patchwork.net.Http
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** What patches say about themselves, in Hebrew. `tools/translate.py` writes it and splits texts the same way. */
class Translations(private val byLine: Map<String, String> = emptyMap()) {
    /** [text] in Hebrew, with the lines that nobody translated left as they are. Null if that is all of them. */
    fun of(text: String?): String? {
        if (text.isNullOrBlank() || byLine.isEmpty()) return null
        var found = false
        val lines = lines(text).map { line -> byLine[key(line)]?.takeIf { it.isNotEmpty() }?.also { found = true } ?: line }
        return if (found) lines.joinToString("\n") else null
    }

    companion object {
        private val BROKEN = Regex("(?<![.:!?\\n])\\n[ \\t]*(?=[a-z])")
        private val SPACE = Regex("[ \\t\\u00a0]+")
        private val BULLET = Regex("^[-•*] ")

        fun lines(text: String): List<String> = text.replace("\r", "").replace(BROKEN, " ").split('\n')
            .map { it.replace(SPACE, " ").trim().replace(BULLET, "").trim() }.filter { it.isNotEmpty() }

        fun key(line: String): String =
            MessageDigest.getInstance("SHA-256").digest(line.toByteArray()).take(6).joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
    }
}

class TranslationRepository(private val context: Context, private val http: Http) {
    private val downloaded = File(context.filesDir, "he.json")
    private val state = MutableStateFlow(Translations())
    val flow: StateFlow<Translations> = state

    /** Everything that shipped, with what was downloaded since then on top. */
    fun load() {
        val shipped = context.assets.open("he.json").use { it.readBytes().decodeToString() }.let(::parse)
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        val since = downloaded.takeIf { it.isFile && it.lastModified() > installed }?.readText()?.let(::parse)
        state.value = Translations(shipped.orEmpty() + since.orEmpty())
    }

    /** The repository translates what is new once a week, so there is no use in asking more often. */
    suspend fun refresh() {
        if (System.currentTimeMillis() - downloaded.lastModified() < TimeUnit.DAYS.toMillis(6)) return
        val fresh = File(context.cacheDir, "he.json")
        http.download("https://raw.githubusercontent.com/${BuildConfig.REPOSITORY}/main/catalog/he.json", fresh)
        if (parse(fresh.readText()) == null) return
        fresh.copyTo(downloaded, overwrite = true)
        fresh.delete()
        load()
    }

    private fun parse(text: String): Map<String, String>? = try {
        Json.decodeFromString<Map<String, String>>(text)
    } catch (e: IllegalArgumentException) {
        Log.w("Translations", "Unreadable translations", e)
        null
    }
}
