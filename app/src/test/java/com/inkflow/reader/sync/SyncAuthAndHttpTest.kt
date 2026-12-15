package com.inkflow.reader.sync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

class SyncAuthAndHttpTest {

    @Test
    fun `executeWithTlsRetry retries transient SSLException and succeeds`() = runBlocking {
        var calls = 0
        val result = SyncHttpUtils.executeWithTlsRetry("測試同步", maxAttempts = 3) {
            calls++
            if (calls < 3) {
                throw SSLException("Connection reset by peer")
            }
            "OK"
        }
        assertEquals("OK", result)
        assertEquals(3, calls)
    }

    @Test
    fun `executeWithTlsRetry does not retry certificate verification failure`() = runBlocking {
        var calls = 0
        val caught = runCatching {
            SyncHttpUtils.executeWithTlsRetry("測試憑證", maxAttempts = 4) {
                calls++
                throw SSLPeerUnverifiedException("Hostname mismatch")
            }
        }.exceptionOrNull()

        assertEquals(1, calls)
        assertTrue(caught is IllegalStateException)
        assertTrue(caught!!.message!!.contains("憑證驗證失敗"))
    }

    @Test
    fun `isTransientNetworkOrTlsError classifies timeout and ssl reset accurately`() {
        assertTrue(SyncHttpUtils.isTransientNetworkOrTlsError(SSLException("Remote host terminated the handshake")))
        assertTrue(SyncHttpUtils.isTransientNetworkOrTlsError(SocketTimeoutException("Read timed out")))
        assertFalse(SyncHttpUtils.isTransientNetworkOrTlsError(SSLPeerUnverifiedException("Unverified peer")))
    }

    @Test
    fun `parseQueryParams decodes oauth callback parameters`() {
        val params = OAuthPkceHelper.parseQueryParams("state=abc_123&code=4%2F0AfJohXk_test&scope=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fdrive.file")
        assertEquals("abc_123", params["state"])
        assertEquals("4/0AfJohXk_test", params["code"])
    }

    @Test
    fun `resolveClient uses the built-in Google client unless the user entered one`() {
        val builtIn = OAuthClientCredentials("builtin.apps.googleusercontent.com", "GOCSPX-builtin")

        assertEquals(builtIn, GoogleDriveConfig().resolveClient(builtIn))
        assertEquals(
            OAuthClientCredentials("mine.apps.googleusercontent.com", "GOCSPX-mine"),
            GoogleDriveConfig(clientId = " mine.apps.googleusercontent.com ", clientSecret = "GOCSPX-mine").resolveClient(builtIn)
        )
        // A leftover secret without a Client ID must not be paired with the built-in client.
        assertEquals(builtIn, GoogleDriveConfig(clientSecret = "GOCSPX-stale").resolveClient(builtIn))
        // Builds made without the secrets have nothing to fall back to.
        assertEquals("", GoogleDriveConfig().resolveClient(OAuthClientCredentials("", "")).clientId)
    }
}
