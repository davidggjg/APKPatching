package io.github.davidggjg.patchwork.data

import android.content.Context
import android.util.Log
import io.github.davidggjg.patchwork.engine.BundleInfo
import io.github.davidggjg.patchwork.engine.BundleInspector
import io.github.davidggjg.patchwork.engine.PatchworkJson
import io.github.davidggjg.patchwork.net.Http
import io.github.davidggjg.patchwork.net.SourceAddress
import io.github.davidggjg.patchwork.net.SourceResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** The sources of the user, their bundles on disk and what is in them. */
class SourceRepository(
    context: Context,
    private val http: Http,
    private val store: JsonStore<List<Source>>,
    scope: CoroutineScope
) {
    private data class Status(val info: BundleInfo? = null, val busy: Boolean = false, val error: String? = null)

    private val resolver = SourceResolver(http)
    private val folder = File(context.filesDir, "sources")
    private val statuses = MutableStateFlow<Map<String, Status>>(emptyMap())
    private val downloads = Mutex()

    val flow: StateFlow<List<LoadedSource>> = combine(store.flow, statuses) { sources, statuses ->
        sources.map { source ->
            val status = statuses[source.id] ?: Status()
            LoadedSource(source, status.info, status.busy, status.error)
        }
    }.stateIn(scope, SharingStarted.Eagerly, store.value.map { LoadedSource(it) })

    /** False until the bundles on disk were read once. */
    val loaded = MutableStateFlow(false)

    fun find(id: String): LoadedSource? = flow.value.firstOrNull { it.source.id == id }

    fun bundleFile(source: Source) = File(folder, "${source.id}/${source.version}.mpp")

    /** Reads what was downloaded before, and fetches what never was. */
    suspend fun start() = withContext(Dispatchers.IO) {
        if (store.value.isEmpty()) store.update { listOf(OFFICIAL) }
        store.value.filter { it.version != null }.map { source ->
            async {
                try {
                    status(source.id) { copy(info = read(source)) }
                } catch (e: Exception) {
                    Log.w(TAG, "Cannot read ${source.name}", e)
                    // Damaged or gone, for instance after restoring a backup. The next refresh gets it again
                    edit(source.id) { copy(version = null) }
                }
            }
        }.awaitAll()
        loaded.value = true
        refresh(onlyMissing = true)
    }

    /** @return the names of the sources that got a new version. */
    suspend fun refresh(onlyMissing: Boolean = false): List<String> = coroutineScope {
        store.value.filter { it.enabled && (!onlyMissing || it.version == null) }
            .map { source -> async { source.name.takeIf { refresh(source.id) } } }
            .awaitAll().filterNotNull()
    }

    /** @return whether there was a new version. A failure ends up in [LoadedSource.error]. */
    suspend fun refresh(id: String): Boolean {
        val source = store.value.firstOrNull { it.id == id } ?: return false
        status(id) { copy(busy = true, error = null) }
        return try {
            fetch(source).also { status(id) { copy(busy = false) } }
        } catch (e: CancellationException) {
            status(id) { copy(busy = false) }
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Cannot update ${source.name}", e)
            status(id) { copy(busy = false, error = e.message ?: e.toString()) }
            false
        }
    }

    private suspend fun fetch(source: Source): Boolean = withContext(Dispatchers.IO) {
        val release = resolver.latest(SourceAddress.parse(source.url), source.prerelease)
        // The version names a file
        val version = release.version.replace(Regex("[^\\w.+-]"), "_")
        if (version == source.version && bundleFile(source).isFile) return@withContext false

        val updated = source.copy(version = version, changelog = release.description, updatedAt = System.currentTimeMillis())
        val file = bundleFile(updated)
        val info = downloads.withLock {
            http.download(release.downloadUrl, file)
            try {
                verifiedInfo(file, source, release.publicKey)
            } catch (e: Throwable) {
                file.setWritable(true)
                file.delete()
                throw e
            }
        }
        infoFile(updated).writeText(PatchworkJson.encodeToString(BundleInfo.serializer(), info))
        edit(source.id) {
            copy(
                version = version, changelog = updated.changelog, updatedAt = updated.updatedAt,
                publicKey = publicKey ?: info.publicKey
            )
        }
        status(source.id) { copy(info = info) }
        file.parentFile?.listFiles()?.filter { !it.name.startsWith("$version.") }?.forEach { it.setWritable(true); it.delete() }
        true
    }

    private fun verifiedInfo(file: File, source: Source, announcedKey: String?): BundleInfo {
        val info = BundleInspector.inspect(file)
        val expected = source.publicKey ?: announcedKey?.takeIf { it.isNotBlank() }
        if (expected != null && info.publicKey != expected) {
            throw SecurityException("The bundle is not signed by the author of the earlier ones. It was not used.")
        }
        check(info.patches.isNotEmpty()) { "The bundle holds no patches this app can use" }
        return info
    }

    private fun infoFile(source: Source) = File(folder, "${source.id}/${source.version}.json")

    private fun read(source: Source): BundleInfo {
        check(bundleFile(source).isFile) { "The bundle is gone" }
        val cached = infoFile(source).takeIf { it.isFile }
            ?.runCatching { PatchworkJson.decodeFromString<BundleInfo>(readText()) }?.getOrNull()
        return cached ?: BundleInspector.inspect(bundleFile(source)).also {
            infoFile(source).writeText(PatchworkJson.encodeToString(BundleInfo.serializer(), it))
        }
    }

    /** Adds the source at [url] or switches it on if it is there. It is not downloaded yet. */
    fun add(url: String, name: String? = null, icon: String? = null): Source {
        val address = SourceAddress.parse(url)
        val id = idOf(address)
        store.value.firstOrNull { it.id == id }?.let { existing ->
            if (!existing.enabled) edit(id) { copy(enabled = true) }
            return existing.copy(enabled = true)
        }
        val source = Source(
            id = id, url = address.url, owner = address.owner, icon = icon,
            name = name ?: if (address.isDirect) nameOf(address) else if (address.repo.contains("patches", true)) address.owner else address.repo
        )
        store.update { it + source }
        return source
    }

    fun setEnabled(id: String, enabled: Boolean) = edit(id) { copy(enabled = enabled) }

    fun setPrerelease(id: String, prerelease: Boolean) = edit(id) { copy(prerelease = prerelease) }

    fun remove(id: String) {
        store.update { sources -> sources.filter { it.id != id } }
        statuses.update { it - id }
        File(folder, id).walkBottomUp().forEach { it.setWritable(true); it.delete() }
    }

    private fun edit(id: String, change: Source.() -> Source) =
        store.update { sources -> sources.map { if (it.id == id) it.change() else it } }

    private fun status(id: String, change: Status.() -> Status) =
        statuses.update { it + (id to (it[id] ?: Status()).change()) }

    companion object {
        private const val TAG = "Sources"

        val OFFICIAL = SourceAddress.parse("https://github.com/MorpheApp/morphe-patches").let {
            Source(
                id = idOf(it), url = it.url, name = "Morphe", owner = it.owner, official = true,
                icon = "https://raw.githubusercontent.com/MorpheApp/morphe-patches/refs/heads/main/patches-bundle.png"
            )
        }

        /** The owner on a forge, which the path starts with, or else the host. */
        private fun nameOf(address: SourceAddress) =
            if (address.host in setOf("github.com", "gitlab.com", "codeberg.org", "raw.githubusercontent.com")) {
                address.url.substringAfter("://").split('/').getOrNull(1) ?: address.host
            } else address.host

        fun idOf(address: SourceAddress): String {
            val readable = if (address.isDirect) address.url.substringAfterLast('/') else "${address.owner}-${address.repo}"
            return readable.lowercase().replace(Regex("[^a-z0-9]+"), "-").take(48) + "-" +
                address.url.lowercase().hashCode().toUInt().toString(16)
        }
    }
}
