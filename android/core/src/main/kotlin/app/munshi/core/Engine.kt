// The bundled llama.cpp server as a child process on 127.0.0.1. Text never goes further.
package app.munshi.core

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.URI
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/**
 * `libraries` is where the program and everything it loads are. With a thread on every core of a phone
 * the engine stalls whenever Android needs one of them, so by default it uses half.
 */
class Engine(
    private val program: File,
    private val libraries: File,
    private val threads: Int = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(2),
    /** Gets how long things took, never the text. */
    private val log: (String) -> Unit = {},
) {
    private class Running(val process: Process, val model: File, val port: Int, val key: String)

    /** One job. `cancel` can be called from any thread, also before the engine has started. */
    class Call {
        @Volatile internal var connection: HttpURLConnection? = null
        @Volatile var cancelled = false
            private set

        fun cancel() {
            cancelled = true
            connection?.disconnect()
        }

        internal fun check() {
            if (cancelled) throw MunshiException("Cancelled.")
        }
    }

    private var running: Running? = null

    /** One at a time. */
    @Synchronized
    fun refine(text: String, mode: Mode, model: File, call: Call = Call()): String =
        Refinement.refine(text, mode) { system, user ->
            val begin = System.nanoTime()
            val engine = start(model, call)
            val ready = System.nanoTime()
            chat(engine, system, user, call).also {
                val end = System.nanoTime()
                log("$mode: engine ready in ${(ready - begin) / 1_000_000} ms, answered in ${(end - ready) / 1_000_000} ms")
            }
        }

    @Synchronized
    fun stop() {
        val process = running?.process ?: return
        running = null
        process.destroy()
        if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
    }

    private fun start(model: File, call: Call): Running {
        running?.let { if (it.model == model && it.process.isAlive) return it }
        stop()
        call.check()
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        // Other apps on the phone can reach 127.0.0.1 too, so the engine only answers to this key.
        val key = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val builder = ProcessBuilder(
            program.path, "-m", model.path, "--host", "127.0.0.1", "--port", "$port",
            "--reasoning", "off", "-c", "4096", "-np", "1", "-t", "$threads",
            // Without a second, rearranged copy of the model: as fast on a phone, and it saves about 700 MB.
            "--no-repack",
        )
        builder.directory(libraries).redirectErrorStream(true)
        builder.environment()["LD_LIBRARY_PATH"] = libraries.path
        builder.environment()["LLAMA_API_KEY"] = key
        val process = try {
            builder.start()
        } catch (e: IOException) {
            throw MunshiException("Could not start the model engine: ${e.message}")
        }
        // Its messages are dropped: they can hold the user's text. Unread, they would block it.
        Thread {
            val dropped = ByteArray(8192)
            try {
                process.inputStream.use { while (it.read(dropped) >= 0) continue }
            } catch (_: IOException) {
                // The engine ended.
            }
        }.apply { isDaemon = true }.start()
        val started = Running(process, model, port, key)
        running = started
        try {
            waitUntilHealthy(started, call)
        } catch (e: Exception) {
            stop()
            throw e
        }
        return started
    }

    private fun waitUntilHealthy(engine: Running, call: Call) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(HEALTH_TIMEOUT_S)
        while (true) {
            call.check()
            if (!engine.process.isAlive) {
                throw MunshiException("The model engine stopped before it was ready. The phone may be low on memory.")
            }
            if (health(engine.port) == 200) return
            if (System.nanoTime() > deadline) throw MunshiException("The model engine did not become ready in time.")
            Thread.sleep(200)
        }
    }

    private fun health(port: Int): Int = try {
        val connection = open(port, "/health", 2_000)
        try { connection.responseCode } finally { connection.disconnect() }
    } catch (_: IOException) {
        0
    }

    private fun chat(engine: Running, system: String, user: String, call: Call): String {
        fun message(role: String, content: String) = JSONObject().put("role", role).put("content", content)
        val body = JSONObject()
            .put("stream", false)
            .put("temperature", 0.2)
            .put("messages", JSONArray().put(message("system", system)).put(message("user", user)))
            .toString().toByteArray()
        val status: Int
        val reply: String
        try {
            val connection = open(engine.port, "/v1/chat/completions", REPLY_TIMEOUT_MS)
            call.connection = connection
            try {
                call.check()
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setRequestProperty("Authorization", "Bearer ${engine.key}")
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
                status = connection.responseCode
                val stream = if (status < 400) connection.inputStream else connection.errorStream
                reply = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            } finally {
                call.connection = null
                connection.disconnect()
            }
        } catch (e: IOException) {
            call.check()
            throw MunshiException("The local model did not answer: ${e.message}")
        }
        call.check()
        if (status != 200) throw MunshiException("The local model answered HTTP $status.")
        return contentOf(reply) ?: throw MunshiException("Empty reply from the local model.")
    }

    private fun contentOf(reply: String): String? = try {
        JSONObject(reply).getJSONArray("choices").getJSONObject(0).getJSONObject("message").get("content") as? String
    } catch (_: Exception) {
        null
    }

    /** Never through a proxy. */
    private fun open(port: Int, path: String, timeoutMs: Int): HttpURLConnection {
        val connection = URI("http://127.0.0.1:$port$path").toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
        connection.connectTimeout = 2_000
        connection.readTimeout = timeoutMs
        return connection
    }

    private companion object {
        const val HEALTH_TIMEOUT_S = 120L
        const val REPLY_TIMEOUT_MS = 300_000
    }
}
