// Downloads one model to <file>.part, verifies its size and SHA-256, then renames it. When the
// connection is lost it tries again and continues where it stopped, also after Munshi was closed.
package app.munshi.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

object Downloader {
    /** In a row, without getting any further. With the wait in between, this is about five minutes. */
    private const val TRIES = 60

    fun download(
        model: CatalogModel,
        folder: File,
        cancelled: () -> Boolean = { false },
        retryWaitMs: Long = 5_000,
        onProgress: (Long) -> Unit = {},
    ) {
        folder.mkdirs()
        val part = File(folder, "${model.file}.part")
        if (folder.usableSpace < model.sizeBytes - part.length()) {
            throw MunshiException("Not enough free space: ${model.name} needs ${gigabytes(model.sizeBytes)}.")
        }
        try {
            fetchAll(model, part, cancelled, retryWaitMs, onProgress)
            verify(model, part, cancelled)
            if (!part.renameTo(File(folder, model.file))) throw MunshiException("The model could not be saved.")
        } catch (e: IOException) {
            // What is there so far stays for the next time.
            throw MunshiException("The connection was lost. Tap Download to continue. (${e.message ?: e.javaClass.simpleName})")
        } catch (e: MunshiException) {
            part.delete()
            throw e
        }
    }

    private fun fetchAll(model: CatalogModel, part: File, cancelled: () -> Boolean, waitMs: Long, onProgress: (Long) -> Unit) {
        var furthest = part.length()
        var failures = 0
        while (part.length() < model.sizeBytes) {
            try {
                fetch(model, part, cancelled, onProgress)
                if (part.length() < model.sizeBytes) throw IOException("the server stopped early")
            } catch (e: IOException) {
                if (part.length() > furthest) failures = 0
                furthest = maxOf(furthest, part.length())
                if (++failures >= TRIES) throw e
                var waited = 0L
                while (waited < waitMs) {
                    checkCancelled(cancelled)
                    Thread.sleep(minOf(200, waitMs))
                    waited += 200
                }
            }
        }
    }

    /** Gets what is missing, or everything when the server cannot send only a part. */
    private fun fetch(model: CatalogModel, part: File, cancelled: () -> Boolean, onProgress: (Long) -> Unit) {
        checkCancelled(cancelled)
        val start = part.length()
        val connection = URI(model.url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 30_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (start > 0) connection.setRequestProperty("Range", "bytes=$start-")
            val status = connection.responseCode
            val continues = status == 206 && connection.getHeaderField("Content-Range").orEmpty().startsWith("bytes $start-")
            when {
                status == 200 || continues -> Unit
                status == 416 -> throw MunshiException("The downloaded size does not match the catalogue.")
                // The server is busy or has a problem of its own.
                status == 429 || status >= 500 -> throw IOException("HTTP $status")
                else -> throw MunshiException("The download server answered HTTP $status.")
            }
            var received = if (continues) start else 0L
            onProgress(received)
            connection.inputStream.use { input ->
                FileOutputStream(part, continues).use { output ->
                    val buffer = ByteArray(1 shl 16)
                    while (received <= model.sizeBytes) {
                        checkCancelled(cancelled)
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        received += n
                        onProgress(received)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun verify(model: CatalogModel, part: File, cancelled: () -> Boolean) {
        if (part.length() != model.sizeBytes) throw MunshiException("The downloaded size does not match the catalogue.")
        val hash = MessageDigest.getInstance("SHA-256")
        part.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                checkCancelled(cancelled)
                val n = input.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
        }
        val sha256 = hash.digest().joinToString("") { "%02x".format(it) }
        if (!sha256.equals(model.sha256, ignoreCase = true)) {
            throw MunshiException("The checksum of the downloaded file does not match the catalogue.")
        }
    }

    private fun checkCancelled(cancelled: () -> Boolean) {
        if (cancelled()) throw MunshiException("Download cancelled.")
    }
}

fun gigabytes(bytes: Long): String = "%.1f GB".format(bytes / 1e9)
