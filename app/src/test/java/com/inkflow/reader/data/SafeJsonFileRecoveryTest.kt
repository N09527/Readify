package com.inkflow.reader.data

import com.inkflow.reader.data.SafeJsonFile.Status
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A file that is damaged or unreadable must never be mistaken for an empty one. */
class SafeJsonFileRecoveryTest {

    @get:Rule
    val temp = TemporaryFolder()
    private val dir: File get() = temp.root

    private val target get() = File(dir, "state.json")
    private val backup get() = File(dir, "state.json.bak")
    private val older get() = File(dir, "state.json.bak.prev")
    private val corruptCopies get() = dir.listFiles()!!.filter { ".corrupt-" in it.name }.sortedBy { it.name }

    private val statuses = mutableListOf<Status>()
    private var unreadable: File? = null
    private var readAttempts = 0

    /** Content is `[a,b,c]`; a record `?` is damaged. */
    private fun parse(text: String): SafeJsonFile.Parsed<List<String>> {
        require(text.startsWith("[") && text.endsWith("]"))
        val records = text.drop(1).dropLast(1).split(",").filter { it.isNotEmpty() }
        val good = records.filter { it != "?" }
        return SafeJsonFile.Parsed(good, skippedRecords = good.size < records.size)
    }

    private fun read(): List<String> = SafeJsonFile.read(target, emptyList(), { status, _ -> statuses.add(status) }, ::parse) {
        readAttempts++
        if (it == unreadable) throw IOException("test: in use")
        Files.readAllBytes(it.toPath())
    }

    private fun readAfterRestart(): List<String> {
        SafeJsonFile.forgetSessionForTest()
        return read()
    }

    private fun File.age(hours: Int) = assertTrue(setLastModified(System.currentTimeMillis() - hours * 3_600_000L))

    @Test
    fun missingFileWithoutBackupIsAFreshInstall() {
        assertEquals(emptyList<String>(), read())
        assertEquals(listOf(Status.OK), statuses)
        SafeJsonFile.write(target, "[a]")
        assertEquals(listOf("a"), read())
    }

    @Test
    fun missingFileIsRestoredFromTheBackup() {
        backup.writeText("[a,b]")
        assertEquals(listOf("a", "b"), read())
        assertEquals(listOf(Status.RESTORED), statuses)
        assertEquals("[a,b]", target.readText())
    }

    @Test
    fun damagedFileIsKeptAndTheBackupRestored() {
        for (damaged in listOf("", "[a,b", "[\uFFFD")) {
            target.writeText(damaged)
            backup.writeText("[a,b]")
            assertEquals(listOf("a", "b"), read())
            assertEquals(Status.RESTORED, statuses.last())
            assertEquals("[a,b]", target.readText())
            assertEquals(damaged, corruptCopies.last().readText())
        }
        assertEquals(3, corruptCopies.size)
    }

    @Test
    fun damagedBytesAreKeptExactly() {
        val damaged = byteArrayOf(0x5B, 0xE6.toByte(), 0x9B.toByte())
        target.writeBytes(damaged)
        read()
        assertArrayEquals(damaged, corruptCopies.single().readBytes())
    }

    @Test
    fun olderBackupIsUsedWhenTheNewerOneIsDamagedToo() {
        target.writeText("[a")
        backup.writeText("[b")
        older.writeText("[c]")
        assertEquals(listOf("c"), read())
        assertEquals(listOf("[a", "[b"), corruptCopies.map { it.readText() })
        readAfterRestart()
        assertEquals("[c]", older.readText())
    }

    @Test
    fun whenEverythingIsDamagedItSaysSoAndKeepsAllCopies() {
        target.writeText("[a")
        backup.writeText("[b")
        older.writeText("[c")
        assertEquals(emptyList<String>(), read())
        assertEquals(listOf(Status.LOST), statuses)
        assertEquals(listOf("[a", "[b", "[c"), corruptCopies.map { it.readText() })
        SafeJsonFile.write(target, "[new]")
        assertEquals(listOf("new"), read())
    }

    @Test
    fun atMostThreeCorruptCopiesAreKept() {
        (1..5).forEach {
            target.writeText("[$it")
            read()
        }
        assertEquals(listOf("[3", "[4", "[5"), corruptCopies.map { it.readText() })
    }

    @Test
    fun damagedRecordIsSkippedAndTheOriginalKeptOnce() {
        target.writeText("[a,?,c]")
        repeat(3) { assertEquals(listOf("a", "c"), read()) }
        assertEquals(listOf(Status.PARTIAL, Status.OK, Status.OK), statuses)
        assertEquals(listOf("[a,?,c]"), corruptCopies.map { it.readText() })
        assertFalse("a damaged version must not become the backup", backup.exists())
        SafeJsonFile.write(target, "[a,c]")
        assertEquals("[a,c]", target.readText())
    }

    @Test
    fun unreadableFileBlocksWritesUntilItCanBeReadAgain() {
        target.writeText("[a]")
        unreadable = target
        assertEquals(emptyList<String>(), read())
        assertTrue("should have retried", readAttempts > 1)
        assertTrue(SafeJsonFile.isPaused(target))

        SafeJsonFile.write(target, "[]")
        assertEquals("[a]", target.readText())
        assertEquals(0, corruptCopies.size)

        unreadable = null
        assertEquals(listOf("a"), read())
        assertEquals(listOf(Status.PAUSED, Status.OK), statuses)
        SafeJsonFile.write(target, "[a,b]")
        assertEquals("[a,b]", target.readText())
    }

    @Test
    fun aBriefReadErrorIsRetried() {
        target.writeText("[a]")
        var calls = 0
        val value = SafeJsonFile.read(target, emptyList(), { status, _ -> statuses.add(status) }, ::parse) {
            if (++calls == 1) throw IOException("test: in use")
            Files.readAllBytes(it.toPath())
        }
        assertEquals(listOf("a"), value)
        assertEquals(listOf(Status.OK), statuses)
    }

    @Test
    fun unreadableBackupBlocksWritesInsteadOfStartingEmpty() {
        backup.writeText("[a]")
        unreadable = backup
        assertEquals(emptyList<String>(), read())
        SafeJsonFile.write(target, "[]")
        assertFalse(target.exists())
        unreadable = null
        assertEquals(listOf("a"), read())
    }

    @Test
    fun backupIsMadeOncePerStartAndNotOnEverySave() {
        SafeJsonFile.write(target, "[1]")
        read()
        SafeJsonFile.write(target, "[2]")
        read()
        assertEquals("[1]", backup.readText())
        readAfterRestart()
        assertEquals("[2]", backup.readText())
    }

    @Test
    fun olderBackupIsReplacedOnlyAfterADay() {
        SafeJsonFile.write(target, "[1]")
        read()
        SafeJsonFile.write(target, "[2]")
        readAfterRestart()
        assertEquals("[2]" to "[1]", backup.readText() to older.readText())

        SafeJsonFile.write(target, "[3]")
        readAfterRestart()
        assertEquals("[3]" to "[1]", backup.readText() to older.readText())

        older.age(hours = 25)
        SafeJsonFile.write(target, "[4]")
        readAfterRestart()
        assertEquals("[4]" to "[3]", backup.readText() to older.readText())
    }

    @Test
    fun replacementCountTellsRestoredFromReadNormally() {
        SafeJsonFile.write(target, "[a]")
        read()
        val before = SafeJsonFile.replacementCount(target)
        read()
        assertEquals(before, SafeJsonFile.replacementCount(target))
        target.writeText("[a")
        read()
        assertEquals(before + 1, SafeJsonFile.replacementCount(target))
    }
}
