// Downloads one model to <file>.part, verifies its size and SHA-256, then renames it. Anything that
// goes wrong removes the .part file.
package app.munshi.core

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

object Downloader {
    fun download(
        model: CatalogModel,
        folder: File,
        cancelled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {},
    ) {
        folder.mkdirs()
        val part = File(folder, "${model.file}.part")
        part.delete()
        if (folder.usableSpace < model.sizeBytes) {
            throw MunshiException("Not enough free space: ${model.name} needs ${gigabytes(model.sizeBytes)}.")
        }
        try {
            fetch(model, part, cancelled, onProgress)
            if (!part.renameTo(File(folder, model.file))) throw MunshiException("The model could not be saved.")
        } catch (e: IOException) {
            throw MunshiException("Download failed: ${e.message ?: "connection lost"}")
        } finally {
            part.delete()
        }
    }

    private fun fetch(model: CatalogModel, part: File, cancelled: () -> Boolean, onProgress: (Long) -> Unit) {
        val connection = URI(model.url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 30_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (connection.responseCode != 200) {
                throw MunshiException("The download server answered HTTP ${connection.responseCode}.")
            }
            val hash = MessageDigest.getInstance("SHA-256")
            var received = 0L
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 16)
                    while (received <= model.sizeBytes) {
                        if (cancelled()) throw MunshiException("Download cancelled.")
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        hash.update(buffer, 0, n)
                        received += n
                        onProgress(received)
                    }
                }
            }
            if (received != model.sizeBytes) throw MunshiException("The downloaded size does not match the catalogue.")
            val sha256 = hash.digest().joinToString("") { "%02x".format(it) }
            if (!sha256.equals(model.sha256, ignoreCase = true)) {
                throw MunshiException("The checksum of the downloaded file does not match the catalogue.")
            }
            if (cancelled()) throw MunshiException("Download cancelled.")
        } finally {
            connection.disconnect()
        }
    }
}

fun gigabytes(bytes: Long): String = "%.1f GB".format(bytes / 1e9)
