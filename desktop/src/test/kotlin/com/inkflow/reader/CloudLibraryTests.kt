package com.inkflow.reader

import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.sync.CloudLibraryModel
import com.inkflow.reader.sync.CloudOnlyBook
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncManager
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertAll
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * The cloud library: books stay in the cloud until the user removes them, and the ones that are not on this
 * device's shelf can be listed, retrieved and deleted by hand.
 */
class CloudLibraryTests {

    /** Another device has synced A, B and C. This device has L; by default it syncs without book files. */
    private class Setup(private val root: File) {
        val cloudDir = File(root, "cloud").apply { mkdirs() }
        val fake = SyncOverwriteWindowTests.FakeCloud(cloudDir)
        val cloud = CloudStateRebuildTests.HookedCloud(fake)
        val other = SyncOverwriteWindowTests.Device(root, "device_b", fake).apply {
            listOf("A", "B", "C").forEach { import(it) }
            repo.updateBookProgress(book("A")!!.id, 0, 30, 0.30f)
            sync()
        }
        val dataDir = File(root, "this_data").apply { mkdirs() }
        val repo = AppRepository(
            dataDir,
            File(root, "this_cache").apply { mkdirs() },
            AppRepository.DeviceSettingsIdentity("this", "windows", "desktop", "this"),
        )
        val manager = CloudSyncManager(repo) { _, _ -> cloud }
        val config: CloudSyncConfig = SyncOverwriteWindowTests.CONFIG
        val local: BookItem = repo.importSingleLocalFile(
            File(root, "L.txt").apply { writeText("第一章 本機的書\n".repeat(40)) }
        ).also { repo.saveBooks(listOf(it)) }
        val model = CloudLibraryModel(
            list = { manager.listCloudOnlyBooks(config) {} },
            retrieve = { manager.retrieveCloudOnlyBook(config, it) {} },
            delete = { manager.deleteCloudOnlyBook(config, it) {} },
        )

        fun sync(bookFiles: Boolean = true) = runBlocking {
            manager.syncNow(config.copy(syncBookFiles = bookFiles), onConfigUpdated = {}, onProgress = {}).getOrThrow()
        }

        fun list(): List<CloudOnlyBook> = runBlocking { manager.listCloudOnlyBooks(config) {}.getOrThrow() }
        fun retrieve(book: CloudOnlyBook) = runBlocking { manager.retrieveCloudOnlyBook(config, book) {} }
        fun delete(book: CloudOnlyBook) = runBlocking { manager.deleteCloudOnlyBook(config, book) {} }
        fun listed(title: String): CloudOnlyBook = list().single { it.title == title }

        fun recordIds(): Set<String> {
            val books = fake.state().getJSONArray("books")
            return (0 until books.length()).map { books.getJSONObject(it).getString("id") }.toSet()
        }

        /** Takes the record out of the cloud state and leaves the file, as a rebuild does. */
        fun orphan(title: String): String {
            val id = other.book(title)!!.id
            val state = fake.state()
            val books = state.getJSONArray("books")
            val index = (0 until books.length()).first { books.getJSONObject(it).getString("id") == id }
            books.remove(index)
            File(cloudDir, STATE).writeText(state.toString())
            return "$id.txt"
        }

        fun shelf(): Set<String> = repo.loadBooks().map { it.id }.toSet()
        fun deletions() = cloud.changes.filter { it.startsWith("delete") }
    }

    @Test
    fun `the list shows cloud books that are not on this shelf`(@TempDir root: File) {
        val setup = Setup(root)
        val orphan = setup.orphan("C")
        File(setup.cloudDir, "books/_ext_some.pkg.apk").writeText("apk")
        File(setup.cloudDir, "books/notes.dat").writeText("not a book")
        setup.sync(bookFiles = false)

        val list = setup.list()

        assertAll(
            { assertEquals(setOf("A", "B", orphan), list.map { it.title }.toSet(), "本機已有的 L 與非書檔不應列出") },
            { assertTrue(list.all { it.fileInCloud && it.sizeBytes > 0L }) },
            { assertEquals(orphan, list.single { it.title == orphan }.fileName) },
            { assertEquals(emptyList<String>(), setup.deletions()) },
        )
    }

    @Test
    fun `books already on this shelf are not listed, also when imported separately`(@TempDir root: File) {
        val setup = Setup(root)
        val sameAsA = setup.repo.importSingleLocalFile(File(root, "A.txt"))
        setup.repo.saveBooks(listOf(sameAsA) + setup.repo.loadBooks())
        assertEquals(setOf("B", "C"), setup.list().map { it.title }.toSet())

        setup.sync()
        assertEquals(emptyList<CloudOnlyBook>(), setup.list(), "全部下載後清單應為空")
    }

