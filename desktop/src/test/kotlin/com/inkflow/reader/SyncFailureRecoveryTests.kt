package com.inkflow.reader

import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.desktop.ui.SyncStripKind
import com.inkflow.reader.desktop.ui.resolveSyncStripModel
import com.inkflow.reader.sync.CloudStorageClient
import com.inkflow.reader.sync.CloudSyncCoordinator
import com.inkflow.reader.sync.CloudSyncManager
import com.inkflow.reader.sync.RemoteFileEntry
import com.inkflow.reader.sync.WebDavClient
import com.inkflow.reader.sync.WebDavConfig
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** Whatever step of a sync fails, and however often, no sync deletes a cloud file the user did not delete. */
class SyncFailureRecoveryTests {

    enum class FailurePoint { FOLDER, STATE_DOWNLOAD, LIST, BOOK_UPLOAD, ONE_BOOK_DOWNLOAD, STATE_UPLOAD, DELETE }

    private class FailingCloud(private val fake: SyncOverwriteWindowTests.FakeCloud) : CloudStorageClient by fake {
        var failure: FailurePoint? = null
        /** File name of the book that [FailurePoint.ONE_BOOK_DOWNLOAD] fails for. */
        var brokenBook = ""
        val deletions = mutableListOf<String>()

        private suspend fun <T> unless(point: FailurePoint, applies: Boolean = true, call: suspend () -> Result<T>) =
            if (failure == point && applies) Result.failure(IOException("模擬失敗 $point")) else call()

        override suspend fun ensureRootFolder() = unless(FailurePoint.FOLDER) { fake.ensureRootFolder() }
        override suspend fun listFiles(subFolder: String): Result<List<RemoteFileEntry>> =
            unless(FailurePoint.LIST) { fake.listFiles(subFolder) }
        override suspend fun downloadBytes(remotePath: String): Result<ByteArray?> =
            unless(FailurePoint.STATE_DOWNLOAD) { fake.downloadBytes(remotePath) }
        override suspend fun uploadBytes(remotePath: String, data: ByteArray, contentType: String): Result<Unit> =
            unless(FailurePoint.STATE_UPLOAD) { fake.uploadBytes(remotePath, data, contentType) }
        override suspend fun uploadFile(remotePath: String, sourceFile: File, contentType: String): Result<Unit> =
            unless(FailurePoint.BOOK_UPLOAD) { fake.uploadFile(remotePath, sourceFile, contentType) }
        override suspend fun downloadFile(remotePath: String, destFile: File): Result<Boolean> =
            unless(FailurePoint.ONE_BOOK_DOWNLOAD, remotePath.endsWith(brokenBook)) { fake.downloadFile(remotePath, destFile) }
        override suspend fun deleteFile(remotePath: String): Result<Unit> = unless(FailurePoint.DELETE) {
            deletions += remotePath
            fake.deleteFile(remotePath)
        }
    }

    /**
     * Another device has synced A and B, left C as a file without a record, and deleted D, whose file is still there.
     * This device has only L and has never synced.
     */
    private class Setup(root: File) {
        val cloudDir = File(root, "cloud").apply { mkdirs() }
        val fake = SyncOverwriteWindowTests.FakeCloud(cloudDir)
        val cloud = FailingCloud(fake)
        private val other = SyncOverwriteWindowTests.Device(root, "device_b", fake).apply {
            listOf("A", "B", "D").forEach { import(it) }
            sync()
        }
        private val names = listOf("A", "B", "D").associateWith { "${other.book(it)!!.id}.txt" }
        private val deleted = names.getValue("D")
        val repo = AppRepository(
            File(root, "this_data").apply { mkdirs() },
            File(root, "this_cache").apply { mkdirs() },
            AppRepository.DeviceSettingsIdentity("this", "windows", "desktop", "this"),
        )

        init {
            val contentOfD = File(cloudDir, "books/$deleted").readBytes()
            other.repo.deleteBook(other.book("D")!!.id)
            other.sync()
            File(cloudDir, "books/$deleted").writeBytes(contentOfD)
            File(cloudDir, "books/C.txt").writeText("第一章 只有書檔\n".repeat(40))
            cloud.brokenBook = names.getValue("A")
            repo.saveBooks(listOf(repo.importSingleLocalFile(
                File(root, "L.txt").apply { writeText("第一章 本機的書\n".repeat(40)) }
            )))
        }

        private val kept = (listOf(names.getValue("A"), names.getValue("B"), "C.txt"))
            .associateWith { File(cloudDir, "books/$it").readBytes() }

        fun sync() = runBlocking {
            CloudSyncManager(repo) { _, _ -> cloud }
                .syncNow(SyncOverwriteWindowTests.CONFIG, onConfigUpdated = {}, onProgress = {})
        }

        fun shelf() = repo.loadBooks().map { it.sourceFileName }.toSet()

        fun failedRounds(point: FailurePoint) {
            cloud.failure = point
            repeat(2) { round ->
                val result = sync()
                assertTrue(
                    result.isFailure || result.getOrThrow().errors.isNotEmpty() || nothingLeftToFail(point),
                    "$point 第 ${round + 1} 輪：失敗沒有回報"
                )
                assertCloudBooksKept("$point 第 ${round + 1} 輪")
                assertTrue("L.txt" in shelf(), "$point：本機的書不見了")
            }
            cloud.failure = null
        }

        /** Transfers that an earlier round already finished are not tried again. */
        private fun nothingLeftToFail(point: FailurePoint) = when (point) {
            FailurePoint.BOOK_UPLOAD -> fake.bookFiles().size == kept.size + 1 && deleted !in fake.bookFiles()
            FailurePoint.ONE_BOOK_DOWNLOAD -> "A.txt" in shelf()
            FailurePoint.DELETE -> deleted !in fake.bookFiles()
            else -> false
        }

