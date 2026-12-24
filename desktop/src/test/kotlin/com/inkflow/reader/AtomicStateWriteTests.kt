package com.inkflow.reader

import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.BookmarkItem
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.DeletedBookTombstone
import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Every JSON state file must be replaced as a whole, and read and written under the lock. */
class AtomicStateWriteTests {

    @TempDir
    lateinit var dir: File

    private fun repository(root: File = dir) = AppRepository(
        root,
        File(root, "cache"),
        AppRepository.DeviceSettingsIdentity("test", "windows", "desktop", "test"),
    )

    /** With `<name>.tmp` blocked, an atomic write must fail and leave the file alone. */
    private fun assertNotWrittenInPlace(root: File, name: String, write: () -> Unit) {
        val file = File(root, name).apply { writeText("{}") }
        File(root, "$name.tmp/occupied").mkdirs()
        runCatching(write)
        assertEquals("{}", file.readText(), name)
    }

    @TestFactory
    fun noStateFileIsOverwrittenInPlace(): List<DynamicTest> {
        val repo = repository()
        val writes = mapOf<String, () -> Unit>(
            "bookshelf.json" to { repo.saveBooks(sampleBooks(1)) },
            "bookmarks.json" to { repo.saveAllBookmarksPublic(listOf(BookmarkItem("bm", "b", 0, "", 0, ""))) },
            "sync_meta.json" to { repo.saveDeletedBookmarkIds(setOf("bm")) },
            "cloud_sync_config.json" to { repo.saveCloudSyncConfig(CloudSyncConfig(lastSyncTimeMs = 1L)) },
            "reader_settings.json" to { repo.saveSettings(ReaderSettings()) },
            "device_settings_profiles.json" to {
                repo.saveCachedDeviceSettingsProfilesJson(JSONObject().put("test", JSONObject()))
            },
            "device_identity.json" to { AppRepository(dir, File(dir, "cache")).getDeviceSettingsIdentity() },
        )
        return writes.map { (name, write) ->
            DynamicTest.dynamicTest(name) { assertNotWrittenInPlace(dir, name, write) }
        }
    }

    @Test
    fun onlineLibraryIsNotOverwrittenInPlace() {
        val online = newInstance(OnlineLibraryRepository::class.java, File(dir, "online_library.json"))
        assertNotWrittenInPlace(dir, "online_library.json") {
            online.replaceSyncedState(emptyList(), setOf("deleted"), repository())
        }
    }

    @Test
    fun extensionFilesAreNotOverwrittenInPlace() {
        val manager = newInstance(ExtensionManager::class.java, dir)
        assertNotWrittenInPlace(dir, "extension_backup_meta.json") { manager.togglePinSource("1") }
        assertNotWrittenInPlace(dir, "extension_settings.json") { manager.setShowNsfw(false) }
    }

    @Test
    fun killedProcessLeavesACompleteBookshelf() {
        val shelf = File(dir, "bookshelf.json")
        repository().saveBooks(sampleBooks(SHELF_SIZE))
        val broken = (1..10).mapNotNull { round ->
            SafeJsonFileTests.killWhileWriting(BookshelfKillTarget::class.java.name, dir.path, delayMs = 7L * round)
            val count = runCatching { JSONArray(shelf.readText()).length() }.getOrDefault(-1)
            if (count == SHELF_SIZE) null else "round $round: ${shelf.length()} bytes, unreadable"
        }
        assertEquals(emptyList<String>(), broken)
    }

    @Test
    fun settingsAreNeverReadHalfWritten() {
        val repo = repository()
        val settings = ReaderSettings(fontSizeSp = 31f)
        repo.saveSettings(settings)
        val wrongReads = AtomicInteger()
        whileWriting({ repo.saveSettings(settings) }) {
            repeat(1_000) { if (repo.loadSettings().fontSizeSp != 31f) wrongReads.incrementAndGet() }
        }
        assertEquals(0, wrongReads.get())
    }

    @Test
    fun settingsTimestampIsNeverReadHalfWritten() {
        val repo = repository()
        repo.saveSettings(ReaderSettings())
        repo.saveDeletedBookTombstones(tombstones)
        val wrongReads = AtomicInteger()
        whileWriting({ repo.saveSavedFolderTimestamps(mapOf("A" to 1L)) }) {
            repeat(1_000) { if (repo.loadSettingsUpdatedAtMs() == 0L) wrongReads.incrementAndGet() }
        }
        assertEquals(0, wrongReads.get())
    }

    @Test
    fun savingSettingsAndFoldersTogetherKeepsTombstones() {
        val repo = repository()
        repo.saveDeletedBookTombstones(tombstones)
        whileWriting({ repo.saveSettings(ReaderSettings()) }) {
            repeat(200) { repo.saveSavedFolderTimestamps(mapOf("A" to it.toLong())) }
        }
        assertEquals(tombstones.map { it.id }.toSet(), repo.loadDeletedBookTombstones().map { it.id }.toSet())
    }

    private val tombstones = (1..50).map { DeletedBookTombstone(id = "d$it", deletedAtMs = 1_000L + it) }

    private fun whileWriting(write: () -> Unit, block: () -> Unit) {
        val stop = AtomicBoolean()
        val writer = thread { while (!stop.get()) write() }
        try {
            block()
        } finally {
            stop.set(true)
            writer.join()
        }
    }

    /** The shared instances keep the first folder they see, so tests need their own. */
    private fun <T> newInstance(type: Class<T>, file: File): T =
        type.getDeclaredConstructor(File::class.java).apply { isAccessible = true }.newInstance(file)

    companion object {
        const val SHELF_SIZE = 1_500

        fun sampleBooks(count: Int): List<BookItem> = (0 until count).map {
            BookItem(id = "b$it", title = "書$it", author = "作者", format = BookFormat.ONLINE, localPath = "online:$it")
        }
    }
}

/** Child process of [AtomicStateWriteTests.killedProcessLeavesACompleteBookshelf]. */
object BookshelfKillTarget {
    @JvmStatic
    fun main(args: Array<String>) {
        val repo = AppRepository(File(args[0]), File(args[0], "cache"))
        val books = AtomicStateWriteTests.sampleBooks(AtomicStateWriteTests.SHELF_SIZE)
        repo.saveBooks(books)
        println("writing")
        while (true) repo.saveBooks(books)
    }
}
