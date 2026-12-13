package jp.local.smbvideo.smb

import jcifs.smb.NtStatus
import jcifs.smb.SmbException
import kotlin.test.*
import java.net.SocketTimeoutException

class SmbErrorsTest {
    @Test fun missingShareIsNotNetworkFailure() {
        val cause = SmbException(NtStatus.NT_STATUS_BAD_NETWORK_NAME, false)
        assertEquals(SmbErrorCode.NOT_FOUND, Exception("connection failed", Exception("wrapped", cause)).toSmbAccessException().code)
    }
    @Test fun nestedAuthenticationStatusWins() {
        assertEquals(SmbErrorCode.AUTHENTICATION,
            Exception("connection failed", SmbException(NtStatus.NT_STATUS_LOGON_FAILURE, false)).toSmbAccessException().code)
    }
    @Test fun nestedTimeoutIsRecognized() {
        assertEquals(SmbErrorCode.TIMEOUT, Exception("connection", Exception(SocketTimeoutException())).toSmbAccessException().code)
    }
    @Test fun rawSecretsAreNotExposed() {
        val error = Exception("smb://private-user:private-password@host/secret").toSmbAccessException()
        assertFalse(error.message.orEmpty().contains("private"))
        assertFalse(error.message.orEmpty().contains("secret"))
    }
}
