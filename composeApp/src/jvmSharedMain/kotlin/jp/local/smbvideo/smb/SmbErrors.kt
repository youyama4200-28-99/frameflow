package jp.local.smbvideo.smb

import jcifs.smb.NtStatus
import jcifs.smb.SmbException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Prefer protocol status over wrapper wording; never expose raw messages or credentials. */
internal fun Throwable.toSmbAccessException(): SmbAccessException {
    if (this is SmbAccessException) return this
    val chain = mutableListOf<Throwable>()
    var current: Throwable? = this
    while (current != null && chain.size < 16 && chain.none { it === current }) {
        chain += current
        current = current.cause
    }
    val statuses = chain.filterIsInstance<SmbException>().map { it.ntStatus }
    val text = chain.joinToString(" ") { it.message.orEmpty() }.lowercase()
    val code = when {
        statuses.any { it in setOf(NtStatus.NT_STATUS_LOGON_FAILURE, NtStatus.NT_STATUS_WRONG_PASSWORD,
            NtStatus.NT_STATUS_NO_SUCH_USER, NtStatus.NT_STATUS_ACCOUNT_DISABLED, NtStatus.NT_STATUS_PASSWORD_EXPIRED) } -> SmbErrorCode.AUTHENTICATION
        statuses.any { it in setOf(NtStatus.NT_STATUS_BAD_NETWORK_NAME, NtStatus.NT_STATUS_OBJECT_NAME_NOT_FOUND,
            NtStatus.NT_STATUS_OBJECT_PATH_NOT_FOUND, NtStatus.NT_STATUS_NO_SUCH_FILE) } -> SmbErrorCode.NOT_FOUND
        statuses.any { it == NtStatus.NT_STATUS_ACCESS_DENIED || it == NtStatus.NT_STATUS_NETWORK_ACCESS_DENIED } -> SmbErrorCode.PERMISSION
        chain.any { it is SocketTimeoutException } -> SmbErrorCode.TIMEOUT
        chain.any { it is UnknownHostException || it is ConnectException || it is NoRouteToHostException } -> SmbErrorCode.NETWORK
        "logon failure" in text || "authentication" in text || "status_logon_failure" in text -> SmbErrorCode.AUTHENTICATION
        "access denied" in text || "status_access_denied" in text -> SmbErrorCode.PERMISSION
        "not found" in text || "bad_network_name" in text || "network name cannot be found" in text -> SmbErrorCode.NOT_FOUND
        "timed out" in text || "timeout" in text -> SmbErrorCode.TIMEOUT
        "network" in text || "unreachable" in text || "connection" in text -> SmbErrorCode.NETWORK
        else -> SmbErrorCode.UNKNOWN
    }
    val message = when (code) {
        SmbErrorCode.AUTHENTICATION -> "認証に失敗しました。SMB用ユーザー名・パスワード・ドメインを確認してください"
        SmbErrorCode.NOT_FOUND -> "共有または開始フォルダが見つかりません。共有名と、その中のフォルダを別々に入力してください"
        SmbErrorCode.PERMISSION -> "共有または配下フォルダの読み取り権限がありません。読み取り可能な開始フォルダを指定してください"
        SmbErrorCode.TIMEOUT -> "SMB接続がタイムアウトしました。NASの稼働状態とネットワークを確認してください"
        SmbErrorCode.NETWORK -> "NASへ接続できません。ホスト / IPとTCP 445への到達性を確認してください"
        else -> "SMB共有の読み込みに失敗しました（${code.name}）"
    }
    return SmbAccessException(code, message, this)
}
