package com.inkflow.reader

import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.desktop.ui.SyncStripKind
import com.inkflow.reader.desktop.ui.resolveSyncStripModel
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudStorageClient
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncCoordinator
import com.inkflow.reader.sync.CloudSyncManager
import com.inkflow.reader.sync.RemoteFileEntry
import com.inkflow.reader.sync.SyncReport
import com.inkflow.reader.sync.WebDavConfig
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A book can be read without its cover. If a cover cannot be written, the sync keeps the book, goes on and counts an error.
 * The Android version of this test has the same scenarios, and iOS has them in SyncWriteFailureCountTests.
 */
class SyncCoverFailureTests {

    /** A cloud in a folder. */
    private class FolderCloud(val root: File) : CloudStorageClient {
        val deletions = mutableListOf<String>()

        override val providerType = CloudProviderType.WEBDAV
        override suspend fun testConnection() = Result.success("OK")
        override suspend fun ensureRootFolder() = runCatching { File(root, "books").mkdirs(); Unit }
        override suspend fun listFiles(subFolder: String) = runCatching {
            File(root, subFolder).listFiles().orEmpty().map { RemoteFileEntry(it.name, it.length(), isDirectory = it.isDirectory) }
        }
        override suspend fun downloadBytes(remotePath: String) = runCatching { File(root, remotePath).takeIf { it.isFile }?.readBytes() }
        override suspend fun uploadBytes(remotePath: String, data: ByteArray, contentType: String) =
            runCatching { File(root, remotePath).writeBytes(data) }
        override suspend fun downloadFile(remotePath: String, destFile: File) = runCatching {
            File(root, remotePath).takeIf { it.isFile }?.copyTo(destFile, overwrite = true) != null
        }
        override suspend fun uploadFile(remotePath: String, sourceFile: File, contentType: String) = runCatching {
            sourceFile.copyTo(File(root, remotePath), overwrite = true)
            Unit
        }
        override suspend fun deleteFile(remotePath: String) = runCatching {
            deletions += remotePath
            File(root, remotePath).delete()
            Unit
        }
    }

    @TempDir
    lateinit var root: File
    private lateinit var cloud: FolderCloud
    private lateinit var repo: AppRepository
    private lateinit var online: OnlineLibraryRepository

    @BeforeEach
    fun setUp() {
        forgetSingletons()
        cloud = FolderCloud(File(root, "cloud").apply { mkdirs() })
        val dataDir = File(root, "data").apply { mkdirs() }
        repo = AppRepository(
            dataDir, File(root, "cache").apply { mkdirs() },
            AppRepository.DeviceSettingsIdentity("this", "windows", "desktop", "this"),
        )
        // The shared instances keep the first folder they see.
        online = OnlineLibraryRepository.getInstance(dataDir)
        ExtensionManager.getInstance(dataDir)
        repo.saveCloudSyncConfig(CONFIG)
        putInCloud()
    }

    @AfterEach
    fun forgetSingletons() {
        for (type in listOf(OnlineLibraryRepository::class.java, ExtensionManager::class.java)) {
            type.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        }
    }

    // ---- From here on the same as in the Android version ----

