package com.inkflow.reader.sync

import com.inkflow.reader.ReadifyApplication
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.SafeJsonFile
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * An interrupted transfer can leave a file that is too small, in the cloud or on a device. It must be replaced by the
 * whole file and must not spread. No sync here may delete a file in the cloud.
 * The Android, desktop and iOS versions of this test have the same scenarios.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = ReadifyApplication::class, sdk = [36])
class PartialBookFileTest {

    /** A cloud in a folder. */
    private class FolderCloud(val root: File) : CloudStorageClient {
        val calls = mutableListOf<String>()
        /** Changes the answer to the question for the book files. */
        var listing: (List<RemoteFileEntry>) -> List<RemoteFileEntry> = { it }
        /** Number of bytes after which a download ends without an error. */
        var cutDownloadsAt: Int? = null

        val uploads get() = calls.filter { it.startsWith("upload ") }
        val downloads get() = calls.filter { it.startsWith("download ") }
        fun book(name: String) = File(root, "books/$name")

        override val providerType = CloudProviderType.WEBDAV
        override suspend fun testConnection() = Result.success("OK")
        override suspend fun ensureRootFolder() = runCatching { File(root, "books").mkdirs(); Unit }
        override suspend fun listFiles(subFolder: String) = runCatching {
            calls += "list $subFolder"
            listing(File(root, subFolder).listFiles().orEmpty().map { RemoteFileEntry(it.name, it.length(), isDirectory = it.isDirectory) })
        }
        override suspend fun downloadBytes(remotePath: String) = runCatching { File(root, remotePath).takeIf { it.isFile }?.readBytes() }
        override suspend fun uploadBytes(remotePath: String, data: ByteArray, contentType: String) =
            runCatching { File(root, remotePath).writeBytes(data) }
        override suspend fun downloadFile(remotePath: String, destFile: File) = runCatching {
            calls += "download $remotePath"
            val bytes = File(root, remotePath).takeIf { it.isFile }?.readBytes()
            bytes?.let { destFile.writeBytes(it.copyOf(minOf(it.size, cutDownloadsAt ?: it.size))) } != null
        }
        override suspend fun uploadFile(remotePath: String, sourceFile: File, contentType: String) = runCatching {
            calls += "upload $remotePath"
            sourceFile.copyTo(File(root, remotePath), overwrite = true)
            Unit
        }
        override suspend fun deleteFile(remotePath: String) = runCatching {
            calls += "delete $remotePath"
            File(root, remotePath).delete()
            Unit
        }
    }

    @get:Rule
    val temp = TemporaryFolder()
    private lateinit var cloud: FolderCloud
    private lateinit var repo: AppRepository

