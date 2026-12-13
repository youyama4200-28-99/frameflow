package jp.local.smbvideo.playback

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import jp.local.smbvideo.smb.SmbCredentials
import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Exposes one authenticated SMB object to a local player without ever placing
 * NAS credentials in the child process command line. The random URL is bound
 * to loopback only and disappears with this object.
 */
internal class SmbLoopbackMediaServer(
    private val smbUri: String,
    private val openInput: () -> SeekableMediaInput,
) : Closeable {
    constructor(smbUri: String, credentials: SmbCredentials) : this(smbUri, { openSmbInput(smbUri, credentials) })
    private val token = UUID.randomUUID().toString().replace("-", "")
    private val executor: ExecutorService = Executors.newCachedThreadPool { task ->
        Thread(task, "frameflow-smb-loopback").apply { isDaemon = true }
    }
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0).apply {
        createContext("/media/$token") { exchange -> serve(exchange) }
        this.executor = this@SmbLoopbackMediaServer.executor
        start()
    }

    val mediaUrl: String = "http://127.0.0.1:${server.address.port}/media/$token"

    private fun serve(exchange: HttpExchange) {
        try {
            if (exchange.requestMethod != "GET" && exchange.requestMethod != "HEAD") {
                exchange.sendResponseHeaders(405, -1)
                return
            }
            openInput().use { input ->
                val requestedRange = exchange.requestHeaders.getFirst("Range")
                val range = parseHttpRange(requestedRange, input.size)
                if (range == null) {
                    exchange.responseHeaders.add("Content-Range", "bytes */${input.size}")
                    exchange.sendResponseHeaders(416, -1)
                    return
                }
                val start = range.first
                val endInclusive = range.last
                val contentLength = endInclusive - start + 1
                exchange.responseHeaders.add("Accept-Ranges", "bytes")
                exchange.responseHeaders.add("Cache-Control", "no-store")
                exchange.responseHeaders.add("Content-Type", mediaContentType(smbUri))
                val partial = !requestedRange.isNullOrBlank()
                if (exchange.requestMethod == "GET") input.seek(start)
                if (partial) exchange.responseHeaders.add(
                    "Content-Range",
                    "bytes $start-$endInclusive/${input.size}",
                )
                if (exchange.requestMethod == "HEAD") {
                    exchange.responseHeaders.add("Content-Length", contentLength.toString())
                    exchange.sendResponseHeaders(if (partial) 206 else 200, -1)
                    return
                }
                exchange.sendResponseHeaders(if (partial) 206 else 200, contentLength)
                exchange.responseBody.use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var remaining = contentLength
                    while (remaining > 0) {
                        val read = input.read(buffer, minOf(buffer.size.toLong(), remaining).toInt())
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        remaining -= read
                    }
                }
            }
        } catch (_: Exception) {
            runCatching { exchange.sendResponseHeaders(500, -1) }
        } finally {
            exchange.close()
        }
    }

    override fun close() {
        server.stop(0)
        executor.shutdownNow()
    }
}

internal fun parseHttpRange(header: String?, size: Long): LongRange? {
    if (size <= 0) return null
    if (header.isNullOrBlank()) return 0L..(size - 1)
    if (!header.startsWith("bytes=") || header.contains(',')) return null
    val value = header.removePrefix("bytes=").trim()
    val separator = value.indexOf('-')
    if (separator < 0) return null
    val startText = value.substring(0, separator).trim()
    val endText = value.substring(separator + 1).trim()
    return when {
        startText.isEmpty() -> {
            val suffixLength = endText.toLongOrNull()?.takeIf { it > 0 } ?: return null
            (size - minOf(size, suffixLength))..(size - 1)
        }
        else -> {
            val start = startText.toLongOrNull()?.takeIf { it in 0 until size } ?: return null
            val end = if (endText.isEmpty()) size - 1 else {
                endText.toLongOrNull()?.coerceAtMost(size - 1)?.takeIf { it >= start } ?: return null
            }
            start..end
        }
    }
}

private fun mediaContentType(uri: String): String = when (uri.substringAfterLast('.', "").lowercase()) {
    "mp4", "m4v" -> "video/mp4"
    "webm" -> "video/webm"
    "mkv" -> "video/x-matroska"
    "avi" -> "video/x-msvideo"
    else -> "application/octet-stream"
}
