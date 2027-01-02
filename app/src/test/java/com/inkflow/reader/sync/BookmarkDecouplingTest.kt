package com.inkflow.reader.sync

import android.app.Application
import android.net.Uri
import com.inkflow.reader.ReadifyApplication
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.SafeJsonFile
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.BookmarkItem
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Whether bookmarks stay with their book when a sync or a restore gives the book another id and is cut short.
 * Tests named KNOWN DEFECT record what happens today, not what should happen; whoever fixes it has to change them.
 * The same scenarios run on desktop and iOS in their BookmarkDecouplingTests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = ReadifyApplication::class, sdk = [36])
class BookmarkDecouplingTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val dataDir: File get() = app.filesDir
    private val cloudDir get() = File(temp.root, "cloud").apply { mkdirs() }
    private lateinit var repo: AppRepository
    private var failStateUpload = false

    private fun same(label: String, expected: Any?, actual: Any?) = assertEquals(label, expected, actual)

    @Before
    fun reopenApp() {
        forgetSingletons()
        repo = AppRepository(app)
    }

    @After
    fun forgetSingletons() {
        for (type in listOf(OnlineLibraryRepository::class.java, ExtensionManager::class.java)) {
            type.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        }
        SafeJsonFile.forgetSessionForTest()
    }

    /** A cloud in a folder. */
    private inner class FolderCloud : CloudStorageClient {
        private fun file(path: String) = File(cloudDir, path)

        override val providerType = CloudProviderType.WEBDAV
        override suspend fun testConnection() = Result.success("OK")
        override suspend fun ensureRootFolder() = runCatching { file("books").mkdirs(); Unit }
        override suspend fun listFiles(subFolder: String) = runCatching {
            file(subFolder).listFiles().orEmpty().map { RemoteFileEntry(it.name, it.length(), isDirectory = it.isDirectory) }
        }
        override suspend fun downloadBytes(remotePath: String) = runCatching { file(remotePath).takeIf { it.isFile }?.readBytes() }
        override suspend fun uploadBytes(remotePath: String, data: ByteArray, contentType: String) = runCatching {
            if (failStateUpload) throw IOException("模擬失敗")
            file(remotePath).writeBytes(data)
        }
        override suspend fun downloadFile(remotePath: String, destFile: File) =
            runCatching { file(remotePath).takeIf { it.isFile }?.copyTo(destFile, overwrite = true) != null }
        override suspend fun uploadFile(remotePath: String, sourceFile: File, contentType: String) =
            runCatching { sourceFile.copyTo(file(remotePath), overwrite = true); Unit }
        override suspend fun deleteFile(remotePath: String) = runCatching { file(remotePath).delete(); Unit }
    }

    private fun sync() = runBlocking {
        CloudSyncManager(repo) { _, _ -> FolderCloud() }.syncNow(CONFIG, onConfigUpdated = {}, onProgress = {})
    }

    private fun restore(backup: File) = runBlocking { CloudSyncManager(repo).importLocalBackupUri(Uri.fromFile(backup)) {} }

    // ---------------- One device, one cloud ----------------

    private val text = "第一章 同一本書\n內文\n".repeat(40).toByteArray()

    private fun local(file: String) = File(dataDir, file)
    private fun hash(content: ByteArray): String {
        val file = File.createTempFile("hash", ".txt").apply { writeBytes(content) }
        return repo.computeFastFingerprint(file).also { file.delete() }
    }

    private fun bookRecord(id: String, content: ByteArray = text) = JSONObject().put("id", id).put("title", "書").put("author", "x")
        .put("format", "TXT").put("contentType", "TEXT").put("ext", "txt").put("remoteFileName", "$id.txt")
        .put("sourceFileName", "").put("addedTime", 1000L).put("lastReadTime", 1000L).put("contentHash", hash(content))

    private fun markRecord(id: String, bookId: String) = JSONObject().put("id", id).put("bookId", bookId)
        .put("chapterIndex", 0).put("chapterTitle", "第一章").put("charOffset", 5).put("preview", id).put("createdAt", 1000L)

    private fun mark(id: String, bookId: String) =
        BookmarkItem(id = id, bookId = bookId, chapterIndex = 0, chapterTitle = "第一章", charOffset = 5, preview = id, createdAt = 1000L)

    private fun writeCloud(books: List<JSONObject>, marks: List<JSONObject>, deletedBooks: List<JSONObject> = emptyList()) {
        File(cloudDir, "books").mkdirs()
        val state = JSONObject().put("schemaVersion", 2).put("books", JSONArray(books)).put("bookmarks", JSONArray(marks))
            .put("deletedBooks", JSONArray(deletedBooks)).put("deletedBookmarkIds", JSONArray(listOf("mark-gone")))
        File(cloudDir, "sync_state.json").writeText(state.toString())
    }

    /** The same file was imported on both devices, so the first sync replaces "local" with the id in the cloud. */
    private fun sameBookOnBothDevices() {
        writeCloud(listOf(bookRecord("cloud")), listOf(markRecord("mark-cloud", "cloud")))
        File(cloudDir, "books/cloud.txt").writeBytes(text)
        val file = File(repo.getBooksDir(), "local.txt").apply { writeBytes(text) }
        repo.saveBooks(listOf(BookItem(
            id = "local", title = "書", format = BookFormat.TXT, localPath = file.absolutePath,
            addedTime = 1000L, lastReadTime = 1000L, contentHash = hash(text),
        )))
        repo.addBookmark(mark("mark-local", "local"))
        // The other device has deleted this one.
        repo.addBookmark(mark("mark-gone", "local"))
    }

    private fun shelf() = repo.loadBooks().map { it.id }.toSet()
    private fun marks() = repo.loadAllBookmarksPublic().associate { it.id to it.bookId }
    private fun cloudMarks(): Map<String, String> {
        val marks = JSONObject(File(cloudDir, "sync_state.json").readText()).getJSONArray("bookmarks")
        return (0 until marks.length()).map { marks.getJSONObject(it) }.associate { it.getString("id") to it.getString("bookId") }
    }

    private fun syncTwice(label: String) = repeat(2) { same("$label：同步仍有異常", emptyList<String>(), sync().getOrThrow().errors) }

    /** Makes writing [file] fail before it is replaced, which is what a full disk does. */
    private fun block(file: String) = local("$file.tmp/occupied").mkdirs()
    private fun unblock(file: String) = local("$file.tmp").deleteRecursively()

    private fun contentOf(dir: File) =
        dir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).invariantSeparatorsPath to it.readBytes() }

    private fun putBack(dir: File, files: Map<String, ByteArray>) {
        dir.walkBottomUp().filter { it.isFile }.forEach { it.delete() }
        for ((path, bytes) in files) File(dir, path).apply { parentFile!!.mkdirs() }.writeBytes(bytes)
    }

    /** Runs [scenario] for each of [files], every time from the state that is on disk now. */
    private fun forEachFile(vararg files: String, scenario: (String) -> Unit) {
        val (device, inCloud) = contentOf(dataDir) to contentOf(cloudDir)
        for (file in files) {
            putBack(dataDir, device)
            putBack(cloudDir, inCloud)
            reopenApp()
            scenario(file)
        }
    }

    // ---------------- Outcomes ----------------

    private fun assertTogether(label: String) {
        same("$label：書架", setOf("cloud"), shelf())
        same("$label：本機書籤", TOGETHER, marks())
    }

    /** The next syncs put everything right, here and in the cloud. */
    private fun assertHeals(label: String) {
        syncTwice(label)
        assertTogether(label)
        same("$label：雲端書籤", TOGETHER, cloudMarks())
    }

    /**
     * KNOWN DEFECT: the bookmark is still stored, but under an id that no book has, so the reader does not show it. Syncs
     * report no error, do not repair it, and pass it on to the cloud. A fix has to turn this into [assertHeals].
     */
    private fun assertStuck(label: String) {
        syncTwice(label)
        same("$label：書架", setOf("cloud"), shelf())
        same("$label：本機書籤", STUCK, marks())
        same("$label：雲端書籤", STUCK, cloudMarks())
        same("$label：閱讀器看得到的書籤", listOf("mark-cloud"), repo.loadBookmarksForBook("cloud").map { it.id })
    }

    // ---------------- Sync ----------------

    @Test
    fun `S0 - bookmarks follow a book that takes the id in the cloud`() {
        sameBookOnBothDevices()
        sync().getOrThrow()
        assertTogether("第一輪")
        assertHeals("之後")
    }

    @Test
    fun `S1 S2 - a sync that cannot save the deletions or the shelf is made up for`() {
        sameBookOnBothDevices()
        forEachFile("sync_meta.json", "bookshelf.json") { file ->
            block(file)
            repeat(2) { check(sync().isFailure) { file } }
            same("$file：書架", setOf("local"), shelf())
            same("$file：書籤", mapOf("mark-local" to "local", "mark-gone" to "local"), marks())
            unblock(file)
            assertHeals(file)
        }
    }

    @Test
    fun `S3 S4 - KNOWN DEFECT - a sync that saves the shelf but not the online works or bookmarks loses the connection`() {
        sameBookOnBothDevices()
        forEachFile("online_library.json", "bookmarks.json") { file ->
            block(file)
            check(sync().isFailure) { file }
            same("$file：書架已換編號", setOf("cloud"), shelf())
            same("$file：書籤還是舊編號", mapOf("mark-local" to "local", "mark-gone" to "local"), marks())
            unblock(file)
            assertStuck(file)
        }
    }

    @Test
    fun `S5 - an app killed while it saves a sync loses the connection only between the shelf and the bookmarks`() {
        sameBookOnBothDevices()
        repo.saveDeletedBookmarkIds(emptySet())
        val inCloud = contentOf(cloudDir)
        val unsaved = contentOf(dataDir)
        failStateUpload = true
        check(sync().isFailure)
        failStateUpload = false
        val saved = contentOf(dataDir)
        // The last step only adds the deleted bookmarks to the first file.
        val firstMeta = JSONObject(String(saved.getValue("sync_meta.json"))).put("deletedBookmarkIds", JSONArray())
        val steps = listOf(
            "sync_meta.json" to firstMeta.toString().toByteArray(),
            "bookshelf.json" to saved.getValue("bookshelf.json"),
            "online_library.json" to saved.getValue("online_library.json"),
            "bookmarks.json" to saved.getValue("bookmarks.json"),
            "sync_meta.json" to saved.getValue("sync_meta.json"),
        )
        for (done in 0..steps.size) {
            putBack(dataDir, unsaved + steps.take(done))
            putBack(cloudDir, inCloud)
            reopenApp()
            val label = "存好 $done 個檔案"
            if (done == 2 || done == 3) assertStuck(label) else assertHeals(label)
        }
    }

    @Test
    fun `S6 - a cloud record that cannot be uploaded is made up for`() {
        sameBookOnBothDevices()
        failStateUpload = true
        repeat(2) { check(sync().isFailure) }
        assertTogether("上傳失敗")
        failStateUpload = false
        assertHeals("恢復後")
    }

    @Test
    fun `S7 - bookmarks of a book that is not downloaded yet wait for it`() {
        sameBookOnBothDevices()
        val other = "第一章 另一本\n".repeat(40).toByteArray()
        writeCloud(
            listOf(bookRecord("cloud"), bookRecord("other", other)),
            listOf(markRecord("mark-cloud", "cloud"), markRecord("mark-other", "other")),
        )
        sync()
        same("書檔還沒到", setOf("cloud"), shelf())
        same("書籤先到", TOGETHER + ("mark-other" to "other"), marks())
        File(cloudDir, "books/other.txt").writeBytes(other)
        syncTwice("書檔到了")
        same("書架", setOf("cloud", "other"), shelf())
        same("書籤", TOGETHER + ("mark-other" to "other"), marks())
    }

    /** The other device deleted the book under the id it has there. */
    private fun deletedElsewhere(id: String) {
        sameBookOnBothDevices()
        val deletion = JSONObject().put("id", id).put("contentHash", hash(text)).put("deletedAtMs", 5000L)
        writeCloud(emptyList(), emptyList(), listOf(deletion))
    }

    @Test
    fun `S8 - a book deleted elsewhere takes its bookmarks with it`() {
        deletedElsewhere("cloud")
        syncTwice("刪除")
        same("書架", emptySet<String>(), shelf())
        same("書籤", emptyMap<String, String>(), marks())
        same("雲端書籤", emptyMap<String, String>(), cloudMarks())
    }

    @Test
    fun `S9 - bookmarks of a book deleted elsewhere under the same id go away later if they cannot be written`() {
        deletedElsewhere("local")
        block("bookmarks.json")
        check(sync().isFailure)
        unblock("bookmarks.json")
        syncTwice("恢復後")
        same("書架", emptySet<String>(), shelf())
        same("書籤", emptyMap<String, String>(), marks())
        same("雲端書籤", emptyMap<String, String>(), cloudMarks())
    }

    private fun assertOrphaned(label: String) {
        syncTwice(label)
        same("$label：書架", emptySet<String>(), shelf())
        same("$label：書籤", mapOf("mark-local" to "local"), marks())
        same("$label：雲端書籤", mapOf("mark-local" to "local"), cloudMarks())
    }

    /**
     * The sync deletes the book file before it saves anything, and a book without a file is no longer read from the shelf.
     * So whatever stops this sync, the next one does not know that "local" was the deleted book.
     */
    @Test
    fun `S10 - KNOWN DEFECT - bookmarks of a book deleted elsewhere under another id stay if that sync is cut short`() {
        deletedElsewhere("cloud")
        forEachFile("sync_meta.json", "bookshelf.json", "online_library.json", "bookmarks.json") { file ->
            block(file)
            check(sync().isFailure) { file }
            unblock(file)
            assertOrphaned(file)
        }
        forEachFile("書檔刪除後 App 被終止") { label ->
            File(repo.getBooksDir(), "local.txt").delete()
            assertOrphaned(label)
        }
    }

    // ---------------- Damaged or unreadable files ----------------

    @Test
    fun `F1 - KNOWN DEFECT - bookmarks restored from a copy made before the book took another id lose the connection`() {
        sameBookOnBothDevices()
        sync().getOrThrow()
        assertTogether("第一輪")
        same("雲端原本是對的", TOGETHER, cloudMarks())
        local("bookmarks.json").writeText("[{")
        assertStuck("書籤檔損壞")
    }

    @Test
    fun `F2 - a shelf restored from a copy made before the book took another id is made up for`() {
        sameBookOnBothDevices()
        sync().getOrThrow()
        local("bookshelf.json").writeText("[{")
        same("書架回到舊編號", setOf("local"), shelf())
        same("書籤是新編號", TOGETHER, marks())
        assertHeals("書架檔損壞")
    }

    /** Puts a folder in place of the bookmarks, which can then neither be read nor taken for missing. */
    private fun whileBookmarksAreUnreadable(action: () -> Unit) {
        val content = local("bookmarks.json").readBytes()
        local("bookmarks.json").delete()
        local("bookmarks.json/occupied").mkdirs()
        action()
        local("bookmarks.json").deleteRecursively()
        local("bookmarks.json").writeBytes(content)
        reopenApp()
    }

    @Test
    fun `F3 - a sync while the bookmarks are unreadable changes nothing`() {
        sameBookOnBothDevices()
        whileBookmarksAreUnreadable {
            check(sync().isFailure)
            same("書架", setOf("local"), shelf())
        }
        assertHeals("恢復後")
    }

    // ---------------- Restoring a local backup ----------------

    /** [id] is what the book is called in the backup. */
    private fun backup(id: String, mark: String): File {
        val state = JSONObject().put("books", JSONArray().put(bookRecord(id))).put("bookmarks", JSONArray().put(markRecord(mark, id)))
        val file = File.createTempFile("backup", ".zip").apply { deleteOnExit() }
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, bytes) in listOf("backup_state.json" to state.toString().toByteArray(), "books/$id.txt" to text)) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    private fun sameBookInTheBackup(): File {
        sameBookOnBothDevices()
        repo.deleteBookmark("mark-gone")
        // The cloud knows nothing, so only the backup can bring the other id.
        File(cloudDir, "sync_state.json").delete()
        return backup("cloud", "mark-cloud")
    }

    @Test
    fun `R0 - bookmarks follow a book that takes the id in the backup`() {
        restore(sameBookInTheBackup()).getOrThrow()
        assertTogether("還原")
        assertHeals("之後同步")
    }

    @Test
    fun `R1 R2 - a restore that cannot save the folders or the shelf is made up for by another one`() {
        val backup = sameBookInTheBackup()
        forEachFile("sync_meta.json", "bookshelf.json") { file ->
            block(file)
            check(restore(backup).isFailure) { file }
            same("$file：書架", setOf("local"), shelf())
            same("$file：書籤", mapOf("mark-local" to "local"), marks())
            unblock(file)
            restore(backup).getOrThrow()
            assertTogether(file)
        }
    }

    @Test
    fun `R3 R4 - KNOWN DEFECT - a restore that saves the shelf but not the online works or bookmarks loses the connection`() {
        val backup = sameBookInTheBackup()
        forEachFile("online_library.json", "bookmarks.json") { file ->
            block(file)
            check(restore(backup).isFailure) { file }
            unblock(file)
            restore(backup).getOrThrow()
            same("$file：再還原一次也沒有修好", STUCK, marks())
            assertStuck(file)
        }
    }

    @Test
    fun `R5 - KNOWN DEFECT - a restore while the bookmarks are unreadable says it is done and loses the connection`() {
        val backup = sameBookInTheBackup()
        whileBookmarksAreUnreadable {
            check(restore(backup).getOrThrow().startsWith("備份還原完成"))
            same("書架已換編號", setOf("cloud"), shelf())
        }
        same("書籤還是舊編號，備份裡的書籤也沒有還原", mapOf("mark-local" to "local"), marks())
        restore(backup).getOrThrow()
        assertStuck("再還原一次")
    }

    /** Nothing fails here. The backup brings the book back, but the bookmarks count as deleted together with it. */
    @Test
    fun `R7 - KNOWN DEFECT - a deleted book comes back from the backup without its bookmarks`() {
        sameBookOnBothDevices()
        val backup = backup("local", "mark-local")
        repo.deleteBook("local")
        restore(backup).getOrThrow()
        same("書架", setOf("local"), shelf())
        same("書籤", emptyMap<String, String>(), marks())
    }

    /** What a user can do about it: a backup made while the book had its old id gives that id back to the book. */
    @Test
    fun `R8 - a backup made before the book took another id repairs the connection`() {
        sameBookOnBothDevices()
        block("bookmarks.json")
        check(sync().isFailure)
        unblock("bookmarks.json")
        assertStuck("脫鉤")
        restore(backup("local", "mark-local")).getOrThrow()
        same("書架", setOf("local"), shelf())
        same("書籤", mapOf("mark-local" to "local", "mark-cloud" to "local"), marks())
        assertHeals("還原舊備份後")
    }

    // ---------------- A reader that still has the old id ----------------

    /** Nothing fails here. This is what the reader stores if it was opened with the book as it was before the sync. */
    @Test
    fun `U1 - KNOWN DEFECT - a bookmark added under the old id after a sync is never connected`() {
        sameBookOnBothDevices()
        sync().getOrThrow()
        same("用舊編號開書，看不到既有書籤", emptyList<BookmarkItem>(), repo.loadBookmarksForBook("local"))
        repo.addBookmark(mark("mark-new", "local"))
        syncTwice("之後")
        same("本機書籤", TOGETHER + ("mark-new" to "local"), marks())
        same("雲端書籤", TOGETHER + ("mark-new" to "local"), cloudMarks())
        same("書架", setOf("cloud"), shelf())
    }

    private companion object {
        val TOGETHER = mapOf("mark-cloud" to "cloud", "mark-local" to "cloud")
        val STUCK = mapOf("mark-cloud" to "cloud", "mark-local" to "local")
        val CONFIG = CloudSyncConfig(
            syncExtensions = false,
            webDav = WebDavConfig(serverUrl = "https://mock.local/dav", remoteFolder = "Readify"),
        )
    }
}
