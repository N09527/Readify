package com.inkflow.reader

import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudStorageClient
import com.inkflow.reader.sync.CloudSyncCoordinator
import com.inkflow.reader.sync.CloudSyncManager
import com.inkflow.reader.sync.OneDriveConfig
import com.inkflow.reader.sync.RemoteFileEntry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertAll
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import java.io.IOException

/**
 * Rebuilding a corrupt cloud `sync_state.json` from this device: offered only after a sync stopped on a corrupt
 * file, never done without the user asking, and never at the cost of the damaged file.
 */
class CloudStateRebuildTests {

    /** The shared fake cloud plus a log of every change, and hooks to make single calls misbehave. */
    internal class HookedCloud(
        private val fake: SyncOverwriteWindowTests.FakeCloud,
    ) : CloudStorageClient by fake {
        val changes = mutableListOf<String>()
        var failUpload: (String) -> Boolean = { false }
        var dropUpload: (String) -> Boolean = { false }
        var afterUpload: (String) -> Unit = {}
        var failAfterUpload: (String) -> Boolean = { false }
        var failList = false
        var failDelete = false

        override suspend fun listFiles(subFolder: String): Result<List<RemoteFileEntry>> =
            if (failList) Result.failure(IOException("模擬列檔失敗")) else fake.listFiles(subFolder)

        override suspend fun uploadBytes(remotePath: String, data: ByteArray, contentType: String): Result<Unit> {
            if (failUpload(remotePath)) return Result.failure(IOException("模擬上傳失敗"))
            changes += "uploadBytes $remotePath"
            if (dropUpload(remotePath)) return Result.success(Unit)
            val result = fake.uploadBytes(remotePath, data, contentType).also { afterUpload(remotePath) }
            return if (failAfterUpload(remotePath)) Result.failure(IOException("模擬回應遺失")) else result
        }

        override suspend fun uploadFile(remotePath: String, sourceFile: File, contentType: String): Result<Unit> {
            changes += "uploadFile $remotePath"
            return fake.uploadFile(remotePath, sourceFile, contentType)
        }

        override suspend fun deleteFile(remotePath: String): Result<Unit> {
            if (failDelete) return Result.failure(IOException("模擬刪除失敗"))
            changes += "deleteFile $remotePath"
            return fake.deleteFile(remotePath)
        }
    }

    /** The cloud holds books A, B, C from another device; this device has only L and has never synced. */
    private inner class Setup(private val root: File) {
        val cloudDir = File(root, "cloud").apply { mkdirs() }
        val stateFile = File(cloudDir, STATE)
        val fake = SyncOverwriteWindowTests.FakeCloud(cloudDir)
        val cloud = HookedCloud(fake)
        val other = SyncOverwriteWindowTests.Device(root, "device_b", fake).apply {
            listOf("A", "B", "C").forEach { import(it) }
            sync()
        }
        val validState: ByteArray = fake.stateBytes()
        val repo = AppRepository(
            File(root, "this_data").apply { mkdirs() },
            File(root, "this_cache").apply { mkdirs() },
            AppRepository.DeviceSettingsIdentity("this", "windows", "desktop", "this"),
        )
        val local: BookItem = repo.importSingleLocalFile(
            File(root, "L.txt").apply { writeText("第一章 本機的書\n".repeat(40)) }
        ).also { repo.saveBooks(listOf(it)) }
        val coordinator = CloudSyncCoordinator(repo, CloudSyncManager(repo) { _, _ -> cloud })
        val state get() = coordinator.state.value

        private fun run(start: () -> Unit) = runBlocking {
            val before = state.lastCompletedVersion
            start()
            withTimeout(20_000) { coordinator.state.first { it.lastCompletedVersion > before && !it.isSyncing } }
        }

        fun sync() = run { coordinator.startManualSync(SyncOverwriteWindowTests.CONFIG) }
        fun autoSync() = run { assertTrue(coordinator.enqueueAutoSyncIfConfigured()) }
        fun lightSync() = run { assertTrue(coordinator.enqueueAutoSyncIfConfigured(fullBookFiles = false)) }

        /** The same device after closing and reopening the app: nothing but the files on disk is carried over. */
        fun restarted(): SyncOverwriteWindowTests.Device = SyncOverwriteWindowTests.Device(root, "this", fake)
        fun confirmRebuild() = run { coordinator.rebuildCorruptCloudState() }

        /** Damages the cloud state and lets a sync run into it. */
        fun damage(kind: String = "truncated"): ByteArray {
            val damaged = when (kind) {
                "truncated" -> validState.copyOf(validState.size / 2)
                "empty" -> ByteArray(0)
                "html" -> "<html><body>Sign in</body></html>".toByteArray()
                else -> error(kind)
            }
            stateFile.writeBytes(damaged)
            sync()
            return damaged
        }

        fun backups(): List<File> = cloudDir.listFiles().orEmpty().filter { it.name.startsWith("sync_state.corrupt-") }
        fun cloudTitles(): Set<String> {
            val books = fake.state().getJSONArray("books")
            return (0 until books.length()).map { books.getJSONObject(it).getString("sourceFileName") }.toSet()
        }
        fun shelf(): Set<String> = repo.loadBooks().map { it.sourceFileName }.toSet()
    }

