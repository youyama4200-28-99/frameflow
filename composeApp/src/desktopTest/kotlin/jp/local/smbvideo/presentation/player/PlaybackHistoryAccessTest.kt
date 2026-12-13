package jp.local.smbvideo.presentation.player

import java.nio.file.Files
import jp.local.smbvideo.data.JdbcLibraryStore
import jp.local.smbvideo.data.LibraryStore
import jp.local.smbvideo.domain.PlaybackProgress
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.playback.PlayerSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackHistoryAccessTest {
    @Test
    fun clearingWaitsForAcceptedSavesAndDropsSavesUntilRecordingResumes() = runBlocking {
        val directory = Files.createTempDirectory("frameflow-history-clear").toFile()
        try {
            val database = JdbcLibraryStore(directory.resolve("library.db").absolutePath)
            val source = "smb://fixture/videos/"
            database.reconcile(source, listOf("a", "b").map { id ->
                VideoAsset(id, id, source + "$id.mp4", "$id.mp4", source)
            })
            val delayedProgress = PlaybackProgress("a", 40_000, 60_000, false, 1)
            val duringClear = PlaybackProgress("b", 20_000, 60_000, false, 2)
            val postClear = delayedProgress.copy(positionMs = 5_000, lastPlayedAtEpochMs = 3)
            val delayedWriteStarted = CompletableDeferred<Unit>()
            val allowDelayedWrite = CompletableDeferred<Unit>()
            val progressAtDeletion = CompletableDeferred<PlaybackProgress?>()
            val attemptedSaveDuringClear = CompletableDeferred<Unit>()
            val delayed = object : LibraryStore by database {
                override suspend fun saveProgress(progress: PlaybackProgress) {
                    if (progress == delayedProgress) {
                        delayedWriteStarted.complete(Unit)
                        allowDelayedWrite.await()
                    }
                    if (progress == duringClear) attemptedSaveDuringClear.complete(Unit)
                    database.saveProgress(progress)
                }

                override suspend fun clearHistoryAndDisableRecording() {
                    progressAtDeletion.complete(database.loadProgress("a"))
                    database.clearHistoryAndDisableRecording()
                }
            }

            withTimeout(10_000) {
                val history = PlaybackHistoryAccess(this, delayed)
                val pendingSave = history.save(delayedProgress)
                delayedWriteStarted.await()
                val clear = async(start = CoroutineStart.UNDISPATCHED) {
                    history.clearHistoryAndDisableRecording()
                }
                val concurrentSave = history.save(duringClear)
                try {
                    assertFalse(clear.isCompleted)
                    assertFalse(progressAtDeletion.isCompleted)
                    assertFalse(attemptedSaveDuringClear.isCompleted)
                } finally {
                    allowDelayedWrite.complete(Unit)
                }

                clear.await()
                assertEquals(delayedProgress, progressAtDeletion.await())
                assertEquals(false, database.loadPreferences()["history"])
                assertTrue(database.loadAllProgress().isEmpty())

                database.setPreference("history", true)
                joinAll(pendingSave, concurrentSave)
                assertFalse(attemptedSaveDuringClear.isCompleted)
                assertTrue(database.loadAllProgress().isEmpty())
                history.save(postClear).join()
                assertEquals(mapOf("a" to postClear), database.loadAllProgress())
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun lateSnapshotCannotUpdateHistoryOrAdvanceTheNewSession() {
        val old = PlayerSnapshot(videoId = "a", desktopGeneration = 1, ended = true)
        assertFalse(old.matchesDesktopSession("a", "a", 3))
        assertFalse(old.matchesDesktopSession("b", "a", 1))
        val current = old.copy(desktopGeneration = 3)
        assertFalse(current.matchesDesktopSession("a", null, 3))
        assertTrue(current.matchesDesktopSession("a", "a", 3))
    }

    @Test
    fun readingAfterACrossVideoSaveWaitsForTheLatestRewind() = runBlocking {
        val directory = Files.createTempDirectory("frameflow-history-access").toFile()
        try {
            val database = JdbcLibraryStore(directory.resolve("library.db").absolutePath)
            val source = "smb://fixture/videos/"
            val videos = listOf("a", "b").map { id ->
                VideoAsset(id, id, source + "$id.mp4", "$id.mp4", source)
            }
            database.reconcile(source, videos)
            val first = PlaybackProgress("a", 40_000, 60_000, false, 1)
            val other = PlaybackProgress("b", 20_000, 60_000, false, 2)
            val rewound = first.copy(positionMs = 8_000, lastPlayedAtEpochMs = 3)
            val firstWriteStarted = CompletableDeferred<Unit>()
            val allowFirstWrite = CompletableDeferred<Unit>()
            val readReachedStore = CompletableDeferred<Unit>()
            val delayed = object : LibraryStore by database {
                override suspend fun saveProgress(progress: PlaybackProgress) {
                    if (progress == first) {
                        firstWriteStarted.complete(Unit)
                        allowFirstWrite.await()
                    }
                    database.saveProgress(progress)
                }

                override suspend fun loadProgress(videoId: String): PlaybackProgress? {
                    readReachedStore.complete(Unit)
                    return database.loadProgress(videoId)
                }
            }

            withTimeout(10_000) {
                val history = PlaybackHistoryAccess(this, delayed)
                val firstSave = history.save(first)
                firstWriteStarted.await()
                val otherSave = history.save(other)
                val rewindSave = history.save(rewound)
                val read = async(start = CoroutineStart.UNDISPATCHED) { history.load("a") }
                try {
                    // B can be selected while A is still waiting for its first checkpoint.
                    otherSave.join()
                    assertEquals(other, database.loadProgress("b"))
                    assertFalse(readReachedStore.isCompleted, "Read reached SQLite while the first write was blocked")
                    assertFalse(read.isCompleted)
                } finally {
                    allowFirstWrite.complete(Unit)
                }

                assertEquals(rewound, read.await())
                joinAll(firstSave, otherSave, rewindSave)
                assertEquals(mapOf("a" to rewound, "b" to other), database.loadAllProgress())
            }
        } finally {
            directory.deleteRecursively()
        }
    }
}
