package jp.local.smbvideo.domain

import jp.local.smbvideo.data.JdbcLibraryStore
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.io.File
import java.sql.DriverManager
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import org.junit.Assume.assumeTrue

/** Opt-in retrospective. The playback log contains the most recent event for each video. */
class RecommendationHistoryEvaluation {
    @Test fun compareTopTwelveWithLaterPlayback() {
        val path = System.getenv("FRAMEFLOW_EVALUATE_HISTORY")
        assumeTrue("Requires a local library selected for evaluation", !path.isNullOrBlank())
        val zone = ZoneId.systemDefault()
        fun day(time: Long) = Instant.ofEpochMilli(time).atZone(zone).toLocalDate().toEpochDay()
        // The application resolves folder rules, manual overrides and model results when loading
        // the library. The stored scan-time genre alone does not represent today's candidate list.
        val dir = Files.createTempDirectory("frameflow-history-evaluation-").toFile()
        val (catalog, events) = try {
            val snapshot = dir.resolve("library.db")
            DriverManager.getConnection("jdbc:sqlite:${File(requireNotNull(path)).toURI()}?mode=ro").use { db ->
                db.prepareStatement("VACUUM INTO ?").use { statement ->
                    statement.setString(1, snapshot.absolutePath)
                    statement.execute()
                }
            }
            val store = JdbcLibraryStore(snapshot.absolutePath)
            runBlocking {
                store.loadVideos().filter { it.sizeBytes > 0 }.map { it.copy(favorite = false, watchedFraction = 0f) } to
                    store.loadAllProgress().values.toList()
            }
        } finally {
            check(dir.deleteRecursively()) { "Could not remove evaluation snapshot" }
        }
        var days = 0
        var watched = 0
        var currentHits = 0
        var previousHits = 0
        for ((targetDay, later) in events.groupBy { day(it.lastPlayedAtEpochMs) }.toSortedMap()) {
            val prior = events.filter { day(it.lastPlayedAtEpochMs) < targetDay }.associateBy { it.videoId }
            if (prior.isEmpty()) continue
            val pool = catalog.filter { day(it.modifiedAtEpochMs ?: 0) <= targetDay }
            val available = pool.mapTo(mutableSetOf()) { it.id }
            val relevant = later.map { it.videoId }.filterTo(mutableSetOf()) { it in available }
            if (relevant.isEmpty()) continue
            val current = DiscoveryPlanner.daily(pool, prior, targetDay)
            val previous = SmartShufflePlanner.order(pool, prior, targetDay).take(12)
            currentHits += current.count { it.id in relevant }
            previousHits += previous.count { it.id in relevant }
            watched += relevant.size
            days++
        }
        println("RECOMMENDATION_HISTORY_EVALUATION days=$days laterPlayed=$watched currentHits=$currentHits previousHits=$previousHits")
    }
}
