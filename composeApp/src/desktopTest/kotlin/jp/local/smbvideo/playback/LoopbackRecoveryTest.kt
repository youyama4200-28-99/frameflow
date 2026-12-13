package jp.local.smbvideo.playback

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LoopbackRecoveryTest {
    @Test fun rangeRetryAfterUnavailableSourceFailedSeekAndInterruptedBody() {
        val attempts = AtomicInteger()
        val closes = AtomicInteger()
        val bytes = ByteArray(64) { it.toByte() }
        SmbLoopbackMediaServer("fixture.mp4") {
            val attempt = attempts.incrementAndGet()
            if (attempt == 1) throw IOException("offline")
            object : SeekableMediaInput {
                override val size = bytes.size.toLong()
                var offset = 0
                override fun seek(position: Long) {
                    if (attempt == 2) throw IOException("disconnected during seek")
                    offset = position.toInt()
                }
                override fun read(buffer: ByteArray, length: Int): Int {
                    if (attempt == 3 && offset >= 16) throw IOException("connection lost")
                    val count = minOf(length, 16, bytes.size - offset)
                    if (count == 0) return -1
                    bytes.copyInto(buffer, 0, offset, offset + count)
                    offset += count
                    return count
                }
                override fun close() { closes.incrementAndGet() }
            }
        }.use { bridge ->
            fun request(range: String, check: (HttpURLConnection) -> Unit) {
                val http = URI(bridge.mediaUrl).toURL().openConnection() as HttpURLConnection
                try {
                    http.connectTimeout = 3_000
                    http.readTimeout = 3_000
                    http.setRequestProperty("Range", range)
                    check(http)
                } finally { http.disconnect() }
            }
            repeat(2) { request("bytes=0-") { assertEquals(500, it.responseCode) } }
            request("bytes=0-") { http ->
                assertEquals(206, http.responseCode)
                assertEquals(64L, http.contentLengthLong)
                http.inputStream.use { assertContentEquals(bytes.copyOfRange(0, 16), it.readNBytes(16)) }
            }
            request("bytes=16-") { http ->
                assertEquals(206, http.responseCode)
                assertEquals("bytes 16-63/64", http.getHeaderField("Content-Range"))
                http.inputStream.use { assertContentEquals(bytes.copyOfRange(16, 64), it.readBytes()) }
            }
        }
        assertEquals(4, attempts.get())
        assertEquals(3, closes.get())
    }
}
