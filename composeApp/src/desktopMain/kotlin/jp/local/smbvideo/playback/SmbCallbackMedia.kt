package jp.local.smbvideo.playback

import jp.local.smbvideo.smb.SmbCredentials
import jp.local.smbvideo.smb.toSmbAccessException
import uk.co.caprica.vlcj.media.callback.seekable.SeekableCallbackMedia
import java.io.IOException

/** VLC receives bytes, never SMB credentials. Retain this object until native playback stops. */
internal open class SmbCallbackMedia(private val openInput: () -> SeekableMediaInput) : SeekableCallbackMedia(), AutoCloseable {
    constructor(uri: String, credentials: SmbCredentials) : this({ openSmbInput(uri, credentials) })
    private var input: SeekableMediaInput? = null
    @Volatile var error: String? = null
        private set

    @Synchronized override fun onOpen(): Boolean {
        close()
        error = null
        return try { input = openInput(); true }
        catch (failure: Exception) { error = failure.toSmbAccessException().message; false }
    }
    @Synchronized override fun onGetSize(): Long = input?.size ?: 0
    @Synchronized override fun onRead(buffer: ByteArray, length: Int): Int = try {
        (input ?: throw IOException("Input closed")).read(buffer, length)
    } catch (failure: Exception) {
        error = failure.toSmbAccessException().message
        // vlcj may log this exception. Do not attach a cause containing the NAS URI or credentials.
        throw IOException("SMB media read failed")
    }
    @Synchronized override fun onSeek(position: Long): Boolean {
        val current = input ?: return false
        if (position < 0 || position > current.size) return false
        return try { current.seek(position); true }
        catch (failure: Exception) { error = failure.toSmbAccessException().message; false }
    }
    override fun onClose() = close()
    @Synchronized override fun close() {
        val previous = input
        input = null
        runCatching { previous?.close() }
    }
}

internal class DesktopMediaInput {
    // Strong reference prevents GC of Java callbacks while VLC's native threads are using them.
    var media: SmbCallbackMedia? = null
    fun close() { media?.close(); media = null }
}
