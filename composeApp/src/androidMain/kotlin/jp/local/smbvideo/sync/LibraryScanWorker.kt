package jp.local.smbvideo.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import jp.local.smbvideo.platform.createAndroidAppServices
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

class LibraryScanWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = runScheduledScan(runAttemptCount) {
        createAndroidAppServices(applicationContext).scanner.scanDue()
    }

    companion object {
        private const val WORK_NAME = "library-differential-scan"

        fun schedule(context: Context) {
            enqueue(WorkManager.getInstance(context), WORK_NAME, requestBuilder().build())
        }

        internal fun requestBuilder(): PeriodicWorkRequest.Builder =
            PeriodicWorkRequestBuilder<LibraryScanWorker>(1, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .setRequiresBatteryNotLow(true)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)

        internal fun enqueue(manager: WorkManager, name: String, request: PeriodicWorkRequest) =
            manager.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

internal suspend fun runScheduledScan(
    runAttemptCount: Int,
    scanDue: suspend () -> Boolean,
): ListenableWorker.Result = try {
    if (scanDue() && runAttemptCount < 3) ListenableWorker.Result.retry() else ListenableWorker.Result.success()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    if (runAttemptCount < 3) ListenableWorker.Result.retry() else ListenableWorker.Result.failure()
}
