package jp.local.smbvideo.playback

import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import jp.local.smbvideo.smb.JcifsContextFactory
import jp.local.smbvideo.smb.SmbCredentials

internal interface SeekableMediaInput : AutoCloseable {
    val size: Long
    fun read(buffer: ByteArray, length: Int): Int
    fun seek(position: Long)
}

internal fun openSmbInput(uri: String, credentials: SmbCredentials): SeekableMediaInput {
    val context = JcifsContextFactory.create(credentials)
    var file: SmbFile? = null
    var random: SmbRandomAccessFile? = null
    try {
        val openedFile = SmbFile(uri, context).also { file = it }
        val openedRandom = SmbRandomAccessFile(openedFile, "r").also { random = it }
        val size = openedRandom.length()
        return object : SeekableMediaInput {
            override val size = size
            override fun read(buffer: ByteArray, length: Int) = openedRandom.read(buffer, 0, length)
            override fun seek(position: Long) = openedRandom.seek(position)
            override fun close() {
                try { openedRandom.close() } finally {
                    try { openedFile.close() } finally { context.close() }
                }
            }
        }
    } catch (failure: Exception) {
        runCatching { random?.close() }
        runCatching { file?.close() }
        runCatching { context.close() }
        throw failure
    }
}
