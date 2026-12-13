package jp.local.smbvideo.playback

import jp.local.smbvideo.data.JdbcLibraryStore
import jp.local.smbvideo.domain.VideoAsset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import kotlin.test.*

class VlcThumbnailGeneratorTest {
    private fun vlc(): File? = (System.getenv("FRAMEFLOW_TEST_VLC")?.let(::File) ?: VlcThumbnailRuntime.executable())?.takeIf(File::isFile)

    private fun fixture(root: File, luma: Byte = 90): VideoAsset {
        val file = File(root, "portrait.y4m")
        file.outputStream().use { output ->
            output.write("YUV4MPEG2 W64 H96 F10:1 Ip A1:1 C420jpeg\n".toByteArray())
            repeat(30) {
                output.write("FRAME\n".toByteArray())
                output.write(ByteArray(64 * 96) { luma })
                output.write(ByteArray(64 * 96 / 2) { 128.toByte() })
            }
        }
        return VideoAsset("fixture", "fixture", file.toURI().toString(), file.name, durationMs = 3_000)
    }

    @Test fun realVlcGeneratesSmallPortraitAndStoresItWithinQuota() = runBlocking {
        val executable = vlc() ?: return@runBlocking
        val root = Files.createTempDirectory("frameflow-vlc-thumb-").toFile()
        try {
            val cache = File(root, "cache").apply { mkdirs() }
            val store = JdbcLibraryStore(File(root, "db").path, cache)
            val video = fixture(root)
            store.reconcile(video.sourceId, listOf(video))
            val children = mutableListOf<Process>()
            val generator = VlcThumbnailGenerator(cache, { executable },
                cacheUsageAndLimit = { store.loadThumbnailCacheInfo().let { it.usedBytes to it.limitBytes } },
                onProcessStarted = { synchronized(children) { children += it } })
            val vlcOnly = FallbackThumbnailGenerator(jp.local.smbvideo.data.ThumbnailGenerator { _, _ -> null }, generator)
            val path = assertNotNull(vlcOnly.generate(video, null))
            val image = assertNotNull(ImageIO.read(File(path)))
            assertEquals(64, image.width); assertEquals(96, image.height)
            store.saveThumbnail(video.id, video.fingerprint, path)
            assertEquals(path, store.loadVideos().single().metadata.thumbnailPath)
            assertEquals(File(path).length(), store.loadThumbnailCacheInfo().usedBytes)
            assertFalse(synchronized(children) { children.single().isAlive })
            assertTrue(cache.listFiles().orEmpty().none { it.isDirectory })
            assertEquals(1, store.clearThumbnailCache())
            assertNull(store.loadVideos().single().metadata.thumbnailPath)
            assertFalse(File(path).exists())
        } finally { root.deleteRecursively() }
    }

    @Test fun longWhiteIntroUsesTheRedSceneNearTheEnd() = runBlocking {
        val executable = vlc() ?: return@runBlocking
        val ffmpeg = System.getenv("FRAMEFLOW_TEST_FFMPEG") ?: return@runBlocking
        val root = Files.createTempDirectory("frameflow-vlc-late-").toFile()
        try {
            val source = File(root, "long-white-intro.mkv")
            val encoder = ProcessBuilder(ffmpeg, "-nostdin", "-v", "error", "-f", "lavfi", "-i",
                "color=white:s=160x90:r=4:d=32[intro];color=red:s=160x90:r=4:d=16[red];[intro][red]concat=n=2:v=1:a=0",
                "-an", "-c:v", "ffv1", source.absolutePath).redirectErrorStream(true).start()
            try {
                assertTrue(encoder.waitFor(15, TimeUnit.SECONDS))
                assertEquals(0, encoder.exitValue(), encoder.inputStream.bufferedReader().use { it.readText() })
            } finally {
                if (encoder.isAlive) encoder.destroyForcibly()
            }
            val cache = File(root, "cache").apply { mkdirs() }
            val previous = File(cache, "vlc-${"a".repeat(64)}.jpg")
            ImageIO.write(BufferedImage(48, 48, BufferedImage.TYPE_INT_RGB), "jpg", previous)
            val video = VideoAsset("late", "late", source.toURI().toString(), source.name, durationMs = 48_000,
                metadata = jp.local.smbvideo.domain.MediaTechnicalMetadata(thumbnailPath = previous.path))
            val children = mutableListOf<Process>()
            val generator = VlcThumbnailGenerator(cache, { executable }, { 0L to 1024L * 1024 },
                onProcessStarted = { children += it })
            val updated = File(assertNotNull(generator.generate(video, null)))
            assertTrue(updated.name.startsWith("vlc-v2-"))
            assertTrue(previous.isFile)
            val image = ImageIO.read(updated)
            val center = Color(image.getRGB(image.width / 2, image.height / 2))
            assertTrue(center.red > 200 && center.blue < 50 && center.green < 50, "Expected red, got $center")
            assertEquals(2, children.size)
            assertTrue(children.none { it.isAlive })
        } finally { root.deleteRecursively() }
    }

