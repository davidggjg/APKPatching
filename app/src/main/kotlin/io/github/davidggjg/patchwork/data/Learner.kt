package io.github.davidggjg.patchwork.data

import android.util.AtomicFile
import android.util.Log
import io.github.davidggjg.patchwork.apk.ApkFile
import io.github.davidggjg.patchwork.engine.AppReader
import io.github.davidggjg.patchwork.engine.AppReport
import io.github.davidggjg.patchwork.engine.PatchworkJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/** How far the app got with learning another one. */
data class Learning(
    /** What it knows, which may be about an earlier version while a new one is read. */
    val report: AppReport? = null,
    /** 0 to 1 while it reads. */
    val progress: Float? = null,
    val classes: Int = 0,
    val error: String? = null
)

/** Reads apps in the background, so that patches can be made for the ones nobody made any for. */
class Learner(private val folder: File, private val scope: CoroutineScope) {
    private val state = MutableStateFlow<Map<String, Learning>>(emptyMap())
    val flow: StateFlow<Map<String, Learning>> = state

    /** One at a time, as a big app takes much of the memory there is. */
    private val turn = Mutex()

    fun of(packageName: String) = state.value[packageName]

    /** What was learned in an earlier session. */
    fun recall(packageName: String) {
        if (packageName in state.value) return
        val report = runCatching { PatchworkJson.decodeFromString(AppReport.serializer(), file(packageName).readFully().decodeToString()) }.getOrNull()
        if (report?.format == AppReport.CURRENT) state.update { if (packageName in it) it else it + (packageName to Learning(report)) }
    }

    fun knows(apk: ApkFile) = of(apk.packageName)?.report?.versionCode == apk.versionCode

    /** Reads [apk], unless that is what it is doing or what it did. It goes on when the screen is left. */
    fun learn(apk: ApkFile) {
        val name = apk.packageName
        var start = false
        state.update { all ->
            val now = all[name] ?: Learning()
            start = now.progress == null && now.report?.versionCode != apk.versionCode
            if (start) all + (name to now.copy(progress = 0f, classes = 0, error = null)) else all
        }
        if (start) scope.launch(Dispatchers.IO) { turn.withLock { read(apk) } }
    }

    private fun read(apk: ApkFile) {
        val name = apk.packageName
        try {
            val report = AppReader(apk.file, name, apk.versionCode).read { progress, classes ->
                state.update { it + (name to (it[name] ?: Learning()).copy(progress = progress, classes = classes)) }
            }
            state.update { it + (name to Learning(report)) }
            keep(report)
        } catch (e: Throwable) {
            // Out of memory as well: that ends the reading, not the app
            Log.e("Learner", "Cannot read $name", e)
            state.update { it + (name to Learning(it[name]?.report, error = e.message ?: e.toString())) }
        }
    }

    private fun keep(report: AppReport) {
        folder.mkdirs()
        val file = file(report.packageName)
        val stream = file.startWrite()
        stream.write(PatchworkJson.encodeToString(AppReport.serializer(), report).encodeToByteArray())
        file.finishWrite(stream)
    }

    private fun file(packageName: String) = AtomicFile(File(folder, "$packageName.json"))
}
