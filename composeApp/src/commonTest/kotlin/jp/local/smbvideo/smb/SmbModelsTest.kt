package jp.local.smbvideo.smb

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SmbModelsTest {
    @Test
    fun buildsCanonicalShareUri() {
        val share = SmbShare("nas.example.invalid", "videos", "/Movie/2026/")
        assertEquals("smb://nas.example.invalid/videos/Movie/2026/", share.uri)
    }

    @Test
    fun rejectsHostContainingPath() {
        assertFailsWith<IllegalArgumentException> { SmbShare("server/folder", "videos") }
    }

    @Test fun acceptsShareWithLeadingBackslash() {
        assertEquals("smb://server/public/", SmbShare("server", "\\public").uri)
    }

    @Test fun rejectsDriveAndNestedPathAsShareName() {
        listOf("M:", "public/Movies", "public\\Movies", "\\").forEach { share ->
            assertFailsWith<IllegalArgumentException> { SmbShare("server", share) }
        }
    }

    @Test fun rejectsUserInfoInHost() {
        assertFailsWith<IllegalArgumentException> { SmbShare("user:password@server", "public") }
    }
}
