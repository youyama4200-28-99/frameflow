package jp.local.smbvideo.data

import jp.local.smbvideo.smb.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/** Serializes foreground and scheduled scans, including across service instances in this process. */
class DifferentialScanner(
    private val library: LibraryStore,
    private val vault: CredentialVault,
    private val gateway: RemoteMediaGateway = JcifsMediaGateway(),
    private val now: () -> Long = System::currentTimeMillis,
    private val timeoutMs: Long = 8 * 60_000L,
) : LibraryScanner {
    override suspend fun refresh(sourceId: String, onProgress: (ScanProgress) -> Unit): SyncReport = lock.withLock {
        val source = library.loadSources().firstOrNull { it.share.uri == sourceId }
            ?: error("登録された接続先がありません")
        val credentials = vault.load(sourceId) ?: throw SmbAccessException(
            SmbErrorCode.AUTHENTICATION, "設定から接続先の認証情報を再登録してください",
        )
        scanLocked(source.share, credentials, onProgress)
    }

    override suspend fun scan(share: SmbShare, credentials: SmbCredentials, onProgress: (ScanProgress) -> Unit): SyncReport = lock.withLock {
        scanLocked(share, credentials, onProgress, saveCredentials = true)
    }

    override suspend fun editSource(previousSourceId: String, share: SmbShare, credentials: SmbCredentials,
        onProgress: (ScanProgress) -> Unit): SyncReport = lock.withLock {
        val sources = library.loadSources()
        val previous = sources.firstOrNull { it.share.uri == previousSourceId }
            ?: error("接続設定が見つかりません")
        require(share.uri == previousSourceId || sources.none { it.share.uri == share.uri }) {
            "変更先はすでに登録されています。接続先一覧から選択してください"
        }
        val report = scanLocked(share, credentials, onProgress, saveCredentials = true)
        if (share.uri != previousSourceId) {
            library.setSourceAutoScan(share.uri, previous.autoScan)
            library.setSourceAutoScan(previousSourceId, false)
        }
        report
    }

    override suspend fun forgetSource(sourceId: String): Int = lock.withLock {
        val removed = library.removeSource(sourceId)
        // A retry also removes an orphaned credential if the previous vault write failed.
        vault.delete(sourceId)
        removed
    }

    private suspend fun scanLocked(share: SmbShare, credentials: SmbCredentials, progress: (ScanProgress) -> Unit, saveCredentials: Boolean = false): SyncReport {
        try {
            // No reconciliation until a complete listing succeeds. Cancellation never commits partial results.
            val videos = withTimeout(timeoutMs) { gateway.scan(share, credentials, maxDepth = 32, onProgress = progress) }
            // Failed connection attempts must neither create scheduled sources nor
            // overwrite working credentials with a mistyped password.
            if (saveCredentials) {
                vault.save(share.uri, credentials)
                library.saveSource(ScanSource(share))
            }
            val report = library.reconcile(share.uri, videos)
            library.recordScan(share.uri, now(), null)
            return report
        } catch (error: TimeoutCancellationException) {
            library.recordScan(share.uri, null, "スキャンがタイムアウトしました")
            throw SmbAccessException(SmbErrorCode.TIMEOUT, "スキャンがタイムアウトしました")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            library.recordScan(share.uri, null, (error as? SmbAccessException)?.message ?: "スキャンに失敗しました")
            throw error
        }
    }

    override suspend fun scanDue(): Boolean = lock.withLock {
        if (!library.isAutoScanEnabled()) return@withLock false
        var retry = false
        library.loadSources().filter { it.autoScan && (it.lastSuccessMs == null || now() - it.lastSuccessMs >= 3_600_000L) }.forEach { source ->
            if (!library.isAutoScanEnabled()) return@withLock retry
            try {
                val credentials = vault.load(source.share.uri)
                if (credentials == null) library.recordScan(source.share.uri, null, "SMB接続から認証情報を再登録してください")
                else scanLocked(source.share, credentials, progress = {})
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (error: Exception) {
                retry = retry || (error is SmbAccessException && error.code in setOf(SmbErrorCode.NETWORK, SmbErrorCode.TIMEOUT))
            }
        }
        retry
    }

    companion object { private val lock = Mutex() }
}
