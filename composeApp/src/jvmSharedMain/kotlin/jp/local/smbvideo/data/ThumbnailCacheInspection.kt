package jp.local.smbvideo.data

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.security.MessageDigest

internal val ownedThumbnailImageName = Regex("(?:(?:mpv-(?:v[23]-)?|android-(?:v2-)?|vlc-(?:v2-)?)[0-9a-f]{64}|thumb_(?:[0-9a-f]{24}|[0-9a-f]{64}|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}))\\.jpg|(?:[0-9a-f]{24}|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\\.png")

/** Called under the generator's mutex. A null decoder result means the image is unreadable. */
internal class ThumbnailCacheInspection(
    private val directory: File,
    private val readBlank: (File) -> Boolean?,
) {
    private data class Result(val length: Long, val modified: Long, val repair: Boolean)
    private val results = LinkedHashMap<String, Result>(256, 0.75f, true)

    fun needsRepair(file: File): Boolean {
        val name = file.name
        if (!ownedThumbnailImageName.matches(name)) return false
        if (!file.isFile || Files.isSymbolicLink(file.toPath()) ||
            file.canonicalFile.parentFile != directory.canonicalFile) return false
        val length = file.length()
        val modified = file.lastModified()
        results[name]?.let { if (it.length == length && it.modified == modified) return it.repair }
        val current = name.startsWith("mpv-v3-") || name.startsWith("vlc-v2-") || name.startsWith("android-v2-")
        // JPEG decoders can return a partial bitmap for interrupted writes. Our encoders
        // finish every published JPEG with an EOI marker, including valid all-black images.
        val complete = try {
            !name.endsWith(".jpg") || length >= 4 && RandomAccessFile(file, "r").use {
                it.seek(length - 2)
                it.readUnsignedShort() == 0xffd9
            }
        } catch (_: IOException) {
            // A concurrent cache clear can remove the entry between stat and open.
            return false
        }
        val repair = !complete || when (readBlank(file)) {
            null -> true
            true -> !current
            false -> false
        }
        if (results.size >= 8192) results.remove(results.keys.first())
        results[name] = Result(length, modified, repair)
        return repair
    }

    // Use a different owned path so readers can keep their old reference until DB publication.
    fun replacementTarget(target: File): File {
        var candidate = target
        val prefix = target.name.substringBeforeLast('-')
        while (needsRepair(candidate)) {
            val key = MessageDigest.getInstance("SHA-256").digest(candidate.name.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            candidate = File(directory, "$prefix-$key.jpg")
        }
        return candidate
    }
}