    @Test fun failedRetryKeepsTheOpeningFrame() = runBlocking {
        val executable = vlc() ?: return@runBlocking
        val root = Files.createTempDirectory("frameflow-vlc-failed-seek-").toFile()
        try {
            val children = mutableListOf<Process>()
            val cache = File(root, "cache")
            val generator = VlcThumbnailGenerator(cache, { executable }, { 0L to 1024L * 1024 },
                onProcessStarted = { child ->
                    children += child
                    if (children.size == 2) child.destroyForcibly()
                })
            val path = File(assertNotNull(generator.generate(fixture(root, luma = 16), null)))
            val image = ImageIO.read(path)
            val center = Color(image.getRGB(image.width / 2, image.height / 2))
            assertTrue(maxOf(center.red, center.green, center.blue) < 20, "Expected black, got $center")
            assertEquals(2, children.size)
            assertTrue(children.none { it.isAlive })
            assertEquals(listOf(path), cache.listFiles().orEmpty().toList())
        } finally { root.deleteRecursively() }
    }

    @Test fun existingLegacyFileWithoutDatabasePathIsInspectedBeforeReuse() = runBlocking {
        val executable = vlc() ?: return@runBlocking
        val root = Files.createTempDirectory("frameflow-vlc-legacy-lookup-").toFile()
        try {
            val cache = File(root, "cache")
            val video = fixture(root)
            val generator = VlcThumbnailGenerator(cache, { executable }, { 0L to 1024L * 1024 })
            val current = File(assertNotNull(generator.generate(video, null)))
            val previous = File(cache, current.name.replaceFirst("vlc-v2-", "vlc-"))
            Files.move(current.toPath(), previous.toPath())
            assertEquals(previous.absolutePath, generator.generate(video, null))
            previous.delete()
            ImageIO.write(BufferedImage(64, 96, BufferedImage.TYPE_INT_RGB), "jpg", previous)
            assertEquals(current.absolutePath, generator.generate(video, null))
            assertTrue(previous.isFile)
        } finally { root.deleteRecursively() }
    }

    @Test fun unreadableLegacyPngAndCurrentJpegArePreservedUntilPublication() = runBlocking {
        val executable = vlc() ?: return@runBlocking
        val root = Files.createTempDirectory("frameflow-vlc-repair-").toFile()
        try {
            val cache = File(root, "cache")
            val asset = fixture(root)
            val generator = VlcThumbnailGenerator(cache, { executable }, { 0L to 1024L * 1024 })
            val first = File(assertNotNull(generator.generate(asset, null)))
            val old = File(cache, "${"a".repeat(24)}.png")
            val header = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
            old.writeBytes(header)
            val damagedJpeg = first.readBytes().copyOf(12)
            first.writeBytes(damagedJpeg)
            val stored = asset.copy(metadata = asset.metadata.copy(thumbnailPath = old.path))
            val repaired = File(assertNotNull(generator.generate(stored, null)))
            assertNotEquals(first, repaired)
            assertTrue(repaired.name.matches(Regex("vlc-v2-[0-9a-f]{64}\\.jpg")))
            assertNotNull(ImageIO.read(repaired))
            assertContentEquals(header, old.readBytes())
            assertContentEquals(damagedJpeg, first.readBytes())
        } finally { root.deleteRecursively() }
    }

    @Test fun timeoutAndCancellationReapTheExactChildAndLeaveNoImage() = runBlocking {
        val executable = vlc() ?: return@runBlocking
        val root = Files.createTempDirectory("frameflow-vlc-thumb-stop-").toFile()
        try {
            val cache = File(root, "cache").apply { mkdirs() }
            val video = fixture(root)
            val child = AtomicReference<Process>()
            val timed = VlcThumbnailGenerator(cache, { executable }, { 0L to 1024L * 1024 }, timeoutMs = 1,
                onProcessStarted = { child.set(it) })
            assertNull(timed.generate(video, null))
            assertNotNull(child.get()); assertFalse(child.get().isAlive)
            assertTrue(cache.listFiles().orEmpty().isEmpty())
            val started = CompletableDeferred<Process>()
            val cancellable = VlcThumbnailGenerator(cache, { executable }, { 0L to 1024L * 1024 },
                onProcessStarted = { started.complete(it) })
            val job = async { cancellable.generate(video, null) }
            val running = started.await()
            job.cancelAndJoin()
            assertFalse(running.isAlive)
            assertTrue(cache.listFiles().orEmpty().isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun liveQuotaPreventsAndThenAllowsPublication() = runBlocking {
        val executable = vlc() ?: return@runBlocking
        val root = Files.createTempDirectory("frameflow-vlc-thumb-budget-").toFile()
        try {
            val cache = File(root, "cache").apply { mkdirs() }
            val video = fixture(root)
            var limit = 1L
            val generator = VlcThumbnailGenerator(cache, { executable }, { 0L to limit })
            assertNull(generator.generate(video, null))
            assertTrue(cache.listFiles().orEmpty().isEmpty())
            limit = 1024 * 1024L
            assertNotNull(generator.generate(video, null))
        } finally { root.deleteRecursively() }
    }
}