    @ParameterizedTest
    @ValueSource(strings = ["truncated", "empty", "html"])
    fun `a corrupt cloud state offers the rebuild but nothing is written until the user asks`(
        kind: String, @TempDir root: File,
    ) {
        val setup = Setup(root)
        assertNull(setup.state.corruptStateProvider)

        val damaged = setup.damage(kind)
        setup.autoSync()
        setup.coordinator.clearStatusMessage()

        assertAll(
            { assertEquals(CloudProviderType.WEBDAV, setup.state.corruptStateProvider, "應提供重建入口") },
            { assertEquals(emptyList<String>(), setup.cloud.changes, "未確認前不得改動雲端") },
            { assertArrayEquals(damaged, setup.fake.stateBytes()) },
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["truncated", "empty", "html"])
    fun `a confirmed rebuild keeps the damaged file and the next sync works`(kind: String, @TempDir root: File) {
        val setup = Setup(root)
        val damaged = setup.damage(kind)
        val booksBefore = setup.fake.bookFiles()

        setup.confirmRebuild()

        assertAll(
            { assertFalse(setup.state.isError, setup.state.statusMessage) },
            { assertNull(setup.state.corruptStateProvider, "重建後入口應消失") },
            { assertEquals(setOf("L.txt"), setup.cloudTitles(), "雲端應是本機的書架") },
            { assertEquals(1, setup.backups().size, "應保留一份損壞檔") },
            { assertTrue(setup.backups().all { Regex("""sync_state\.corrupt-\d{8}-\d{9}\.json""").matches(it.name) }) },
            { assertTrue(setup.backups().all { it.readBytes().contentEquals(damaged) }, "備份應與損壞檔相同") },
            { assertTrue(setup.backups().all { it.name in setup.state.statusMessage.orEmpty() }, "應告知備份檔名") },
            { assertEquals(emptyList<String>(), setup.cloud.changes.filter { it.startsWith("delete") }) },
            { assertTrue(setup.fake.bookFiles().containsAll(booksBefore), "重建本身不刪書檔") },
        )

        setup.sync()

        assertAll(
            { assertFalse(setup.state.isError, setup.state.statusMessage) },
            { assertEquals(setOf("L.txt"), setup.shelf()) },
            { assertEquals(1, setup.backups().size, "一般同步不得刪除備份") },
        )
    }

    @Test
    fun `books that are still on another device return to the cloud after a rebuild`(@TempDir root: File) {
        val setup = Setup(root)
        setup.damage()
        setup.confirmRebuild()
        setup.sync()

        setup.other.sync()
        setup.sync()

        val all = setOf("A.txt", "B.txt", "C.txt", "L.txt")
        assertAll(
            { assertEquals(all, setup.cloudTitles()) },
            { assertEquals(all, setup.shelf()) },
        )
    }

    private fun Setup.ownFiles() = setOf("${local.id}.txt")
    private fun Setup.rebuilt() = apply { damage(); confirmRebuild(); assertEquals(4, fake.bookFiles().size) }

    // Cloud-only books are kept for good: no sync, however many rounds and on whichever device, removes them.

    @Test
    fun `syncs after a rebuild keep cloud-only book files round after round`(@TempDir root: File) {
        val setup = Setup(root).rebuilt()
        val all = setup.fake.bookFiles()

        setup.sync()
        assertFalse(setup.state.isError, setup.state.statusMessage)
        repeat(3) {
            setup.sync()
            setup.autoSync()
        }
        assertEquals(all, setup.fake.bookFiles(), "同步不得刪除只存在雲端的書檔")
        assertEquals(emptyList<String>(), setup.cloud.changes.filter { it.startsWith("delete") })
    }

    @Test
    fun `syncs from another device keep cloud-only book files`(@TempDir root: File) {
        val setup = Setup(root).rebuilt()
        val all = setup.fake.bookFiles()

        // A device that has none of the books and took no part in the rebuild.
        val third = SyncOverwriteWindowTests.Device(root, "device_c", setup.fake)
        third.sync()
        assertEquals(all, setup.fake.bookFiles())

        third.sync()
        assertEquals(all, setup.fake.bookFiles())
    }

    @Test
    fun `cloud-only book files survive an aborted sync and the ones after it`(@TempDir root: File) {
        val setup = Setup(root).rebuilt()
        val all = setup.fake.bookFiles()

        setup.cloud.failUpload = { it == STATE }
        setup.sync()
        assertTrue(setup.state.isError)
        assertEquals(all, setup.fake.bookFiles())

        setup.cloud.failUpload = { false }
        setup.sync()
        assertEquals(all, setup.fake.bookFiles())

        setup.sync()
        assertEquals(all, setup.fake.bookFiles())
    }

    @Test
    fun `cloud-only book files survive syncs after an app restart`(@TempDir root: File) {
        val setup = Setup(root).rebuilt()
        val all = setup.fake.bookFiles()

        val restarted = setup.restarted()
        restarted.sync()
        assertEquals(all, setup.fake.bookFiles())

        restarted.sync()
        assertEquals(all, setup.fake.bookFiles())
    }

    @Test
    fun `cloud-only book files survive a mix of light, failed and full syncs`(@TempDir root: File) {
        val setup = Setup(root).rebuilt()
        val all = setup.fake.bookFiles()

        setup.lightSync()
        setup.cloud.failList = true
        setup.sync()
        setup.cloud.failList = false
        setup.sync()
        assertEquals(all, setup.fake.bookFiles())

        setup.sync()
        assertEquals(all, setup.fake.bookFiles())
    }

    @Test
    fun `cloud-only book files survive when the rebuilt state arrived although its upload was reported as failed`(
        @TempDir root: File,
    ) {
        val setup = Setup(root)
        setup.damage()
        setup.cloud.failAfterUpload = { it == STATE }
        setup.confirmRebuild()
        assertTrue(setup.state.isError)
        val all = setup.fake.bookFiles()

        setup.cloud.failAfterUpload = { false }
        setup.sync()
        assertEquals(all, setup.fake.bookFiles())
    }

    @Test
    fun `a book the user deletes after a rebuild is still removed from the cloud by the next sync`(@TempDir root: File) {
        val setup = Setup(root).rebuilt()
        val all = setup.fake.bookFiles()

        setup.repo.deleteBook(setup.local.id)
        setup.sync()

        assertEquals(all - setup.ownFiles(), setup.fake.bookFiles())
    }

    @Test
    fun `without a rebuild unreferenced book files are kept as well`(@TempDir root: File) {
        val setup = Setup(root)
        File(setup.cloudDir, "books/stray.txt").writeText("stray")

        repeat(3) { setup.sync() }

        assertTrue("stray.txt" in setup.fake.bookFiles())
        assertEquals(5, setup.fake.bookFiles().size)
        assertEquals(emptyList<String>(), setup.cloud.changes.filter { it.startsWith("delete") })
    }

    private fun Setup.assertUntouched(expectedState: ByteArray) = assertAll(
        { assertTrue(state.isError, "應回報失敗") },
        { assertEquals(CloudProviderType.WEBDAV, state.corruptStateProvider, "入口應保留") },
        { assertArrayEquals(expectedState, fake.stateBytes(), "雲端狀態檔不應改變") },
        { assertEquals(setOf("L.txt"), shelf(), "本機書架不應改變") },
    )

    @Test
    fun `nothing is replaced when the backup cannot be uploaded`(@TempDir root: File) {
        val setup = Setup(root)
        val damaged = setup.damage()
        setup.cloud.failUpload = { "corrupt-" in it }

        setup.confirmRebuild()

        setup.assertUntouched(damaged)
        assertEquals(emptyList<String>(), setup.cloud.changes)
    }

    @Test
    fun `nothing is replaced when the backup did not really arrive`(@TempDir root: File) {
        val setup = Setup(root)
        val damaged = setup.damage()
        setup.cloud.dropUpload = { "corrupt-" in it }

        setup.confirmRebuild()

        setup.assertUntouched(damaged)
    }

    @Test
    fun `a failed upload of the new state leaves the damaged file and a retry succeeds`(@TempDir root: File) {
        val setup = Setup(root)
        val damaged = setup.damage()
        setup.cloud.failUpload = { it == STATE }

        setup.confirmRebuild()

        setup.assertUntouched(damaged)
        assertEquals(1, setup.backups().size)

        setup.cloud.failUpload = { false }
        setup.confirmRebuild()

        assertFalse(setup.state.isError, setup.state.statusMessage)
        assertEquals(setOf("L.txt"), setup.cloudTitles())
    }

    @Test
    fun `a state another device repaired during the rebuild is not overwritten`(@TempDir root: File) {
        val setup = Setup(root)
        setup.damage()
        setup.cloud.afterUpload = { if ("corrupt-" in it) setup.stateFile.writeBytes(setup.validState) }

        setup.confirmRebuild()

        setup.assertUntouched(setup.validState)
    }

    @Test
    fun `a state that is readable again is merged instead of rebuilt`(@TempDir root: File) {
        val setup = Setup(root)
        setup.damage()
        setup.stateFile.writeBytes(setup.validState)

        setup.confirmRebuild()

        assertAll(
            { assertFalse(setup.state.isError, setup.state.statusMessage) },
            { assertNull(setup.state.corruptStateProvider) },
            { assertEquals(setOf("A.txt", "B.txt", "C.txt", "L.txt"), setup.shelf()) },
            { assertEquals(setOf("A.txt", "B.txt", "C.txt", "L.txt"), setup.cloudTitles()) },
            { assertEquals(emptyList<File>(), setup.backups()) },
        )
    }

    @Test
    fun `the user's consent does not carry over to another cloud service`(@TempDir root: File) {
        val setup = Setup(root)
        val damaged = setup.damage()
        setup.repo.saveCloudSyncConfig(
            SyncOverwriteWindowTests.CONFIG.copy(
                activeProvider = CloudProviderType.ONEDRIVE,
                oneDrive = OneDriveConfig(accessToken = "test"),
            )
        )

        setup.confirmRebuild()

        assertAll(
            { assertArrayEquals(damaged, setup.fake.stateBytes()) },
            { assertEquals(emptyList<String>(), setup.cloud.changes) },
        )
    }

    private companion object {
        const val STATE = "sync_state.json"
    }
}