    @Test
    fun `an empty cloud gives an empty list`(@TempDir root: File) {
        val cloud = SyncOverwriteWindowTests.FakeCloud(File(root, "cloud").apply { mkdirs() })
        val device = SyncOverwriteWindowTests.Device(root, "only", cloud)
        val manager = CloudSyncManager(device.repo) { _, _ -> cloud }

        val list = runBlocking { manager.listCloudOnlyBooks(SyncOverwriteWindowTests.CONFIG) {} }

        assertEquals(emptyList<CloudOnlyBook>(), list.getOrThrow())
    }

    @Test
    fun `a book deleted on a shelf is not offered while its removal is still on the way`(@TempDir root: File) {
        val setup = Setup(root)
        setup.sync()
        setup.repo.deleteBook(setup.repo.loadBooks().single { it.sourceFileName == "A.txt" }.id)

        assertEquals(emptyList<CloudOnlyBook>(), setup.list())
    }

    @Test
    fun `a record without a file is listed but cannot be retrieved`(@TempDir root: File) {
        val setup = Setup(root)
        File(setup.cloudDir, "books/${setup.other.book("A")!!.id}.txt").delete()

        val a = setup.listed("A")

        assertFalse(a.fileInCloud)
        assertTrue(setup.retrieve(a).isFailure)
        assertEquals(setOf(setup.local.id), setup.shelf())
    }

    @Test
    fun `deleting needs a confirmation, then removes file and record and nothing else`(@TempDir root: File) = runBlocking {
        val setup = Setup(root)
        val stateBefore = setup.fake.stateBytes()
        val filesBefore = setup.fake.bookFiles()
        setup.model.refresh()
        val a = setup.model.state.value.books!!.single { it.title == "A" }

        setup.model.askDelete(a)
        assertEquals(a, setup.model.state.value.pendingDelete)
        setup.model.cancelDelete()
        setup.model.confirmDelete()
        assertAll(
            "未確認",
            { assertNull(setup.model.state.value.pendingDelete) },
            { assertEquals(emptyList<String>(), setup.cloud.changes) },
            { assertArrayEquals(stateBefore, setup.fake.stateBytes()) },
        )

        setup.model.askDelete(a)
        assertEquals(emptyList<String>(), setup.cloud.changes, "只開啟確認時不得改動雲端")
        setup.model.confirmDelete()
        val before = JSONObject(String(stateBefore, Charsets.UTF_8))
        val after = setup.fake.state()
        assertAll(
            "確認後",
            { assertFalse(setup.model.state.value.isError, setup.model.state.value.message) },
            { assertEquals(setOf("B", "C"), setup.model.state.value.books!!.map { it.title }.toSet()) },
            { assertEquals(filesBefore - a.fileName, setup.fake.bookFiles()) },
            { assertFalse(a.id in setup.recordIds()) },
            { assertEquals(2, setup.recordIds().size) },
            { assertEquals(before.keySet(), after.keySet(), "其他資料應保留") },
            { assertEquals(0, after.getJSONArray("deletedBooks").length(), "不得留下會刪除其他裝置副本的刪除紀錄") },
        )
    }

    @Test
    fun `a deleted book stays gone here and copies on other devices are kept`(@TempDir root: File) {
        val setup = Setup(root)
        setup.sync(bookFiles = false)
        val a = setup.listed("A")
        setup.delete(a).getOrThrow()

        setup.sync(bookFiles = false)
        setup.sync()
        assertFalse(a.id in setup.recordIds())
        assertFalse(a.fileName in setup.fake.bookFiles())

        setup.other.sync()
        assertTrue(File(setup.other.book("A")!!.localPath).exists(), "其他裝置的副本不受影響")
        assertEquals(0.30f, setup.other.progress("A")!!, 0.001f)
    }

    @Test
    fun `an orphaned file can be deleted`(@TempDir root: File) {
        val setup = Setup(root)
        val orphan = setup.orphan("C")
        val state = setup.fake.stateBytes()

        setup.delete(setup.listed(orphan)).getOrThrow()

        assertFalse(orphan in setup.fake.bookFiles())
        assertArrayEquals(state, setup.fake.stateBytes(), "沒有紀錄可移除時不必改寫狀態檔")
    }

    @Test
    fun `a delete that fails halfway leaves the book listed and can be repeated`(@TempDir root: File) {
        val setup = Setup(root)
        val a = setup.listed("A")

        setup.cloud.failUpload = { it == STATE }
        assertTrue(setup.delete(a).isFailure)
        assertTrue(a.fileName in setup.fake.bookFiles(), "紀錄移除失敗時不得先刪書檔")
        assertTrue(a.id in setup.recordIds())

        setup.cloud.failUpload = { false }
        setup.cloud.failDelete = true
        assertTrue(setup.delete(a).isFailure)
        val remaining = setup.list().single { it.fileName == a.fileName }

        setup.cloud.failDelete = false
        setup.delete(remaining).getOrThrow()
        assertFalse(a.fileName in setup.fake.bookFiles())
    }