    @Before
    fun setUp() {
        forgetSingletons()
        cloud = FolderCloud(temp.newFolder("cloud"))
        repo = AppRepository(RuntimeEnvironment.getApplication())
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

    private val whole = "第一章 書\n內文\n".repeat(4000).toByteArray()
    private val half = whole.copyOf(whole.size / 2)

    private fun fingerprint(bytes: ByteArray): String {
        val file = File(cloud.root, "fingerprint.tmp").apply { writeBytes(bytes) }
        return repo.computeFastFingerprint(file).also { file.delete() }
    }

    /** Book A on this device's shelf, with the fingerprint of the whole file. */
    private fun putOnShelf(content: ByteArray): File {
        val file = File(repo.getBooksDir(), "A.txt").apply { writeBytes(content) }
        repo.saveBooks(listOf(BookItem(
            id = "A", title = "書 A", format = BookFormat.TXT, localPath = file.absolutePath, sourceFileName = "A.txt",
            addedTime = 1000L, lastReadTime = 1000L, readingProgress = 0.4f, hasStartedReading = true,
            fileSizeBytes = content.size.toLong(), contentHash = fingerprint(whole),
        )))
        return file
    }

    /** The record another device has uploaded. */
    private fun putInRecord(contentHash: String = fingerprint(whole)) {
        val book = JSONObject().put("id", "A").put("title", "書 A").put("author", "x").put("format", "TXT")
            .put("contentType", "TEXT").put("ext", "txt").put("remoteFileName", "A.txt").put("sourceFileName", "A.txt")
            .put("addedTime", 1000L).put("lastReadTime", 1000L).put("contentHash", contentHash).put("fileSizeBytes", whole.size)
        val state = JSONObject().put("schemaVersion", 2).put("books", JSONArray().put(book))
        File(cloud.root, "sync_state.json").writeText(state.toString())
    }

    private fun putInCloud(content: ByteArray) {
        cloud.book("A.txt").apply { parentFile!!.mkdirs() }.writeBytes(content)
    }

    private fun sync(config: CloudSyncConfig = CONFIG) = runBlocking {
        CloudSyncManager(repo) { _, _ -> cloud }.syncNow(config, onConfigUpdated = {}, onProgress = {})
    }.getOrThrow().also {
        assertEquals(emptyList<String>(), cloud.calls.filter { it.startsWith("delete ") })
        assertEquals(emptyList<String>(), repo.getBooksDir().list().orEmpty().filter { it.endsWith(".download") })
    }

    private fun recordedBooks(): List<String> {
        val books = JSONObject(File(cloud.root, "sync_state.json").readText()).getJSONArray("books")
        return (0 until books.length()).map { books.getJSONObject(it).getString("id") }
    }

    private fun shelf() = repo.loadBooks().map { it.id }

    // ---------------- The file in the cloud is incomplete ----------------

    @Test
    fun `an incomplete file in the cloud is replaced once`() {
        for (content in listOf(half, ByteArray(0))) {
            cloud.calls.clear()
            putOnShelf(whole)
            putInRecord()
            putInCloud(content)

            val report = sync()
            assertEquals(emptyList<String>(), report.errors)
            assertEquals(1, report.uploadedBooks)
            assertArrayEquals(whole, cloud.book("A.txt").readBytes())

            assertEquals(0, sync().uploadedBooks)
            assertEquals(listOf("upload books/A.txt"), cloud.uploads)
        }
    }

    @Test
    fun `an incomplete download is reported, kept off the shelf and repeated once the cloud is repaired`() {
        putInRecord()
        for (content in listOf(half, ByteArray(0))) {
            putInCloud(content)
            repeat(2) {
                val report = sync()
                assertEquals(1, report.errors.size)
                assertEquals(0, report.downloadedBooks)
                assertEquals(emptyList<String>(), shelf())
                assertEquals(listOf("A"), recordedBooks())
                assertEquals(emptyList<String>(), repo.getBooksDir().list().orEmpty().toList())
            }
        }
        putInCloud(whole)
        val report = sync()
        assertEquals(emptyList<String>(), report.errors)
        assertEquals(1, report.downloadedBooks)
        assertEquals(listOf("A"), shelf())
        assertArrayEquals(whole, File(repo.loadBooks().single().localPath).readBytes())
        assertEquals(emptyList<String>(), cloud.uploads)
    }

    @Test
    fun `a download cut off on the way is reported and repeated`() {
        putInRecord()
        putInCloud(whole)
        cloud.cutDownloadsAt = half.size
        assertEquals(1, sync().errors.size)
        assertEquals(emptyList<String>(), shelf())
        cloud.cutDownloadsAt = null
        assertEquals(emptyList<String>(), sync().errors)
        assertEquals(listOf("A"), shelf())
    }

    @Test
    fun `a record without a fingerprint is downloaded as before`() {
        putInRecord(contentHash = "")
        putInCloud(half)
        assertEquals(emptyList<String>(), sync().errors)
        assertEquals(listOf("A"), shelf())
    }

    // ---------------- The file on this device is incomplete ----------------

    @Test
    fun `an incomplete file on this device is downloaded again and not uploaded`() {
        val local = putOnShelf(half)
        putInRecord()
        putInCloud(whole)

        val report = sync()
        assertEquals(emptyList<String>(), report.errors)
        assertEquals(1, report.downloadedBooks)
        assertArrayEquals(whole, local.readBytes())
        val book = repo.loadBooks().single()
        assertEquals(whole.size.toLong(), book.fileSizeBytes)
        assertEquals(fingerprint(whole), book.contentHash)
        assertEquals(0.4f, book.readingProgress, 0.001f)

        assertEquals(emptyList<String>(), sync().errors)
        assertEquals(listOf("download books/A.txt"), cloud.downloads)
        assertEquals(emptyList<String>(), cloud.uploads)
        assertArrayEquals(whole, cloud.book("A.txt").readBytes())
    }

    @Test
    fun `an incomplete file on this device is reported and not uploaded if the cloud has no better one`() {
        for (inCloud in listOf(null, half.copyOf(100))) {
            val local = putOnShelf(half)
            putInRecord()
            cloud.book("A.txt").delete()
            inCloud?.let(::putInCloud)
            repeat(2) {
                assertEquals(1, sync().errors.size)
                assertArrayEquals(half, local.readBytes())
                assertArrayEquals(inCloud, cloud.book("A.txt").takeIf { it.isFile }?.readBytes())
                assertEquals(listOf("A"), shelf())
            }
        }
        assertEquals(emptyList<String>(), cloud.uploads)
    }

    @Test
    fun `an incomplete file on this device stays as it is if the larger one in the cloud is incomplete too`() {
        val local = putOnShelf(half.copyOf(100))
        putInRecord()
        putInCloud(half)
        assertEquals(1, sync().errors.size)
        assertArrayEquals(half.copyOf(100), local.readBytes())
        assertArrayEquals(half, cloud.book("A.txt").readBytes())
        assertEquals(emptyList<String>(), cloud.uploads)
    }

    // ---------------- Files that must not be overwritten ----------------

    @Test
    fun `a larger file in the cloud is never overwritten`() {
        val larger = whole + half
        putOnShelf(whole)
        putInRecord()
        putInCloud(larger)
        assertEquals(emptyList<String>(), sync().errors)
        assertArrayEquals(larger, cloud.book("A.txt").readBytes())
        assertEquals(emptyList<String>(), cloud.uploads + cloud.downloads)
    }

    @Test
    fun `a file of unknown size is left alone`() {
        cloud.listing = { files -> files.map { it.copy(sizeBytes = null) } }
        for (local in listOf(whole, half)) {
            putOnShelf(local)
            putInRecord()
            putInCloud(half)
            assertEquals(emptyList<String>(), sync().errors)
        }
        assertEquals(emptyList<String>(), cloud.uploads + cloud.downloads)
    }

    @Test
    fun `nothing is uploaded without the list of files`() {
        putOnShelf(whole)
        putInRecord()
        putInCloud(whole + half)
        cloud.listing = { throw IllegalStateException("模擬失敗") }
        assertEquals(1, sync().errors.size)
        assertEquals(emptyList<String>(), cloud.uploads)
    }

    @Test
    fun `a file another device has completed during the sync is not overwritten`() {
        putOnShelf(whole)
        putInRecord()
        putInCloud(half)
        cloud.listing = { files -> files.also { putInCloud(whole) } }
        val report = sync()
        assertEquals(emptyList<String>(), report.errors)
        assertEquals(0, report.uploadedBooks)
        assertEquals(emptyList<String>(), cloud.uploads)
    }

    // ---------------- Sizes ----------------

    @Test
    fun `the largest file of a name counts and an unknown size stays unknown`() {
        val files = listOf(
            RemoteFileEntry("twice", 5L), RemoteFileEntry("twice", 9L), RemoteFileEntry("empty", 0L),
            RemoteFileEntry("unknown", 5L), RemoteFileEntry("unknown"), RemoteFileEntry("folder", isDirectory = true),
        )
        assertEquals(mapOf("twice" to 9L, "empty" to 0L, "unknown" to null), CloudLibrary.sizesByName(files))
    }

    @Test
    fun `an extension package only replaces a smaller one and only if it is complete`() {
        val folder = File(RuntimeEnvironment.getApplication().filesDir, "exts").apply { mkdirs() }
        val apk = File(folder, "pkg.ext")
        ZipOutputStream(apk.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("classes.dex"))
            zip.write(ByteArray(500) { it.toByte() })
        }
        val complete = apk.readBytes()
        val config = CONFIG.copy(syncExtensions = true)
        val inCloud = cloud.book("_ext_pkg.apk").apply { parentFile!!.mkdirs() }

        for (smaller in listOf(complete.copyOf(100), ByteArray(0))) {
            cloud.calls.clear()
            inCloud.writeBytes(smaller)
            repeat(2) { assertEquals(emptyList<String>(), sync(config).errors) }
            assertArrayEquals(complete, inCloud.readBytes())
            assertEquals(listOf("upload books/_ext_pkg.apk"), cloud.uploads)
        }

        cloud.calls.clear()
        val larger = complete + 1
        inCloud.writeBytes(larger)
        assertEquals(emptyList<String>(), sync(config).errors)
        assertArrayEquals(larger, inCloud.readBytes())

        // The app has made it read-only.
        apk.delete()
        apk.writeBytes(complete.copyOf(100))
        inCloud.delete()
        assertEquals(1, sync(config).errors.size)
        assertEquals(emptyList<String>(), cloud.uploads)
    }

    private companion object {
        val CONFIG = CloudSyncConfig(
            activeProvider = CloudProviderType.WEBDAV,
            syncBookFiles = true,
            syncReaderSettings = false,
            syncExtensions = false,
            webDav = WebDavConfig(serverUrl = "https://dav.example.com"),
        )
    }
}
