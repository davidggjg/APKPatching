package io.github.davidggjg.patchwork.apk

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import app.morphe.patcher.apk.ApkManifest
import app.morphe.patcher.apk.SplitArchive
import io.github.davidggjg.patchwork.engine.Keystores
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** An app on this device. */
data class InstalledApp(
    val packageName: String,
    val label: String,
    val version: String,
    val versionCode: Long,
    val isSystem: Boolean,
    /** SHA-256 of the certificates it is signed with. */
    val certificates: Set<String>
)

/** An APK or a split archive that can be patched. */
@Serializable
data class ApkFile(
    val path: String,
    val packageName: String,
    val label: String,
    val version: String,
    val versionCode: Long,
    val minSdk: Int? = null
) {
    val file get() = File(path)
}

class Apks(private val context: Context) {
    private val packages: PackageManager = context.packageManager
    private val originals = File(context.filesDir, "originals")
    private val incoming = File(context.cacheDir, "incoming")

    fun installed(packageName: String): InstalledApp? = try {
        packages.getPackageInfo(packageName, SIGNATURES).toApp()
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    /** Every app with an icon in the launcher, which is what makes sense to patch. */
    suspend fun launchable(): List<InstalledApp> = withContext(Dispatchers.IO) {
        packages.getInstalledPackages(0)
            .filter { it.packageName != context.packageName && packages.getLaunchIntentForPackage(it.packageName) != null }
            .map { it.toApp() }
            .sortedBy { it.label.lowercase() }
    }

    /** Copies an installed app out, splits included, as the file it was installed from may go at any time. */
    suspend fun takeInstalled(packageName: String): ApkFile = withContext(Dispatchers.IO) {
        val info = packages.getApplicationInfo(packageName, 0)
        val parts = listOf(info.sourceDir) + info.splitSourceDirs.orEmpty()
        val target = incomingFile(if (parts.size == 1) "$packageName.apk" else "$packageName.apks")
        if (parts.size == 1) {
            File(parts.single()).copyTo(target)
        } else {
            ZipOutputStream(target.outputStream().buffered()).use { zip ->
                zip.setLevel(Deflater.NO_COMPRESSION)
                parts.forEach { part ->
                    zip.putNextEntry(ZipEntry(File(part).name))
                    File(part).inputStream().use { it.copyTo(zip) }
                }
            }
        }
        accept(target)
    }

    suspend fun takeDocument(uri: Uri): ApkFile = withContext(Dispatchers.IO) {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "app.apk"
        val target = incomingFile(name)
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open the file")
        input.use { source -> target.outputStream().use { source.copyTo(it) } }
        accept(target)
    }

    /** A place for a file on its way in. What was there before was used or given up. */
    fun incomingFile(name: String): File {
        incoming.deleteRecursively()
        incoming.mkdirs()
        val safe = name.substringAfterLast('/').replace(Regex("[^\\w.+-]"), "_").takeLast(120)
        return File(incoming, safe)
    }

    /** Reads what [file] is and keeps it among the originals, which outlive the cache. */
    suspend fun accept(file: File): ApkFile = withContext(Dispatchers.IO) {
        val manifest = try {
            ApkManifest.of(file, true)
        } catch (e: Exception) {
            throw IOException("This is not an Android app", e)
        }
        val version = manifest.versionName ?: manifest.versionCode.toString()
        val extension = if (SplitArchive.isSplitArchive(file)) "apks" else "apk"
        val folder = File(originals, manifest.packageName).apply { mkdirs() }
        val target = File(folder, "${version.replace(Regex("[^\\w.+-]"), "_")}-${manifest.versionCode}.$extension")
        if (file != target) {
            target.delete()
            if (!file.renameTo(target)) file.copyTo(target, overwrite = true)
            file.delete()
        }
        // One version of an app is enough
        folder.listFiles()?.filter { it != target }?.forEach { it.delete() }
        ApkFile(
            target.path, manifest.packageName, manifest.label ?: manifest.packageName,
            version, manifest.versionCode, manifest.minSdkVersion
        )
    }

    /** The original of [packageName] kept from an earlier run. */
    suspend fun original(packageName: String): ApkFile? = withContext(Dispatchers.IO) {
        val file = File(originals, packageName).listFiles()?.maxByOrNull { it.lastModified() } ?: return@withContext null
        runCatching { accept(file) }.getOrNull()
    }

    fun forgetOriginal(packageName: String) {
        File(originals, packageName).deleteRecursively()
    }

    fun originalsSize(): Long = originals.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun forgetOriginals() {
        originals.deleteRecursively()
    }

    /** The certificates of an APK file, or null for a split archive or when they cannot be read. */
    suspend fun certificates(apk: ApkFile): Set<String>? = withContext(Dispatchers.IO) {
        if (SplitArchive.isSplitArchive(apk.file)) null
        else runCatching { Keystores.certificatesOf(apk.file, Build.VERSION.SDK_INT) }.getOrNull()
    }

    fun launch(packageName: String): Boolean {
        val intent = packages.getLaunchIntentForPackage(packageName) ?: return false
        context.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    private fun PackageInfo.toApp(): InstalledApp {
        val app = applicationInfo
        return InstalledApp(
            packageName = packageName,
            label = app?.loadLabel(packages)?.toString() ?: packageName,
            version = versionName.orEmpty(),
            versionCode = if (Build.VERSION.SDK_INT >= 28) longVersionCode else @Suppress("DEPRECATION") versionCode.toLong(),
            isSystem = app != null && app.flags and ApplicationInfo.FLAG_SYSTEM != 0,
            certificates = signers().mapTo(LinkedHashSet()) { certificate ->
                MessageDigest.getInstance("SHA-256").digest(certificate).joinToString("") { "%02x".format(it) }
            }
        )
    }

    private fun PackageInfo.signers(): List<ByteArray> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
        } else {
            @Suppress("DEPRECATION") signatures
        }
        return signatures.orEmpty().map { it.toByteArray() }
    }

    private companion object {
        val SIGNATURES = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
    }
}