    @Test
    fun `a book that reached this shelf since it was listed is not deleted`(@TempDir root: File) {
        val setup = Setup(root)
        val a = setup.listed("A")
        setup.sync()
        setup.cloud.changes.clear()

        assertTrue(setup.delete(a).isFailure)

        assertEquals(emptyList<String>(), setup.cloud.changes)
        assertTrue(a.fileName in setup.fake.bookFiles())
    }

    @Test
    fun `a retrieved book keeps its cloud data and leaves the list`(@TempDir root: File) {
        val setup = Setup(root)
        val a = setup.listed("A")

        val book = setup.retrieve(a).getOrThrow()

        val onShelf = setup.repo.loadBooks().single { it.id == book.id }
        assertAll(
            { assertEquals(setOf(setup.local.id, a.id), setup.shelf()) },
            { assertEquals("A", onShelf.title) },
            { assertEquals(0.30f, onShelf.readingProgress, 0.001f) },
            { assertEquals(File(root, "A.txt").readText(), File(onShelf.localPath).readText()) },
            { assertEquals(setOf("B", "C"), setup.list().map { it.title }.toSet()) },
            { assertEquals(emptyList<String>(), setup.cloud.changes, "取回不改動雲端") },
        )
    }

    @Test
    fun `a retrieved orphan gets its record back with the next sync`(@TempDir root: File) {
        val setup = Setup(root)
        val orphan = setup.orphan("C")

        val book = setup.retrieve(setup.listed(orphan)).getOrThrow()

        assertAll(
            { assertTrue(book.id in setup.shelf()) },
            { assertEquals(orphan, book.title) },
            { assertEquals(File(root, "C.txt").readText(), File(book.localPath).readText()) },
            { assertFalse(setup.list().any { it.fileName == orphan }) },
        )
        val files = setup.fake.bookFiles()
        setup.sync()
        assertTrue(book.id in setup.recordIds())
        assertEquals(files + "${setup.local.id}.txt", setup.fake.bookFiles(), "不應重複上傳取回的書")
        assertEquals(emptyList<CloudOnlyBook>(), setup.list())
    }

    @Test
    fun `an orphan deleted here before can be retrieved and is not deleted again`(@TempDir root: File) {
        val setup = Setup(root)
        val source = File(root, "C.txt")
        val mine = setup.repo.importSingleLocalFile(source)
        setup.repo.saveBooks(listOf(mine) + setup.repo.loadBooks())
        setup.repo.deleteBook(mine.id)
        val orphan = setup.orphan("C")

        val book = setup.retrieve(setup.listed(orphan)).getOrThrow()
        repeat(2) { setup.sync() }

        assertTrue(book.id in setup.shelf())
        assertTrue(orphan in setup.fake.bookFiles())
    }

    @Test
    fun `nothing is listed or deleted when the cloud state is corrupt or the files cannot be read`(@TempDir root: File) =
        runBlocking {
            val setup = Setup(root)
            val a = setup.listed("A")
            val valid = setup.fake.stateBytes()

            File(setup.cloudDir, STATE).writeBytes(valid.copyOf(valid.size / 2))
            assertTrue(setup.manager.listCloudOnlyBooks(setup.config) {}.isFailure)
            assertTrue(setup.delete(a).isFailure)

            File(setup.cloudDir, STATE).writeBytes(valid)
            setup.cloud.failList = true
            setup.model.refresh()
            assertTrue(setup.model.state.value.isError)
            assertNull(setup.model.state.value.books, "讀取失敗不得顯示成空清單")
            assertTrue(setup.delete(a).isFailure)

            assertEquals(emptyList<String>(), setup.cloud.changes)
        }

    @Test
    fun `nothing is listed while this shelf cannot be read`(@TempDir root: File) {
        val setup = Setup(root)
        val a = setup.listed("A")
        val shelfFile = File(setup.dataDir, "bookshelf.json")
        val aside = File(root, "aside.json")
        assertTrue(shelfFile.renameTo(aside))
        File(shelfFile, "occupied").mkdirs()

        val listed = runBlocking { setup.manager.listCloudOnlyBooks(setup.config) {} }
        val deleted = setup.delete(a)
        shelfFile.deleteRecursively()
        aside.renameTo(shelfFile)

        assertTrue(listed.isFailure, "讀不到書架時，所有雲端的書都會像是只存在雲端")
        assertTrue(deleted.isFailure)
        assertEquals(emptyList<String>(), setup.cloud.changes)
        assertEquals(setOf(setup.local.id), setup.shelf())
    }

    private companion object {
        const val STATE = "sync_state.json"
    }
}
