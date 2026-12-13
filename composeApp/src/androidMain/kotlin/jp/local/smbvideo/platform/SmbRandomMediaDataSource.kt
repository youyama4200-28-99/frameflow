package jp.local.smbvideo.platform

import android.media.MediaDataSource
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import jp.local.smbvideo.smb.JcifsContextFactory
import jp.local.smbvideo.smb.SmbCredentials

internal class SmbRandomMediaDataSource(
    uri: String,
    credentials: SmbCredentials,
) : MediaDataSource() {
    private val smbContext = JcifsContextFactory.create(credentials)
    private val file = SmbFile(uri, smbContext)
    private val randomAccess: SmbRandomAccessFile
    private val length: Long
    private val deadline = android.os.SystemClock.elapsedRealtime() + 15_000
    private var bytesRead = 0L
    internal var limitReached = false
        private set
    init {
        try {
            length = file.length()
            require(length > 0) { "空の動画ファイルです" }
            randomAccess = SmbRandomAccessFile(file, "r")
        } catch (error: Exception) { runCatching { file.close() }; smbContext.close(); throw error }
    }

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position < 0 || offset < 0 || size < 0 || offset > buffer.size - size) throw java.io.IOException("不正な読み取り位置です")
        if (size == 0) return 0
        if (android.os.SystemClock.elapsedRealtime() > deadline || bytesRead >= 32 * 1024 * 1024) {
            limitReached = true
            throw java.io.IOException("動画情報の解析上限に達しました")
        }
        if (position >= length) return -1
        randomAccess.seek(position)
        return randomAccess.read(buffer, offset, minOf(size.toLong(), length - position, 32 * 1024 * 1024 - bytesRead).toInt()).also { if (it > 0) bytesRead += it }
    }

    override fun getSize(): Long = length

    override fun close() {
        try { randomAccess.close() } finally { try { file.close() } finally { smbContext.close() } }
    }
}
