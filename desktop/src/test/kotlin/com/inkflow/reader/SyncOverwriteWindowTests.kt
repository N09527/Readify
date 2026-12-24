package com.inkflow.reader

import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.BookmarkItem
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudStorageClient
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncManager
import com.inkflow.reader.sync.RemoteFileEntry
import com.inkflow.reader.sync.SyncReport
import com.inkflow.reader.sync.WebDavConfig
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertAll
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Duration
import kotlin.concurrent.thread

/**
 * Local changes made while a sync is running must survive the sync's write-back.
 *
 * The sync reads local data first (T0) and writes the result back after all network transfers (T2).
 * [FakeCloud.duringStateDownload] runs right before `sync_state.json` is returned, which always
 * lands between T0 and T2, so none of these tests depend on timing.
 */
class SyncOverwriteWindowTests {

    internal class FakeCloud(private val root: File) : CloudStorageClient {
        var duringStateDownload: (() -> Unit)? = null

        override val providerType: CloudProviderType = CloudProviderType.WEBDAV
        override suspend fun testConnection(): Result<String> = Result.success("OK")
        override suspend fun ensureRootFolder(): Result<Unit> = runCatching {
            File(root, "books").mkdirs()
            Unit
        }

        override suspend fun listFiles(subFolder: String): Result<List<RemoteFileEntry>> = runCatching {
            File(root, subFolder).listFiles().orEmpty().map {
                RemoteFileEntry(name = it.name, sizeBytes = it.length(), isDirectory = it.isDirectory)
            }
        }

        override suspend fun downloadBytes(remotePath: String): Result<ByteArray?> = runCatching {
            val bytes = File(root, remotePath).takeIf { it.isFile }?.readBytes()
            if (remotePath == "sync_state.json") {
                val action = duringStateDownload
                duringStateDownload = null
                action?.invoke()
            }
            bytes
        }

        override suspend fun uploadBytes(remotePath: String, data: ByteArray, contentType: String): Result<Unit> =
            runCatching { File(root, remotePath).writeBytes(data) }

        override suspend fun downloadFile(remotePath: String, destFile: File): Result<Boolean> = runCatching {
            val source = File(root, remotePath)
            if (source.isFile) source.copyTo(destFile, overwrite = true)
            source.isFile
        }

        override suspend fun uploadFile(remotePath: String, sourceFile: File, contentType: String): Result<Unit> =
            runCatching {
                sourceFile.copyTo(File(root, remotePath), overwrite = true)
                Unit
            }

        override suspend fun deleteFile(remotePath: String): Result<Unit> = runCatching {
            File(root, remotePath).delete()
            Unit
        }

        fun stateBytes(): ByteArray = File(root, "sync_state.json").readBytes()
        fun state(): JSONObject = JSONObject(String(stateBytes(), Charsets.UTF_8))
        fun bookFiles(): Set<String> = File(root, "books").list().orEmpty().toSet()
    }

    internal class Device(private val root: File, name: String, private val cloud: FakeCloud) {
        val dataDir = File(root, "${name}_data").apply { mkdirs() }
        val repo = AppRepository(
            dataDir,
            File(root, "${name}_cache").apply { mkdirs() },
            AppRepository.DeviceSettingsIdentity(name, "windows", "desktop", name),
        )
        private val manager = CloudSyncManager(repo) { _, _ -> cloud }

        fun import(title: String): BookItem {
            val source = File(root, "$title.txt")
            if (!source.exists()) source.writeText("第一章 $title 的內容\n".repeat(40), Charsets.UTF_8)
            val book = repo.importSingleLocalFile(source)
            repo.saveBooks(listOf(book) + repo.loadBooks())
            return book
        }

        fun trySync(): Result<SyncReport> = runBlocking {
            manager.syncNow(CONFIG, onConfigUpdated = {}, onProgress = {})
        }

        fun sync(): SyncReport = trySync().getOrThrow()
        fun book(title: String): BookItem? = repo.loadBooks().find { it.sourceFileName == "$title.txt" }
        fun progress(title: String): Float? = book(title)?.readingProgress
        fun bookmarkIds(): Set<String> = repo.loadAllBookmarksPublic().map { it.id }.toSet()
    }

    private fun bookmark(id: String, bookId: String) =
        BookmarkItem(id = id, bookId = bookId, chapterIndex = 0, chapterTitle = "第一章", charOffset = 5, preview = id)

    private fun JSONObject.bookRecord(title: String): JSONObject? {
        val books = getJSONArray("books")
        return (0 until books.length()).map { books.getJSONObject(it) }
            .find { it.optString("sourceFileName") == "$title.txt" }
    }

