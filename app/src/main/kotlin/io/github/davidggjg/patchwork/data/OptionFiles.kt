package io.github.davidggjg.patchwork.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/** Files the user picked for the options of patches, such as an icon or a folder of icons. */
class OptionFiles(private val context: Context) {
    private val root = File(context.filesDir, "options")

    /** @return the path of the copy. */
    suspend fun keep(uri: Uri, isFolder: Boolean): String = withContext(Dispatchers.IO) {
        val home = File(root, UUID.randomUUID().toString().take(8)).apply { mkdirs() }
        if (isFolder) {
            val target = File(home, "folder").apply { mkdirs() }
            copyFolder(uri, DocumentsContract.getTreeDocumentId(uri), target, 0)
            target.path
        } else {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
            File(home, safe(name ?: "file")).also { copy(uri, it) }.path
        }
    }

    private fun copyFolder(tree: Uri, id: String, target: File, depth: Int) {
        if (depth > 6) return
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        context.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val child = File(target, safe(cursor.getString(1)))
                if (cursor.getString(2) == Document.MIME_TYPE_DIR) copyFolder(tree, cursor.getString(0), child.apply { mkdirs() }, depth + 1)
                else copy(DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)), child)
            }
        }
    }

    private fun copy(uri: Uri, target: File) {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open the file")
        input.use { from -> target.outputStream().use { from.copyTo(it) } }
    }

    private fun safe(name: String) = name.replace('/', '_').let { if (it == "." || it == "..") "_" else it }
}
