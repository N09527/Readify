package com.inkflow.reader

import com.inkflow.reader.SyncOverwriteWindowTests.Companion.corruptCopies
import com.inkflow.reader.SyncOverwriteWindowTests.Device
import com.inkflow.reader.SyncOverwriteWindowTests.FakeCloud
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.BookmarkItem
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.DeletedBookTombstone
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertAll
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** A damaged or unreadable state file must not turn into an empty one, on this device or in the cloud. */
class StorageRecoveryTests {

    @TempDir
    lateinit var dir: File

    private val shelf get() = File(dir, "bookshelf.json")

    private fun repository() = AppRepository(
        dir,
        File(dir, "cache"),
        AppRepository.DeviceSettingsIdentity("test", "windows", "desktop", "test"),
    )

    /** A shelf of three books that has been read once, as after any normal start. */
    private fun repositoryWithShelf() = repository().apply {
        saveBooks(AtomicStateWriteTests.sampleBooks(3))
        assertEquals(3, loadBooks().size)
    }

    private fun File.truncate(chars: Int = 5): String = readText().dropLast(chars).also { writeText(it) }

    /** Makes reading [file] fail with an IO error until [block] returns. */
    private fun whileUnreadable(file: File, block: () -> Unit) {
        val aside = File(file.path + ".aside")
        assertTrue(file.renameTo(aside))
        File(file, "occupied").mkdirs()
        try {
            block()
        } finally {
            file.deleteRecursively()
            assertTrue(aside.renameTo(file))
        }
    }

    @Test
    fun truncatedShelfIsRestoredBeforeTheNextPageTurnIsSaved() {
        val repo = repositoryWithShelf()
        val damaged = shelf.truncate()

        repo.updateBookProgress("b0", 0, 50, 0.5f)

        assertAll(
            { assertEquals(listOf("b0", "b1", "b2"), repo.loadBooks().map { it.id }) },
            { assertEquals(0.5f, repo.loadBooks().firstOrNull()?.readingProgress) },
            { assertEquals(listOf(damaged), corruptCopies(dir, "bookshelf.json")) },
        )
    }

    @Test
    fun missingShelfIsRestored() {
        val repo = repositoryWithShelf()
        assertTrue(shelf.delete())
        assertEquals(3, repo.loadBooks().size)
        assertTrue(shelf.isFile)
    }

    @Test
    fun oneDamagedRecordDoesNotHideTheOthers() {
        val repo = repository()
        repo.saveBooks(AtomicStateWriteTests.sampleBooks(3))
        val damaged = JSONArray(shelf.readText()).apply { getJSONObject(1).remove("title") }.toString(2)
        shelf.writeText(damaged)

        assertEquals(listOf("b0", "b2"), repo.loadBooks().map { it.id })
        repo.updateBookProgress("b0", 0, 50, 0.5f)
        repeat(3) { repo.loadBooks() }

        assertEquals(listOf("b0", "b2"), repo.loadBooks().map { it.id })
        assertEquals(listOf(damaged), corruptCopies(dir, "bookshelf.json"))
    }

    @Test
    fun truncatedBookmarksAreRestored() {
        val repo = repository()
        repo.saveAllBookmarksPublic(listOf(BookmarkItem("bm1", "b0", 0, "", 0, "")))
        repo.loadAllBookmarksPublic()
        File(dir, "bookmarks.json").truncate()
        repo.addBookmark(BookmarkItem("bm2", "b0", 0, "", 5, ""))
        assertEquals(setOf("bm1", "bm2"), repo.loadAllBookmarksPublic().map { it.id }.toSet())
    }

    @Test
    fun truncatedSyncMetaKeepsTombstones() {
        val repo = repository()
        repo.saveDeletedBookTombstones(listOf(DeletedBookTombstone(id = "gone", deletedAtMs = 1_000L)))
        repo.loadDeletedBookTombstones()
        File(dir, "sync_meta.json").truncate()
        repo.saveSavedFolderTimestamps(mapOf("A" to 1L))
        assertEquals(listOf("gone"), repo.loadDeletedBookTombstones().map { it.id })
    }

    private val libraryFile get() = File(dir, "online_library.json")
    private val work = OnlineWorkRecord(sourceId = "1", sourceName = "來源", workUrl = "/w", title = "作品", inShelf = true)

    /** The shared instance keeps the first folder it sees, so tests need their own. */
    private fun openLibrary(): OnlineLibraryRepository = OnlineLibraryRepository::class.java
        .getDeclaredConstructor(File::class.java).apply { isAccessible = true }.newInstance(libraryFile)

    @Test
    fun truncatedOnlineLibraryIsRestored() {
        openLibrary().upsertWork(work)
        openLibrary()
        libraryFile.truncate()
        assertEquals(listOf(work.workKey), openLibrary().getAllWorks().map { it.workKey })
    }

    @Test
    fun unreadableOnlineLibraryKeepsItsWorksAndTheirShelfEntries() {
        val repo = repository()
        openLibrary().upsertWork(work, repo)
        val other = work.copy(workUrl = "/other")
        lateinit var library: OnlineLibraryRepository
        whileUnreadable(libraryFile) {
            library = openLibrary()
            library.reconcileAllWithBookshelf(repo)
            library.upsertWork(other, repo)
        }
        assertAll(
            { assertEquals(setOf(work.bookId, other.bookId), repo.loadBooks().map { it.id }.toSet()) },
            { assertEquals(setOf(work.workKey, other.workKey), library.getAllWorks().map { it.workKey }.toSet()) },
        )
        library.reconcileAllWithBookshelf(repo)
        assertEquals(setOf(work.workKey, other.workKey), openLibrary().getAllWorks().map { it.workKey }.toSet())
    }

    @Test
    fun nothingIsWrittenWhileTheShelfCannotBeRead() {
        val repo = repositoryWithShelf()
        val before = shelf.readText()
        val source = File(dir, "新書.txt").apply { writeText("第一章\n內容") }

        whileUnreadable(shelf) {
            repo.updateBookProgress("b0", 0, 50, 0.5f)
            repo.addTagsToBooks(setOf("b0"), listOf("標籤"))
            val import = runBlocking { repo.importBooksFromFiles(listOf(source)) { _, _, _ -> } }
            assertEquals(0 to 1, import.importedCount to import.failedCount)
        }

        assertEquals(before, shelf.readText())
        repo.updateBookProgress("b0", 0, 50, 0.5f)
        assertEquals(0.5f, repo.loadBooks().first().readingProgress)
    }

    @Test
    fun credentialsAreNeverCopied() {
        val repo = repository()
        repo.saveCloudSyncConfig(CloudSyncConfig(lastSyncTimeMs = 1L))
        repo.loadCloudSyncConfig()
        File(dir, "cloud_sync_config.json").truncate()
        repo.loadCloudSyncConfig()
        assertEquals(listOf("cloud_sync_config.json"), dir.list()!!.filter { it.startsWith("cloud_sync_config") })
    }

    // ---------------- Sync ----------------

    private fun syncedDevice(cloud: FakeCloud): Device {
        val device = Device(dir, "device_a", cloud)
        val p = device.import("P")
        device.import("D")
        device.repo.updateBookProgress(p.id, 0, 10, 0.10f)
        device.sync()
        return device
    }

    private fun cloud() = FakeCloud(File(dir, "cloud").apply { mkdirs() })

    @Test
    fun syncingADamagedShelfWithoutBackupTakesNothingFromTheCloud() {
        val cloud = cloud()
        val device = syncedDevice(cloud)
        val filesBefore = cloud.bookFiles()
        device.dataDir.listFiles { f -> f.name.startsWith("bookshelf.json.bak") }!!.forEach { it.delete() }
        File(device.dataDir, "bookshelf.json").truncate()

        device.sync()

        assertAll(
            { assertEquals(2, cloud.state().getJSONArray("books").length()) },
            { assertEquals(filesBefore, cloud.bookFiles()) },
            { assertEquals(2, device.repo.loadBooks().size) },
        )
    }

    @Test
    fun syncStopsWhenAStateFileCannotBeReadAtTheStart() = assertSyncStops { shelfFile, _, sync ->
        whileUnreadable(shelfFile, sync)
    }

    @Test
    fun syncStopsWhenAStateFileCannotBeReadAtTheWriteBack() = assertSyncStops { shelfFile, cloud, sync ->
        val aside = File(shelfFile.path + ".aside")
        cloud.duringStateDownload = {
            shelfFile.renameTo(aside)
            File(shelfFile, "occupied").mkdirs()
        }
        sync()
        shelfFile.deleteRecursively()
        aside.renameTo(shelfFile)
    }

    @Test
    fun syncStopsWhenTheShelfIsRestoredFromAnOlderBackupWhileItRuns() = assertSyncStops { shelfFile, cloud, sync ->
        // The backup is older than the last sync. Merging it as a local change would undo progress in the cloud.
        cloud.duringStateDownload = { shelfFile.truncate() }
        sync()
    }

    private fun assertSyncStops(run: (shelfFile: File, cloud: FakeCloud, sync: () -> Unit) -> Unit) {
        val cloud = cloud()
        val device = syncedDevice(cloud)
        val stateBefore = cloud.stateBytes()
        val filesBefore = cloud.bookFiles()
        var succeeded = true

        run(File(device.dataDir, "bookshelf.json"), cloud) { succeeded = device.trySync().isSuccess }

        assertAll(
            { assertFalse(succeeded, "應中止同步並回報失敗") },
            { assertArrayEquals(stateBefore, cloud.stateBytes(), "雲端紀錄不應改變") },
            { assertEquals(filesBefore, cloud.bookFiles(), "雲端書檔不應改變") },
            {
                device.sync()
                assertEquals(0.10f, device.progress("P") ?: -1f, 0.001f, "再同步一次後的進度")
                assertEquals(2, device.repo.loadBooks().size, "再同步一次後的書架")
            },
        )
    }
}
