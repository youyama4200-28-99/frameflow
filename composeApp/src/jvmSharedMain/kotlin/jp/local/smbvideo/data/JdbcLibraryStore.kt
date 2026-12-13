package jp.local.smbvideo.data

import jp.local.smbvideo.domain.MediaGenre
import jp.local.smbvideo.domain.MediaTechnicalMetadata
import jp.local.smbvideo.domain.MediaTrack
import jp.local.smbvideo.domain.PlaybackProgress
import jp.local.smbvideo.domain.Playlist
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.domain.FolderGenreRule
import jp.local.smbvideo.domain.GenreClassifier
import jp.local.smbvideo.domain.HighlightSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.util.Base64
import java.util.UUID
import jp.local.smbvideo.smb.SmbShare

class JdbcLibraryStore(
    databasePath: String,
    private val thumbnailDirectory: File? = null,
    private val genreModelVersion: String? = VideoGenreAnalyzer.SIGLIP.version,
) : LibraryStore {
    private val jdbcUrl: String
    private val historyRevision = MutableStateFlow(0L)

    init {
        File(databasePath).absoluteFile.parentFile?.mkdirs()
        Class.forName("org.sqlite.JDBC")
        jdbcUrl = "jdbc:sqlite:$databasePath"
        synchronized(JdbcLibraryStore::class.java) { connection().use { db ->
            val version = db.createStatement().use { s -> s.executeQuery("PRAGMA user_version").use { it.next(); it.getInt(1) } }
            check(version <= SCHEMA_VERSION) { "このDBは新しいバージョンのアプリが必要です（schema=$version）" }
            if (version in 1 until SCHEMA_VERSION) {
                // Consistent SQLite backup includes WAL data; never overwrite an earlier backup.
                db.prepareStatement("VACUUM INTO ?").use {
                    it.setString(1, "$databasePath.before-v$SCHEMA_VERSION-${UUID.randomUUID()}.db")
                    it.execute()
                }
            }
            db.createStatement().use { it.execute("PRAGMA journal_mode = WAL") }
            db.autoCommit = false
            try {
            db.createStatement().use { statement ->
                if (version < 1) {
                statement.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS videos (
                        id TEXT PRIMARY KEY,
                        source_id TEXT NOT NULL,
                        fingerprint TEXT NOT NULL,
                        title TEXT NOT NULL,
                        uri TEXT NOT NULL,
                        path TEXT NOT NULL,
                        size_bytes INTEGER NOT NULL,
                        modified_ms INTEGER,
                        duration_ms INTEGER,
                        genres TEXT NOT NULL,
                        favorite INTEGER NOT NULL DEFAULT 0,
                        width INTEGER,
                        height INTEGER,
                        video_codec TEXT,
                        audio_tracks TEXT NOT NULL DEFAULT '',
                        subtitle_tracks TEXT NOT NULL DEFAULT '',
                        thumbnail_path TEXT
                    )
                    """.trimIndent(),
                )
                statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_videos_source ON videos(source_id)")
                statement.executeUpdate("CREATE INDEX IF NOT EXISTS idx_videos_fingerprint ON videos(source_id, fingerprint)")
                statement.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS playback_progress (
                        video_id TEXT PRIMARY KEY REFERENCES videos(id) ON DELETE CASCADE ON UPDATE CASCADE,
                        position_ms INTEGER NOT NULL,
                        duration_ms INTEGER NOT NULL,
                        completed INTEGER NOT NULL,
                        last_played_ms INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                statement.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS playlists (
                        id TEXT PRIMARY KEY,
                        name TEXT NOT NULL,
                        created_ms INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                statement.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS playlist_items (
                        playlist_id TEXT NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
                        video_id TEXT NOT NULL REFERENCES videos(id) ON DELETE CASCADE ON UPDATE CASCADE,
                        position INTEGER NOT NULL,
                        PRIMARY KEY (playlist_id, video_id)
                    )
                    """.trimIndent(),
                )
                }
                if (version < 2) {
                    statement.executeUpdate("ALTER TABLE videos ADD COLUMN missing INTEGER NOT NULL DEFAULT 0")
                    statement.executeUpdate("CREATE TABLE scan_sources (id TEXT PRIMARY KEY, host TEXT NOT NULL, share_name TEXT NOT NULL, folder TEXT NOT NULL, auto_scan INTEGER NOT NULL DEFAULT 1, last_success_ms INTEGER, last_error TEXT)")
                    // Adopt old libraries; credentials stay in the platform vault.
                    val ids = statement.executeQuery("SELECT DISTINCT source_id FROM videos WHERE source_id LIKE 'smb://%'").use { r -> r.collect { it.getString(1) } }
                    ids.forEach { id ->
                        val address = id.removePrefix("smb://")
                        val host = address.substringBefore('/')
                        val parts = address.substringAfter('/', "").trim('/').split('/', limit = 2)
                        if (host.isNotBlank() && parts.firstOrNull()?.isNotBlank() == true) {
                            db.prepareStatement("INSERT OR IGNORE INTO scan_sources(id,host,share_name,folder) VALUES (?,?,?,?)").use {
                                it.setString(1, id); it.setString(2, host); it.setString(3, parts[0]); it.setString(4, parts.getOrElse(1) { "" }); it.executeUpdate()
                            }
                        }
                    }
                }
                if (version < 3) statement.executeUpdate("CREATE TABLE IF NOT EXISTS genre_overrides (video_id TEXT PRIMARY KEY REFERENCES videos(id) ON UPDATE CASCADE ON DELETE CASCADE, genres TEXT NOT NULL)")
                if (version < 4) statement.executeUpdate("CREATE TABLE IF NOT EXISTS app_preferences (key TEXT PRIMARY KEY, enabled INTEGER NOT NULL)")
                if (version < 5) {
                    statement.executeUpdate("CREATE TABLE IF NOT EXISTS numeric_preferences (key TEXT PRIMARY KEY, value INTEGER NOT NULL)")
                    statement.executeUpdate("CREATE TABLE IF NOT EXISTS folder_genres (source_id TEXT NOT NULL, folder TEXT NOT NULL, genres TEXT NOT NULL, PRIMARY KEY(source_id,folder))")
                    statement.executeUpdate("CREATE TABLE IF NOT EXISTS analyzed_highlights (video_id TEXT NOT NULL REFERENCES videos(id) ON DELETE CASCADE ON UPDATE CASCADE, fingerprint TEXT NOT NULL, position INTEGER NOT NULL, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL, PRIMARY KEY(video_id,position))")
                }
                if (version < 7) {
                    if (version == 6) {
                        statement.executeUpdate("DROP TRIGGER IF EXISTS invalidate_video_genre")
                        statement.executeUpdate("ALTER TABLE genre_inferences RENAME TO genre_inferences_v6")
                    }
                    statement.executeUpdate(
                        """
                        CREATE TABLE IF NOT EXISTS genre_inferences (
                            video_id TEXT NOT NULL REFERENCES videos(id) ON DELETE CASCADE ON UPDATE CASCADE,
                            fingerprint TEXT NOT NULL,
                            model_version TEXT NOT NULL,
                            genre TEXT,
                            PRIMARY KEY(video_id, model_version)
                        )
                        """.trimIndent(),
                    )
                    if (version == 6) {
                        statement.executeUpdate("INSERT INTO genre_inferences SELECT video_id,fingerprint,model_version,genre FROM genre_inferences_v6")
                        statement.executeUpdate("DROP TABLE genre_inferences_v6")
                    }
                    statement.executeUpdate(
                        """
                        CREATE TRIGGER IF NOT EXISTS invalidate_video_genre AFTER UPDATE OF fingerprint, source_id ON videos
                        WHEN OLD.fingerprint<>NEW.fingerprint OR OLD.source_id<>NEW.source_id
                        BEGIN
                            DELETE FROM genre_inferences WHERE video_id=NEW.id;
                        END
                        """.trimIndent(),
                    )
                }
                statement.execute("PRAGMA user_version = $SCHEMA_VERSION")
            }
            db.commit()
            } catch (error: Throwable) { db.rollback(); throw error }
        } }
    }

    override suspend fun loadPreferences(): Map<String, Boolean> = io {
        connection().use { db -> db.createStatement().use { s ->
            s.executeQuery("SELECT key, enabled FROM app_preferences").use { r ->
                buildMap { while (r.next()) put(r.getString(1), r.getInt(2) != 0) }
            }
        } }
    }

    override suspend fun setPreference(key: String, enabled: Boolean): Unit = io {
        require(key in setOf("history", "resume", "thumbnails", "autoScan"))
        connection().use { db -> db.prepareStatement("INSERT INTO app_preferences(key,enabled) VALUES (?,?) ON CONFLICT(key) DO UPDATE SET enabled=excluded.enabled").use {
            it.setString(1, key); it.setInt(2, if (enabled) 1 else 0); it.executeUpdate()
        } }
    }

    override suspend fun clearHistoryAndDisableRecording(): Unit = io {
        connection().use { db ->
            db.autoCommit = false
            try {
                db.createStatement().use {
                    it.executeUpdate("INSERT INTO app_preferences(key,enabled) VALUES ('history',0) ON CONFLICT(key) DO UPDATE SET enabled=0")
                    it.executeUpdate("DELETE FROM playback_progress")
                }
                db.commit()
                historyRevision.update { it + 1 }
            } catch (e: Throwable) { db.rollback(); throw e }
        }
    }

    override suspend fun saveThumbnail(videoId: String, fingerprint: String, path: String) = io {
        if (File(path).isFile) connection().use { db ->
            val oldPath = db.prepareStatement("SELECT thumbnail_path FROM videos WHERE id=? AND fingerprint=?").use {
                it.setString(1, videoId)
                it.setString(2, fingerprint)
                it.executeQuery().use { result -> if (result.next()) result.getString(1) else null }
            }
            val updated = db.prepareStatement("""
                UPDATE videos SET thumbnail_path=? WHERE id=? AND fingerprint=?
                AND COALESCE((SELECT enabled FROM app_preferences WHERE key='thumbnails'), 1) != 0
            """.trimIndent()).use {
                it.setString(1, path)
                it.setString(2, videoId)
                it.setString(3, fingerprint)
                it.executeUpdate() == 1
            }
            if (updated && oldPath != null && oldPath != path) {
                val old = File(oldPath)
                val root = thumbnailDirectory?.canonicalFile
                if (root != null && ownedThumbnailImageName.matches(old.name) &&
                    old.canonicalFile.parentFile == root && old.isFile) {
                    val references = db.prepareStatement("SELECT COUNT(*) FROM videos WHERE thumbnail_path=?").use {
                        it.setString(1, oldPath)
                        it.executeQuery().use { result -> result.next(); result.getInt(1) }
                    }
                    if (references == 0) old.delete()
                }
            }
            if (!updated) {
                val candidate = File(path)
                val root = thumbnailDirectory?.canonicalFile
                if (root != null && ownedThumbnailImageName.matches(candidate.name) &&
                    candidate.canonicalFile.parentFile == root && candidate.isFile) {
                    val references = db.prepareStatement("SELECT COUNT(*) FROM videos WHERE thumbnail_path=?").use {
                        it.setString(1, path); it.executeQuery().use { result -> result.next(); result.getInt(1) }
                    }
                    if (references == 0) candidate.delete()
                }
            }
        }
        Unit
    }

    override suspend fun clearThumbnailCache(): Int = io {
        connection().use { db ->
            val paths = db.createStatement().use { s -> s.executeQuery("SELECT DISTINCT thumbnail_path FROM videos WHERE thumbnail_path IS NOT NULL").use { r -> r.collect { it.getString(1) } } }.toMutableSet()
            var removed = 0
            val root = thumbnailDirectory?.canonicalFile
            // Include generated cache entries whose video was removed or whose DB write was cancelled.
            root?.listFiles()?.filter { ownedThumbnailImageName.matches(it.name) }
                ?.forEach { paths.add(it.path) }
            // Delete only referenced images or owned mpv entries directly in the configured cache.
            paths.forEach { path ->
                val file = File(path)
                if (root != null && file.canonicalFile.parentFile == root &&
                    file.extension.lowercase() in setOf("png", "jpg", "jpeg") && file.isFile) {
                    check(file.delete()) { "サムネイルを削除できませんでした" }
                    removed++
                }
            }
            db.createStatement().use { it.executeUpdate("UPDATE videos SET thumbnail_path=NULL") }
            removed
        }
    }

    override suspend fun pruneOrphanThumbnails(): Int = io {
        val root = thumbnailDirectory?.canonicalFile ?: return@io 0
        if (!root.isDirectory) return@io 0
        val referenced = connection().use { db -> db.createStatement().use { statement ->
            statement.executeQuery("SELECT DISTINCT thumbnail_path FROM videos WHERE thumbnail_path IS NOT NULL").use { rows ->
                rows.collect { it.getString(1) }.mapNotNull { path ->
                    runCatching { File(path).canonicalPath }.getOrNull()
                }.toSet()
            }
        } }
        val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        root.listFiles().orEmpty().count { file ->
            file.isFile && !Files.isSymbolicLink(file.toPath()) &&
                ownedThumbnailImageName.matches(file.name) &&
                file.lastModified() in 1L..cutoff &&
                runCatching { file.canonicalFile.parentFile == root && file.canonicalPath !in referenced }.getOrDefault(false) &&
                file.delete()
        }
    }

    override suspend fun loadThumbnailCacheInfo(): ThumbnailCacheInfo = io {
        val limit = connection().use { db -> db.createStatement().use { statement ->
            statement.executeQuery("SELECT value FROM numeric_preferences WHERE key='thumbnailLimitMiB'").use {
                if (it.next()) it.getInt(1).takeIf { value -> value in ThumbnailCacheInfo.allowedLimitsMiB } ?: 256 else 256
            }
        } }
        val root = thumbnailDirectory?.canonicalFile
        val images = root?.listFiles().orEmpty().filter {
            it.isFile && !Files.isSymbolicLink(it.toPath()) &&
                ownedThumbnailImageName.matches(it.name) && it.canonicalFile.parentFile == root
        }
        ThumbnailCacheInfo(images.sumOf { it.length() }, images.size, limit)
    }

    override suspend fun setThumbnailCacheLimit(limitMiB: Int): Unit = io {
        require(limitMiB in ThumbnailCacheInfo.allowedLimitsMiB)
        connection().use { db -> db.prepareStatement("INSERT INTO numeric_preferences(key,value) VALUES ('thumbnailLimitMiB',?) ON CONFLICT(key) DO UPDATE SET value=excluded.value").use {
            it.setInt(1, limitMiB)
            it.executeUpdate()
        } }
    }

    override suspend fun saveSource(source: ScanSource): Unit = io {
        connection().use { db ->
            db.prepareStatement("INSERT INTO scan_sources(id,host,share_name,folder,auto_scan) VALUES (?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET host=excluded.host,share_name=excluded.share_name,folder=excluded.folder").use {
                it.setString(1, source.share.uri); it.setString(2, source.share.host); it.setString(3, source.share.shareName)
                it.setString(4, source.share.folder); it.setInt(5, if (source.autoScan) 1 else 0); it.executeUpdate()
            }
        }
    }

    override suspend fun loadSources(): List<ScanSource> = io {
        connection().use { db -> db.createStatement().use { s ->
            s.executeQuery("SELECT * FROM scan_sources ORDER BY id").use { r -> r.collect {
                ScanSource(SmbShare(it.getString("host"), it.getString("share_name"), it.getString("folder")),
                    it.getInt("auto_scan") != 0, it.nullableLong("last_success_ms"), it.getString("last_error"))
            } }
        } }
    }

    override suspend fun setAutoScan(enabled: Boolean) = setPreference("autoScan", enabled)

    override suspend fun setSourceAutoScan(sourceId: String, enabled: Boolean): Boolean = io {
        connection().use { db -> db.prepareStatement("UPDATE scan_sources SET auto_scan=? WHERE id=?").use {
            it.setInt(1, if (enabled) 1 else 0)
            it.setString(2, sourceId)
            it.executeUpdate() == 1
        } }
    }

    override suspend fun removeSource(sourceId: String): Int = io {
        connection().use { db ->
            db.autoCommit = false
            try {
                val removed = db.prepareStatement("DELETE FROM videos WHERE source_id=?").use {
                    it.setString(1, sourceId); it.executeUpdate()
                }
                db.prepareStatement("DELETE FROM scan_sources WHERE id=?").use {
                    it.setString(1, sourceId); it.executeUpdate()
                }
                db.prepareStatement("DELETE FROM folder_genres WHERE source_id=?").use {
                    it.setString(1, sourceId); it.executeUpdate()
                }
                db.commit()
                if (removed > 0) historyRevision.update { it + 1 }
                removed
            } catch (error: Throwable) { db.rollback(); throw error }
        }
    }

    override suspend fun recordScan(sourceId: String, successAt: Long?, error: String?): Unit = io {
        connection().use { db -> db.prepareStatement("UPDATE scan_sources SET last_success_ms=COALESCE(?,last_success_ms),last_error=? WHERE id=?").use {
            it.setObject(1, successAt); it.setString(2, error); it.setString(3, sourceId); it.executeUpdate()
        } }
    }

    override suspend fun reconcile(sourceId: String, assets: List<VideoAsset>): SyncReport = io {
        connection().use { db ->
            db.autoCommit = false
            try {
                val existing = mutableMapOf<String, ExistingVideo>()
                db.prepareStatement("SELECT id, fingerprint, uri, modified_ms, size_bytes, missing FROM videos WHERE source_id = ?").use { query ->
                    query.setString(1, sourceId)
                    query.executeQuery().use { rows ->
                        while (rows.next()) {
                            existing[rows.getString("id")] = ExistingVideo(
                                id = rows.getString("id"),
                                fingerprint = rows.getString("fingerprint"),
                                uri = rows.getString("uri"),
                                modifiedMs = rows.nullableLong("modified_ms"),
                                sizeBytes = rows.getLong("size_bytes"),
                                missing = rows.getInt("missing") != 0,
                            )
                        }
                    }
                }
                val reusableByFingerprint = existing.values.groupBy { it.fingerprint }.filterValues { it.size == 1 }
                // Keep installed libraries' IDs and their history when adopting source-scoped SMB IDs.
                val existingByUri = existing.values.sortedByDescending { it.missing }.associateBy { it.uri }
                require(assets.mapTo(mutableSetOf(), VideoAsset::id).size == assets.size) { "スキャン結果に重複IDがあります" }
                val incomingCounts = assets.groupingBy { it.fingerprint }.eachCount()
                // Reserve unambiguous moves before assigning IDs by path. The old path
                // can already contain a different file by the time the next scan runs.
                val movedIds = buildMap {
                    for (asset in assets) {
                        val old = reusableByFingerprint[asset.fingerprint]?.single() ?: continue
                        if (asset.sizeBytes > 0 && incomingCounts[asset.fingerprint] == 1 && old.uri != asset.uri &&
                            (!old.missing || existingByUri[asset.uri] == null)) put(asset.uri, old.id)
                    }
                }
                val reservedIds = movedIds.values.toSet()
                val normalized = assets.map { asset ->
                    val idAtPath = existingByUri[asset.uri]?.id
                    val id = movedIds[asset.uri] ?: when {
                        idAtPath != null && idAtPath !in reservedIds -> idAtPath
                        asset.id in existing -> UUID.randomUUID().toString()
                        else -> asset.id
                    }
                    if (id == asset.id) asset else asset.copy(id = id)
                }
                require(normalized.mapTo(mutableSetOf(), VideoAsset::id).size == normalized.size) { "スキャン結果に重複IDがあります" }

                val changed = normalized.filter { v ->
                    val old = existing[v.id]
                    old == null || old.missing || old.uri != v.uri || old.modifiedMs != v.modifiedAtEpochMs || old.sizeBytes != v.sizeBytes || old.fingerprint != v.fingerprint
                }
                db.prepareStatement(UPSERT_VIDEO).use { insert ->
                    changed.forEach { video ->
                        insert.bindVideo(video.copy(sourceId = sourceId))
                        insert.addBatch()
                    }
                    insert.executeBatch()
                }

                val incomingIds = normalized.mapTo(mutableSetOf(), VideoAsset::id)
                val removedIds = existing.filterValues { !it.missing }.keys - incomingIds
                db.prepareStatement("UPDATE videos SET missing = 1 WHERE id = ?").use { delete ->
                    removedIds.forEach { id -> delete.setString(1, id); delete.addBatch() }
                    delete.executeBatch()
                }
                db.commit()

                val added = incomingIds.count { it !in existing }
                val updated = changed.size - added
                SyncReport(added, updated, removedIds.size, incomingIds.size)
            } catch (error: Throwable) {
                db.rollback()
                throw error
            }
        }
    }

    override suspend fun loadVideos(): List<VideoAsset> = io {
        connection().use { db ->
            val rules = db.loadFolderRules()
            val analyzed = db.createStatement().use { statement ->
                statement.executeQuery("SELECT h.* FROM analyzed_highlights h JOIN videos v ON v.id=h.video_id AND v.fingerprint=h.fingerprint ORDER BY h.position").use { rows ->
                    rows.collect { it.getString("video_id") to HighlightSegment(it.getLong("start_ms"), it.getLong("end_ms"), "映像解析の候補 ${it.getInt("position") + 1}") }
                        .groupBy({ it.first }, { it.second })
                }
            }
            db.prepareStatement(
                """
                SELECT v.*, p.position_ms, p.duration_ms AS progress_duration, g.genres AS manual_genres,
                    gi.genre AS inferred_genre, real.genre AS live_action_supplement
                FROM videos v LEFT JOIN playback_progress p ON p.video_id = v.id
                LEFT JOIN genre_overrides g ON g.video_id = v.id
                LEFT JOIN genre_inferences gi ON gi.video_id = v.id
                    AND gi.fingerprint = v.fingerprint AND gi.model_version = ?
                LEFT JOIN genre_inferences real ON real.video_id = v.id
                    AND real.fingerprint = v.fingerprint AND real.model_version = ?
                WHERE v.missing = 0
                ORDER BY v.title COLLATE NOCASE
                """.trimIndent(),
            ).use { query ->
                query.setString(1, genreModelVersion)
                query.setString(2, genreModelVersion?.let(::liveActionSupplementVersion))
                query.executeQuery().use { rows -> rows.collect {
                    it.toVideoAsset(rules).copy(analyzedHighlights = analyzed[it.getString("id")].orEmpty())
                } }
            }
        }
    }

    override suspend fun pendingGenreVideos(sourceId: String, modelVersion: String, includeLiveAction: Boolean): List<VideoAsset> = io {
        connection().use { db ->
            val rules = db.loadFolderRules(sourceId)
            db.prepareStatement(
                """
                SELECT v.id, v.title, v.uri, v.path, v.fingerprint, v.size_bytes, v.duration_ms,
                    gi.video_id IS NOT NULL AS has_inference, real.video_id IS NOT NULL AS has_supplement
                FROM videos v
                LEFT JOIN genre_inferences gi ON gi.video_id=v.id AND gi.fingerprint=v.fingerprint AND gi.model_version=?
                LEFT JOIN genre_inferences real ON real.video_id=v.id AND real.fingerprint=v.fingerprint AND real.model_version=?
                WHERE v.source_id=? AND v.missing=0 AND v.size_bytes>0
                    AND (gi.video_id IS NULL OR ?)
                    AND NOT EXISTS (SELECT 1 FROM genre_overrides g WHERE g.video_id=v.id)
                ORDER BY v.title COLLATE NOCASE, v.id
                """.trimIndent(),
            ).use { query ->
                query.setString(1, modelVersion)
                query.setString(2, modelVersion.takeIf { includeLiveAction }?.let(::liveActionSupplementVersion))
                query.setString(3, sourceId)
                query.setBoolean(4, includeLiveAction)
                query.executeQuery().use { rows ->
                    rows.collect { row ->
                        val path = row.getString("path")
                        val storageVersion = genreInferenceVersion(path, sourceId, rules, modelVersion, includeLiveAction)
                        if (storageVersion == null ||
                            row.getBoolean(if (storageVersion == modelVersion) "has_inference" else "has_supplement")
                        ) return@collect null
                        VideoAsset(
                            id = row.getString("id"),
                            title = row.getString("title"),
                            uri = row.getString("uri"),
                            path = path,
                            sourceId = sourceId,
                            fingerprint = row.getString("fingerprint"),
                            sizeBytes = row.getLong("size_bytes"),
                            durationMs = row.nullableLong("duration_ms"),
                        )
                    }.filterNotNull()
                }
            }
        }
    }

    override suspend fun saveGenreInference(
        video: VideoAsset,
        modelVersion: String,
        genre: MediaGenre?,
        includeLiveAction: Boolean,
    ): Boolean = io {
        require(genre != MediaGenre.OTHER)
        connection().use { db ->
            db.autoCommit = false
            try {
                val currentPath = db.prepareStatement(
                    """
                    SELECT v.path FROM videos v
                    WHERE v.id=? AND v.source_id=? AND v.fingerprint=? AND v.missing=0 AND v.size_bytes>0
                        AND NOT EXISTS (SELECT 1 FROM genre_overrides g WHERE g.video_id=v.id)
                    """.trimIndent(),
                ).use { query ->
                    query.setString(1, video.id)
                    query.setString(2, video.sourceId)
                    query.setString(3, video.fingerprint)
                    query.executeQuery().use { if (it.next()) it.getString(1) else null }
                }
                val storageVersion = currentPath?.let {
                    genreInferenceVersion(it, video.sourceId, db.loadFolderRules(video.sourceId), modelVersion, includeLiveAction)
                }
                if (currentPath == null || storageVersion == null ||
                    GenreClassifier.classify(currentPath) != GenreClassifier.classify(video.path)
                ) {
                    db.rollback()
                    return@io false
                }
                val written = db.prepareStatement(
                    """
                    INSERT INTO genre_inferences(video_id,fingerprint,model_version,genre) VALUES (?,?,?,?)
                    ON CONFLICT(video_id,model_version) DO UPDATE SET fingerprint=excluded.fingerprint,genre=excluded.genre
                    WHERE genre_inferences.fingerprint<>excluded.fingerprint
                    """.trimIndent(),
                ).use { update ->
                    update.setString(1, video.id)
                    update.setString(2, video.fingerprint)
                    update.setString(3, storageVersion)
                    update.setString(4, genre?.takeUnless { storageVersion != modelVersion && it == MediaGenre.LIVE_ACTION }?.name)
                    update.executeUpdate() == 1
                }
                db.commit()
                written
            } catch (error: Throwable) {
                db.rollback()
                throw error
            }
        }
    }

    override suspend fun setGenres(videoId: String, genres: Set<MediaGenre>?): Unit = io {
        connection().use { db ->
            if (genres == null) db.prepareStatement("DELETE FROM genre_overrides WHERE video_id=?").use { it.setString(1, videoId); it.executeUpdate() }
            else db.prepareStatement("INSERT INTO genre_overrides(video_id,genres) VALUES (?,?) ON CONFLICT(video_id) DO UPDATE SET genres=excluded.genres").use {
                it.setString(1, videoId); it.setString(2, genres.ifEmpty { setOf(MediaGenre.OTHER) }.joinToString(",") { it.name }); it.executeUpdate()
            }
        }
    }

    override suspend fun setFolderGenres(videoId: String, genres: Set<MediaGenre>?): Unit = io {
        connection().use { db ->
            val location = db.prepareStatement("SELECT source_id,path FROM videos WHERE id=?").use {
                it.setString(1, videoId)
                it.executeQuery().use { rows ->
                    if (!rows.next()) return@io
                    rows.getString(1) to GenreClassifier.folder(rows.getString(2))
                }
            }
            if (genres == null) db.prepareStatement("DELETE FROM folder_genres WHERE source_id=? AND folder=?").use {
                it.setString(1, location.first); it.setString(2, location.second); it.executeUpdate()
            } else db.prepareStatement("INSERT INTO folder_genres(source_id,folder,genres) VALUES (?,?,?) ON CONFLICT(source_id,folder) DO UPDATE SET genres=excluded.genres").use {
                it.setString(1, location.first); it.setString(2, location.second)
                it.setString(3, genres.ifEmpty { setOf(MediaGenre.OTHER) }.joinToString(",") { genre -> genre.name })
                it.executeUpdate()
            }
        }
    }

    override suspend fun saveAnalyzedHighlights(videoId: String, fingerprint: String, segments: List<HighlightSegment>): Boolean = io {
        require(segments.size in 1..3)
        require(segments.sortedBy { it.startMs }.zipWithNext().all { (first, second) -> first.endMs <= second.startMs })
        connection().use { db ->
            db.autoCommit = false
            try {
                val exists = db.prepareStatement("SELECT id FROM videos WHERE id=? AND fingerprint=? AND missing=0").use {
                    it.setString(1, videoId); it.setString(2, fingerprint); it.executeQuery().use { rows -> rows.next() }
                }
                if (!exists) { db.rollback(); return@io false }
                db.prepareStatement("DELETE FROM analyzed_highlights WHERE video_id=?").use {
                    it.setString(1, videoId); it.executeUpdate()
                }
                db.prepareStatement("INSERT INTO analyzed_highlights(video_id,fingerprint,position,start_ms,end_ms) VALUES (?,?,?,?,?)").use { insert ->
                    segments.sortedBy { it.startMs }.forEachIndexed { index, segment ->
                        insert.setString(1, videoId); insert.setString(2, fingerprint); insert.setInt(3, index)
                        insert.setLong(4, segment.startMs); insert.setLong(5, segment.endMs); insert.addBatch()
                    }
                    insert.executeBatch()
                }
                db.commit()
                true
            } catch (error: Throwable) { db.rollback(); throw error }
        }
    }

    override suspend fun updateMetadata(
        videoId: String,
        durationMs: Long?,
        metadata: MediaTechnicalMetadata,
    ): Unit = io {
        connection().use { db ->
            db.prepareStatement(
                """
                UPDATE videos SET duration_ms = COALESCE(?, duration_ms), width = ?, height = ?,
                    video_codec = ?, audio_tracks = ?, subtitle_tracks = ?,
                    thumbnail_path = CASE WHEN COALESCE((SELECT enabled FROM app_preferences WHERE key='thumbnails'), 1) != 0
                        THEN COALESCE(?, thumbnail_path) ELSE thumbnail_path END
                WHERE id = ?
                """.trimIndent(),
            ).use { update ->
                update.setObject(1, durationMs)
                update.setObject(2, metadata.width)
                update.setObject(3, metadata.height)
                update.setString(4, metadata.videoCodec)
                update.setString(5, encodeTracks(metadata.audioTracks))
                update.setString(6, encodeTracks(metadata.subtitleTracks))
                update.setString(7, metadata.thumbnailPath?.takeIf { File(it).isFile })
                update.setString(8, videoId)
                update.executeUpdate()
            }
        }
    }

    override suspend fun saveProgress(progress: PlaybackProgress): Unit = io {
        val changed = connection().use { db ->
            db.prepareStatement(
                """
                INSERT INTO playback_progress(video_id, position_ms, duration_ms, completed, last_played_ms)
                SELECT ?, ?, ?, ?, ? WHERE COALESCE((SELECT enabled FROM app_preferences WHERE key='history'),1)=1
                ON CONFLICT(video_id) DO UPDATE SET position_ms = excluded.position_ms,
                    duration_ms = excluded.duration_ms, completed = excluded.completed,
                    last_played_ms = excluded.last_played_ms
                """.trimIndent(),
            ).use { update ->
                update.setString(1, progress.videoId)
                update.setLong(2, progress.positionMs)
                update.setLong(3, progress.durationMs)
                update.setInt(4, if (progress.completed) 1 else 0)
                update.setLong(5, progress.lastPlayedAtEpochMs)
                update.executeUpdate() > 0
            }
        }
        if (changed) historyRevision.update { it + 1 }
    }

    override suspend fun loadProgress(videoId: String): PlaybackProgress? = io {
        connection().use { db ->
            db.prepareStatement("SELECT * FROM playback_progress WHERE video_id = ?").use { query ->
                query.setString(1, videoId)
                query.executeQuery().use { rows -> if (rows.next()) rows.toProgress() else null }
            }
        }
    }

    override fun observeProgress() = historyRevision.map { loadAllProgress() }

    override suspend fun loadAllProgress(): Map<String, PlaybackProgress> = io {
        connection().use { db ->
            db.createStatement().use { query ->
                query.executeQuery("SELECT * FROM playback_progress").use { rows ->
                    rows.collect { it.toProgress() }.associateBy(PlaybackProgress::videoId)
                }
            }
        }
    }

    override suspend fun setFavorite(videoId: String, favorite: Boolean): Unit = io {
        connection().use { db ->
            db.prepareStatement("UPDATE videos SET favorite = ? WHERE id = ?").use { update ->
                update.setInt(1, if (favorite) 1 else 0)
                update.setString(2, videoId)
                update.executeUpdate()
            }
        }
    }

    override suspend fun loadPlaylists(): List<Playlist> = io {
        connection().use { db ->
            val playlists = mutableListOf<Playlist>()
            db.createStatement().use { query ->
                query.executeQuery("SELECT id, name FROM playlists ORDER BY created_ms, name").use { rows ->
                    while (rows.next()) playlists += Playlist(rows.getString("id"), rows.getString("name"))
                }
            }
            playlists.map { playlist ->
                db.prepareStatement("SELECT video_id FROM playlist_items WHERE playlist_id = ? ORDER BY position").use { query ->
                    query.setString(1, playlist.id)
                    query.executeQuery().use { rows -> playlist.copy(videoIds = rows.collect { it.getString(1) }) }
                }
            }
        }
    }

    override suspend fun createPlaylist(name: String): Playlist = io {
        val playlist = Playlist(UUID.randomUUID().toString(), name.trim())
        require(playlist.name.isNotEmpty()) { "プレイリスト名を入力してください" }
        connection().use { db ->
            db.prepareStatement("INSERT INTO playlists(id, name, created_ms) VALUES (?, ?, ?)").use { insert ->
                insert.setString(1, playlist.id)
                insert.setString(2, playlist.name)
                insert.setLong(3, System.currentTimeMillis())
                insert.executeUpdate()
            }
        }
        playlist
    }

    override suspend fun addToPlaylist(playlistId: String, videoId: String): Unit = io {
        connection().use { db ->
            db.prepareStatement(
                """
                INSERT OR IGNORE INTO playlist_items(playlist_id, video_id, position)
                VALUES (?, ?, COALESCE((SELECT MAX(position) + 1 FROM playlist_items WHERE playlist_id = ?), 0))
                """.trimIndent(),
            ).use { insert ->
                insert.setString(1, playlistId)
                insert.setString(2, videoId)
                insert.setString(3, playlistId)
                insert.executeUpdate()
            }
        }
    }

    override suspend fun removeFromPlaylist(playlistId: String, videoId: String): Unit = io {
        connection().use { db ->
            db.prepareStatement("DELETE FROM playlist_items WHERE playlist_id = ? AND video_id = ?").use { delete ->
                delete.setString(1, playlistId)
                delete.setString(2, videoId)
                delete.executeUpdate()
            }
        }
    }

    private fun connection(): Connection = DriverManager.getConnection(jdbcUrl, java.util.Properties().apply {
        // Reserve the writer before reconciliation reads, avoiding WAL snapshot-upgrade races with progress saves.
        setProperty("transaction_mode", "IMMEDIATE")
    }).also { connection ->
        connection.createStatement().use { it.execute("PRAGMA foreign_keys = ON"); it.execute("PRAGMA busy_timeout = 10000") }
    }

    private fun java.sql.PreparedStatement.bindVideo(video: VideoAsset) {
        setString(1, video.id)
        setString(2, video.sourceId)
        setString(3, video.fingerprint)
        setString(4, video.title)
        setString(5, video.uri)
        setString(6, video.path)
        setLong(7, video.sizeBytes)
        setObject(8, video.modifiedAtEpochMs)
        setObject(9, video.durationMs)
        setString(10, video.genres.joinToString(",", transform = MediaGenre::name))
        setObject(11, video.metadata.width)
        setObject(12, video.metadata.height)
        setString(13, video.metadata.videoCodec)
        setString(14, encodeTracks(video.metadata.audioTracks))
        setString(15, encodeTracks(video.metadata.subtitleTracks))
        setString(16, video.metadata.thumbnailPath)
    }

    private fun ResultSet.toVideoAsset(rules: List<FolderGenreRule> = emptyList()): VideoAsset {
        val progressPosition = nullableLong("position_ms") ?: 0L
        val progressDuration = nullableLong("progress_duration") ?: nullableLong("duration_ms") ?: 0L
        return VideoAsset(
            id = getString("id"),
            title = getString("title"),
            uri = getString("uri"),
            path = getString("path"),
            sourceId = getString("source_id"),
            fingerprint = getString("fingerprint"),
            sizeBytes = getLong("size_bytes"),
            durationMs = nullableLong("duration_ms"),
            modifiedAtEpochMs = nullableLong("modified_ms"),
            genres = effectiveGenres(rules),
            watchedFraction = if (progressDuration > 0) (progressPosition.toDouble() / progressDuration).toFloat().coerceIn(0f, 1f) else 0f,
            favorite = getInt("favorite") != 0,
            metadata = MediaTechnicalMetadata(
                width = nullableInt("width"),
                height = nullableInt("height"),
                videoCodec = getString("video_codec"),
                audioTracks = decodeTracks(getString("audio_tracks")),
                subtitleTracks = decodeTracks(getString("subtitle_tracks")),
                thumbnailPath = getString("thumbnail_path"),
            ),
        )
    }

    private fun ResultSet.effectiveGenres(rules: List<FolderGenreRule>): Set<MediaGenre> {
        getString("manual_genres")?.let { return decodeGenres(it) }
        val path = getString("path")
        GenreClassifier.folderRule(path, getString("source_id"), rules)?.let { return it.genres }
        val namedGenres = GenreClassifier.classify(path)
        val inferred = when (namedGenres.singleOrNull()) {
            MediaGenre.OTHER -> getString("inferred_genre")
            MediaGenre.LIVE_ACTION -> getString("live_action_supplement")
            else -> null
        }
        val supplement = MediaGenre.entries.firstOrNull { it.name == inferred } ?: return namedGenres
        return (namedGenres - MediaGenre.OTHER) + supplement
    }

    private fun Connection.loadFolderRules(sourceId: String? = null): List<FolderGenreRule> {
        val filter = if (sourceId == null) "" else " WHERE source_id=?"
        return prepareStatement("SELECT source_id,folder,genres FROM folder_genres$filter").use { statement ->
            if (sourceId != null) statement.setString(1, sourceId)
            statement.executeQuery().use { rows -> rows.collect {
                FolderGenreRule(it.getString(1), it.getString(2), decodeGenres(it.getString(3)))
            } }
        }
    }

    private fun genreInferenceVersion(
        path: String, sourceId: String, rules: List<FolderGenreRule>, modelVersion: String, includeLiveAction: Boolean,
    ): String? {
        if (GenreClassifier.folderRule(path, sourceId, rules) != null) return null
        return when (GenreClassifier.classify(path).singleOrNull()) {
            MediaGenre.OTHER -> modelVersion
            MediaGenre.LIVE_ACTION -> if (includeLiveAction) liveActionSupplementVersion(modelVersion) else null
            else -> null
        }
    }

    private fun liveActionSupplementVersion(modelVersion: String): String = "$modelVersion:live-action-supplement"

    private fun ResultSet.toProgress() = PlaybackProgress(
        videoId = getString("video_id"),
        positionMs = getLong("position_ms"),
        durationMs = getLong("duration_ms"),
        completed = getInt("completed") != 0,
        lastPlayedAtEpochMs = getLong("last_played_ms"),
    )

    private fun ResultSet.nullableLong(column: String): Long? = getLong(column).let { if (wasNull()) null else it }
    private fun ResultSet.nullableInt(column: String): Int? = getInt(column).let { if (wasNull()) null else it }

    private fun <T> ResultSet.collect(mapper: (ResultSet) -> T): List<T> = buildList {
        while (next()) add(mapper(this@collect))
    }

    private data class ExistingVideo(
        val id: String,
        val fingerprint: String,
        val uri: String,
        val modifiedMs: Long?,
        val sizeBytes: Long,
        val missing: Boolean,
    )

    private companion object {
        const val SCHEMA_VERSION = 7
        const val UPSERT_VIDEO = """
            INSERT INTO videos(id, source_id, fingerprint, title, uri, path, size_bytes, modified_ms,
                duration_ms, genres, width, height, video_codec, audio_tracks, subtitle_tracks, thumbnail_path)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET missing = 0, source_id = excluded.source_id, fingerprint = excluded.fingerprint,
                title = excluded.title, uri = excluded.uri, path = excluded.path,
                size_bytes = excluded.size_bytes, modified_ms = excluded.modified_ms,
                duration_ms = CASE WHEN videos.fingerprint != excluded.fingerprint THEN excluded.duration_ms ELSE COALESCE(excluded.duration_ms, videos.duration_ms) END, genres = excluded.genres,
                width = CASE WHEN videos.fingerprint != excluded.fingerprint THEN NULL ELSE videos.width END,
                height = CASE WHEN videos.fingerprint != excluded.fingerprint THEN NULL ELSE videos.height END,
                video_codec = CASE WHEN videos.fingerprint != excluded.fingerprint THEN NULL ELSE videos.video_codec END,
                audio_tracks = CASE WHEN videos.fingerprint != excluded.fingerprint THEN '' ELSE videos.audio_tracks END,
                subtitle_tracks = CASE WHEN videos.fingerprint != excluded.fingerprint THEN '' ELSE videos.subtitle_tracks END,
                thumbnail_path = CASE WHEN videos.fingerprint != excluded.fingerprint THEN NULL ELSE videos.thumbnail_path END
        """

        fun encodeTracks(tracks: List<MediaTrack>): String = tracks.joinToString(";") { track ->
            listOf(track.id, track.label, track.language.orEmpty()).joinToString(".") {
                Base64.getUrlEncoder().withoutPadding().encodeToString(it.toByteArray())
            }
        }

        fun decodeTracks(value: String?): List<MediaTrack> = value.orEmpty().split(';').filter(String::isNotBlank).mapNotNull { encoded ->
            runCatching {
                val fields = encoded.split('.').map { String(Base64.getUrlDecoder().decode(it)) }
                MediaTrack(fields[0], fields[1], fields.getOrNull(2)?.ifBlank { null })
            }.getOrNull()
        }

        fun decodeGenres(value: String): Set<MediaGenre> = value.split(',').mapNotNull { name ->
            MediaGenre.entries.firstOrNull { it.name == name }
        }.toSet().ifEmpty { setOf(MediaGenre.OTHER) }
    }
}

private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }
