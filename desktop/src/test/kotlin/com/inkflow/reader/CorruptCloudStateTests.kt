package com.inkflow.reader

import com.inkflow.reader.sync.CloudStorageClient
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncManager
import com.inkflow.reader.sync.SyncReport
import com.inkflow.reader.data.AppRepository
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertAll
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File

/**
 * A cloud `sync_state.json` that downloads fine but cannot be parsed must stop the sync.
 * Treating it as "no cloud data yet" would replace the cloud record with this device's data.
 */
class CorruptCloudStateTests {

    /** Records every call that would change the cloud, on top of the shared fake cloud. */
    private class RecordingCloud(
        private val fake: SyncOverwriteWindowTests.FakeCloud,
    ) : CloudStorageClient by fake {
        val writes = mutableListOf<String>()

        override suspend fun uploadBytes(remotePath: String, data: ByteArray, contentType: String): Result<Unit> {
            writes += "uploadBytes $remotePath"
            return fake.uploadBytes(remotePath, data, contentType)
        }

        override suspend fun uploadFile(remotePath: String, sourceFile: File, contentType: String): Result<Unit> {
            writes += "uploadFile $remotePath"
            return fake.uploadFile(remotePath, sourceFile, contentType)
        }

        override suspend fun deleteFile(remotePath: String): Result<Unit> {
            writes += "deleteFile $remotePath"
            return fake.deleteFile(remotePath)
        }
    }

    private class Setup(root: File) {
        val cloudDir = File(root, "cloud").apply { mkdirs() }
        val stateFile = File(cloudDir, "sync_state.json")
        val fake = SyncOverwriteWindowTests.FakeCloud(cloudDir)
        val cloud = RecordingCloud(fake)
        val repo = AppRepository(
            File(root, "new_data").apply { mkdirs() },
            File(root, "new_cache").apply { mkdirs() },
            AppRepository.DeviceSettingsIdentity("new", "windows", "desktop", "new"),
        )
        private val manager = CloudSyncManager(repo) { _, _ -> cloud }

        fun sync(config: CloudSyncConfig = SyncOverwriteWindowTests.CONFIG): Result<SyncReport> = runBlocking {
            manager.syncNow(config, onConfigUpdated = {}, onProgress = {})
        }
    }

    /** Another device has already synced three books. */
    private fun cloudWithThreeBooks(root: File): Setup {
        val setup = Setup(root)
        val other = SyncOverwriteWindowTests.Device(root, "device_b", setup.fake)
        listOf("A", "B", "C").forEach { other.import(it) }
        other.sync()
        assertEquals(3, setup.fake.state().getJSONArray("books").length())
        return setup
    }

    private fun corrupt(valid: ByteArray, kind: String): ByteArray = when (kind) {
        "truncated" -> valid.copyOf(valid.size / 2)
        "empty" -> ByteArray(0)
        "zeros" -> ByteArray(valid.size)
        "html" -> "<html><body>Sign in</body></html>".toByteArray()
        "array" -> "[]".toByteArray()
        else -> error(kind)
    }

    @ParameterizedTest
    @ValueSource(strings = ["truncated", "empty", "zeros", "html", "array"])
    fun `an unparseable cloud state aborts the sync and leaves cloud and shelf alone`(kind: String, @TempDir root: File) {
        val setup = cloudWithThreeBooks(root)
        val damaged = corrupt(setup.fake.stateBytes(), kind)
        setup.stateFile.writeBytes(damaged)
        val filesBefore = setup.fake.bookFiles()
        val source = File(root, "L.txt").apply { writeText("第一章 本機的書\n".repeat(40)) }
        val local = setup.repo.importSingleLocalFile(source)
        setup.repo.saveBooks(listOf(local))

        val result = setup.sync()

        assertAll(
            kind,
            { assertTrue(result.isFailure, "應中止同步並回報失敗") },
            {
                val message = result.exceptionOrNull()?.message.orEmpty()
                assertTrue("sync_state.json" in message && "中止同步" in message, "錯誤應可辨識，實際為：$message")
            },
            { assertEquals(emptyList<String>(), setup.cloud.writes, "不應有任何雲端寫入或刪除") },
            { assertArrayEquals(damaged, setup.fake.stateBytes(), "雲端狀態檔不應改變") },
            { assertEquals(filesBefore, setup.fake.bookFiles(), "雲端書檔不應改變") },
            { assertEquals(listOf(local.id), setup.repo.loadBooks().map { it.id }, "本機書架不應改變") },
            { assertEquals(0L, setup.repo.loadCloudSyncConfig().lastSyncTimeMs, "不應記為同步成功") },
        )
    }

    @Test
    fun `sync works again once the cloud state is readable`(@TempDir root: File) {
        val setup = cloudWithThreeBooks(root)
        val valid = setup.fake.stateBytes()
        setup.stateFile.writeBytes(corrupt(valid, "truncated"))
        setup.sync()

        setup.stateFile.writeBytes(valid)
        setup.sync().getOrThrow()

        assertAll(
            { assertEquals(3, setup.repo.loadBooks().size, "新裝置應取得三本書") },
            { assertEquals(3, setup.fake.state().getJSONArray("books").length(), "雲端仍有三筆") },
        )
    }

    @Test
    fun `control - a missing cloud state is a first sync and completes`(@TempDir root: File) {
        val setup = Setup(root)
        val source = File(root, "L.txt").apply { writeText("第一章 本機的書\n".repeat(40)) }
        val local = setup.repo.importSingleLocalFile(source)
        setup.repo.saveBooks(listOf(local))
        assertFalse(setup.stateFile.exists())

        val report = setup.sync().getOrThrow()

        assertAll(
            { assertEquals(emptyList<String>(), report.errors) },
            { assertEquals(1, setup.fake.state().getJSONArray("books").length(), "雲端應建立狀態檔") },
            { assertTrue("uploadBytes sync_state.json" in setup.cloud.writes) },
            { assertTrue(setup.repo.loadCloudSyncConfig().lastSyncTimeMs > 0L) },
        )
    }
}
