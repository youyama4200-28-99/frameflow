package jp.local.smbvideo.platform

import jp.local.smbvideo.smb.SmbCredentials
import kotlinx.coroutines.runBlocking
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

class WindowsCredentialVaultTest {
    @Test
    fun protectsAndRestoresCredentialsForCurrentWindowsUser() = runBlocking {
        val vault = WindowsCredentialVault()
        val sourceId = "test://${UUID.randomUUID()}"
        val expected = SmbCredentials("media-user", "not-plain-text", "HOME")
        try {
            vault.save(sourceId, expected)
            assertEquals(expected, vault.load(sourceId))
        } finally {
            vault.delete(sourceId)
        }
    }
}

