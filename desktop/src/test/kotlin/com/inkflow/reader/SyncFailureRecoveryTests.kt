package com.inkflow.reader

import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.desktop.ui.SyncStripKind
import com.inkflow.reader.desktop.ui.resolveSyncStripModel
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.sync.CloudStorageClient
import com.inkflow.reader.sync.CloudSyncCoordinator
import com.inkflow.reader.sync.CloudSyncManager
import com.inkflow.reader.sync.RemoteFileEntry
import com.inkflow.reader.sync.WebDavClient
import com.inkflow.reader.sync.WebDavConfig
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.AfterEach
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
        /** Every call that was answered. */
        val calls = mutableListOf<FailurePoint>()
        /** Called before and after every call that is answered. */
        var onCall: (point: FailurePoint, isDone: Boolean) -> Unit = { _, _ -> }
        /** Changes the answer to the question for the book files. */
        var listing: (List<RemoteFileEntry>) -> List<RemoteFileEntry> = { it }

        private suspend fun <T> unless(point: FailurePoint, applies: Boolean = true, call: suspend () -> Result<T>): Result<T> {
            if (failure == point && applies) return Result.failure(IOException("模擬失敗 $point"))
            onCall(point, false)
            calls += point
            return call().also { onCall(point, true) }
        }

        override suspend fun ensureRootFolder() = unless(FailurePoint.FOLDER) { fake.ensureRootFolder() }
        override suspend fun listFiles(subFolder: String): Result<List<RemoteFileEntry>> =
            unless(FailurePoint.LIST) { fake.listFiles(subFolder).mapCatching(listing) }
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

    /** Everything on this device and in the cloud. */
    private class Snapshot(val device: Map<String, ByteArray>, val inCloud: Map<String, ByteArray>)

    private class Moment(val point: FailurePoint, val isDone: Boolean, val disk: Snapshot)

    /**
     * Another device has synced A and B, left C as a file without a record, and deleted D, whose file is still there.
     * This device has only L and has never synced.
     */
    private class Setup(root: File) {
        private val dataDir = File(root, "this_data").apply { mkdirs() }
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
            dataDir,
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

        var config = SyncOverwriteWindowTests.CONFIG

        fun sync(repo: AppRepository = this.repo) = runBlocking {
            CloudSyncManager(repo) { _, _ -> cloud }.syncNow(config, onConfigUpdated = {}, onProgress = {})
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

        fun assertRecovers(label: String = "恢復後", deletions: Int? = 1) {
            repeat(2) {
                assertEquals(emptyList<String>(), sync().getOrThrow().errors, label)
                assertCloudBooksKept(label)
            }
            assertEquals(setOf("A.txt", "B.txt", "L.txt"), shelf(), label)
            assertEquals(kept.keys + "$localId.txt", fake.bookFiles(), label)
            val books = fake.state().getJSONArray("books")
            assertEquals(
                setOf("A.txt", "B.txt", "L.txt"),
                (0 until books.length()).map { books.getJSONObject(it).getString("sourceFileName") }.toSet(),
                "$label：雲端紀錄"
            )
            if (deletions != null) {
                assertEquals(List(deletions) { "books/$deleted" }, cloud.deletions, "$label：只應刪除使用者刪過的書，而且只刪一次")
            }
        }

        private val localId = repo.loadBooks().single().id
        private val localBytes = File(repo.loadBooks().single().localPath).readBytes()

        fun assertNothingLost(label: String) {
            assertCloudBooksKept(label)
            assertTrue("L.txt" in shelf(), "$label：L 不在書架上")
            assertArrayEquals(localBytes, File(repo.loadBooks().single { it.id == localId }.localPath).readBytes(), "$label：本機的 L")
        }

        /** The strip as it is after the app is reopened. */
        fun reopenedStrip() = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(),
            config = repo.loadCloudSyncConfig().copy(webDav = SyncOverwriteWindowTests.CONFIG.webDav),
            storageNotices = emptyMap(),
        )

        fun localFile(name: String) = File(dataDir, name)

        /** The shared instance keeps the first folder it sees. This one uses the folder of this device. */
        fun openOnlineLibrary(): OnlineLibraryRepository {
            forgetOnlineLibrary()
            return OnlineLibraryRepository.getInstance(dataDir)
        }

        /** As [openOnlineLibrary], for the extensions. */
        fun openExtensions(): ExtensionManager {
            forgetExtensions()
            return ExtensionManager.getInstance(dataDir)
        }

        /** This device as it is outside tests, where it has to remember its own id. */
        fun repoWithoutIdentity() = AppRepository(dataDir, repo.getCacheDir())

        /** Adds what another device has synced to the cloud record. */
        fun changeCloudRecord(change: (JSONObject) -> Unit) =
            File(cloudDir, "sync_state.json").writeText(fake.state().also(change).toString())

        /** Makes writing [file] fail before it is replaced, which is what a full disk does. */
        fun block(file: String) = localFile("$file.tmp/occupied").mkdirs()
        fun unblock(file: String) = localFile("$file.tmp").deleteRecursively()

        private fun contentOf(dir: File) =
            dir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).invariantSeparatorsPath to it.readBytes() }

        fun snapshot() = Snapshot(contentOf(dataDir), contentOf(cloudDir))

        /** Puts back what was on disk. This is what reopening a killed app finds. */
        fun restore(snapshot: Snapshot) {
            for ((dir, files) in listOf(dataDir to snapshot.device, cloudDir to snapshot.inCloud)) {
                dir.walkBottomUp().filter { it.isFile }.forEach { it.delete() }
                for ((path, bytes) in files) File(dir, path).apply { parentFile.mkdirs() }.writeBytes(bytes)
            }
            cloud.deletions.clear()
            cloud.calls.clear()
        }

        /** What is on disk before and after every call to the cloud during one whole sync. */
        fun momentsOfASync(): List<Moment> {
            val moments = mutableListOf<Moment>()
            cloud.onCall = { point, isDone -> moments += Moment(point, isDone, snapshot()) }
            assertEquals(emptyList<String>(), sync().getOrThrow().errors)
            cloud.onCall = { _, _ -> }
            return moments
        }
    }

    @AfterEach
    fun forgetTheSingletonsOfThisTest() {
        forgetOnlineLibrary()
        forgetExtensions()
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

    /** A deletion the other device has recorded while its own record of the book is still in the state. */
    @Test
    fun `an unreadable list deletes only books deleted elsewhere`(@TempDir root: File) {
        val setup = Setup(root)
        val state = setup.fake.state()
        val books = state.getJSONArray("books")
        val b = (0 until books.length()).map { books.getJSONObject(it) }.single { it.getString("sourceFileName") == "B.txt" }
        val fileOfB = b.getString("remoteFileName")
        val deletion = JSONObject().put("id", b.getString("id")).put("remoteFileName", fileOfB)
            .put("deletedAtMs", b.getLong("addedTime") + 1000)
        state.put("deletedBooks", JSONArray().put(deletion))
        File(setup.cloudDir, "sync_state.json").writeText(state.toString())
        val before = setup.fake.bookFiles()

        setup.cloud.failure = FailurePoint.LIST
        repeat(2) { setup.sync().getOrThrow() }
        setup.cloud.failure = null
        setup.sync().getOrThrow()
        assertEquals(setOf("books/$fileOfB"), setup.cloud.deletions.toSet())
        assertEquals(before - fileOfB, before intersect setup.fake.bookFiles())
        assertEquals(setOf("A.txt", "L.txt"), setup.shelf())
    }

    @Test
    fun `errors of the last sync are visible on the strip after the app is reopened`(@TempDir root: File) {
        val setup = Setup(root)
        fun reopened() = setup.reopenedStrip()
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

    // ---------------- The app is killed ----------------

    @Test
    fun `an app killed at any call to the cloud loses nothing and catches up when reopened`(@TempDir root: File) {
        val setup = Setup(root)
        val moments = setup.momentsOfASync()
        assertEquals(FailurePoint.entries.toSet(), moments.map { it.point }.toSet())
        moments.forEachIndexed { i, moment ->
            val label = "$i ${moment.point} 完成=${moment.isDone}"
            setup.restore(moment.disk)
            setup.assertNothingLost(label)
            setup.assertRecovers(label, deletions = if (moment.point == FailurePoint.DELETE && moment.isDone) 0 else 1)
        }
    }

    @Test
    fun `an app killed while it saves the result loses nothing and catches up when reopened`(@TempDir root: File) {
        val setup = Setup(root)
        val moments = setup.momentsOfASync()
        val saved = moments.first { it.point == FailurePoint.STATE_UPLOAD }.disk
        val unsaved = moments.last { it.point == FailurePoint.ONE_BOOK_DOWNLOAD }.disk
        // In the order they are saved. Online works are kept outside the test's folder.
        val files = listOf("sync_meta.json", "bookshelf.json", "bookmarks.json")
        for (file in files) assertTrue(file in saved.device, file)
        for (done in 0..files.size) {
            // The file being written is replaced as a whole, so only its temporary copy can be cut off.
            val cutOff = files.getOrNull(done)?.let { file ->
                val bytes = saved.device.getValue(file)
                mapOf("$file.tmp" to bytes.copyOf(bytes.size / 2))
            }.orEmpty()
            val device = unsaved.device + files.take(done).associateWith { saved.device.getValue(it) } + cutOff
            setup.restore(Snapshot(device, unsaved.inCloud))
            setup.assertNothingLost("存好 $done 個檔案")
            setup.assertRecovers("存好 $done 個檔案")
        }
    }

    // ---------------- The list of book files is damaged ----------------

    /** [entries] as a WebDAV server answers them. */
    private fun webDavAnswer(entries: List<RemoteFileEntry>) = entries.joinToString(
        "", "<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\">", "</d:multistatus>"
    ) { "<d:response><d:href>/dav/Readify/books/${it.name}</d:href></d:response>" }

    private fun readWebDav(answer: String) = WebDavClient.parseListing(answer, "https://dav.example.com/dav/Readify/books/")

    @Test
    fun `a damaged list is reported and deletes nothing`(@TempDir root: File) {
        val setup = Setup(root)
        val damages = mapOf<String, (String) -> String>(
            "在兩個檔案之間截斷" to { it.substring(0, it.lastIndexOf("<d:response>")) },
            "在一個檔案中間截斷" to { it.substring(0, it.lastIndexOf("</d:href>") - 3) },
            "只剩開頭" to { it.substringBefore("<d:response>") },
            "一筆沒有路徑" to { it.replaceFirst(Regex("<d:href>.*?</d:href>"), "") },
        )
        val start = setup.snapshot()
        for ((label, damage) in damages) {
            setup.restore(start)
            setup.cloud.listing = { readWebDav(damage(webDavAnswer(it))) }
            repeat(2) {
                val errors = setup.sync().getOrThrow().errors
                assertEquals(1, errors.size, label)
                assertTrue("清單" in errors.single(), errors.single())
                setup.assertNothingLost(label)
                assertEquals(emptyList<String>(), setup.cloud.deletions, "$label：讀不到清單時不得刪檔")
            }
            setup.cloud.listing = { readWebDav(webDavAnswer(it)) }
            setup.assertRecovers("$label，恢復後")
        }
    }

    /** For example only the first page. Nothing tells the sync that files are missing from the list. */
    @Test
    fun `a readable list that lacks files deletes nothing`(@TempDir root: File) {
        val setup = Setup(root)
        val start = setup.snapshot()
        val all = setup.fake.bookFiles()
        for (missing in listOf(setOf(setup.cloud.brokenBook), setOf("C.txt"), all)) {
            setup.restore(start)
            setup.cloud.listing = { files -> files.filterNot { it.name in missing } }
            repeat(2) {
                assertEquals(emptyList<String>(), setup.sync().getOrThrow().errors, "$missing")
                setup.assertNothingLost("清單少了 $missing")
            }
            setup.cloud.listing = { it }
            setup.assertRecovers("清單少了 $missing，恢復後")
        }
    }

    // ---------------- The disk is full ----------------

    @Test
    fun `a full disk leaves the local files whole, stops before the cloud record and deletes nothing`(@TempDir root: File) {
        val setup = Setup(root)
        val beforeSync = setup.snapshot()
        setup.sync().getOrThrow()
        // This device is up to date; the cloud is as if it had never synced.
        val start = Snapshot(setup.snapshot().device, beforeSync.inCloud)
        val stateFiles = listOf("sync_meta.json", "bookshelf.json", "bookmarks.json")
        for (full in stateFiles.map(::listOf) + listOf(stateFiles + "cloud_sync_config.json")) {
            setup.restore(start)
            full.forEach(setup::block)
            repeat(2) {
                assertTrue(setup.sync().isFailure, "$full：寫入失敗沒有回報")
                setup.assertNothingLost("$full")
                assertEquals(emptyList<String>(), setup.cloud.deletions, "$full")
                assertArrayEquals(start.inCloud.getValue("sync_state.json"), setup.fake.stateBytes(), "$full：雲端紀錄")
                for (file in full) {
                    assertArrayEquals(start.device[file], setup.localFile(file).takeIf { it.isFile }?.readBytes(), file)
                }
            }
            full.forEach(setup::unblock)
            setup.assertRecovers("$full 恢復後")
        }
    }

    @Test
    fun `a disk that is full before the first sync is done deletes nothing`(@TempDir root: File) {
        val setup = Setup(root)
        setup.cloud.failure = FailurePoint.ONE_BOOK_DOWNLOAD
        setup.block("bookshelf.json")
        repeat(2) {
            assertTrue(setup.sync().isFailure)
            setup.assertNothingLost("磁碟滿")
            assertEquals(setOf("L.txt"), setup.shelf())
        }
        setup.unblock("bookshelf.json")
        setup.cloud.failure = null
        setup.assertRecovers()
    }

    private fun assertStoppedByFailedSave(setup: Setup, label: String, errorCount: Int) {
        val record = setup.fake.stateBytes()
        val result = setup.sync()
        assertTrue(result.isFailure, "$label：寫入失敗沒有回報")
        val message = result.exceptionOrNull()?.message.orEmpty()
        assertTrue("無法寫入" in message, "$label：$message")
        setup.assertNothingLost(label)
        assertEquals(emptyList<String>(), setup.cloud.deletions, label)
        assertArrayEquals(record, setup.fake.stateBytes(), "$label：雲端紀錄")
        assertEquals(errorCount, setup.repo.loadCloudSyncConfig().lastSyncErrorCount, "$label：異常數")
        val strip = setup.reopenedStrip()
        assertEquals(SyncStripKind.ERROR, strip.kind, label)
        assertTrue(strip.primaryText.startsWith("上次同步有 $errorCount 項異常 · "), strip.primaryText)
    }

    @Test
    fun `online works that cannot be written stop the sync and count as an error`(@TempDir root: File) {
        val setup = Setup(root)
        setup.repo.saveCloudSyncConfig(SyncOverwriteWindowTests.CONFIG)
        setup.openOnlineLibrary()
        setup.block("online_library.json")
        repeat(2) { assertStoppedByFailedSave(setup, "第 ${it + 1} 輪", errorCount = 1) }
        setup.unblock("online_library.json")
        setup.assertRecovers()
        assertEquals(0, setup.repo.loadCloudSyncConfig().lastSyncErrorCount)
        assertEquals(SyncStripKind.SYNCED, setup.reopenedStrip().kind)
    }

    @Test
    fun `online works that cannot be written are counted on top of the other errors of that sync`(@TempDir root: File) {
        val setup = Setup(root)
        setup.repo.saveCloudSyncConfig(SyncOverwriteWindowTests.CONFIG)
        setup.openOnlineLibrary()
        setup.cloud.failure = FailurePoint.ONE_BOOK_DOWNLOAD
        setup.block("online_library.json")
        assertStoppedByFailedSave(setup, "另有一本下載失敗", errorCount = 2)
        setup.unblock("online_library.json")
        setup.cloud.failure = null
        setup.assertRecovers()
    }

    @Test
    fun `an online work stays on the shelf when the works cannot be written and reaches the cloud later`(@TempDir root: File) {
        val setup = Setup(root)
        setup.repo.saveCloudSyncConfig(SyncOverwriteWindowTests.CONFIG)
        val work = OnlineWorkRecord(sourceId = "1", sourceName = "來源", workUrl = "/w", title = "線上作品", inShelf = true)
        setup.openOnlineLibrary().upsertWork(work, setup.repo)
        setup.block("online_library.json")
        repeat(2) {
            assertStoppedByFailedSave(setup, "第 ${it + 1} 輪", errorCount = 1)
            assertTrue(setup.repo.loadBooks().any { it.id == work.bookId }, "線上作品不在書架上")
        }
        setup.unblock("online_library.json")
        setup.openOnlineLibrary()
        assertEquals(emptyList<String>(), setup.sync().getOrThrow().errors)
        assertTrue(setup.repo.loadBooks().any { it.id == work.bookId })
        assertEquals(1, setup.fake.state().getJSONArray("onlineWorks").length())
        setup.assertNothingLost("恢復後")
    }

    @Test
    fun `restoring a backup reports online works that cannot be written`(@TempDir root: File) {
        val setup = Setup(root)
        setup.openOnlineLibrary()
        val backup = File(root, "backup.json").apply { writeText("""{"books":[],"bookmarks":[]}""") }
        fun restore() = runBlocking { CloudSyncManager(setup.repo).importLocalBackupFile(backup) {} }
        setup.block("online_library.json")
        assertTrue(restore().isFailure, "寫入失敗沒有回報")
        assertTrue("L.txt" in setup.shelf())
        setup.unblock("online_library.json")
        restore().getOrThrow()
    }

    @ParameterizedTest
    @ValueSource(strings = ["sync_meta.json", "bookshelf.json", "bookmarks.json"])
    fun `a state file that cannot be written stops the sync and counts as an error`(file: String, @TempDir root: File) {
        val setup = Setup(root)
        setup.repo.saveCloudSyncConfig(SyncOverwriteWindowTests.CONFIG)
        setup.openOnlineLibrary()
        setup.block(file)
        repeat(2) { assertStoppedByFailedSave(setup, "$file 第 ${it + 1} 輪", errorCount = 1) }
        setup.unblock(file)
        assertCountIsGone(setup)
    }

    @ParameterizedTest
    @ValueSource(strings = ["sync_meta.json", "bookshelf.json", "bookmarks.json"])
    fun `a state file that cannot be written is counted on top of the other errors of that sync`(file: String, @TempDir root: File) {
        val setup = Setup(root)
        setup.repo.saveCloudSyncConfig(SyncOverwriteWindowTests.CONFIG)
        setup.openOnlineLibrary()
        setup.cloud.failure = FailurePoint.ONE_BOOK_DOWNLOAD
        setup.block(file)
        assertStoppedByFailedSave(setup, "$file，另有一本下載失敗", errorCount = 2)
        setup.unblock(file)
        setup.cloud.failure = null
        assertCountIsGone(setup)
    }

    @Test
    fun `reader settings from the cloud that cannot be written stop the sync and arrive later`(@TempDir root: File) {
        val setup = Setup(root)
        setup.repo.saveCloudSyncConfig(SyncOverwriteWindowTests.CONFIG)
        setup.openOnlineLibrary()
        setup.changeCloudRecord { state ->
            val profile = JSONObject().put("deviceId", "this").put("updatedAtMs", System.currentTimeMillis())
                .put("settings", JSONObject().put("fontSizeSp", 31.0))
            state.put("deviceSettingsProfiles", JSONObject().put("this", profile))
        }
        setup.block("reader_settings.json")
        repeat(2) { assertStoppedByFailedSave(setup, "第 ${it + 1} 輪", errorCount = 1) }
        assertNotEquals(31f, setup.repo.loadSettings().fontSizeSp)
        setup.unblock("reader_settings.json")
        assertCountIsGone(setup)
        assertEquals(31f, setup.repo.loadSettings().fontSizeSp)
    }

    /** The sync works without these files, so the books are still synced. */
    @ParameterizedTest
    @ValueSource(strings = ["device_settings_profiles.json", "device_identity.json"])
    fun `a device settings file that cannot be written is an error of a finished sync`(file: String, @TempDir root: File) {
        val setup = Setup(root)
        setup.repo.saveCloudSyncConfig(SyncOverwriteWindowTests.CONFIG)
        setup.openOnlineLibrary()
        val repo = setup.repoWithoutIdentity()
        setup.block(file)
        repeat(2) {
            val errors = setup.sync(repo).getOrThrow().errors
            assertEquals(1, errors.size, "$errors")
            assertTrue("無法寫入" in errors.single(), errors.single())
            assertEquals(1, setup.repo.loadCloudSyncConfig().lastSyncErrorCount)
            assertEquals(SyncStripKind.ERROR, setup.reopenedStrip().kind)
            assertEquals(setOf("A.txt", "B.txt", "L.txt"), setup.shelf())
            setup.assertNothingLost(file)
        }
        setup.unblock(file)
        assertEquals(emptyList<String>(), setup.sync(repo).getOrThrow().errors)
        assertTrue(setup.localFile(file).isFile)
        assertCountIsGone(setup)
    }

    /** The cloud record is built from these files. With an old one, what other devices changed would be undone there. */
    @ParameterizedTest
    @ValueSource(strings = ["extension_backup_meta.json", "extension_settings.json"])
    fun `an extension file that cannot be written stops the sync and counts as an error`(file: String, @TempDir root: File) {
        val setup = Setup(root)
        setup.repo.saveCloudSyncConfig(SyncOverwriteWindowTests.CONFIG)
        setup.openOnlineLibrary()
        setup.openExtensions()
        setup.config = setup.config.copy(syncExtensions = true)
        setup.changeCloudRecord { state ->
            val browse = JSONObject().put("showNsfw", false).put("showNsfwUpdatedAtMs", 5000L)
                .put("pinnedSources", JSONObject().put("42", 5000L))
            state.put("extensionsBackup", JSONObject().put("sourceBrowse", browse))
        }
        setup.block(file)
        repeat(2) { assertStoppedByFailedSave(setup, "$file 第 ${it + 1} 輪", errorCount = 1) }
        setup.unblock(file)
        assertCountIsGone(setup)
        val reopened = setup.openExtensions()
        assertEquals(setOf("42"), reopened.pinnedSourcesFlow.value)
        assertFalse(reopened.showNsfwFlow.value)
        val browse = setup.fake.state().getJSONObject("extensionsBackup").getJSONObject("sourceBrowse")
        assertEquals(setOf("42"), browse.getJSONObject("pinnedSources").keySet())
    }

    private fun assertCountIsGone(setup: Setup) {
        setup.assertRecovers()
        assertEquals(0, setup.repo.loadCloudSyncConfig().lastSyncErrorCount)
        assertEquals(SyncStripKind.SYNCED, setup.reopenedStrip().kind)
    }

    @Test
    fun `restoring a backup reports extension records that cannot be written`(@TempDir root: File) {
        val setup = Setup(root)
        setup.openOnlineLibrary()
        val extensions = setup.openExtensions()
        val backup = File(root, "backup.json").apply {
            writeText("""{"books":[],"bookmarks":[],"extensionsBackup":{"sourceBrowse":{"pinnedSources":{"42":5000}}}}""")
        }
        fun restore() = runBlocking { CloudSyncManager(setup.repo).importLocalBackupFile(backup) {} }
        setup.block("extension_backup_meta.json")
        assertTrue(restore().isFailure, "寫入失敗沒有回報")
        assertTrue("L.txt" in setup.shelf())
        setup.unblock("extension_backup_meta.json")
        restore().getOrThrow()
        assertEquals(setOf("42"), extensions.pinnedSourcesFlow.value)
    }

    // ---------------- Half a sync ----------------

    /** What Google Drive clients report when the question for the record gets an unreadable answer. */
    @Test
    fun `a sync that cannot look up the cloud record transfers and changes nothing`(@TempDir root: File) {
        val setup = Setup(root)
        val before = setup.snapshot()
        setup.cloud.failure = FailurePoint.STATE_DOWNLOAD
        repeat(2) { assertTrue(setup.sync().isFailure) }
        assertEquals(setOf(FailurePoint.FOLDER), setup.cloud.calls.toSet())
        val after = setup.snapshot()
        assertEquals(before.inCloud.keys, after.inCloud.keys)
        for ((path, bytes) in before.inCloud) assertArrayEquals(bytes, after.inCloud[path], path)
        assertArrayEquals(before.device.getValue("bookshelf.json"), after.device["bookshelf.json"])
        setup.cloud.failure = null
        setup.assertRecovers()
    }

    /**
     * The same answer when the record is about to be replaced comes after the book files have been uploaded. Until the
     * next sync the cloud then holds a book file without a record. That is reported, and nothing depends on it.
     */
    @Test
    fun `a sync that cannot replace the cloud record is reported and the next one completes it`(@TempDir root: File) {
        val setup = Setup(root)
        val stateBefore = setup.fake.stateBytes()
        val filesBefore = setup.fake.bookFiles()
        setup.cloud.failure = FailurePoint.STATE_UPLOAD
        repeat(2) {
            assertTrue(setup.sync().isFailure, "失敗沒有回報")
            setup.assertNothingLost("紀錄沒有更新")
            assertEquals(emptyList<String>(), setup.cloud.deletions, "紀錄沒有更新時不得刪檔")
            assertArrayEquals(stateBefore, setup.fake.stateBytes())
            assertEquals(filesBefore.size + 1, setup.fake.bookFiles().size, "書檔已上傳")
        }
        assertEquals(1, setup.cloud.calls.count { it == FailurePoint.BOOK_UPLOAD }, "書檔只上傳一次")

        setup.cloud.failure = null
        setup.cloud.calls.clear()
        setup.assertRecovers()
        val transfers = setOf(FailurePoint.BOOK_UPLOAD, FailurePoint.ONE_BOOK_DOWNLOAD)
        assertEquals(emptyList<FailurePoint>(), setup.cloud.calls.filter { it in transfers }, "補上紀錄不需要重傳")
    }

    private companion object {
        fun forgetOnlineLibrary() =
            OnlineLibraryRepository::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)

        fun forgetExtensions() =
            ExtensionManager::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)

        const val EMPTY_LIST = "<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\"></d:multistatus>"
    }
}
