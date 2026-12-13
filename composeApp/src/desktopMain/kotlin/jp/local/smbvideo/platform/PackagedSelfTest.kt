package jp.local.smbvideo.platform

import com.sun.jna.platform.win32.Crypt32Util
import jp.local.smbvideo.data.JdbcLibraryStore
import jp.local.smbvideo.domain.PlaybackProgress
import jp.local.smbvideo.domain.VideoAsset
import jp.local.smbvideo.smb.JcifsContextFactory
import jp.local.smbvideo.smb.SmbCredentials
import kotlinx.coroutines.runBlocking
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import java.nio.charset.Charset
import java.nio.file.Files

/** Runs in the distributed JVM, without touching the user's library, credentials or NAS. */
internal fun runPackagedSelfTest() = runBlocking {
    val directory = Files.createTempDirectory("frameflow-package-check-")
    try {
        val store = JdbcLibraryStore(directory.resolve("test.db").toString())
        val video = VideoAsset("package-check", "Package check", "demo://package-check", "test", sourceId = "self-test")
        store.reconcile(video.sourceId, listOf(video))
        store.saveProgress(PlaybackProgress(video.id, 100, 1000, false, 1))
        check(store.loadProgress(video.id)?.positionMs == 100L)
        check(JdbcLibraryStore(directory.resolve("test.db").toString()).loadVideos().single().id == video.id)
        println("SELF_TEST SQLite OK")

        val plain = "frameflow-package-test".toByteArray()
        val protected = Crypt32Util.cryptProtectData(plain)
        val decoded = Crypt32Util.cryptUnprotectData(protected)
        check(plain.contentEquals(decoded))
        plain.fill(0)
        decoded.fill(0)
        println("SELF_TEST DPAPI OK")

        JcifsContextFactory.create(SmbCredentials("", "")).close()
        check(Charset.isSupported("MS932"))
        println("SELF_TEST SMB_CLASSES_AND_CHARSETS OK")

        val bundledMpv = jp.local.smbvideo.playback.MpvRuntime.bundledExecutable()
        if (bundledMpv != null) {
            check(jp.local.smbvideo.playback.MpvRuntime.validate(bundledMpv)) { "Bundled mpv version check failed" }
            val process = ProcessBuilder(bundledMpv.absolutePath, "--no-config", "--load-scripts=no",
                "--vo=null", "--ao=null", "--frames=3", "av://lavfi:testsrc2=size=64x64:rate=10")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            try {
                check(process.waitFor(15, java.util.concurrent.TimeUnit.SECONDS) && process.exitValue() == 0) {
                    "Bundled mpv decode check failed"
                }
            } finally { if (process.isAlive) process.destroyForcibly() }
            println("SELF_TEST BUNDLED_MPV_DECODE OK (VLC not used)")
            val generator = jp.local.smbvideo.playback.MpvThumbnailGenerator(directory.resolve("thumbnails").toFile(), { bundledMpv })
            val fixture = video.copy(uri = "av://lavfi:testsrc2=size=240x640:rate=1")
            val thumbnail = requireNotNull(generator.generate(fixture, null)) { "Thumbnail generation failed" }
            val bitmap = javax.imageio.ImageIO.read(java.io.File(thumbnail))
            check(bitmap.width == 240 && bitmap.height == 640)
            check(java.io.File(thumbnail).delete())
            check(generator.generate(fixture, null) == thumbnail)
            println("SELF_TEST BUNDLED_MPV_THUMBNAIL_AND_REGENERATION OK")
        } else {
        check(NativeDiscovery().discover()) { "VLC 3.x is not installed" }
        val factory = MediaPlayerFactory("--intf=dummy", "--no-video-title-show")
        try {
            val version = factory.application().version()
            check(version.startsWith("3.")) { "VLC 3.x is required" }
            println("SELF_TEST VLC $version OK")
        } finally { factory.release() }
        }
        println("SELF_TEST PASSED")
    } finally {
        // Only this test's freshly allocated temporary directory is removed.
        directory.toFile().deleteRecursively()
    }
}