    /** P (10%, bookmark bmOld) and D are on the shelf and already synced once. */
    private fun syncedDevice(root: File, cloud: FakeCloud): Device {
        val device = Device(root, "device_a", cloud)
        val p = device.import("P")
        device.import("D")
        device.repo.updateBookProgress(p.id, 0, 10, 0.10f)
        device.repo.addBookmark(bookmark("bmOld", p.id))
        device.sync()
        return device
    }

    private fun Device.makeLocalChanges() {
        val p = book("P")!!
        repo.updateBookProgress(p.id, 0, 80, 0.80f)
        import("N")
        repo.addBookmark(bookmark("bmNew", p.id))
        repo.deleteBookmark("bmOld")
        repo.deleteBook(book("D")!!.id)
    }

    private fun Device.assertLocalChangesKept(cloud: FakeCloud, stage: String) = assertAll(
        stage,
        { assertEquals(0.80f, progress("P") ?: -1f, 0.001f, "$stage：P 的進度") },
        { assertNotNull(book("N"), "$stage：N 應在書架上") },
        { assertEquals(setOf("bmNew"), bookmarkIds(), "$stage：書籤") },
        { assertEquals(listOf("D.txt"), repo.loadDeletedBookTombstones().map { it.sourceFileName }, "$stage：D 的墓碑") },
        { assertNull(book("D"), "$stage：D 不應在書架上") },
        {
            val cloudProgress = cloud.state().bookRecord("P")?.optDouble("readingProgress") ?: -1.0
            assertEquals(0.80, cloudProgress, 0.001, "$stage：雲端的 P 進度")
        },
        { assertNotNull(cloud.state().bookRecord("N"), "$stage：雲端應有 N") },
        { assertNull(cloud.state().bookRecord("D"), "$stage：雲端不應有 D") },
    )

    @Test
    fun `local changes made during a sync survive the write-back`(@TempDir root: File) {
        val cloud = FakeCloud(File(root, "cloud").apply { mkdirs() })
        val device = syncedDevice(root, cloud)

        cloud.duringStateDownload = { device.makeLocalChanges() }
        device.sync()
        val afterFirst = runCatching { device.assertLocalChangesKept(cloud, "同步後") }

        device.sync()
        assertAll(
            { afterFirst.getOrThrow() },
            { device.assertLocalChangesKept(cloud, "再同步一次後") },
            {
                val live = listOfNotNull(device.book("P"), device.book("N")).map { "${it.id}.txt" }.toSet()
                assertEquals(live, cloud.bookFiles(), "雲端書檔應只剩 P 與 N")
            },
        )
    }

    @Test
    fun `control - the same local changes made before a sync are kept`(@TempDir root: File) {
        val cloud = FakeCloud(File(root, "cloud").apply { mkdirs() })
        val device = syncedDevice(root, cloud)

        device.makeLocalChanges()
        device.sync()
        device.assertLocalChangesKept(cloud, "同步後")
        device.sync()
        device.assertLocalChangesKept(cloud, "再同步一次後")
    }

    @Test
    fun `local changes survive when the sync replaces local book ids with cloud ids`(@TempDir root: File) {
        val cloud = FakeCloud(File(root, "cloud").apply { mkdirs() })
        val other = Device(root, "device_b", cloud)
        val cloudP = other.import("P")
        val cloudD = other.import("D")
        other.sync()

        // This device imported the same two files on its own, so its first sync adopts the cloud ids.
        val device = Device(root, "device_a", cloud)
        val localP = device.import("P")
        device.import("D")
        device.repo.addBookmark(bookmark("bmOld", localP.id))
        assertNotEquals(cloudP.id, localP.id)

        cloud.duringStateDownload = { device.makeLocalChanges() }
        device.sync()
        val afterFirst = runCatching {
            device.assertLocalChangesKept(cloud, "同步後")
            assertEquals(cloudP.id, device.book("P")?.id, "P 應改用雲端 ID")
            assertEquals(listOf(cloudP.id), device.repo.loadAllBookmarksPublic().map { it.bookId }, "書籤應跟著換 ID")
        }

        device.sync()
        assertAll(
            { afterFirst.getOrThrow() },
            { device.assertLocalChangesKept(cloud, "再同步一次後") },
            { assertFalse("${cloudD.id}.txt" in cloud.bookFiles(), "雲端的 D 書檔應已刪除") },
            {
                other.sync()
                assertNull(other.book("D"), "另一台裝置也應移除 D")
                assertEquals(0.80f, other.progress("P") ?: -1f, 0.001f, "另一台裝置的 P 進度")
            },
        )
    }