        fun assertCloudBooksKept(label: String) {
            assertEquals(emptySet<String>(), cloud.deletions.toSet() - "books/$deleted", "$label：刪了使用者沒刪的書檔")
            for ((name, bytes) in kept) {
                assertArrayEquals(bytes, File(cloudDir, "books/$name").takeIf { it.isFile }?.readBytes(), "$label：$name")
            }
        }

        fun assertRecovers() {
            repeat(2) {
                assertEquals(emptyList<String>(), sync().getOrThrow().errors)
                assertCloudBooksKept("恢復後")
            }
            assertEquals(setOf("A.txt", "B.txt", "L.txt"), shelf())
            assertEquals(kept.keys + "${repo.loadBooks().single { it.sourceFileName == "L.txt" }.id}.txt", fake.bookFiles())
            assertEquals(listOf("books/$deleted"), cloud.deletions, "只應刪除使用者刪過的書，而且只刪一次")
        }
    }

    @ParameterizedTest
    @EnumSource(FailurePoint::class)
    fun `repeated failures at one step delete nothing and the next syncs catch up`(point: FailurePoint, @TempDir root: File) {
        val setup = Setup(root)
        setup.failedRounds(point)
        setup.assertRecovers()
    }

    @Test
    fun `failures at every step in turn delete nothing and the next syncs catch up`(@TempDir root: File) {
        val setup = Setup(root)
        FailurePoint.entries.forEach { setup.failedRounds(it) }
        setup.assertRecovers()
    }

    @Test
    fun `one failed download does not hold back the other books`(@TempDir root: File) {
        val setup = Setup(root)
        setup.cloud.failure = FailurePoint.ONE_BOOK_DOWNLOAD
        val report = setup.sync().getOrThrow()
        assertEquals(1, report.errors.size)
        assertEquals(setOf("B.txt", "L.txt"), setup.shelf())
        setup.cloud.failure = null
        setup.assertRecovers()
    }

    @Test
    fun `errors of the last sync are visible on the strip after the app is reopened`(@TempDir root: File) {
        val setup = Setup(root)
        fun reopened() = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(),
            config = setup.repo.loadCloudSyncConfig().copy(webDav = SyncOverwriteWindowTests.CONFIG.webDav),
            storageNotices = emptyMap(),
        )
        setup.cloud.failure = FailurePoint.ONE_BOOK_DOWNLOAD
        setup.sync()
        assertEquals(SyncStripKind.ERROR, reopened().kind)
        assertTrue(reopened().primaryText.startsWith("上次同步有 1 項異常 · "), reopened().primaryText)

        setup.cloud.failure = null
        setup.sync()
        assertEquals(SyncStripKind.SYNCED, reopened().kind)
        assertTrue(reopened().primaryText.startsWith("已同步 · "), reopened().primaryText)
    }

    /** The real WebDAV client against a server whose book list is [bookList]. */
    private fun withServer(bookList: String, root: File, check: (CloudSyncManager, List<String>) -> Unit) {
        val requests = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.requestBody.readBytes()
            val path = exchange.requestURI.path
            requests += "${exchange.requestMethod} $path"
            val (code, body) = when (exchange.requestMethod) {
                "MKCOL" -> 405 to ""
                "PROPFIND" -> 207 to if (path.endsWith("/books/")) bookList else EMPTY_LIST
                "GET" -> 404 to ""
                else -> 201 to ""
            }
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(code, if (bytes.isEmpty()) -1L else bytes.size.toLong())
            if (bytes.isNotEmpty()) exchange.responseBody.write(bytes)
            exchange.close()
        }
        server.start()
        try {
            val repo = AppRepository(
                File(root, "data").apply { mkdirs() }, File(root, "cache").apply { mkdirs() },
                AppRepository.DeviceSettingsIdentity("this", "windows", "desktop", "this"),
            )
            val client = WebDavClient(WebDavConfig(serverUrl = "http://127.0.0.1:${server.address.port}"))
            check(CloudSyncManager(repo) { _, _ -> client }, requests)
        } finally {
            server.stop(0)
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["<html><body>Sign in</body></html>", "", "<d:multistatus xmlns:d=\"DAV:\"><d:response>"])
    fun `a book list the server answers unreadably is reported`(answer: String, @TempDir root: File) =
        withServer(answer, root) { manager, requests ->
            val config = SyncOverwriteWindowTests.CONFIG
            val report = runBlocking { manager.syncNow(config, onConfigUpdated = {}, onProgress = {}) }.getOrThrow()
            assertEquals(1, report.errors.size, "清單讀不懂卻沒有回報")
            assertTrue("清單" in report.errors.single(), report.errors.single())
            assertTrue(runBlocking { manager.listCloudFiles(config) {} }.isFailure, "雲端清單不得顯示成空的")
            assertTrue(runBlocking { manager.listCloudOnlyBooks(config) {} }.isFailure, "雲端書庫不得顯示成空的")
            assertEquals(emptyList<String>(), requests.filter { it.startsWith("DELETE") })
        }

    @Test
    fun `a book list that is really empty is not an error`(@TempDir root: File) =
        withServer(EMPTY_LIST, root) { manager, _ ->
            val config = SyncOverwriteWindowTests.CONFIG
            val report = runBlocking { manager.syncNow(config, onConfigUpdated = {}, onProgress = {}) }.getOrThrow()
            assertEquals(emptyList<String>(), report.errors)
            assertEquals(emptyList<RemoteFileEntry>(), runBlocking { manager.listCloudFiles(config) {} }.getOrThrow())
        }

    private companion object {
        const val EMPTY_LIST = "<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\"></d:multistatus>"
    }
}
