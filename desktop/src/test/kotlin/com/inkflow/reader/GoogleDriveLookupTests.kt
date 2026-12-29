package com.inkflow.reader

import com.inkflow.reader.sync.GoogleDriveClient
import com.inkflow.reader.sync.GoogleDriveConfig
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler

/** Taken for a missing file, an unreadable answer would make a sync start over and store its record a second time. */
class GoogleDriveLookupTests {

    private fun <T> ask(vararg given: String, call: suspend (GoogleDriveClient) -> Result<T>): Result<T> {
        requests.clear()
        answers.clear()
        answers += given
        return runBlocking { call(GoogleDriveClient(GoogleDriveConfig(accessToken = "token")) {}) }
    }

    @Test
    fun `an unreadable answer about the record is not taken for a missing record`() {
        for ((label, body) in UNREADABLE) {
            val read = ask(ROOT, BOOKS, body) { it.downloadBytes("sync_state.json") }
            assertTrue(read.isFailure, "$label：讀成 ${read.getOrNull()}")
            assertEquals(listOf("GET", "GET", "GET"), requests, label)

            val written = ask(ROOT, BOOKS, body) { it.uploadBytes("sync_state.json", "{}".toByteArray(), "application/json") }
            assertTrue(written.isFailure, "$label：不知道紀錄在不在就上傳")
            assertEquals(listOf("GET", "GET", "GET"), requests, label)

            assertTrue(ask(body) { it.ensureRootFolder() }.isFailure, label)
            assertEquals(listOf("GET"), requests, "$label：不得另建資料夾")
        }
    }

    @Test
    fun `a record that is really missing is read as missing and can be written`() {
        val read = ask(ROOT, BOOKS, NONE) { it.downloadBytes("sync_state.json") }
        assertTrue(read.isSuccess)
        assertNull(read.getOrNull())
        assertTrue(ask(ROOT, BOOKS, NONE) { it.uploadBytes("sync_state.json", "{}".toByteArray(), "application/json") }.isSuccess)
        assertEquals(5, requests.size)
        assertEquals(listOf("GET", "GET", "GET"), requests.take(3))
    }

    private class Answer(url: URL) : HttpURLConnection(url) {
        private val body by lazy {
            requests += requestMethod
            (answers.removeFirstOrNull() ?: """{"id":"created"}""").toByteArray()
        }

        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getResponseCode(): Int = 200.also { body }
        override fun getInputStream(): InputStream = ByteArrayInputStream(body)
        override fun getHeaderField(name: String?): String? =
            if (name == "Location") "https://www.googleapis.com/upload/session" else null
    }

    private companion object {
        const val ROOT = """{"files":[{"id":"root"}]}"""
        const val BOOKS = """{"files":[{"id":"books"}]}"""
        const val NONE = """{"files":[]}"""
        val UNREADABLE = mapOf(
            "empty" to "",
            "sign-in page" to "<html><body>Sign in</body></html>",
            "no list" to "{}",
            "cut off" to """{"files":[{"id":"1","name":"A.txt"}""",
        )

        val answers = ArrayDeque<String>()
        val requests = mutableListOf<String>()

        init {
            // Can be set once per process. No test connects to a real https address.
            URL.setURLStreamHandlerFactory { protocol ->
                if (protocol != "https") null else object : URLStreamHandler() {
                    override fun getDefaultPort() = 443
                    override fun openConnection(url: URL): URLConnection =
                        if (url.host == "www.googleapis.com") Answer(url) else throw IOException("tests are offline: $url")
                }
            }
        }
    }
}
