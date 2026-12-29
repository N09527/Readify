package com.inkflow.reader.sync

import android.app.Application
import android.net.Uri
import android.provider.Settings
import com.inkflow.reader.ReadifyApplication
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.SafeJsonFile
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.ui.SyncStripKind
import com.inkflow.reader.ui.resolveSyncStripModel
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * Whatever step of a sync fails, and however often, no sync deletes a cloud file the user did not delete.
 * The same scenarios run on desktop and iOS in their SyncFailureRecoveryTests.
 *
 * Another device has synced A and B, left C as a file without a record, and deleted D, whose file is still there.
 * This device has only L and has never synced.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = ReadifyApplication::class, sdk = [36])
class SyncFailureRecoveryTest {

    private enum class FailurePoint { FOLDER, STATE_DOWNLOAD, LIST, BOOK_UPLOAD, ONE_BOOK_DOWNLOAD, STATE_UPLOAD, DELETE }

    /** A cloud in a folder. */
    private inner class FolderCloud(private val root: File) : CloudStorageClient {
        var failure: FailurePoint? = null
        var failedCalls = 0
        /** Changes the answer to the question for the book files. */
        var listing: (List<RemoteFileEntry>) -> List<RemoteFileEntry> = { it }
        /** Called before and after every call that is answered. */
        var onCall: (call: String) -> Unit = {}
        val calls = mutableListOf<String>()
        val deletions get() = calls.filter { it.startsWith("delete ") }

        private fun <T> call(point: FailurePoint, name: String, path: String = "", action: () -> T): Result<T> = runCatching {
            if (failure == point && (point != FailurePoint.ONE_BOOK_DOWNLOAD || path == "books/A.txt")) {
                failedCalls++
                throw IOException("模擬失敗 $point")
            }
            onCall("before $name")
            calls += "$name $path"
            action().also { onCall("after $name") }
        }

        private fun file(path: String) = File(root, path)

        override val providerType = CloudProviderType.WEBDAV
        override suspend fun testConnection() = Result.success("OK")
        override suspend fun ensureRootFolder() = call(FailurePoint.FOLDER, "folder") { file("books").mkdirs(); Unit }
        override suspend fun listFiles(subFolder: String) = call(FailurePoint.LIST, "list", subFolder) {
            listing(file(subFolder).listFiles().orEmpty().map { RemoteFileEntry(it.name, it.length(), isDirectory = it.isDirectory) })
        }
        override suspend fun downloadBytes(remotePath: String) = call(FailurePoint.STATE_DOWNLOAD, "read", remotePath) {
            file(remotePath).takeIf { it.isFile }?.readBytes()
        }
        override suspend fun uploadBytes(remotePath: String, data: ByteArray, contentType: String) =
            call(FailurePoint.STATE_UPLOAD, "write", remotePath) { file(remotePath).writeBytes(data) }
        override suspend fun downloadFile(remotePath: String, destFile: File) =
            call(FailurePoint.ONE_BOOK_DOWNLOAD, "download", remotePath) {
                file(remotePath).takeIf { it.isFile }?.copyTo(destFile, overwrite = true) != null
            }
        override suspend fun uploadFile(remotePath: String, sourceFile: File, contentType: String) =
            call(FailurePoint.BOOK_UPLOAD, "upload", remotePath) { sourceFile.copyTo(file(remotePath), overwrite = true); Unit }
        override suspend fun deleteFile(remotePath: String) =
            call(FailurePoint.DELETE, "delete", remotePath) { file(remotePath).delete(); Unit }
    }

    @get:Rule
    val temp = TemporaryFolder()

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val dataDir: File get() = app.filesDir
    private lateinit var cloudDir: File
    private lateinit var cloud: FolderCloud
    private lateinit var repo: AppRepository

    private fun text(name: String) = "第一章 $name\n內文\n".repeat(40).toByteArray()

    private fun bookRecord(id: String) = JSONObject().put("id", id).put("title", "書 $id").put("author", "x")
        .put("format", "TXT").put("contentType", "TEXT").put("ext", "txt").put("remoteFileName", "$id.txt")
        .put("addedTime", 1000L).put("lastReadTime", 1000L)
        .put("contentHash", repo.computeFastFingerprint(File(cloudDir, "books/$id.txt")))

