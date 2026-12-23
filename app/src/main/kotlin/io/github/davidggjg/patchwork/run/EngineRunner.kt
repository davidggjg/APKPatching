package io.github.davidggjg.patchwork.run

import android.app.ActivityManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.util.Log
import io.github.davidggjg.patchwork.engine.EngineEvent
import io.github.davidggjg.patchwork.engine.EngineHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.resume

/**
 * Runs the engine outside the process of the app, so running out of memory or a crash in a patch
 * ends the run and not the app.
 */
class EngineRunner(private val context: Context) {
    /**
     * @param heapMb The heap to give the engine, or 0 to choose one.
     * @param onEvent Called from any thread, one event at a time.
     */
    suspend fun run(request: File, heapMb: Int, onEvent: (EngineEvent) -> Unit) {
        var finished = false
        var ready = false
        val relay: (EngineEvent) -> Unit = { event ->
            ready = ready || event is EngineEvent.Ready
            finished = finished || event is EngineEvent.Done || event is EngineEvent.Failed
            onEvent(event)
        }

        if (Build.VERSION.SDK_INT >= MIN_SDK_FOR_PROCESS) {
            // A device may refuse the first size, for instance when little address space is free
            var heap = if (heapMb > 0) heapMb else defaultHeap()
            while (heap >= MIN_HEAP_MB) {
                val status = runProcess(request, heap, relay)
                if (finished) return
                if (ready) return onEvent(died(status))
                Log.w(TAG, "The engine did not start with $heap MB (status $status)")
                heap /= 2
            }
            onEvent(EngineEvent.Log("WARNING", "Could not start a process of its own, using the service"))
        }
        runService(request, relay)
        if (!finished) onEvent(died(null))
    }

    private fun died(status: Int?) = EngineEvent.Failed(
        message = "The engine was stopped by the system${status?.let { " (status $it)" }.orEmpty()}. Usually the device ran out of memory.",
        stackTrace = "",
        outOfMemory = true
    )

    private fun defaultHeap(): Int {
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        return (memory.totalMem / MB / 3).toInt().coerceIn(512, 2048)
    }

    private suspend fun runProcess(request: File, heapMb: Int, onEvent: (EngineEvent) -> Unit): Int? = withContext(Dispatchers.IO) {
        val app = context.applicationInfo
        val override = File(app.nativeLibraryDir, "libheap_override.so")
        if (!override.isFile) return@withContext null
        val binary = if (Process.is64Bit()) "/system/bin/app_process64" else "/system/bin/app_process32"
        val process = try {
            ProcessBuilder(binary, "-Djava.io.tmpdir=${context.cacheDir}", "/", EngineHost::class.java.name, request.path).apply {
                environment()["CLASSPATH"] = app.sourceDir
                environment()["LD_PRELOAD"] = override.path
                environment()["PATCHWORK_PROP_dalvik.vm.heapsize"] = "${heapMb}m"
                environment()["PATCHWORK_PROP_dalvik.vm.heapgrowthlimit"] = "${heapMb}m"
                environment()["TMPDIR"] = context.cacheDir.path
            }.start()
        } catch (e: java.io.IOException) {
            Log.w(TAG, "Cannot start $binary", e)
            return@withContext null
        }
        try {
            process.outputStream.close()
            thread(name = "engine-errors", isDaemon = true) {
                runCatching { process.errorStream.bufferedReader().forEachLine { Log.w(TAG, it) } }
            }
            coroutineScope {
                // Reading does not notice a cancellation, but it does notice the end of the process
                val killer = launch {
                    try {
                        awaitCancellation()
                    } finally {
                        process.destroyForcibly()
                    }
                }
                process.inputStream.bufferedReader().forEachLine { line ->
                    // Android itself may print a line of its own before the engine takes over
                    val event = runCatching { EngineHost.decode(line) }.getOrNull()
                    if (event != null) onEvent(event) else Log.i(TAG, line)
                }
                val status = if (process.waitFor(10, TimeUnit.SECONDS)) process.exitValue() else null
                killer.cancel()
                status
            }
        } finally {
            process.destroyForcibly()
        }
    }

    private suspend fun runService(request: File, onEvent: (EngineEvent) -> Unit) = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { continuation ->
            var pid = 0
            var connection: ServiceConnection? = null
            fun finish() {
                connection?.let { runCatching { context.unbindService(it) } }
                connection = null
                if (continuation.isActive) continuation.resume(Unit)
            }

            val answers = Messenger(Handler(Looper.getMainLooper()) { message ->
                when (message.what) {
                    EngineService.STARTED -> pid = message.arg1
                    EngineService.EVENT -> onEvent(EngineHost.decode(message.data.getString(EngineService.KEY).orEmpty()))
                    EngineService.ENDED -> finish()
                }
                true
            })
            connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    val message = Message.obtain(null, EngineService.RUN).apply {
                        data = Bundle().apply { putString(EngineService.KEY, request.path) }
                        replyTo = answers
                    }
                    try {
                        Messenger(binder).send(message)
                    } catch (_: RemoteException) {
                        finish()
                    }
                }

                // The process is gone, on its own or by the system
                override fun onServiceDisconnected(name: ComponentName) = finish()
            }
            continuation.invokeOnCancellation {
                connection?.let { runCatching { context.unbindService(it) } }
                if (pid != 0) Process.killProcess(pid)
            }
            val bound = context.bindService(
                Intent(context, EngineService::class.java), connection!!, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT
            )
            if (!bound) finish()
        }
    }

    companion object {
        private const val TAG = "Engine"
        private const val MB = 1024 * 1024L
        private const val MIN_HEAP_MB = 384

        /** Before Android 11 the heap of a process cannot be raised this way. */
        private const val MIN_SDK_FOR_PROCESS = 30
    }
}

/** The engine in a process of its own with the heap of the app, for when [EngineRunner] cannot do better. */
class EngineService : Service() {
    private val messenger = Messenger(Handler(Looper.getMainLooper()) { message ->
        val request = message.data.getString(KEY)
        val client = message.replyTo
        if (message.what == RUN && request != null) thread(name = "engine", isDaemon = false) {
            fun send(what: Int, text: String? = null) = try {
                client.send(Message.obtain(null, what, Process.myPid(), 0).apply {
                    if (text != null) data = Bundle().apply { putString(KEY, text) }
                })
            } catch (_: RemoteException) {
                Process.killProcess(Process.myPid()) // Nobody is waiting for this anymore
            }
            send(STARTED)
            EngineHost.run(File(request)) { send(EVENT, EngineHost.encode(it)) }
            send(ENDED)
            // Leaves nothing of one run behind for the next, and frees its memory
            Process.killProcess(Process.myPid())
        }
        true
    })

    override fun onBind(intent: Intent): IBinder = messenger.binder

    companion object {
        const val RUN = 1
        const val STARTED = 2
        const val EVENT = 3
        const val ENDED = 4
        const val KEY = "text"
    }
}
