package io.github.davidggjg.patchwork.data

import android.content.Context
import android.net.Uri
import io.github.davidggjg.patchwork.Container
import io.github.davidggjg.patchwork.engine.Keystores
import io.github.davidggjg.patchwork.engine.PatchworkJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * One file with everything that cannot be downloaded again: the signing key, the setups, the popups
 * with their images and the history. The key inside is locked with the password of the user.
 */
class BackupManager(private val context: Context, private val container: Container) {
    private val images = File(context.filesDir, "images")

    suspend fun export(target: Uri, password: String) = withContext(Dispatchers.IO) {
        Keystores.ensure(container.keystore)
        val backup = Backup(
            createdAt = System.currentTimeMillis(),
            settings = container.settings.value,
            sources = container.sourceStore.value,
            setups = container.setups.value,
            popups = container.popups.value,
            history = container.history.value
        )
        val output = context.contentResolver.openOutputStream(target, "wt") ?: throw IOException("Cannot write there")
        ZipOutputStream(output.buffered()).use { zip ->
            fun entry(name: String, content: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }
            entry(STATE, PatchworkJson.encodeToString(Backup.serializer(), backup).encodeToByteArray())
            entry(KEY, Keystores.export(container.keystore, password))
            images.listFiles()?.forEach { entry("images/${it.name}", it.readBytes()) }
        }
        container.settings.update { it.copy(keyBackedUp = true) }
    }

    /** @throws IllegalArgumentException If the password is wrong, in which case nothing was changed. */
    suspend fun import(source: Uri, password: String) = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(source) ?: throw IOException("Cannot open the file")
        val entries = HashMap<String, ByteArray>()
        ZipInputStream(input.buffered()).use { zip ->
            generateSequence { zip.nextEntry }.filter { !it.isDirectory }.forEach { entries[it.name] = zip.readBytes() }
        }
        val state = entries[STATE] ?: throw IOException("This is not a Patchwork backup")
        val backup = PatchworkJson.decodeFromString(Backup.serializer(), state.decodeToString())
        entries[KEY]?.let { Keystores.import(it.inputStream(), password, container.keystore) }

        images.mkdirs()
        entries.filterKeys { it.startsWith("images/") }.forEach { (name, content) ->
            // The name comes from a file, so only its last part counts
            File(images, name.substringAfterLast('/')).writeBytes(content)
        }
        container.settings.update { backup.settings.copy(onboarded = true, keyBackedUp = true) }
        // The bundles are not part of a backup and are downloaded again
        container.sourceStore.update { backup.sources.map { it.copy(version = null) } }
        container.setups.update { backup.setups }
        container.popups.update {
            backup.popups.copy(popups = backup.popups.popups.map { saved ->
                val image = saved.popup.image.takeIf { it.isNotEmpty() }?.let { File(images, it.substringAfterLast('/')).path }
                saved.copy(popup = saved.popup.copy(image = image.orEmpty()))
            })
        }
        container.history.update { backup.history }
        container.sources.refresh(onlyMissing = true)
        Unit
    }

    suspend fun exportKey(target: Uri, password: String) = withContext(Dispatchers.IO) {
        Keystores.ensure(container.keystore)
        val output = context.contentResolver.openOutputStream(target, "wt") ?: throw IOException("Cannot write there")
        output.use { it.write(Keystores.export(container.keystore, password)) }
        container.settings.update { it.copy(keyBackedUp = true) }
    }

    suspend fun importKey(source: Uri, password: String) = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(source) ?: throw IOException("Cannot open the file")
        input.use { Keystores.import(it, password, container.keystore) }
        container.settings.update { it.copy(keyBackedUp = true) }
    }

    /** Copies a picked image to where backups and runs find it. */
    suspend fun keepImage(source: Uri, id: String): String = withContext(Dispatchers.IO) {
        images.mkdirs()
        val extension = when (context.contentResolver.getType(source)) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> "jpg"
        }
        // A new name each time, as images are cached by it
        val file = File(images, "$id-${System.currentTimeMillis()}.$extension")
        val input = context.contentResolver.openInputStream(source) ?: throw IOException("Cannot open the image")
        input.use { from -> file.outputStream().use { from.copyTo(it) } }
        images.listFiles()?.filter { it.name.startsWith("$id-") && it != file }?.forEach { it.delete() }
        file.path
    }

    private companion object {
        const val STATE = "patchwork.json"
        const val KEY = "signing.p12"
    }
}