    private fun deletedRecord(id: String) =
        JSONObject().put("id", id).put("remoteFileName", "$id.txt").put("deletedAtMs", 2000L)

    private fun writeState(books: List<String>, deleted: List<String>) {
        val state = JSONObject().put("schemaVersion", 2).put("bookmarks", JSONArray())
            .put("books", JSONArray(books.map(::bookRecord)))
            .put("deletedBooks", JSONArray(deleted.map(::deletedRecord)))
        File(cloudDir, STATE).writeText(state.toString())
    }

    @Before
    fun setUp() {
        cloudDir = temp.newFolder("cloud")
        File(cloudDir, "books").mkdirs()
        for (id in listOf("A", "B", "C", "D")) File(cloudDir, "books/$id.txt").writeBytes(text(id))
        cloud = FolderCloud(cloudDir)
        reopenApp()
        writeState(books = listOf("A", "B"), deleted = listOf("D"))
        val local = File(repo.getBooksDir(), "L.txt").apply { writeBytes(text("L")) }
        repo.saveBooks(listOf(BookItem(id = "L", title = "本機", format = BookFormat.TXT, localPath = local.absolutePath, sourceFileName = "L.txt")))
        repo.saveCloudSyncConfig(CONFIG)
    }

    @After
    fun tearDown() = forgetSingletons()

    /** These keep the data, and the folder, of the app that created them. */
    private fun forgetSingletons() {
        for (type in listOf(OnlineLibraryRepository::class.java, ExtensionManager::class.java)) {
            type.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        }
        SafeJsonFile.forgetSessionForTest()
    }

    private fun reopenApp() {
        forgetSingletons()
        repo = AppRepository(app)
    }

    private var config = CONFIG

    private fun sync() = runBlocking {
        CloudSyncManager(repo) { _, _ -> cloud }.syncNow(config, onConfigUpdated = {}, onProgress = {})
    }

    private fun shelf() = repo.loadBooks().map { it.id }.toSet()
    private fun cloudBooks() = File(cloudDir, "books").list().orEmpty().toSet()
    private fun stateBytes() = File(cloudDir, STATE).readBytes()
    private fun recordedBooks(): Set<String> {
        val books = JSONObject(String(stateBytes())).getJSONArray("books")
        return (0 until books.length()).map { books.getJSONObject(it).getString("id") }.toSet()
    }

    private fun assertNothingLost(label: String) {
        assertEquals("$label：刪了使用者沒刪的書檔", emptySet<String>(), cloud.deletions.toSet() - DELETE_D)
        for (id in listOf("A", "B", "C")) {
            assertArrayEquals("$label：雲端的 $id", text(id), File(cloudDir, "books/$id.txt").takeIf { it.isFile }?.readBytes())
        }
        assertArrayEquals("$label：本機的 L", text("L"), File(repo.getBooksDir(), "L.txt").takeIf { it.isFile }?.readBytes())
        assertTrue("$label：L 不在書架上", "L" in shelf())
    }

    private fun failedRounds(point: FailurePoint) {
        cloud.failure = point
        repeat(2) { round ->
            val label = "$point 第 ${round + 1} 輪"
            val failedBefore = cloud.failedCalls
            val result = sync()
            // A transfer that an earlier round finished is not tried again, so there may be nothing left to fail.
            if (cloud.failedCalls > failedBefore) {
                assertTrue("$label：失敗沒有回報", result.isFailure || result.getOrThrow().errors.isNotEmpty())
            }
            assertNothingLost(label)
        }
        cloud.failure = null
    }

    private fun assertRecovers(label: String = "恢復後") {
        repeat(2) {
            assertEquals(label, emptyList<String>(), sync().getOrThrow().errors)
            assertNothingLost(label)
        }
        assertEquals(label, setOf("A", "B", "L"), shelf())
        for (id in listOf("A", "B")) assertArrayEquals("$label：本機的 $id", text(id), File(repo.getBooksDir(), "$id.txt").readBytes())
        assertEquals(label, setOf("A.txt", "B.txt", "C.txt", "L.txt"), cloudBooks())
        assertEquals(label, setOf("A", "B", "L"), recordedBooks())
        assertTrue("$label：使用者刪過的書只刪一次", cloud.deletions.size <= 1)
    }

    // ---------------- One step fails ----------------

