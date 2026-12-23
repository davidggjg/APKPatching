package io.github.davidggjg.patchwork.net

import io.github.davidggjg.patchwork.engine.PatchworkJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.IOException
import java.net.URI
import java.net.URLEncoder

@Serializable
data class BundleRelease(
    val version: String,
    @SerialName("download_url") val downloadUrl: String,
    val description: String? = null,
    @SerialName("public_key") val publicKey: String? = null
)

@Serializable
private data class GitHubRelease(
    @SerialName("tag_name") val tag: String,
    val body: String? = null,
    val prerelease: Boolean = false,
    val draft: Boolean = false,
    val assets: List<Asset> = emptyList()
) {
    @Serializable
    data class Asset(val name: String, @SerialName("browser_download_url") val url: String)
}

/** The address of a source, brought into one form whatever was pasted. */
data class SourceAddress(val url: String, val host: String, val owner: String, val repo: String) {
    /** Not a repository, but the bundle or its description itself. */
    val isDirect get() = repo.isEmpty()

    companion object {
        /** @throws IllegalArgumentException If [text] is no address of a source. */
        fun parse(text: String): SourceAddress {
            val trimmed = text.trim().removeSuffix("/").removeSuffix(".git")
            val address = when {
                "://" in trimmed -> trimmed
                trimmed.matches(Regex("[\\w.-]+/[\\w.-]+")) -> "https://github.com/$trimmed"
                else -> "https://$trimmed"
            }
            val uri = runCatching { URI(address) }.getOrNull()
            val host = uri?.host?.lowercase()?.removePrefix("www.")
            require(uri != null && host != null && uri.scheme.equals("https", true)) { "Not an https address" }

            // The links other managers use to share a source, such as morphe.software/add-source?github=owner/repo
            uri.query?.split('&')?.map { it.split('=', limit = 2) }?.forEach { pair ->
                val forge = mapOf("github" to "github.com", "gitlab" to "gitlab.com", "codeberg" to "codeberg.org")[pair[0]]
                if (forge != null && pair.size == 2) return parse("https://$forge/${pair[1]}")
            }

            val path = uri.path.orEmpty().trim('/')
            if (path.endsWith(".mpp") || path.endsWith(".json")) return SourceAddress(address, host, "", "")
            val parts = path.substringBefore("/-/").split('/').filter { it.isNotEmpty() }
            require(parts.size >= 2) { "Not the address of a repository" }
            // GitLab nests groups, the others do not
            val repo = if (host.startsWith("gitlab")) parts.last() else parts[1]
            val owner = if (host.startsWith("gitlab")) parts.dropLast(1).joinToString("/") else parts[0]
            return SourceAddress("https://$host/$owner/$repo", host, owner, repo)
        }
    }
}

/** Finds the newest bundle of a source. */
class SourceResolver(private val http: Http) {
    suspend fun latest(address: SourceAddress, prerelease: Boolean): BundleRelease {
        if (address.isDirect) {
            if (address.url.endsWith(".json")) return bundleJson(address.url)
            return BundleRelease(address.url.hashCode().toUInt().toString(16), address.url)
        }
        val errors = mutableListOf<Exception>()
        // The file a source keeps for managers, then the public registry, then the forge itself, which
        // allows few requests an hour
        val attempts = listOf<suspend () -> BundleRelease>(
            { bundleJson(rawUrl(address, if (prerelease) "dev" else "main")) },
            { registry(address, prerelease) },
            { releases(address, prerelease) }
        )
        for (attempt in attempts) {
            try {
                return attempt()
            } catch (e: IOException) {
                errors += e
            } catch (e: IllegalArgumentException) { // Includes answers that are not the expected JSON
                errors += e
            }
        }
        // Being offline is worth more to know than that the last resort has no such page
        throw errors.firstOrNull { it is IOException && it !is HttpException } ?: IOException("No patch bundle found", errors.last())
    }

    private suspend fun bundleJson(url: String): BundleRelease =
        PatchworkJson.decodeFromString<BundleRelease>(http.text(url)).checked()

    private suspend fun registry(address: SourceAddress, prerelease: Boolean): BundleRelease {
        val source = URLEncoder.encode(address.url, "UTF-8")
        return bundleJson("$REGISTRY/api/v3/bundle?source_url=$source&version=latest&channel=${if (prerelease) "any" else "stable"}")
    }

    private suspend fun releases(address: SourceAddress, prerelease: Boolean): BundleRelease {
        if (address.host != "github.com") throw IOException("No patch bundle found")
        val json = http.text("https://api.github.com/repos/${address.owner}/${address.repo}/releases?per_page=20")
        return PatchworkJson.decodeFromString<List<GitHubRelease>>(json)
            .filter { !it.draft && (prerelease || !it.prerelease) }
            .firstNotNullOfOrNull { release ->
                release.assets.firstOrNull { it.name.endsWith(".mpp") }?.let { BundleRelease(release.tag, it.url, release.body) }
            } ?: throw IOException("The releases hold no patch bundle")
    }

    private fun rawUrl(address: SourceAddress, branch: String) = when {
        address.host == "github.com" ->
            "https://raw.githubusercontent.com/${address.owner}/${address.repo}/$branch/patches-bundle.json"
        address.host.startsWith("gitlab") -> "${address.url}/-/raw/$branch/patches-bundle.json"
        else -> "${address.url}/raw/branch/$branch/patches-bundle.json"
    }

    private fun BundleRelease.checked(): BundleRelease {
        require(downloadUrl.startsWith("https://")) { "The bundle is not served over https" }
        // The other engines have formats of their own, which this one cannot load
        require(!downloadUrl.endsWith(".rvp") && !downloadUrl.endsWith(".jar")) { "This source is made for another patcher" }
        return copy(version = version.removePrefix("v"))
    }

    private companion object {
        const val REGISTRY = "https://patch-bundles.api.jmancentral.com"
    }
}
