package jp.local.smbvideo.smb

import jp.local.smbvideo.domain.VideoAsset

data class SmbShare(
    val host: String,
    val shareName: String,
    val folder: String = "",
) {
    init {
        require(host.isNotBlank()) { "ホスト名を入力してください" }
        require(shareName.isNotBlank()) { "共有名を入力してください" }
        require('/' !in host && '\\' !in host) { "ホスト名にパスは含められません" }
        require('@' !in host && '?' !in host && '#' !in host && host.none { it.isWhitespace() }) { "ホスト / IPだけを入力してください" }
        val cleanShare = shareName.trim().trim('/', '\\')
        require(cleanShare.isNotBlank() && cleanShare.none { it in "/\\:@?#" }) { "共有名だけを入力し、配下のパスは開始フォルダに指定してください" }
    }

    val uri: String
        get() {
            val cleanFolder = folder.trim().trim('/', '\\')
            val suffix = if (cleanFolder.isEmpty()) "" else "$cleanFolder/"
            return "smb://${host.trim()}/${shareName.trim().trim('/', '\\')}/$suffix"
        }
}

data class SmbCredentials(
    val username: String,
    val password: String,
    val domain: String = "",
)

data class ScanProgress(
    val foldersVisited: Int,
    val videosFound: Int,
    val currentPath: String,
)

enum class SmbErrorCode {
    AUTHENTICATION,
    NOT_FOUND,
    TIMEOUT,
    NETWORK,
    PERMISSION,
    CANCELLED,
    UNKNOWN,
}

class SmbAccessException(
    val code: SmbErrorCode,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

interface RemoteMediaGateway {
    suspend fun scan(
        share: SmbShare,
        credentials: SmbCredentials,
        maxDepth: Int = 8,
        onProgress: (ScanProgress) -> Unit = {},
    ): List<VideoAsset>
}

expect fun platformMediaGateway(): RemoteMediaGateway