    @Test
    fun `every failure point is reached`() {
        for (point in FailurePoint.entries) {
            val before = snapshot()
            cloud.failure = point
            val failedBefore = cloud.failedCalls
            sync()
            assertTrue("$point", cloud.failedCalls > failedBefore)
            before.restore()
        }
    }

    @Test
    fun `repeated failures at one step delete nothing and the next syncs catch up`() {
        val start = snapshot()
        for (point in FailurePoint.entries) {
            start.restore()
            failedRounds(point)
            assertRecovers("$point 恢復後")
            assertEquals("$point", listOf(DELETE_D), cloud.deletions)
        }
    }

    @Test
    fun `failures at every step in turn delete nothing and the next syncs catch up`() {
        FailurePoint.entries.forEach(::failedRounds)
        assertRecovers()
        assertEquals(listOf(DELETE_D), cloud.deletions)
    }

    @Test
    fun `one failed download does not hold back the other books`() {
        cloud.failure = FailurePoint.ONE_BOOK_DOWNLOAD
        assertEquals(1, sync().getOrThrow().errors.size)
        assertEquals(setOf("B", "L"), shelf())
        cloud.failure = null
        assertRecovers()
    }

    /** A deletion the other device has recorded while its own record of the book is still in the state. */
    @Test
    fun `an unreadable list deletes only books deleted elsewhere`() {
        writeState(books = listOf("A", "B"), deleted = listOf("B"))
        cloud.failure = FailurePoint.LIST
        repeat(2) { sync().getOrThrow() }
        cloud.failure = null
        sync().getOrThrow()
        assertEquals(setOf("delete books/B.txt"), cloud.deletions.toSet())
        assertEquals(setOf("A.txt", "C.txt", "D.txt", "L.txt"), cloudBooks())
        assertEquals(setOf("A", "L"), shelf())
    }

    /** The strip as it is after the app is reopened. */
    private fun reopened() = resolveSyncStripModel(
        syncState = CloudSyncCoordinator.UiState(),
        config = AppRepository(app).loadCloudSyncConfig(),
        storageNotices = emptyMap(),
    )

    @Test
    fun `errors of the last sync are visible on the strip after the app is reopened`() {
        cloud.failure = FailurePoint.ONE_BOOK_DOWNLOAD
        sync()
        assertEquals(SyncStripKind.ERROR, reopened().kind)
        assertTrue(reopened().primaryText, reopened().primaryText.startsWith("上次同步有 1 項異常 · "))

        cloud.failure = null
        sync()
        assertEquals(SyncStripKind.SYNCED, reopened().kind)
        assertTrue(reopened().primaryText, reopened().primaryText.startsWith("已同步 · "))
    }

    // ---------------- The app is killed ----------------

    /** Everything on this device and in the cloud. Restoring it is what reopening a killed app finds. */
    private inner class Snapshot(val device: Map<String, ByteArray>, val inCloud: Map<String, ByteArray>) {
        fun restore() {
            for ((dir, files) in listOf(dataDir to device, cloudDir to inCloud)) {
                dir.walkBottomUp().filter { it.isFile }.forEach { it.delete() }
                for ((path, bytes) in files) File(dir, path).apply { parentFile!!.mkdirs() }.writeBytes(bytes)
            }
            cloud = FolderCloud(cloudDir)
            reopenApp()
        }
    }

