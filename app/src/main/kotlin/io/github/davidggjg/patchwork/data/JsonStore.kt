package io.github.davidggjg.patchwork.data

import android.util.AtomicFile
import android.util.Log
import io.github.davidggjg.patchwork.engine.PatchworkJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import java.io.File
import java.io.FileNotFoundException

/** A value in memory that is written to a file whenever it changes. */
class JsonStore<T>(
    file: File,
    private val serializer: KSerializer<T>,
    default: T,
    scope: CoroutineScope
) {
    private val file = AtomicFile(file)
    private val state = MutableStateFlow(read(default))
    val flow: StateFlow<T> = state
    val value: T get() = state.value

    init {
        // One writer in order. Changes that come faster than the disk collapse into the last
        scope.launch(Dispatchers.IO) { state.drop(1).collect(::write) }
    }

    fun update(change: (T) -> T) = state.update(change)

    private fun read(default: T): T = try {
        PatchworkJson.decodeFromString(serializer, file.readFully().decodeToString())
    } catch (_: FileNotFoundException) {
        default
    } catch (e: Exception) {
        Log.e("JsonStore", "Unreadable: ${file.baseFile}", e)
        // Set aside rather than overwritten, so nothing is lost for good
        file.baseFile.copyTo(File(file.baseFile.path + ".broken"), overwrite = true)
        default
    }

    private fun write(value: T) {
        val stream = file.startWrite()
        try {
            stream.write(PatchworkJson.encodeToString(serializer, value).encodeToByteArray())
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            Log.e("JsonStore", "Cannot write ${file.baseFile}", e)
        }
    }
}
