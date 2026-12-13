package jp.local.smbvideo.platform

import android.app.Application
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import jp.local.smbvideo.data.AppServices
import jp.local.smbvideo.data.CredentialVault
import jp.local.smbvideo.data.JdbcLibraryStore
import jp.local.smbvideo.smb.SmbCredentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SmbVideoApplication : Application() {
    internal val library by lazy { JdbcLibraryStore(getDatabasePath("frameflow.db").absolutePath, cacheDir) }
}

fun createAndroidAppServices(context: Context): AppServices {
    val library = (context.applicationContext as SmbVideoApplication).library
    val vault = AndroidCredentialVault(context)
    val inspector = AndroidMediaInspector(context)
    return AppServices(library, vault, inspector, jp.local.smbvideo.data.DifferentialScanner(library, vault),
        playerOwnsProgress = true, thumbnails = AndroidThumbnailGenerator(context.cacheDir, library, inspector::captureThumbnail),
        highlightAnalyzer = inspector)
}

private class AndroidCredentialVault(context: Context) : CredentialVault {
    private val preferences = context.getSharedPreferences("secure_smb_credentials", Context.MODE_PRIVATE)

    override suspend fun save(sourceId: String, credentials: SmbCredentials) = withContext(Dispatchers.IO) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        cipher.updateAAD(sourceId.toByteArray(Charsets.UTF_8))
        val plaintext = listOf(credentials.username, credentials.password, credentials.domain)
            .joinToString("\u0000")
            .toByteArray(Charsets.UTF_8)
        val ciphertext = cipher.doFinal(plaintext)
        val combined = ByteArrayOutputStream().apply {
            write(cipher.iv.size)
            write(cipher.iv)
            write(ciphertext)
        }.toByteArray()
        preferences.edit { putString(key(sourceId), Base64.encodeToString(combined, Base64.NO_WRAP)) }
    }

    override suspend fun load(sourceId: String): SmbCredentials? = withContext(Dispatchers.IO) {
        val encoded = preferences.getString(key(sourceId), null) ?: return@withContext null
        runCatching {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            val ivLength = combined[0].toInt()
            val iv = combined.copyOfRange(1, 1 + ivLength)
            val ciphertext = combined.copyOfRange(1 + ivLength, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            cipher.updateAAD(sourceId.toByteArray(Charsets.UTF_8))
            val fields = String(cipher.doFinal(ciphertext), Charsets.UTF_8).split('\u0000')
            SmbCredentials(fields[0], fields[1], fields.getOrElse(2) { "" })
        }.getOrNull()
    }

    override suspend fun delete(sourceId: String) = withContext(Dispatchers.IO) {
        preferences.edit { remove(key(sourceId)) }
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private fun key(sourceId: String): String = "source_" + java.security.MessageDigest
        .getInstance("SHA-256")
        .digest(sourceId.toByteArray(Charsets.UTF_8))
        .take(16)
        .joinToString("") { "%02x".format(it) }

    private companion object {
        const val KEY_ALIAS = "frameflow_smb_credentials_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