    private fun contentOf(dir: File) = dir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).path to it.readBytes() }
    private fun snapshot() = Snapshot(contentOf(dataDir), contentOf(cloudDir))

    /** What is on disk before and after every call to the cloud during one whole sync. */
    private fun momentsOfASync(): List<Pair<String, Snapshot>> {
        val moments = mutableListOf<Pair<String, Snapshot>>()
        cloud.onCall = { moments += it to snapshot() }
        assertEquals(emptyList<String>(), sync().getOrThrow().errors)
        cloud.onCall = {}
        return moments
    }

    @Test
    fun `an app killed at any call to the cloud loses nothing and catches up when reopened`() {
        val moments = momentsOfASync()
        assertEquals(
            setOf("folder", "read", "list", "upload", "download", "write", "delete"),
            moments.map { it.first.substringAfter(' ') }.toSet()
        )
        moments.forEachIndexed { i, (call, moment) ->
            moment.restore()
            assertNothingLost("$i $call")
            assertRecovers("$i $call")
        }
    }

    @Test
    fun `an app killed while it saves the result loses nothing and catches up when reopened`() {
        val moments = momentsOfASync()
        val saved = moments.first { it.first == "before write" }.second
        val unsaved = moments.last { it.first == "after download" }.second
        // In the order they are saved.
        val files = listOf("sync_meta.json", "bookshelf.json", "online_library.json", "bookmarks.json")
        for (file in files) assertTrue(file, file in saved.device)
        for (done in 0..files.size) {
            val device = unsaved.device + files.take(done).associateWith { saved.device.getValue(it) }
            // The file being written is replaced as a whole, so only its temporary copy can be cut off.
            val cutOff = files.getOrNull(done)?.let { file ->
                val bytes = saved.device.getValue(file)
                mapOf("$file.tmp" to bytes.copyOf(bytes.size / 2))
            }.orEmpty()
            Snapshot(device + cutOff, unsaved.inCloud).restore()
            assertNothingLost("存好 $done 個檔案")
            assertRecovers("存好 $done 個檔案")
        }
    }

    // ---------------- The list of book files is damaged ----------------

    /** [entries] as a WebDAV server answers them. */
    private fun webDavAnswer(entries: List<RemoteFileEntry>) = entries.joinToString(
        "", "<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\">", "</d:multistatus>"
    ) { "<d:response><d:href>/dav/Readify/books/${it.name}</d:href></d:response>" }

    private fun readWebDav(answer: String) = WebDavClient.parseListing(answer, "https://dav.example.com/dav/Readify/books/")

    @Test
    fun `a damaged list is reported and deletes nothing`() {
        val damages = mapOf<String, (String) -> String>(
            "在兩個檔案之間截斷" to { it.substring(0, it.lastIndexOf("<d:response>")) },
            "在一個檔案中間截斷" to { it.substring(0, it.lastIndexOf("</d:href>") - 3) },
            "只剩開頭" to { it.substringBefore("<d:response>") },
            "一筆沒有路徑" to { it.replaceFirst(Regex("<d:href>.*?</d:href>"), "") },
        )
        val start = snapshot()
        for ((label, damage) in damages) {
            start.restore()
            cloud.listing = { readWebDav(damage(webDavAnswer(it))) }
            repeat(2) {
                val errors = sync().getOrThrow().errors
                assertEquals(label, 1, errors.size)
                assertTrue(errors.single(), "清單" in errors.single())
                assertNothingLost(label)
                assertEquals("$label：讀不到清單時不得刪檔", emptyList<String>(), cloud.deletions)
            }
            cloud.listing = { readWebDav(webDavAnswer(it)) }
            assertRecovers("$label，恢復後")
        }
    }

    /** For example only the first page. Nothing tells the sync that files are missing from the list. */
    @Test
    fun `a readable list that lacks files deletes nothing`() {
        val start = snapshot()
        for (missing in listOf(setOf("A.txt"), setOf("C.txt", "D.txt"), setOf("A.txt", "B.txt", "C.txt", "D.txt", "L.txt"))) {
            start.restore()
            cloud.listing = { files -> files.filterNot { it.name in missing } }
            repeat(2) {
                assertEquals("$missing", emptyList<String>(), sync().getOrThrow().errors)
                assertNothingLost("清單少了 $missing")
            }
            cloud.listing = { it }
            assertRecovers("清單少了 $missing，恢復後")
        }
    }

    // ---------------- The disk is full ----------------

    /** Makes writing [file] fail before it is replaced, which is what a full disk does. */
    private fun block(file: String) = File(dataDir, "$file.tmp/occupied").mkdirs()
    private fun unblock(file: String) = File(dataDir, "$file.tmp").deleteRecursively()

    @Test
    fun `a full disk leaves the local files whole, stops before the cloud record and deletes nothing`() {
        sync().getOrThrow()
        cloudDir.resolve("books/L.txt").delete()
        writeState(books = listOf("A", "B"), deleted = listOf("D"))
        File(cloudDir, "books/D.txt").writeBytes(text("D"))
        val start = snapshot()
        val stateFiles = listOf("sync_meta.json", "bookshelf.json", "bookmarks.json")
        for (full in stateFiles.map(::listOf) + listOf(stateFiles + "online_library.json" + "cloud_sync_config.json")) {
            start.restore()
            full.forEach(::block)
            repeat(2) {
                assertTrue("$full：寫入失敗沒有回報", sync().isFailure)
                assertNothingLost("$full")
                assertEquals("$full", emptyList<String>(), cloud.deletions)
                assertArrayEquals("$full：雲端紀錄", start.inCloud.getValue(STATE), stateBytes())
                for (file in full) assertArrayEquals(file, start.device[file], File(dataDir, file).takeIf { it.isFile }?.readBytes())
            }
            full.forEach(::unblock)
            assertRecovers("$full 恢復後")
        }
    }

    @Test
    fun `a disk that is full before the first sync is done deletes nothing`() {
        cloud.failure = FailurePoint.ONE_BOOK_DOWNLOAD
        block("bookshelf.json")
        repeat(2) {
            assertTrue(sync().isFailure)
            assertNothingLost("磁碟滿")
            assertEquals(setOf("L"), shelf())
        }
        unblock("bookshelf.json")
        cloud.failure = null
        assertRecovers()
    }

    private fun assertStoppedByFailedSave(label: String, errorCount: Int) {
        val record = stateBytes()
        val result = sync()
        assertTrue("$label：寫入失敗沒有回報", result.isFailure)
        assertEquals("$label：異常數", errorCount, repo.loadCloudSyncConfig().lastSyncErrorCount)
        val message = result.exceptionOrNull()?.message.orEmpty()
        assertTrue("$label：$message", "無法寫入" in message)
        assertNothingLost(label)
        assertEquals(label, emptyList<String>(), cloud.deletions)
        assertArrayEquals("$label：雲端紀錄", record, stateBytes())
        assertEquals(label, SyncStripKind.ERROR, reopened().kind)
        assertTrue(reopened().primaryText, reopened().primaryText.startsWith("上次同步有 $errorCount 項異常 · "))
    }

    @Test
    fun `online works that cannot be written stop the sync and count as an error`() {
        block("online_library.json")
        repeat(2) { assertStoppedByFailedSave("第 ${it + 1} 輪", errorCount = 1) }
        unblock("online_library.json")
        assertRecovers()
        assertEquals(0, repo.loadCloudSyncConfig().lastSyncErrorCount)
        assertEquals(SyncStripKind.SYNCED, reopened().kind)
    }

    @Test
    fun `online works that cannot be written are counted on top of the other errors of that sync`() {
        cloud.failure = FailurePoint.ONE_BOOK_DOWNLOAD
        block("online_library.json")
        assertStoppedByFailedSave("另有一本下載失敗", errorCount = 2)
        unblock("online_library.json")
        cloud.failure = null
        assertRecovers()
    }

    @Test
    fun `an online work stays on the shelf when the works cannot be written and reaches the cloud later`() {
        OnlineLibraryRepository.getInstance(app).upsertWork(WORK, repo)
        block("online_library.json")
        repeat(2) {
            assertStoppedByFailedSave("第 ${it + 1} 輪", errorCount = 1)
            assertTrue("線上作品不在書架上", WORK.bookId in shelf())
        }
        unblock("online_library.json")
        reopenApp()
        assertEquals(emptyList<String>(), sync().getOrThrow().errors)
        assertTrue(WORK.bookId in shelf())
        val works = JSONObject(String(stateBytes())).getJSONArray("onlineWorks")
        assertEquals(1, works.length())
        assertNothingLost("恢復後")
    }

    @Test
    fun `restoring a backup reports online works that cannot be written`() {
        val backup = temp.newFile("backup.json").apply { writeText("""{"books":[],"bookmarks":[]}""") }
        fun restore() = runBlocking { CloudSyncManager(repo).importLocalBackupUri(Uri.fromFile(backup)) {} }
        block("online_library.json")
        assertTrue("寫入失敗沒有回報", restore().isFailure)
        assertTrue("L" in shelf())
        unblock("online_library.json")
        restore().getOrThrow()
    }

    /** Adds what another device has synced to the cloud record. */
    private fun changeCloudRecord(change: (JSONObject) -> Unit) =
        File(cloudDir, STATE).writeText(JSONObject(String(stateBytes())).also(change).toString())

    private fun assertCountIsGone(label: String) {
        assertRecovers(label)
        assertEquals(label, 0, repo.loadCloudSyncConfig().lastSyncErrorCount)
        assertEquals(label, SyncStripKind.SYNCED, reopened().kind)
    }

    private fun assertStopsAndIsCounted(file: String) {
        block(file)
        repeat(2) { assertStoppedByFailedSave("$file 第 ${it + 1} 輪", errorCount = 1) }
        unblock(file)
        assertCountIsGone("$file 恢復後")
    }

    @Test
    fun `deletions and folders that cannot be written stop the sync and count as an error`() = assertStopsAndIsCounted("sync_meta.json")

    @Test
    fun `a shelf that cannot be written stops the sync and counts as an error`() = assertStopsAndIsCounted("bookshelf.json")

    @Test
    fun `bookmarks that cannot be written stop the sync and count as an error`() = assertStopsAndIsCounted("bookmarks.json")

    private fun assertCountedOnTopOfOtherErrors(file: String) {
        cloud.failure = FailurePoint.ONE_BOOK_DOWNLOAD
        block(file)
        assertStoppedByFailedSave("$file，另有一本下載失敗", errorCount = 2)
        unblock(file)
        cloud.failure = null
        assertCountIsGone("$file 恢復後")
    }

    @Test
    fun `deletions and folders that cannot be written are counted on top of other errors`() = assertCountedOnTopOfOtherErrors("sync_meta.json")

    @Test
    fun `a shelf that cannot be written is counted on top of other errors`() = assertCountedOnTopOfOtherErrors("bookshelf.json")

    @Test
    fun `bookmarks that cannot be written are counted on top of other errors`() = assertCountedOnTopOfOtherErrors("bookmarks.json")

    @Test
    fun `reader settings from the cloud that cannot be written stop the sync and arrive later`() {
        val me = repo.getDeviceSettingsIdentity().deviceId
        changeCloudRecord { state ->
            val profile = JSONObject().put("deviceId", me).put("updatedAtMs", System.currentTimeMillis())
                .put("settings", JSONObject().put("fontSizeSp", 31.0))
            state.put("deviceSettingsProfiles", JSONObject().put(me, profile))
        }
        block("reader_settings.json")
        repeat(2) { assertStoppedByFailedSave("第 ${it + 1} 輪", errorCount = 1) }
        assertNotEquals(31f, repo.loadSettings().fontSizeSp)
        unblock("reader_settings.json")
        assertCountIsGone("恢復後")
        assertEquals(31f, repo.loadSettings().fontSizeSp)
    }

    /** The sync works without these files, so the books are still synced. */
    private fun assertCountedByAFinishedSync(file: String) {
        // An id that many devices share, so this device has to make up its own and remember it.
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ANDROID_ID, "9774d56d682e549c")
        block(file)
        repeat(2) {
            val errors = sync().getOrThrow().errors
            assertEquals("$errors", 1, errors.size)
            assertTrue(errors.single(), "無法寫入" in errors.single())
            assertEquals(1, repo.loadCloudSyncConfig().lastSyncErrorCount)
            assertEquals(SyncStripKind.ERROR, reopened().kind)
            assertEquals(setOf("A", "B", "L"), shelf())
            assertNothingLost(file)
        }
        unblock(file)
        assertCountIsGone("$file 恢復後")
        assertTrue(File(dataDir, file).isFile)
    }

    @Test
    fun `a copy of the device settings that cannot be written is an error of a finished sync`() =
        assertCountedByAFinishedSync("device_settings_profiles.json")

    @Test
    fun `a device id that cannot be written is an error of a finished sync`() = assertCountedByAFinishedSync("device_identity.json")

    /** The cloud record is built from these files. With an old one, what other devices changed would be undone there. */
    private fun assertExtensionFileStopsAndIsCounted(file: String) {
        config = CONFIG.copy(syncExtensions = true)
        changeCloudRecord { state ->
            val repos = JSONArray().put(JSONObject().put("baseUrl", REPO_URL).put("name", "儲存庫").put("updatedAtMs", 5000L))
            val browse = JSONObject().put("pinnedSources", JSONObject().put("42", 5000L))
            state.put(
                "extensionsBackup",
                JSONObject().put("trustedSignatures", JSONArray().put("abc")).put("repos", repos).put("sourceBrowse", browse)
            )
        }
        assertStopsAndIsCounted(file)
        reopenApp()
        val extensions = ExtensionManager.getInstance(app)
        assertEquals(listOf(REPO_URL), extensions.reposFlow.value.map { it.baseUrl })
        assertEquals(setOf("42"), extensions.pinnedSourceIdsFlow.value)
        assertTrue("abc" in File(dataDir, "trusted_extension_sigs.json").readText())
    }

    @Test
    fun `trusted signatures that cannot be written stop the sync and count as an error`() =
        assertExtensionFileStopsAndIsCounted("trusted_extension_sigs.json")

    @Test
    fun `extension repositories that cannot be written stop the sync and count as an error`() =
        assertExtensionFileStopsAndIsCounted("extension_repos.json")

    @Test
    fun `extension records that cannot be written stop the sync and count as an error`() =
        assertExtensionFileStopsAndIsCounted("extension_backup_meta.json")

    @Test
    fun `restoring a backup reports extension records that cannot be written`() {
        val backup = temp.newFile("backup.json").apply {
            writeText("""{"books":[],"bookmarks":[],"extensionsBackup":{"sourceBrowse":{"pinnedSources":{"42":5000}}}}""")
        }
        fun restore() = runBlocking { CloudSyncManager(repo).importLocalBackupUri(Uri.fromFile(backup)) {} }
        block("extension_backup_meta.json")
        assertTrue("寫入失敗沒有回報", restore().isFailure)
        assertTrue("L" in shelf())
        unblock("extension_backup_meta.json")
        restore().getOrThrow()
        assertEquals(setOf("42"), ExtensionManager.getInstance(app).pinnedSourceIdsFlow.value)
    }

    // ---------------- Half a sync ----------------

    /** What Google Drive clients report when the question for the record gets an unreadable answer. */
    @Test
    fun `a sync that cannot look up the cloud record transfers and changes nothing`() {
        val before = snapshot()
        cloud.failure = FailurePoint.STATE_DOWNLOAD
        repeat(2) { assertTrue(sync().isFailure) }
        assertEquals(emptyList<String>(), cloud.calls.filterNot { it.startsWith("folder") })
        assertSameFiles(before.inCloud, contentOf(cloudDir))
        assertArrayEquals(before.device.getValue("bookshelf.json"), File(dataDir, "bookshelf.json").readBytes())
        cloud.failure = null
        assertRecovers()
    }

    /**
     * The same answer when the record is about to be replaced comes after the book files have been uploaded. Until the
     * next sync the cloud then holds a book file without a record. That is reported, and nothing depends on it.
     */
    @Test
    fun `a sync that cannot replace the cloud record is reported and the next one completes it`() {
        val stateBefore = stateBytes()
        cloud.failure = FailurePoint.STATE_UPLOAD
        repeat(2) {
            assertTrue("失敗沒有回報", sync().isFailure)
            assertNothingLost("紀錄沒有更新")
            assertEquals("紀錄沒有更新時不得刪檔", emptyList<String>(), cloud.deletions)
            assertArrayEquals(stateBefore, stateBytes())
            assertTrue("書檔已上傳", "L.txt" in cloudBooks())
        }
        assertEquals("書檔只上傳一次", 1, cloud.calls.count { it.startsWith("upload ") })

        cloud.failure = null
        cloud.calls.clear()
        assertRecovers()
        assertEquals("補上紀錄不需要重傳", emptyList<String>(), cloud.calls.filter { it.startsWith("upload ") || it.startsWith("download ") })
        assertNotEquals(String(stateBefore), String(stateBytes()))
    }

    private fun assertSameFiles(expected: Map<String, ByteArray>, actual: Map<String, ByteArray>) {
        assertEquals(expected.keys, actual.keys)
        for ((path, bytes) in expected) assertArrayEquals(path, bytes, actual[path])
    }

    private companion object {
        const val STATE = "sync_state.json"
        const val DELETE_D = "delete books/D.txt"
        /** Nothing listens there. */
        const val REPO_URL = "http://127.0.0.1:1/repo"
        val WORK = OnlineWorkRecord(sourceId = "1", sourceName = "來源", workUrl = "/w", title = "線上作品", inShelf = true)
        val CONFIG = CloudSyncConfig(
            syncExtensions = false,
            webDav = WebDavConfig(serverUrl = "https://mock.local/dav", remoteFolder = "Readify"),
        )
    }
}
