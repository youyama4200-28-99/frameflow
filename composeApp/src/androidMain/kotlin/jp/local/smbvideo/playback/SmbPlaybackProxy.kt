package jp.local.smbvideo.playback

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.SystemClock
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import jp.local.smbvideo.smb.SmbCredentials
import java.io.Closeable
import java.io.IOException
import java.util.TreeMap
import java.util.concurrent.atomic.AtomicBoolean

/** Keep the descriptor alive until the player stops and releases its media. */
internal class SmbPlaybackProxy private constructor(
    val descriptor: ParcelFileDescriptor,
    private val callback: InputCallback,
) : Closeable {
    val readFailed: Boolean get() = callback.readFailed

    override fun close() {
        if (callback.closing.compareAndSet(false, true)) descriptor.close()
    }

    private class InputCallback(
        private val input: SeekableMediaInput,
        private val worker: HandlerThread,
        private val size: Long,
    ) : ProxyFileDescriptorCallback() {
        val closing = AtomicBoolean()
        private val released = AtomicBoolean()
        // End-exclusive byte ranges for errors that were returned to the reader.
        private val unread = TreeMap<Long, Long>()
        @Volatile var readFailed = false
            private set

        override fun onGetSize() = size

        override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
            if (offset < 0 || size !in 0..data.size) throw ErrnoException("read", OsConstants.EINVAL)
            if (closing.get()) throw ErrnoException("read", OsConstants.EBADF)
            if (offset >= this.size || size == 0) return 0
            val requested = minOf(size.toLong(), this.size - offset).toInt()
            val startedAt = SystemClock.elapsedRealtime()
            try {
                try {
                    readFully(offset, requested, data)
                } catch (failure: IOException) {
                    // Retry a fast error once. A network timeout has already incurred the SMB wait.
                    if (closing.get() || SystemClock.elapsedRealtime() - startedAt >= 1_000) throw failure
                    readFully(offset, requested, data)
                }
                if (!closing.get()) {
                    if (readFailed) recordRecovery(offset, offset + requested)
                    return requested
                }
            } catch (_: Exception) {
                if (!closing.get()) {
                    recordFailure(offset, offset + requested)
                    throw ErrnoException("read", OsConstants.EIO)
                }
            }
            throw ErrnoException("read", OsConstants.EBADF)
        }

        private fun readFully(offset: Long, length: Int, data: ByteArray) {
            input.seek(offset)
            var count = input.read(data, length)
            if (count !in 1..length) throw IOException("Incomplete media read")
            if (count == length) return
            val remainder = ByteArray(length - count)
            while (count < length && !closing.get()) {
                val received = input.read(remainder, length - count)
                if (received !in 1..(length - count)) throw IOException("Incomplete media read")
                remainder.copyInto(data, count, endIndex = received)
                count += received
            }
        }

        private fun recordFailure(start: Long, end: Long) {
            val before = unread.floorEntry(start)?.takeIf { it.value >= start }
            val left = before?.key ?: start
            var right = maxOf(end, before?.value ?: end)
            var next = unread.ceilingEntry(left)
            while (next != null && next.key <= right) {
                right = maxOf(right, next.value)
                unread.remove(next.key)
                next = unread.ceilingEntry(left)
            }
            unread[left] = right
            readFailed = true
        }

        private fun recordRecovery(start: Long, end: Long) {
            var range = unread.floorEntry(start)?.takeIf { it.value > start } ?: unread.ceilingEntry(start)
            while (range != null && range.key < end) {
                val next = unread.higherEntry(range.key)
                unread.remove(range.key)
                if (range.key < start) unread[range.key] = start
                if (range.value > end) unread[end] = range.value
                range = next
            }
            readFailed = unread.isNotEmpty()
        }

        override fun onRelease() {
            if (released.compareAndSet(false, true)) {
                try { input.close() } catch (_: Exception) { /* Descriptor release cannot report close errors. */ }
                finally { worker.quitSafely() }
            }
        }
    }

    companion object {
        @Volatile internal var verificationInput: ((String) -> SeekableMediaInput?)? = null

        /** Call on an I/O thread before handing the descriptor to a player. */
        fun open(context: Context, uri: String, credentials: () -> SmbCredentials): SmbPlaybackProxy =
            open(context, verificationInput?.invoke(uri) ?: openSmbInput(uri, credentials()))

        /** Takes ownership of [input], including when descriptor creation fails. */
        fun open(context: Context, input: SeekableMediaInput): SmbPlaybackProxy {
            val worker = HandlerThread("frameflow-smb-proxy")
            var callback: InputCallback? = null
            try {
                val size = input.size
                require(size > 0) { "空の動画ファイルです" }
                val ownedInput = InputCallback(input, worker, size)
                callback = ownedInput
                worker.start()
                val manager = checkNotNull(context.getSystemService(StorageManager::class.java))
                val descriptor = manager.openProxyFileDescriptor(
                    ParcelFileDescriptor.MODE_READ_ONLY, ownedInput, Handler(worker.looper),
                )
                return SmbPlaybackProxy(descriptor, ownedInput)
            } catch (failure: Exception) {
                val registered = callback
                if (registered == null) runCatching { input.close() }
                else registered.onRelease()
                throw failure
            }
        }
    }
}
