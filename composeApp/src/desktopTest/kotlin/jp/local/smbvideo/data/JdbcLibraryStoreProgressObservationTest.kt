package jp.local.smbvideo.data

import java.nio.file.Files
import jp.local.smbvideo.domain.PlaybackProgress
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.smb.SmbShare
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JdbcLibraryStoreProgressObservationTest {
    @Test
    fun observersReadPersistedProgressAndFollowHistoryChanges() = runBlocking {
        val directory = Files.createTempDirectory("frameflow-progress-observation").toFile()
        try {
            val path = directory.resolve("library.db").absolutePath
            val store = JdbcLibraryStore(path)
            val removedShare = SmbShare("fixture", "removed")
            val keptShare = SmbShare("fixture", "kept")
            registerVideo(store, removedShare, "removed")
            registerVideo(store, keptShare, "kept")

            val removedProgress = PlaybackProgress("removed", 10_000, 60_000, false, 1)
            val keptProgress = PlaybackProgress("kept", 20_000, 60_000, false, 2)
            store.saveProgress(removedProgress)

            withTimeout(10_000) {
                val observation = store.observeProgress()
                val updates = Channel<Map<String, PlaybackProgress>>()
                val collector = launch { observation.take(5).collect { updates.send(it) } }
                assertEquals(mapOf("removed" to removedProgress), updates.receive())

                store.saveProgress(keptProgress)
                assertEquals(mapOf("removed" to removedProgress, "kept" to keptProgress), updates.receive())

                val updated = keptProgress.copy(positionMs = 25_000, lastPlayedAtEpochMs = 3)
                store.saveProgress(updated)
                assertEquals(mapOf("removed" to removedProgress, "kept" to updated), updates.receive())

                assertEquals(1, store.removeSource(removedShare.uri))
                assertEquals(mapOf("kept" to updated), updates.receive())
                assertEquals(mapOf("kept" to updated), observation.first())

                store.clearHistoryAndDisableRecording()
                assertTrue(updates.receive().isEmpty())
                collector.join()
                assertEquals(false, store.loadPreferences()["history"])

                store.saveProgress(keptProgress.copy(positionMs = 30_000))
                assertTrue(observation.first().isEmpty())
                val reopened = JdbcLibraryStore(path)
                assertEquals(false, reopened.loadPreferences()["history"])
                assertTrue(reopened.observeProgress().first().isEmpty())
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    private suspend fun registerVideo(store: JdbcLibraryStore, share: SmbShare, id: String) {
        store.saveSource(ScanSource(share))
        val video = VideoAsset(id, id, share.uri + "$id.mp4", "$id.mp4", share.uri)
        store.reconcile(share.uri, listOf(video))
    }
}
