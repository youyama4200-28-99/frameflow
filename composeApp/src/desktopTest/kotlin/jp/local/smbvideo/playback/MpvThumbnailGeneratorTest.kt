package jp.local.smbvideo.playback

import jp.local.smbvideo.domain.VideoAsset
import kotlinx.coroutines.runBlocking
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.test.*

class MpvThumbnailGeneratorTest {
    private fun runtime(): File? = System.getenv("FRAMEFLOW_TEST_MPV")?.let(::File)
    private fun video(size: String) = VideoAsset("日本語/$size", "fixture", "av://lavfi:testsrc2=size=$size:rate=1", "fixture")

    @Test fun landscapePortraitAndRegeneration() = runBlocking {
        val mpv = runtime() ?: return@runBlocking
        assertTrue(mpv.isFile)
        val root = Files.createTempDirectory("frameflow-thumbnail-test-").toFile()
        try {
            val generator = MpvThumbnailGenerator(root, { mpv })
            for ((size, expected) in listOf("640x480" to (640 to 480), "240x640" to (240 to 640))) {
                val path = assertNotNull(generator.generate(video(size), null))
                val bitmap = ImageIO.read(File(path))
                assertEquals(expected.first, bitmap.width)
                assertEquals(expected.second, bitmap.height)
                assertEquals(path, generator.generate(video(size), null))
                assertTrue(File(path).delete())
                assertEquals(path, generator.generate(video(size), null))
            }
            assertTrue(root.listFiles().orEmpty().none { it.isDirectory })
        } finally { root.deleteRecursively() }
    }

