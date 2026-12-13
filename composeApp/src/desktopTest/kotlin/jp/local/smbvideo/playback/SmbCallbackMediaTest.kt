package jp.local.smbvideo.playback

import kotlin.test.*
import java.io.IOException

class SmbCallbackMediaTest {
    private class MemoryInput : SeekableMediaInput {
        val bytes = byteArrayOf(1, 2, 3, 4)
        var position = 0
        var closes = 0
        override val size = bytes.size.toLong()
        override fun read(buffer: ByteArray, length: Int): Int {
            if (position == bytes.size) return -1
            val count = minOf(length, bytes.size - position)
            bytes.copyInto(buffer, 0, position, position + count)
            position += count
            return count
        }
        override fun seek(position: Long) { this.position = position.toInt() }
        override fun close() { closes++ }
    }
    private class TestMedia(factory: () -> SeekableMediaInput) : SmbCallbackMedia(factory) {
        fun openInput() = onOpen()
        fun readInput(bytes: ByteArray, length: Int) = onRead(bytes, length)
        fun seekInput(position: Long) = onSeek(position)
        fun size() = onGetSize()
    }
    @Test fun readsSeeksAndSignalsEof() {
        val input = MemoryInput()
        val media = TestMedia { input }
        try {
            assertTrue(media.openInput()); assertEquals(4L, media.size())
            val bytes = ByteArray(4)
            assertEquals(2, media.readInput(bytes, 2))
            assertContentEquals(byteArrayOf(1, 2, 0, 0), bytes)
            assertTrue(media.seekInput(3)); assertEquals(1, media.readInput(bytes, 4))
            assertEquals(4.toByte(), bytes[0]); assertEquals(-1, media.readInput(bytes, 4))
            assertFalse(media.seekInput(-1)); assertFalse(media.seekInput(5))
        } finally { media.close(); media.close() }
        assertEquals(1, input.closes)
    }
    @Test fun failedOpenReportsOnlySafeError() {
        val media = TestMedia { throw IOException("private-password private-path") }
        assertFalse(media.openInput())
        assertNotNull(media.error)
        assertFalse(media.error!!.contains("private"))
        media.close()
    }
    @Test fun reopeningClosesPreviousInput() {
        val inputs = mutableListOf<MemoryInput>()
        val media = TestMedia { MemoryInput().also(inputs::add) }
        assertTrue(media.openInput()); assertTrue(media.openInput())
        assertEquals(1, inputs[0].closes)
        media.close(); assertEquals(1, inputs[1].closes)
    }
}