    @Test
    fun `sync aborts without touching the cloud when the shelf unexpectedly reads back empty`(@TempDir root: File) {
        val cloud = FakeCloud(File(root, "cloud").apply { mkdirs() })
        val device = syncedDevice(root, cloud)
        val stateBefore = cloud.stateBytes()
        val filesBefore = cloud.bookFiles()
        val shelfFile = File(device.dataDir, "bookshelf.json")

        // Empty because the file and every backup are unreadable, not because the books were deleted.
        cloud.duringStateDownload = {
            device.dataDir.listFiles { f -> f.name.startsWith("bookshelf.json.bak") }!!.forEach { it.delete() }
            shelfFile.writeText("[{\"id\":", Charsets.UTF_8)
        }
        val result = device.trySync()

        assertAll(
            { assertTrue(result.isFailure, "應中止同步並回報失敗") },
            { assertArrayEquals(stateBefore, cloud.stateBytes(), "雲端紀錄不應改變") },
            { assertEquals(filesBefore, cloud.bookFiles(), "雲端書檔不應改變") },
            { assertFalse(shelfFile.exists(), "同步不應寫出新的書架檔") },
            { assertEquals(listOf("[{\"id\":"), corruptCopies(device.dataDir, "bookshelf.json"), "損壞的書架檔應另存") },
        )
    }

    @Test
    fun `deleting every book during a sync is a real deletion and does not abort`(@TempDir root: File) {
        val cloud = FakeCloud(File(root, "cloud").apply { mkdirs() })
        val device = syncedDevice(root, cloud)

        cloud.duringStateDownload = { device.repo.deleteBooks(device.repo.loadBooks().map { it.id }.toSet()) }
        device.sync()
        device.sync()

        assertAll(
            { assertTrue(device.repo.loadBooks().isEmpty(), "書架應為空") },
            { assertEquals(2, device.repo.loadDeletedBookTombstones().size, "兩本書都應有墓碑") },
            { assertEquals(emptySet<String>(), cloud.bookFiles(), "雲端書檔應已清除") },
        )
    }

    @Test
    fun `a book deleted on another device still empties this shelf without aborting`(@TempDir root: File) {
        val cloud = FakeCloud(File(root, "cloud").apply { mkdirs() })
        val device = Device(root, "device_a", cloud)
        device.import("P")
        device.sync()
        val other = Device(root, "device_b", cloud)
        other.sync()
        other.repo.deleteBook(other.book("P")!!.id)
        other.sync()

        assertTrue(device.trySync().isSuccess)
        assertTrue(device.repo.loadBooks().isEmpty())
    }

    @Test
    fun `write-back and shelf edits running at the same time neither deadlock nor lose changes`(@TempDir root: File) {
        val cloud = FakeCloud(File(root, "cloud").apply { mkdirs() })
        val device = syncedDevice(root, cloud)
        val p = device.book("P")!!
        val rounds = 25
        // Imported up front: the import flow is not covered by the shelf lock.
        val temps = (0 until rounds).map { device.import("temp$it").id }

        assertTimeoutPreemptively(Duration.ofSeconds(60)) {
            val edits = listOf<(Int) -> Unit>(
                { i -> device.repo.addTagsToBooks(setOf(p.id), listOf("tag$i")) },
                { i -> device.repo.addBookmark(bookmark("bm$i", p.id)) },
                { i -> device.repo.deleteBook(temps[i]) },
            ).map { edit -> thread { repeat(rounds, edit) } }
            while (edits.any { it.isAlive }) device.sync()
            edits.forEach { it.join() }
            device.sync()
        }

        val expected = (0 until rounds)
        assertAll(
            { assertEquals(expected.map { "tag$it" }.toSet(), device.book("P")?.tags?.toSet(), "標籤") },
            { assertEquals(expected.map { "bm$it" }.toSet() + "bmOld", device.bookmarkIds(), "書籤") },
            { assertEquals(setOf("P.txt", "D.txt"), device.repo.loadBooks().map { it.sourceFileName }.toSet(), "書架") },
        )
    }

    internal companion object {
        fun corruptCopies(dir: File, name: String): List<String> =
            dir.listFiles { f -> f.name.startsWith("$name.corrupt-") }!!.map { it.readText(Charsets.UTF_8) }

        val CONFIG = CloudSyncConfig(
            activeProvider = CloudProviderType.WEBDAV,
            syncBookFiles = true,
            syncReaderSettings = true,
            syncExtensions = false,
            webDav = WebDavConfig(serverUrl = "https://mock.local/dav", remoteFolder = "Readify"),
        )
    }
}