    @Test fun budgetFailureAndTimeoutLeaveNoPartialFiles() = runBlocking {
        val mpv = runtime() ?: return@runBlocking
        val root = Files.createTempDirectory("frameflow-thumbnail-test-").toFile()
        try {
            assertNull(MpvThumbnailGenerator(root, { mpv }, maxBytes = 1).generate(video("64x64"), null))
            assertTrue(root.listFiles().orEmpty().isEmpty())
            assertNull(MpvThumbnailGenerator(root, { mpv }, timeoutMs = 1).generate(video("64x64"), null))
            assertTrue(root.listFiles().orEmpty().isEmpty())
            assertNull(MpvThumbnailGenerator(root, { mpv }).generate(video("64x64").copy(uri = File(root, "missing.mp4").absolutePath), null))
            assertTrue(root.listFiles().orEmpty().isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun capturesThumbnailFromFragmentedMp4WithoutTrailerIndex() = runBlocking {
        val mpv = runtime() ?: return@runBlocking
        val ffmpeg = System.getenv("FRAMEFLOW_TEST_FFMPEG") ?: return@runBlocking
        val root = Files.createTempDirectory("frameflow-thumbnail-fragmented-").toFile()
        try {
            val source = File(root, "fixture.mp4")
            val encoder = ProcessBuilder(
                ffmpeg, "-nostdin", "-v", "error", "-f", "lavfi", "-i",
                "testsrc2=size=320x180:rate=4:duration=4", "-an", "-c:v", "mpeg4", "-g", "4",
                "-movflags", "+frag_keyframe+empty_moov+skip_trailer", source.absolutePath,
            ).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            try {
                assertTrue(encoder.waitFor(15, TimeUnit.SECONDS))
                assertEquals(0, encoder.exitValue())
            } finally {
                if (encoder.isAlive) encoder.destroyForcibly()
            }
            val cache = File(root, "cache")
            val path = assertNotNull(MpvThumbnailGenerator(cache, { mpv })
                .generate(video("320x180").copy(uri = source.absolutePath), null))
            val image = ImageIO.read(File(path))
            assertEquals(640, image.width)
            assertEquals(360, image.height)
            assertEquals(listOf(File(path)), cache.listFiles()?.toList())
        } finally { root.deleteRecursively() }
    }

    @Test fun whiteIntroIsSkippedInFavorOfRedScene() = runBlocking {
        assertRedSceneAfterIntro("white", introSeconds = 1, totalSeconds = 5)
    }

    @Test fun longBlackIntroIsSkippedInFavorOfRedScene() = runBlocking {
        assertRedSceneAfterIntro("black", introSeconds = 32, totalSeconds = 48)
    }

    private suspend fun assertRedSceneAfterIntro(color: String, introSeconds: Int, totalSeconds: Int) {
        val mpv = runtime() ?: return
        val ffmpeg = System.getenv("FRAMEFLOW_TEST_FFMPEG") ?: return
        val root = Files.createTempDirectory("frameflow-thumbnail-$color-intro-").toFile()
        try {
            val source = File(root, "$color-intro.mkv")
            val encoder = ProcessBuilder(
                ffmpeg, "-nostdin", "-v", "error", "-f", "lavfi", "-i",
                "color=$color:s=160x90:r=4:d=$introSeconds[intro];" +
                    "color=red:s=160x90:r=4:d=${totalSeconds - introSeconds}[red];[intro][red]concat=n=2:v=1:a=0",
                "-an", "-c:v", "ffv1", source.absolutePath,
            ).redirectErrorStream(true).start()
            try {
                assertTrue(encoder.waitFor(15, TimeUnit.SECONDS))
                assertEquals(0, encoder.exitValue(), encoder.inputStream.bufferedReader().use { it.readText() })
            } finally {
                if (encoder.isAlive) encoder.destroyForcibly()
            }
            val cache = File(root, "cache").apply { mkdirs() }
            val old = File(cache, "mpv-v2-${"1".repeat(64)}.jpg")
            ImageIO.write(BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "jpg", old)
            val generator = MpvThumbnailGenerator(cache, { mpv })
            val asset = video("160x90").copy(uri = source.absolutePath, durationMs = totalSeconds * 1000L,
                metadata = jp.local.smbvideo.domain.MediaTechnicalMetadata(thumbnailPath = old.path))
            val path = assertNotNull(generator.generate(asset, null))
            assertTrue(File(path).name.startsWith("mpv-v3-"))
            assertTrue(old.isFile)
            val image = ImageIO.read(File(path))
            val center = Color(image.getRGB(image.width / 2, image.height / 2))
            assertTrue(center.red > 200 && center.green < 50 && center.blue < 50, "Expected red scene, got $center")
        } finally { root.deleteRecursively() }
    }

    @Test fun unrelatedFilesDoNotConsumeThumbnailBudget() = runBlocking {
        val mpv = runtime() ?: return@runBlocking
        val root = Files.createTempDirectory("frameflow-thumbnail-budget-").toFile()
        try {
            root.resolve("unrelated.bin").writeBytes(ByteArray(2 * 1024 * 1024))
            val generated = MpvThumbnailGenerator(root, { mpv }, maxBytes = 1024 * 1024)
                .generate(video("64x64"), null)
            assertNotNull(generated)
            assertTrue(File(generated).isFile)
        } finally { root.deleteRecursively() }
    }

    @Test fun legacyMpvThumbnailIsRegeneratedWithoutTouchingOldFile() = runBlocking {
        val mpv = runtime() ?: return@runBlocking
        val root = Files.createTempDirectory("frameflow-thumbnail-upgrade-").toFile()
        try {
            val legacy = root.resolve("mpv-${"0".repeat(64)}.jpg").apply { writeText("legacy") }
            val generator = MpvThumbnailGenerator(root, { mpv })
            val upgraded = assertNotNull(generator.generate(
                video("640x480").copy(metadata = jp.local.smbvideo.domain.MediaTechnicalMetadata(thumbnailPath = legacy.path)), null,
            ))
            assertTrue(File(upgraded).name.startsWith("mpv-v3-"))
            assertTrue(legacy.exists()) // DB publication owns safe removal.
        } finally { root.deleteRecursively() }
    }

    @Test fun failedRepairKeepsAnOldBlankImageAndPreservesExternalArtwork() = runBlocking {
        val root = Files.createTempDirectory("frameflow-thumbnail-repair-failure-").toFile()
        try {
            val cache = File(root, "cache").apply { mkdirs() }
            val name = "mpv-v2-${"0".repeat(64)}.jpg"
            val old = File(cache, name)
            ImageIO.write(BufferedImage(48, 48, BufferedImage.TYPE_INT_RGB), "jpg", old)
            val before = old.readBytes()
            val asset = video("64x64")
            val generator = MpvThumbnailGenerator(cache, { null })
            assertNull(generator.generate(asset.copy(metadata = asset.metadata.copy(thumbnailPath = old.path)), null))
            assertContentEquals(before, old.readBytes())
            val external = old.copyTo(File(root, name))
            assertEquals(external.path, generator.generate(asset.copy(metadata = asset.metadata.copy(thumbnailPath = external.path)), null))
        } finally { root.deleteRecursively() }
    }

    @Test fun distinguishesUnreadableJpegAndPngFromDecodedFrames() {
        val root = Files.createTempDirectory("thumbnail-image-read-").toFile()
        try {
            val bitmap = BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB)
            val graphics = bitmap.createGraphics()
            try {
                graphics.color = Color.GREEN
                graphics.fillRect(0, 0, bitmap.width, bitmap.height)
            } finally { graphics.dispose() }
            for (format in listOf("png", "jpg")) {
                val file = File(root, "image.$format")
                assertTrue(ImageIO.write(bitmap, format, file))
                assertEquals(false, isBlankDesktopThumbnail(file))
                file.writeBytes(file.readBytes().copyOf(12))
                assertNull(isBlankDesktopThumbnail(file))
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun damagedCurrentJpegGetsANewPathBeforeDatabasePublication() = runBlocking {
        val mpv = runtime() ?: return@runBlocking
        val root = Files.createTempDirectory("frameflow-mpv-repair-").toFile()
        try {
            val asset = video("64x64")
            val generator = MpvThumbnailGenerator(root, { mpv })
            val current = File(assertNotNull(generator.generate(asset, null)))
            val damaged = current.readBytes().copyOf(12)
            current.writeBytes(damaged)
            val stored = asset.copy(metadata = asset.metadata.copy(thumbnailPath = current.path))
            val repaired = File(assertNotNull(generator.generate(stored, null)))
            assertNotEquals(current, repaired)
            assertTrue(repaired.name.matches(Regex("mpv-v3-[0-9a-f]{64}\\.jpg")))
            assertNotNull(ImageIO.read(repaired))
            assertContentEquals(damaged, current.readBytes())
        } finally { root.deleteRecursively() }
    }

    @Test fun limitChangesApplyToSameGeneratorAndKeepExistingImages() = runBlocking {
        val mpv = runtime() ?: return@runBlocking
        val root = Files.createTempDirectory("frameflow-thumbnail-live-limit-").toFile()
        try {
            var limit = 1024L * 1024L
            val generator = MpvThumbnailGenerator(root, { mpv }, cacheLimitBytes = { limit })
            val first = assertNotNull(generator.generate(video("64x64"), null))
            limit = 1
            assertEquals(first, generator.generate(video("64x64"), null))
            assertNull(generator.generate(video("128x128"), null))
            assertTrue(File(first).isFile)
            limit = 1024L * 1024L
            assertNotNull(generator.generate(video("128x128"), null))
        } finally { root.deleteRecursively() }
    }
}
