package jp.local.smbvideo.platform

import jp.local.smbvideo.domain.MediaTechnicalMetadata
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.playback.MpvHighlightAnalyzer
import jp.local.smbvideo.playback.MpvRuntime
import jp.local.smbvideo.playback.MpvThumbnailGenerator
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import javax.imageio.ImageIO

/** Opt-in NAS read test. No library migration/writes, source names, or credentials in output. */
internal fun runNasSelfTest() = runBlocking {
    val database = File(System.getProperty("user.home"), ".frameflow/library.db")
    check(database.isFile) { "NAS_SELF_TEST Library not found" }
    Class.forName("org.sqlite.JDBC")
    val videos = DriverManager.getConnection("jdbc:sqlite:${database.toURI()}?mode=ro").use { db ->
        val cached = mutableListOf<String>()
        db.createStatement().use { statement ->
            statement.executeQuery("SELECT thumbnail_path FROM videos WHERE missing=0").use { rows ->
                var total = 0
                while (rows.next()) { total++; rows.getString(1)?.let { cached += it } }
                val existing = cached.count { File(it).isFile }
                val upgraded = cached.map(::File).count { it.isFile && (it.name.startsWith("mpv-v2-") || it.name.startsWith("mpv-v3-")) }
                println("NAS_SELF_TEST Library total=$total existingThumbnails=$existing upgradedThumbnails=$upgraded")
            }
        }
        db.createStatement().use { statement ->
            statement.executeQuery("""
                SELECT v.* FROM videos v JOIN scan_sources s ON s.id=v.source_id
                WHERE v.missing=0 AND s.auto_scan=1 AND s.last_success_ms IS NOT NULL AND v.duration_ms>30000
                ORDER BY v.duration_ms, v.id LIMIT 3
            """.trimIndent()).use { rows -> buildList {
                while (rows.next()) add(VideoAsset(rows.getString("id"), "NAS test", rows.getString("uri"), "NAS test",
                    sourceId = rows.getString("source_id"), fingerprint = rows.getString("fingerprint"),
                    durationMs = rows.getLong("duration_ms"), metadata = MediaTechnicalMetadata()))
            } }
        }
    }
    check(videos.isNotEmpty()) { "NAS_SELF_TEST No eligible saved NAS videos" }
    val mpv = requireNotNull(MpvRuntime.bundledExecutable()) { "NAS_SELF_TEST Bundled mpv not found" }
    val root = Files.createTempDirectory("frameflow-nas-check-").toFile()
    try {
        val generator = MpvThumbnailGenerator(root, { mpv })
        val vault = WindowsCredentialVault()
        videos.forEachIndexed { index, video ->
            val credentials = requireNotNull(vault.load(video.sourceId)) { "NAS_SELF_TEST Saved credentials unavailable" }
            val image = requireNotNull(generator.generate(video, credentials)) { "NAS_SELF_TEST Thumbnail generation failed" }
            val bitmap = requireNotNull(ImageIO.read(File(image)))
            check(bitmap.width in 1..640 && bitmap.height in 1..640)
            println("NAS_SELF_TEST Thumbnail sample=${index + 1} width=${bitmap.width} height=${bitmap.height} OK")
        }
        val video = videos.first()
        val candidates = MpvHighlightAnalyzer({ mpv }).analyze(video, vault.load(video.sourceId))
        check(candidates.isNotEmpty()) { "NAS_SELF_TEST No usable highlight candidates" }
        println("NAS_SELF_TEST Highlights samples=12 candidates=${candidates.size} OK")
        println("NAS_SELF_TEST PASSED (read-only library; temporary media images removed)")
    } finally { root.deleteRecursively() }
}
