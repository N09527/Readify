package com.inkflow.reader.sync

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Taken for a missing file, an unreadable answer would make a sync start over and store its record a second time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GoogleDriveLookupTest {

    private val answers = ArrayDeque<String>()
    private val requests = mutableListOf<String>()

    /** Answers in the order given, all with HTTP 200. */
    private val stub = OkHttpClient.Builder().addInterceptor { chain ->
        requests += chain.request().method
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .header("Location", "https://www.googleapis.com/upload/session")
            .body((answers.removeFirstOrNull() ?: """{"id":"created"}""").toResponseBody()).build()
    }.build()

    /** The client the sync uses is created once and shared. */
    private val shared = SyncHttpUtils::class.java.getDeclaredField("httpClient\$delegate").run {
        isAccessible = true
        get(null)!!
    }
    private val sharedValue = shared.javaClass.getDeclaredField("_value").apply { isAccessible = true }
    private var original: Any? = null

    @Before
    fun setUp() {
        original = sharedValue.get(shared)
        sharedValue.set(shared, stub)
    }

    @After
    fun tearDown() = sharedValue.set(shared, original)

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
            assertTrue("$label：讀成 ${read.getOrNull()}", read.isFailure)
            assertEquals(label, listOf("GET", "GET", "GET"), requests)

            val written = ask(ROOT, BOOKS, body) { it.uploadBytes("sync_state.json", "{}".toByteArray(), "application/json") }
            assertTrue("$label：不知道紀錄在不在就上傳", written.isFailure)
            assertEquals(label, listOf("GET", "GET", "GET"), requests)

            assertTrue(label, ask(body) { it.ensureRootFolder() }.isFailure)
            assertEquals("$label：不得另建資料夾", listOf("GET"), requests)
        }
    }

    @Test
    fun `a record that is really missing is read as missing and can be written`() {
        val read = ask(ROOT, BOOKS, NONE) { it.downloadBytes("sync_state.json") }
        assertTrue(read.isSuccess)
        assertEquals(null, read.getOrNull())
        assertTrue(ask(ROOT, BOOKS, NONE) { it.uploadBytes("sync_state.json", "{}".toByteArray(), "application/json") }.isSuccess)
        assertEquals(listOf("GET", "GET", "GET", "POST", "PUT"), requests)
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
    }
}
