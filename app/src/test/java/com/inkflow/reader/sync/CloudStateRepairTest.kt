package com.inkflow.reader.sync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** The two cloud steps of a rebuild. The whole flow is covered by the desktop CloudStateRebuildTests. */
class CloudStateRepairTest {

    private class MemoryCloud : CloudStorageClient {
        val files = mutableMapOf<String, ByteArray>()
        var failUploads = false
        var dropUploads = false

        override val providerType = CloudProviderType.WEBDAV
        override suspend fun testConnection() = Result.success("OK")
        override suspend fun ensureRootFolder() = Result.success(Unit)
        override suspend fun listFiles(subFolder: String) = Result.success(emptyList<RemoteFileEntry>())
        override suspend fun downloadBytes(remotePath: String): Result<ByteArray?> = Result.success(files[remotePath])
        override suspend fun uploadBytes(remotePath: String, data: ByteArray, contentType: String): Result<Unit> {
            if (failUploads) return Result.failure(IOException("模擬上傳失敗"))
            if (!dropUploads) files[remotePath] = data
            return Result.success(Unit)
        }
        override suspend fun downloadFile(remotePath: String, destFile: File): Result<Boolean> = error("unused")
        override suspend fun uploadFile(remotePath: String, sourceFile: File, contentType: String): Result<Unit> =
            error("unused")
        override suspend fun deleteFile(remotePath: String): Result<Unit> = error("unused")
    }

    private val state = "sync_state.json"
    private val damaged = "{\"books\":[".toByteArray()
    private val rebuilt = "{\"books\":[]}".toByteArray()
    private val cloud = MemoryCloud().apply { files[state] = damaged }

    @Test
    fun `the damaged file is kept under a new name before it is replaced`() = runBlocking {
        val backup = CloudStateRepair.backUp(cloud, state, damaged, nowMs = 1_700_000_000_000L)
        assertTrue(backup, Regex("""sync_state\.corrupt-\d{8}-\d{9}\.json""").matches(backup))
        assertArrayEquals(damaged, cloud.files[backup])
        assertArrayEquals("備份階段不得改動狀態檔", damaged, cloud.files[state])

        CloudStateRepair.replaceState(cloud, state, damaged, rebuilt)
        assertArrayEquals(rebuilt, cloud.files[state])
        assertArrayEquals(damaged, cloud.files[backup])
    }

    @Test
    fun `a backup that fails or does not arrive stops the rebuild`() = runBlocking {
        cloud.failUploads = true
        assertTrue(runCatching { CloudStateRepair.backUp(cloud, state, damaged) }.isFailure)
        cloud.failUploads = false
        cloud.dropUploads = true
        assertTrue(runCatching { CloudStateRepair.backUp(cloud, state, damaged) }.isFailure)
        assertEquals(setOf(state), cloud.files.keys)
        assertArrayEquals(damaged, cloud.files[state])
    }

    @Test
    fun `a state that changed since it was read is not replaced`() = runBlocking {
        val other = "{\"books\":[{}]}".toByteArray()
        cloud.files[state] = other
        assertTrue(runCatching { CloudStateRepair.replaceState(cloud, state, damaged, rebuilt) }.isFailure)
        assertArrayEquals(other, cloud.files[state])

        cloud.files.remove(state)
        assertTrue(runCatching { CloudStateRepair.replaceState(cloud, state, damaged, rebuilt) }.isFailure)
        assertTrue(cloud.files.isEmpty())
    }
}
