package com.inkflow.reader.sync

import android.app.Application
import android.net.Uri
import com.inkflow.reader.ReadifyApplication
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.SafeJsonFile
import com.inkflow.reader.data.StateSaveException
import com.inkflow.reader.data.deletionProblem
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.BookmarkItem
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.Collections
import kotlin.concurrent.thread

/**
 * What becomes of a change made while a sync is running, and of a deletion that cannot be recorded.
 * The desktop version has the same scenarios, and iOS has them in UserActionWriteFailureTests.
 * Tests named KNOWN DEFECT record what happens today, not what should happen; whoever fixes it has to change them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = ReadifyApplication::class, sdk = [36])
class SyncRaceAndDeletionTest {

    /** A cloud in a folder. */
    private class FolderCloud(val root: File) : CloudStorageClient {
        val calls = mutableListOf<String>()
        /** Called before and after every call. */
        var onCall: (call: String) -> Unit = {}

        private fun <T> call(name: String, action: () -> T): Result<T> = runCatching {
            onCall("before $name")
            calls += name
            action().also { onCall("after $name") }
        }

        private fun file(path: String) = File(root, path)

        override val providerType = CloudProviderType.WEBDAV
        override suspend fun testConnection() = Result.success("OK")
        override suspend fun ensureRootFolder() = call("folder") { file("books").mkdirs(); Unit }
        override suspend fun listFiles(subFolder: String) = call("list $subFolder") {
            file(subFolder).listFiles().orEmpty().map { RemoteFileEntry(it.name, it.length(), isDirectory = it.isDirectory) }
        }
        override suspend fun downloadBytes(remotePath: String) = call("read $remotePath") {
            file(remotePath).takeIf { it.isFile }?.readBytes()
        }
        override suspend fun uploadBytes(remotePath: String, data: ByteArray, contentType: String) =
            call("write $remotePath") { file(remotePath).writeBytes(data) }
        override suspend fun downloadFile(remotePath: String, destFile: File) = call("download $remotePath") {
            file(remotePath).takeIf { it.isFile }?.copyTo(destFile, overwrite = true) != null
        }
        override suspend fun uploadFile(remotePath: String, sourceFile: File, contentType: String) =
            call("upload $remotePath") { sourceFile.copyTo(file(remotePath), overwrite = true); Unit }
        override suspend fun deleteFile(remotePath: String) = call("delete $remotePath") { file(remotePath).delete(); Unit }
    }

    @get:Rule
    val temp = TemporaryFolder()

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val dataDir: File get() = app.filesDir
    private val cacheDir: File get() = app.cacheDir
    private lateinit var cloud: FolderCloud
    private lateinit var repo: AppRepository

    private fun startOver() {
        dataDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        cloud = FolderCloud(temp.newFolder())
        reopenApp()
    }

    private fun reopenApp() {
        forgetSingletons()
        repo = AppRepository(app)
    }

    /** These keep the data, and the folder, of the app that created them. */
    @After
    fun forgetSingletons() {
        for (type in listOf(OnlineLibraryRepository::class.java, ExtensionManager::class.java)) {
            type.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        }
        SafeJsonFile.forgetSessionForTest()
    }

    private fun online() = OnlineLibraryRepository.getInstance(app)

    private fun importBook(name: String) {
        val source = File(temp.root, "$name.txt").apply { writeBytes(text(name)) }
        val result = runBlocking { repo.importBooksFromUris(listOf(Uri.fromFile(source))) { _, _, _ -> } }
        same("匯入", 1, result.importedCount)
    }

    private fun same(label: String, expected: Any?, actual: Any?) = assertEquals(label, expected, actual)

    /** The sync reads the local data again right before it saves, and keeps what has changed since it started. */
    @Test
    fun `changes made while a sync is running are kept`() {
        for (call in listOf("after read $STATE", "after list books")) {
            same(call, allChanges, keptWhenMadeAt(call))
        }
    }

    @Test
    fun `a book deleted while a sync is running is gone everywhere after that sync`() {
        syncedShelf()
        cloud.onCall = { if (it == "after read $STATE") repo.deleteBook("A") }
        sync("同步中刪書")
        cloud.onCall = {}
        assertBookIsGoneEverywhere("同步中刪書")
        same("刪除紀錄", listOf("A"), repo.loadDeletedBookTombstones().map { it.id })
        same("下載", 0, sync("下一次同步").downloadedBooks)
        assertBookIsGoneEverywhere("下一次同步")
    }

    @Test
    fun `a book imported while a sync is running stays and is uploaded by the next sync`() {
        syncedShelf()
        cloud.onCall = { if (it == "after read $STATE") importBook("N") }
        sync("同步中匯入")
        cloud.onCall = {}
        val imported = repo.loadBooks().single { it.sourceFileName == "N.txt" }.id
        same("雲端紀錄", setOf("A", "keep", imported), recorded("books"))
        same("上傳", 1, sync("下一次同步").uploadedBooks)
        same("書架", setOf("A", "keep", imported), shelf())
        same("雲端", setOf("A.txt", "keep.txt", "$imported.txt"), File(cloud.root, "books").list().orEmpty().toSet())
    }

    /** The first sync of a device that has the same books under ids of its own replaces those with the ids in the cloud. */
    @Test
    fun `changes made while a sync replaces the book ids are kept`() {
        syncedShelf()
        dataDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        reopenApp()
        repo.saveCloudSyncConfig(CONFIG)
        listOf("A", "keep").forEach(::importBook)
        fun localId(name: String) = repo.loadBooks().single { it.sourceFileName == "$name.txt" }.id
        same("自己的 ID", emptySet<String>(), shelf() intersect setOf("A", "keep"))

        cloud.onCall = {
            if (it == "after read $STATE") {
                repo.updateBookProgress(localId("A"), 0, 50, 0.5f)
                repo.addBookmark(bookmark("new").copy(bookId = localId("A")))
                repo.deleteBook(localId("keep"))
            }
        }
        sync("換 ID")
        cloud.onCall = {}
        repeat(2) {
            same("書架", setOf("A"), shelf())
            same("進度", 0.5f, book("A")?.readingProgress)
            same("書籤", mapOf("mark" to "A", "new" to "A"), repo.loadAllBookmarksPublic().associate { it.id to it.bookId })
            same("雲端紀錄", setOf("A"), recorded("books"))
            same("雲端書檔", setOf("A.txt"), File(cloud.root, "books").list().orEmpty().toSet())
            sync("下一次同步")
        }
    }

    /** Empty because the file and its backups are damaged, not because the books were deleted. */
    @Test
    fun `a sync stops before it saves anything if the shelf was damaged while it was running`() {
        syncedShelf()
        val stateBefore = File(cloud.root, STATE).readText()
        cloud.onCall = {
            if (it == "after read $STATE") {
                dataDir.listFiles { f -> f.name.startsWith("$SHELF.bak") }.orEmpty().forEach { f -> f.delete() }
                File(dataDir, SHELF).writeText("[{\"id\":")
            }
        }
        same("中止", true, trySync().isFailure)
        cloud.onCall = {}
        same("沒有寫出空書架", false, File(dataDir, SHELF).exists())
        same("雲端紀錄", stateBefore, File(cloud.root, STATE).readText())
        same("雲端刪檔", emptyList<String>(), deletions())
        same("書檔", true, bookFile("A").exists() && bookFile("keep").exists())

        sync("下一次同步")
        same("書架", setOf("A", "keep"), shelf())
    }

    @Test
    fun `deleting every book while a sync is running is a deletion and does not stop it`() {
        syncedShelf()
        cloud.onCall = { if (it == "after read $STATE") repo.deleteBooks(shelf()) }
        sync("全部刪除")
        cloud.onCall = {}
        sync("下一次同步")
        same("書架", emptySet<String>(), shelf())
        same("雲端紀錄", emptySet<String>(), recorded("books"))
        same("雲端書檔", 0, File(cloud.root, "books").list().orEmpty().size)
    }

    /** These run in parallel with every step of the syncs, including the one that saves the result. */
    @Test
    fun `changes and syncs running at the same time neither block each other nor lose anything`() {
        syncedShelf()
        val rounds = 0 until 20
        // Imported first, because an import saves the shelf it read when it started.
        rounds.forEach { importBook("temp$it") }
        val temps = repo.loadBooks().filter { it.sourceFileName.startsWith("temp") }.map { it.id }
        val failures = Collections.synchronizedList(mutableListOf<Throwable>())
        val edits = listOf<(Int) -> Unit>(
            { repo.addTagsToBooks(setOf("A"), listOf("標籤$it")) },
            { repo.addBookmark(bookmark("new$it")) },
            { repo.createFolder("資料夾$it") },
            { repo.moveBooksToFolder(setOf("keep"), "資料夾$it") },
            { repo.deleteBook(temps[it]) },
        ).map { edit ->
            thread(isDaemon = true) { runCatching { rounds.forEach(edit) }.onFailure { failures += it } }
        }
        val syncs = thread(isDaemon = true) {
            runCatching { while (edits.any { it.isAlive }) trySync().getOrThrow() }.onFailure { failures += it }
        }
        val deadline = System.currentTimeMillis() + 120_000
        (edits + syncs).forEach { it.join(maxOf(1L, deadline - System.currentTimeMillis())) }
        same("卡住", 0, (edits + syncs).count { it.isAlive })
        same("失敗", emptyList<Throwable>(), failures)

        sync("最後一次同步")
        same("標籤", rounds.map { "標籤$it" }.toSet(), book("A")?.tags?.toSet())
        same("書籤", rounds.map { "new$it" }.toSet() + "mark", bookmarks())
        same("資料夾", rounds.map { "資料夾$it" }.toSet() + "舊", repo.loadSavedFolders())
        same("移書", "資料夾${rounds.last}", book("keep")?.folderPath)
        same("書架", setOf("A", "keep"), shelf())
        same("雲端紀錄", setOf("A", "keep"), recorded("books"))
    }

    // ---- From here on the same as in the desktop version ----

    private fun text(name: String) = "第一章 $name\n內文\n".repeat(40).toByteArray()
    private fun bookFile(id: String) = File(repo.getBooksDir(), "$id.txt")
    private fun bookmark(id: String) =
        BookmarkItem(id = id, bookId = "A", chapterIndex = 0, chapterTitle = "第一章", charOffset = 5, preview = id, createdAt = 1000L)

    private fun trySync(config: CloudSyncConfig = CONFIG) = runBlocking {
        CloudSyncManager(repo) { _, _ -> cloud }.syncNow(config, onConfigUpdated = {}, onProgress = {})
    }

    /** A sync that finds nothing wrong, neither now nor after the app is reopened. */
    private fun sync(label: String, config: CloudSyncConfig = CONFIG): SyncReport {
        val report = trySync(config).getOrThrow()
        same("$label：異常", emptyList<String>(), report.errors)
        same("$label：異常數", 0, repo.loadCloudSyncConfig().lastSyncErrorCount)
        return report
    }

    /** Books A and "keep" in the folder 舊, with a bookmark in A, all of it synced. */
    private fun syncedShelf() {
        startOver()
        repo.saveCloudSyncConfig(CONFIG)
        repo.saveBooks(listOf("A", "keep").map { id ->
            bookFile(id).writeBytes(text(id))
            BookItem(
                id = id, title = "書 $id", format = BookFormat.TXT, localPath = bookFile(id).absolutePath,
                folderPath = "舊", sourceFileName = "$id.txt", addedTime = 1000L, lastReadTime = 1000L,
                fileSizeBytes = bookFile(id).length(), contentHash = repo.computeFastFingerprint(bookFile(id)),
            )
        })
        repo.saveSavedFolderTimestamps(mapOf("舊" to 1000L))
        repo.addBookmark(bookmark("mark"))
        sync("準備")
        same("準備", setOf("A", "keep"), recorded("books"))
        same("準備", setOf("mark"), recorded("bookmarks"))
        cloud.calls.clear()
    }

    private fun shelf() = repo.loadBooks().map { it.id }.toSet()
    private fun book(id: String) = repo.loadBooks().find { it.id == id }
    private fun bookmarks() = repo.loadAllBookmarksPublic().map { it.id }.toSet()
    private fun recorded(key: String): Set<String> {
        val items = JSONObject(File(cloud.root, STATE).readText()).getJSONArray(key)
        return (0 until items.length()).map { items.getJSONObject(it).getString("id") }.toSet()
    }
    private fun deletions() = cloud.calls.filter { it.startsWith("delete ") }
    private fun downloads() = cloud.calls.count { it == "download books/A.txt" }

    private fun assertBookIsKept(label: String) {
        same("$label：書架", setOf("A", "keep"), shelf())
        same("$label：書檔", String(text("A")), bookFile("A").readText())
        same("$label：書籤", setOf("mark"), bookmarks())
        same("$label：雲端紀錄", setOf("A", "keep"), recorded("books"))
        same("$label：雲端刪檔", emptyList<String>(), deletions())
    }

    private fun assertBookIsGoneEverywhere(label: String) {
        same("$label：書架", setOf("keep"), shelf())
        same("$label：書檔", false, bookFile("A").exists())
        same("$label：書籤", emptySet<String>(), bookmarks())
        same("$label：雲端紀錄", setOf("keep"), recorded("books"))
        same("$label：雲端書籤", emptySet<String>(), recorded("bookmarks"))
        same("$label：雲端刪檔", listOf("delete books/A.txt"), deletions())
    }

    // ---------------- Changes while a sync is running ----------------

    private inner class Change(val label: String, val make: () -> Unit, val isKept: () -> Boolean)

    private val changes = listOf(
        Change("刪書", { repo.deleteBook("A") }, {
            "A" !in shelf() && "A" !in recorded("books") && !File(cloud.root, "books/A.txt").exists()
        }),
        Change("加書籤", { repo.addBookmark(bookmark("new")) }, { "new" in bookmarks() }),
        Change("刪書籤", { repo.deleteBookmark("mark") }, { "mark" !in bookmarks() }),
        Change("文字進度", { repo.updateBookProgress("A", 0, 50, 0.5f) }, { book("A")?.readingProgress == 0.5f }),
        Change("頁面進度", { repo.updateVisualBookProgress("A", 3, 0.5f) }, { book("A")?.lastPageIndex == 3 }),
        Change("標為已讀", { repo.setBooksReadStatus(setOf("A"), true) }, { book("A")?.isRead == true }),
        Change("標籤", { repo.updateBookTags("A", listOf("標籤")) }, { book("A")?.tags == listOf("標籤") }),
        Change("建資料夾", { repo.createFolder("新") }, { "新" in repo.loadSavedFolders() }),
        Change("移書", { repo.moveBooksToFolder(setOf("A"), "新") }, { book("A")?.folderPath == "新" }),
        Change("資料夾改名", { repo.renameFolder("舊", "新") }, {
            book("A")?.folderPath == "新" && repo.loadSavedFolders() == setOf("新")
        }),
        Change("解散資料夾", { repo.deleteFolder("舊", false) }, {
            book("A")?.folderPath == "" && repo.loadSavedFolders().isEmpty()
        }),
        Change("刪資料夾連同書籍", { repo.deleteFolder("舊", true) }, {
            shelf().isEmpty() && repo.loadSavedFolders().isEmpty() && recorded("books").isEmpty()
        }),
        Change("匯入", { importBook("N") }, { repo.loadBooks().any { it.sourceFileName == "N.txt" } }),
        Change("線上作品加入書架", { online().upsertWork(WORK, repo) }, { WORK.bookId in shelf() }),
    )

    /** Makes each change right after [call] of a sync, and returns those that are still there one more sync later. */
    private fun keptWhenMadeAt(call: String): List<String> = changes.filter { change ->
        syncedShelf()
        var isMade = false
        cloud.onCall = {
            if (it == call && !isMade) {
                isMade = true
                change.make()
            }
        }
        sync("${change.label}，同步中")
        cloud.onCall = {}
        same("${change.label}：有執行", true, isMade)
        sync("${change.label}，下一次同步")
        change.isKept()
    }.map { it.label }

    private val allChanges = changes.map { it.label }

    /** Also shows that every isKept is true when the change is kept. */
    @Test
    fun `changes made between two syncs are kept`() {
        for (change in changes) {
            syncedShelf()
            same("${change.label}：原本沒有", false, change.isKept())
            change.make()
            repeat(2) {
                sync(change.label)
                same("${change.label}，第 ${it + 1} 次同步", true, change.isKept())
            }
        }
    }

    @Test
    fun `changes made after the sync has saved its result are kept`() =
        same("開始上傳紀錄時", allChanges, keptWhenMadeAt("before write $STATE"))

    // ---------------- Deletions that cannot be recorded ----------------

    /** Makes writing [files] fail before they are replaced, which is what a full disk does. */
    private fun blocking(files: List<String>, action: () -> Unit) {
        files.forEach { File(dataDir, "$it.tmp/occupied").mkdirs() }
        try {
            action()
        } finally {
            files.forEach { File(dataDir, "$it.tmp").deleteRecursively() }
        }
    }

    private fun assertCannotBeSaved(label: String, action: () -> Unit) {
        val error = runCatching(action).exceptionOrNull()
        same("$label：$error", true, error is StateSaveException)
    }

    /** Nothing was deleted, and the user is told so. */
    private fun assertNotDeleted(label: String, advice: String = "請確認儲存空間", action: () -> Unit) {
        val problem = deletionProblem(action).orEmpty()
        same("$label：$problem", true, problem.startsWith("沒有刪除：") && advice in problem)
    }

    private fun assertDeleted(label: String, action: () -> Unit) = same(label, null, deletionProblem(action))

    @Test
    fun `a book is kept if its deletion cannot be recorded`() {
        for (files in listOf(listOf(META), STATE_FILES)) {
            syncedShelf()
            blocking(files) { assertNotDeleted("$files") { repo.deleteBook("A") } }
            assertBookIsKept("$files")
            same("$files：刪除紀錄", 0, repo.loadDeletedBookTombstones().size)
            same("$files：書籤刪除紀錄", emptySet<String>(), repo.loadDeletedBookmarkIds())

            same("$files：下載", 0, sync("$files").downloadedBooks)
            assertBookIsKept("$files，同步後")

            assertDeleted("$files，再刪一次") { repo.deleteBook("A") }
            sync("$files，再刪一次")
            assertBookIsGoneEverywhere("$files，再刪一次")
        }
    }

    /** One record for all books of a selection: either all of them are deleted or none. */
    @Test
    fun `no book of a selection is deleted if the deletions cannot be recorded`() {
        syncedShelf()
        blocking(listOf(META)) { assertNotDeleted("多選") { repo.deleteBooks(setOf("A", "keep")) } }
        assertBookIsKept("多選")
        sync("多選")
        assertBookIsKept("多選，同步後")
    }

    @Test
    fun `no sync downloads the book again while its deletion still cannot be recorded`() {
        syncedShelf()
        blocking(listOf(META)) {
            assertNotDeleted("刪書") { repo.deleteBook("A") }
            repeat(2) {
                same("第 ${it + 1} 次同步沒有回報", true, trySync().exceptionOrNull() is StateSaveException)
                same("異常數", 1, repo.loadCloudSyncConfig().lastSyncErrorCount)
                same("下載", 0, downloads())
                assertBookIsKept("第 ${it + 1} 次同步")
            }
        }
        sync("恢復後")
        assertBookIsKept("恢復後")
    }

    /** As when a book is opened. */
    @Test
    fun `a sync without book files keeps the book whose deletion could not be recorded`() {
        syncedShelf()
        blocking(listOf(META)) { assertNotDeleted("刪書") { repo.deleteBook("A") } }
        for (files in listOf(false, false, true)) {
            sync("含書檔：$files", CONFIG.copy(syncBookFiles = files))
            assertBookIsKept("含書檔：$files")
        }
    }

    /** The app is closed after the deletion is recorded, but before anything is deleted. */
    @Test
    fun `a deletion that is only recorded is completed by the next sync`() {
        syncedShelf()
        repo.saveDeletedBookTombstones(
            listOf(DeletedBookTombstone(id = "A", remoteFileName = "A.txt", deletedAtMs = System.currentTimeMillis()))
        )
        reopenApp()
        same("書架", setOf("A", "keep"), shelf())
        sync("重開後")
        assertBookIsGoneEverywhere("重開後")
    }

    /** Nobody deleted this book in the app, so the cloud still has it. */
    @Test
    fun `a book whose file is missing is downloaded again`() {
        syncedShelf()
        same("刪掉書檔", true, bookFile("A").delete())
        reopenApp()
        same("書架", setOf("keep"), shelf())
        sync("重開後")
        assertBookIsKept("重開後")
    }

    /** Makes reading and writing [name] fail, as when another program holds the file. */
    private fun unreadable(name: String, action: () -> Unit) {
        val file = File(dataDir, name)
        val aside = File(dataDir, "aside")
        same("移開", true, file.renameTo(aside) && file.mkdirs())
        try {
            action()
        } finally {
            same("移回", true, file.delete() && aside.renameTo(file))
        }
    }

    /** Writes to a file that cannot be read are dropped without an error. */
    @Test
    fun `a book is kept if the deletions or the shelf cannot be read`() {
        for (file in listOf(META, SHELF)) {
            syncedShelf()
            unreadable(file) {
                assertNotDeleted(file, "請稍後再試") { repo.deleteBook("A") }
                same("$file：讀不到時同步應中止", true, trySync().isFailure)
            }
            assertBookIsKept(file)
            sync("$file，恢復後")
            assertBookIsKept("$file，恢復後")
            assertDeleted("$file，再刪一次") { repo.deleteBook("A") }
            sync("$file，再刪一次")
            assertBookIsGoneEverywhere("$file，再刪一次")
        }
    }

    @Test
    fun `a folder is kept with its books if their deletion cannot be recorded`() {
        syncedShelf()
        blocking(listOf(META)) { assertNotDeleted("刪資料夾") { repo.deleteFolder("舊", true) } }
        for (label in listOf("刪資料夾", "同步後")) {
            assertBookIsKept(label)
            same("$label：資料夾", setOf("舊"), repo.loadSavedFolders())
            same("$label：書的資料夾", "舊", book("A")?.folderPath)
            sync(label)
        }
        assertDeleted("再刪一次") { repo.deleteFolder("舊", true) }
        sync("再刪一次")
        same("書架", emptySet<String>(), shelf())
        same("資料夾", emptySet<String>(), repo.loadSavedFolders())
        same("雲端紀錄", emptySet<String>(), recorded("books"))
    }

    // ---------------- Deleting on a full disk ----------------

    private fun extractedPages() = File(cacheDir, "cbr_cache/A")

    private fun extractPages() {
        extractedPages().mkdirs()
        File(extractedPages(), "page_00000.jpg").writeBytes(text("page"))
    }

    /** Deletions can only be recorded while [hasRoom]. Returns the number of attempts so far. */
    private fun fullDisk(hasRoom: () -> Boolean): () -> Int {
        var attempts = 0
        val write = repo.writeSyncMetaFile
        repo.writeSyncMetaFile = { file, text ->
            attempts++
            same("刪除紀錄存好之前書檔還在", true, bookFile("A").exists())
            if (!hasRoom()) throw StateSaveException(file, IOException("No space left on device"))
            write(file, text)
        }
        return { attempts }
    }

    @Test
    fun `the extracted pages of a book make room to record its deletion`() {
        for (ids in listOf(setOf("A"), setOf("A", "keep"))) {
            syncedShelf()
            extractPages()
            val attempts = fullDisk { !extractedPages().exists() }
            assertDeleted("$ids") { repo.deleteBooks(ids) }
            same("$ids：嘗試次數", 2, attempts())
            same("$ids：刪除紀錄", ids, repo.loadDeletedBookTombstones().map { it.id }.toSet())
            reopenApp()
            sync("$ids")
            same("$ids：書架", setOf("A", "keep") - ids, shelf())
            same("$ids：雲端紀錄", setOf("A", "keep") - ids, recorded("books"))
            same("$ids：雲端刪檔", ids.size, deletions().size)
        }
    }

    @Test
    fun `a book is kept if its extracted pages do not make enough room`() {
        syncedShelf()
        extractPages()
        val attempts = fullDisk { false }
        assertNotDeleted("刪書") { repo.deleteBook("A") }
        same("嘗試次數", 2, attempts())
        same("解壓快取可以再產生", false, extractedPages().exists())
        assertBookIsKept("刪書")
        reopenApp()
        sync("刪書")
        assertBookIsKept("同步後")
    }

    /** Nothing can bring the books back, and deleting them is how the user makes room. */
    @Test
    fun `without a cloud books are deleted even if that cannot be recorded`() {
        syncedShelf()
        repo.saveCloudSyncConfig(CloudSyncConfig())
        blocking(listOf(META)) { assertDeleted("寫不進去") { repo.deleteBook("A") } }
        same("書架", setOf("keep"), shelf())
        same("書檔", false, bookFile("A").exists())
        same("書籤", emptySet<String>(), bookmarks())
        unreadable(META) { assertDeleted("讀不到") { repo.deleteBook("keep") } }
        same("書架", emptySet<String>(), shelf())
        same("雲端刪檔", emptyList<String>(), deletions())
    }

    /** The user may switch back to a cloud that is signed in but not selected; damaged settings may name one. */
    @Test
    fun `a cloud that is not selected or cannot be determined also needs the record`() {
        val google = CloudSyncConfig(googleDrive = GoogleDriveConfig(refreshToken = "test"))
        same("未選用", false, google.isActiveProviderConfigured)
        for ((label, prepare) in listOf<Pair<String, () -> Unit>>(
            "未選用" to { repo.saveCloudSyncConfig(google) },
            "設定檔損壞" to { File(dataDir, "cloud_sync_config.json").writeText("{") },
        )) {
            syncedShelf()
            prepare()
            blocking(listOf(META)) { assertNotDeleted(label) { repo.deleteBook("A") } }
            assertBookIsKept(label)
        }
    }

    /** The deletion is recorded, and that is enough. */
    @Test
    fun `a deletion that only the shelf or the bookmarks miss is completed by the next sync`() {
        for (file in listOf(SHELF, BOOKMARKS)) {
            syncedShelf()
            blocking(listOf(file)) { assertCannotBeSaved(file) { repo.deleteBook("A") } }
            same("$file：書架", setOf("keep"), shelf())
            sync(file)
            assertBookIsGoneEverywhere(file)
        }
    }

    /** Like a book, a bookmark is only removed once its deletion is recorded. */
    @Test
    fun `a bookmark stays if its deletion cannot be recorded and goes if only the bookmarks cannot be written`() {
        syncedShelf()
        blocking(listOf(META)) { assertCannotBeSaved(META) { repo.deleteBookmark("mark") } }
        same("書籤還在", setOf("mark"), bookmarks())
        blocking(listOf(BOOKMARKS)) { assertCannotBeSaved(BOOKMARKS) { repo.deleteBookmark("mark") } }
        same("還在清單上", setOf("mark"), bookmarks())
        sync("刪書籤")
        same("本機", emptySet<String>(), bookmarks())
        same("雲端", emptySet<String>(), recorded("bookmarks"))
    }

    // ---------------- Online works ----------------

    private fun syncedShelfWithOnlineWork() {
        syncedShelf()
        online().upsertWork(WORK, repo)
        sync("加入線上作品")
        same("加入", true, WORK.bookId in shelf())
    }

    /** From the shelf, and from the page of the work. */
    private val waysToDeleteTheWork = listOf<Pair<String, () -> Unit>>(
        "書架" to { repo.deleteBook(WORK.bookId) },
        "作品頁" to { online().setInShelf(online().getWork(WORK.workKey)!!, inShelf = false, appRepository = repo) },
    )

    @Test
    fun `an online work is kept if its deletion cannot be saved`() {
        for ((way, delete) in waysToDeleteTheWork) {
            for ((cause, failing) in listOf<Pair<String, (() -> Unit) -> Unit>>(
                "寫不進去" to { action -> blocking(listOf(ONLINE), action) },
                "讀不到" to { action ->
                    unreadable(ONLINE) {
                        // The file is only read once per start.
                        reopenApp()
                        action()
                    }
                },
            )) {
                if (way == "作品頁" && cause == "讀不到") continue // The page cannot be opened from the shelf then.
                val label = "$way，$cause"
                syncedShelfWithOnlineWork()
                failing { assertNotDeleted(label, "請") { delete() } }
                same("$label：還在書架", true, WORK.bookId in shelf())
                same("$label：刪除紀錄", emptySet<String>(), online().getDeletedWorkKeys())
                reopenApp()
                repeat(2) { sync("$label，重開後") }
                same("$label：重開後還在書架", true, WORK.bookId in shelf())

                assertDeleted("$label，再刪一次") { delete() }
                reopenApp()
                repeat(2) { sync("$label，再刪一次") }
                same("$label：不在書架", false, WORK.bookId in shelf())
            }
        }
    }

    /** Its own file records it, so the other files do not matter. */
    @Test
    fun `an online work is deleted even if deletions of books cannot be recorded`() {
        syncedShelfWithOnlineWork()
        blocking(listOf(META)) { assertDeleted("刪除") { repo.deleteBook(WORK.bookId) } }
        reopenApp()
        sync("重開後")
        same("書架", setOf("A", "keep"), shelf())
    }

    @Test
    fun `a selection of books and online works says what was not deleted`() {
        val selection = setOf("A", WORK.bookId)
        syncedShelfWithOnlineWork()
        blocking(listOf(ONLINE)) { assertNotDeleted("線上書庫") { repo.deleteBooks(selection) } }
        same("線上書庫：書架", setOf("A", "keep", WORK.bookId), shelf())

        blocking(listOf(META)) {
            val problem = deletionProblem { repo.deleteBooks(selection) }.orEmpty()
            same(problem, true, problem.startsWith("已刪除 1 本，另有 1 本沒有刪除："))
        }
        assertBookIsKept("刪除紀錄")
        sync("刪除紀錄")
        assertBookIsKept("刪除紀錄，同步後")
    }

    private companion object {
        const val STATE = "sync_state.json"
        const val META = "sync_meta.json"
        const val SHELF = "bookshelf.json"
        const val BOOKMARKS = "bookmarks.json"
        const val ONLINE = "online_library.json"
        val STATE_FILES = listOf(META, SHELF, BOOKMARKS, ONLINE)
        val WORK = OnlineWorkRecord(sourceId = "1", sourceName = "來源", workUrl = "/w", title = "線上作品", inShelf = true)
        val CONFIG = CloudSyncConfig(
            syncExtensions = false,
            webDav = WebDavConfig(serverUrl = "https://mock.local/dav", remoteFolder = "Readify"),
        )
    }
}
