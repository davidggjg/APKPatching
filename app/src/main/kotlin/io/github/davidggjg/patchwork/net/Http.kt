package io.github.davidggjg.patchwork.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class HttpException(val code: Int, url: String) : IOException("HTTP $code: $url")

class Http {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun text(url: String): String = withContext(Dispatchers.IO) {
        send(url, emptyMap()).use { response ->
            // What is read whole is small. Anything larger is not what was asked for
            val body = response.body.source()
            if (body.request(MAX_TEXT + 1)) throw IOException("Unexpectedly large answer: $url")
            body.readUtf8()
        }
    }

    /** Downloads into [target], which only exists once it is whole. */
    suspend fun download(
        url: String,
        target: File,
        headers: Map<String, String> = emptyMap(),
        onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }
    ) = withContext(Dispatchers.IO) {
        val partial = File(target.path + ".part")
        target.absoluteFile.parentFile?.mkdirs()
        try {
            send(url, headers).use { response ->
                val total = response.body.contentLength()
                response.body.byteStream().use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(128 * 1024)
                        var done = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            done += read
                            onProgress(done, total)
                        }
                        if (total >= 0 && done != total) throw IOException("The download was cut short")
                    }
                }
            }
            target.delete()
            if (!partial.renameTo(target)) throw IOException("Cannot save $target")
        } finally {
            partial.delete()
        }
    }

    private suspend fun send(url: String, headers: Map<String, String>): Response {
        val request = Request.Builder().url(url).apply { headers.forEach { (name, value) -> header(name, value) } }.build()
        val response = client.newCall(request).await()
        if (response.isSuccessful) return response
        response.close()
        throw HttpException(response.code, url)
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) =
                continuation.resume(response) { _, unused, _ -> unused.close() }
        })
    }

    private companion object {
        const val MAX_TEXT = 8L * 1024 * 1024
    }
}