    /** Its first page is its cover. */
    private val comic = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("001.jpg"))
            zip.write(COVER)
        }
    }.toByteArray()

    private fun fingerprint(bytes: ByteArray): String {
        val file = File(cloud.root, "fingerprint.tmp").apply { writeBytes(bytes) }
        return repo.computeFastFingerprint(file).also { file.delete() }
    }

    /** Books A and B, which another device has uploaded. Only A has a cover. */
    private fun putInCloud() {
        val text = "第一章 書\n內文\n".repeat(40).toByteArray()
        val books = listOf(Triple("A", "cbz", comic), Triple("B", "txt", text)).map { (id, ext, content) ->
            File(cloud.root, "books/$id.$ext").apply { parentFile!!.mkdirs() }.writeBytes(content)
            JSONObject().put("id", id).put("title", "書 $id").put("author", "x").put("format", ext.uppercase())
                .put("contentType", if (ext == "cbz") "COMIC" else "TEXT").put("ext", ext).put("remoteFileName", "$id.$ext")
                .put("sourceFileName", "$id.$ext").put("addedTime", 1000L).put("lastReadTime", 1000L)
                .put("contentHash", fingerprint(content)).put("fileSizeBytes", content.size)
        }
        val state = JSONObject().put("schemaVersion", 2).put("books", JSONArray(books))
        File(cloud.root, "sync_state.json").writeText(state.toString())
    }

    /** Book A with a cover, but its file was cut off, so the sync downloads it again. */
    private fun putIncompleteBookOnShelf() {
        val file = File(repo.getBooksDir(), "A.cbz").apply { writeBytes(comic.copyOf(comic.size / 2)) }
        coverFile("A").writeBytes(OLD_COVER)
        repo.saveBooks(listOf(BookItem(
            id = "A", title = "書 A", format = BookFormat.CBZ, localPath = file.absolutePath, sourceFileName = "A.cbz",
            coverPath = coverFile("A").absolutePath, addedTime = 1000L, lastReadTime = 1000L,
            fileSizeBytes = file.length(), contentHash = fingerprint(comic),
        )))
    }

    private fun coverFile(id: String) = File(repo.getCoversDir(), "$id.img")

    /** Makes writing any cover fail, while everything else can still be written. */
    private fun blockCovers() {
        repo.getCoversDir().deleteRecursively()
        repo.getCoversDir().writeText("")
    }

    private fun unblockCovers() {
        repo.getCoversDir().delete()
        repo.getCoversDir().mkdirs()
    }

    private var coverRequests = 0
    private var onCoverRequest: () -> Unit = {}

    private fun trySync(config: CloudSyncConfig = CONFIG): Result<SyncReport> = runBlocking {
        val fetchCover: suspend (String, String) -> ByteArray? = { _, _ -> COVER.also { coverRequests++; onCoverRequest() } }
        CloudSyncManager(repo, fetchCover) { _, _ -> cloud }.syncNow(config, onConfigUpdated = {}, onProgress = {})
    }.also { assertEquals(emptyList<String>(), cloud.deletions) }

    private fun assertCounted(count: Int) {
        val config = repo.loadCloudSyncConfig()
        assertEquals(count, config.lastSyncErrorCount)
        // The strip as it is after the app is reopened.
        val strip = resolveSyncStripModel(CloudSyncCoordinator.UiState(), config, emptyMap())
        assertEquals(if (count == 0) SyncStripKind.SYNCED else SyncStripKind.ERROR, strip.kind)
        if (count > 0) assertTrue(strip.primaryText.startsWith("上次同步有 $count 項異常 · "))
    }

    /** The sync went on to its end: both books are complete on the shelf and in the new cloud record. */
    private fun assertFinished(report: SyncReport, vararg failedCovers: String) {
        val expected = failedCovers.map { "無法寫入「$it」的封面圖" }
        assertEquals(expected, report.errors.map { it.substringBefore("：") })
        assertCounted(failedCovers.size)
        val shelf = repo.loadBooks().associateBy { it.id }
        assertTrue(shelf.keys.containsAll(listOf("A", "B")))
        assertArrayEquals(comic, File(shelf.getValue("A").localPath).readBytes())
        val state = JSONObject(File(cloud.root, "sync_state.json").readText())
        val books = state.getJSONArray("books")
        assertEquals(setOf("A", "B"), (0 until books.length()).map { books.getJSONObject(it).getString("id") }.toSet())
        assertTrue(state.has("updatedAtMs"))
    }

    @Test
    fun `a downloaded book whose cover cannot be written is kept and counts as an error`() {
        blockCovers()
        val report = trySync().getOrThrow()
        assertFinished(report, "書 A")
        assertEquals(2, report.downloadedBooks)
        assertEquals(null, repo.loadBooks().single { it.id == "A" }.coverPath)

        unblockCovers()
        assertFinished(trySync().getOrThrow())
    }

    @Test
    fun `a book downloaded again whose cover cannot be written is kept and counts as an error`() {
        putIncompleteBookOnShelf()
        blockCovers()
        val report = trySync().getOrThrow()
        assertFinished(report, "書 A")
        assertEquals(2, report.downloadedBooks)

        unblockCovers()
        assertFinished(trySync().getOrThrow())
    }

    /** A cut off cover would look like a complete one, and would never be replaced. */
    @Test
    fun `the old cover stays whole if the new one cannot be written`() {
        putIncompleteBookOnShelf()
        File("${coverFile("A").path}.tmp/occupied").mkdirs()
        assertFinished(trySync().getOrThrow(), "書 A")
        assertArrayEquals(OLD_COVER, coverFile("A").readBytes())
        assertEquals(coverFile("A").absolutePath, repo.loadBooks().single { it.id == "A" }.coverPath)
    }

    @Test
    fun `a cover of an online work that cannot be written counts and is fetched again by the next sync`() {
        online.upsertWork(WORK, repo)
        blockCovers()
        repeat(2) { round ->
            assertFinished(trySync().getOrThrow(), *(if (round == 0) arrayOf("書 A", "線上作品") else arrayOf("線上作品")))
            assertTrue(repo.loadBooks().any { it.id == WORK.bookId })
        }
        assertEquals(2, coverRequests)

        unblockCovers()
        assertFinished(trySync().getOrThrow())
        assertArrayEquals(COVER, coverFile(WORK.bookId).readBytes())
        assertFinished(trySync().getOrThrow())
        assertEquals(3, coverRequests)
    }

    /** With extensions, Android tries a missing cover twice in one sync. */
    @Test
    fun `a cover of an online work counts once however often one sync tries it`() {
        trySync().getOrThrow()
        online.upsertWork(WORK, repo)
        blockCovers()
        assertFinished(trySync(CONFIG.copy(syncExtensions = true)).getOrThrow(), "線上作品")
    }

    @Test
    fun `failed covers are counted on top of a failure that stops the sync`() {
        online.upsertWork(WORK, repo)
        blockCovers()
        val blocked = File(repo.getCoversDir().parentFile, "bookmarks.json.tmp/occupied").apply { mkdirs() }
        assertTrue(trySync().isFailure)
        assertCounted(3)

        blocked.parentFile!!.deleteRecursively()
        unblockCovers()
        assertFinished(trySync().getOrThrow())
    }

    @Test
    fun `covers that can be written are saved without an error`() {
        online.upsertWork(WORK, repo)
        assertFinished(trySync().getOrThrow())
        assertArrayEquals(COVER, File(repo.loadBooks().single { it.id == "A" }.coverPath!!).readBytes())
        assertArrayEquals(COVER, coverFile(WORK.bookId).readBytes())
        assertEquals(setOf("A.img", "${WORK.bookId}.img"), repo.getCoversDir().list().orEmpty().toSet())
    }

    private companion object {
        val COVER = "cover".toByteArray()
        val OLD_COVER = "old cover".toByteArray()
        val WORK = OnlineWorkRecord(
            sourceId = "1", sourceName = "來源", workUrl = "/w", title = "線上作品",
            thumbnailUrl = "https://covers.invalid/cover.jpg", inShelf = true,
        )
        val CONFIG = CloudSyncConfig(
            syncExtensions = false,
            webDav = WebDavConfig(serverUrl = "https://mock.local/dav", remoteFolder = "Readify"),
        )
    }
}
