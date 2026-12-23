package io.github.davidggjg.patchwork.engine

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.FileOutputStream
import java.io.FileDescriptor
import java.io.OutputStream
import java.io.PrintStream
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Runs the engine and reports every [EngineEvent]. As a process of its own it writes one JSON line
 * per event to its standard output, and inside another process it calls back.
 */
object EngineHost {
    @JvmStatic
    fun main(args: Array<String>) {
        val out = PrintStream(FileOutputStream(FileDescriptor.out), true, "UTF-8")
        val lock = Any()
        val emit: (EngineEvent) -> Unit = { event ->
            val line = encode(event)
            synchronized(lock) { out.println(line) }
        }
        // What patches print would otherwise end up between the events
        val captured = PrintStream(LineStream { emit(EngineEvent.Log("DEBUG", it)) }, true, "UTF-8")
        System.setOut(captured)
        System.setErr(captured)

        val succeeded = run(File(args.first()), emit)
        exitProcess(if (succeeded) 0 else 1)
    }

    fun encode(event: EngineEvent): String = PatchworkJson.encodeToString(event)

    fun decode(line: String): EngineEvent = PatchworkJson.decodeFromString(line)

    /** @return whether an APK came out. */
    fun run(requestFile: File, emit: (EngineEvent) -> Unit): Boolean {
        val runtime = Runtime.getRuntime()
        emit(EngineEvent.Ready(runtime.maxMemory() / MB, System.getProperty("java.vm.name").orEmpty()))
        captureLogs(emit)

        val monitor = thread(isDaemon = true, name = "memory") {
            try {
                while (true) {
                    emit(EngineEvent.Memory((runtime.totalMemory() - runtime.freeMemory()) / MB, runtime.maxMemory() / MB))
                    Thread.sleep(1000)
                }
            } catch (_: InterruptedException) {
                // The run is over
            }
        }

        return try {
            val request = PatchworkJson.decodeFromString<PatchRequest>(requestFile.readText())
            val done = runBlocking { Engine(request, emit).run() }
            monitor.interrupt()
            emit(done)
            true
        } catch (error: Throwable) {
            monitor.interrupt()
            emit(failure(error))
            false
        }
    }

    private fun failure(error: Throwable): EngineEvent.Failed {
        val causes = generateSequence(error) { it.cause }.take(20).toList()
        val patch = causes.filterIsInstance<PatchFailure>().firstOrNull()
        return EngineEvent.Failed(
            message = error.message ?: error.toString(),
            stackTrace = error.stackTraceToString().take(60_000),
            patch = patch?.patch,
            source = patch?.source,
            outOfMemory = causes.any { it is OutOfMemoryError }
        )
    }

    private fun captureLogs(emit: (EngineEvent) -> Unit) {
        val root = Logger.getLogger("")
        root.handlers.forEach(root::removeHandler)
        root.level = Level.INFO
        root.addHandler(object : Handler() {
            override fun publish(record: LogRecord) {
                if (record.level.intValue() < Level.INFO.intValue()) return
                val text = record.message.orEmpty() + record.thrown?.let { "\n" + it.stackTraceToString() }.orEmpty()
                emit(EngineEvent.Log(record.level.name, text))
            }

            override fun flush() = Unit
            override fun close() = Unit
        })
    }

    private class LineStream(private val onLine: (String) -> Unit) : OutputStream() {
        private val buffer = java.io.ByteArrayOutputStream()

        @Synchronized
        override fun write(byte: Int) {
            if (byte == '\n'.code) {
                val line = buffer.toString("UTF-8").trimEnd()
                buffer.reset()
                if (line.isNotEmpty()) onLine(line)
            } else buffer.write(byte)
        }
    }

    private const val MB = 1024 * 1024L
}
