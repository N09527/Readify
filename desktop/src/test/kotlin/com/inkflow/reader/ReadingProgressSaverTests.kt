package com.inkflow.reader

import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.ReadingProgressSaver
import com.inkflow.reader.data.SafeJsonFile.Status
import com.inkflow.reader.data.StorageHealth
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch

class ReadingProgressSaverTests {

    @AfterEach
    fun clearNotices() {
        StorageHealth.reporter("書架")(Status.OK, 0L)
        StorageHealth.dismiss()
    }

    @Test
    fun pageTurnsAreSavedInOrderWithoutWaiting(@TempDir dir: File) {
        val repo = AppRepository(dir, File(dir, "cache"))
        repo.saveBooks(AtomicStateWriteTests.sampleBooks(1))
        val diskIsBusy = CountDownLatch(1)
        ReadingProgressSaver.submit { diskIsBusy.await() }

        (1..30).forEach { page -> ReadingProgressSaver.submit { repo.updateBookProgress("b0", 0, page, page / 100f) } }
        assertEquals(0, repo.loadBooks().single().lastCharOffset, "a page turn must not wait for the disk")

        diskIsBusy.countDown()
        assertTrue(ReadingProgressSaver.flush())
        assertEquals(30, repo.loadBooks().single().lastCharOffset)
    }

    @Test
    fun aFailedSaveIsReportedAndDoesNotStopTheNextOne() {
        var saved = false
        ReadingProgressSaver.submit { throw IOException("test: disk full") }
        ReadingProgressSaver.submit { saved = true }
        assertTrue(ReadingProgressSaver.flush())
        assertTrue(saved)
        assertTrue(StorageHealth.notices.value.values.any { "儲存失敗" in it.message })
    }

    @Test
    fun pausedNoticeStaysUntilTheFileCanBeReadAgain() {
        val report = StorageHealth.reporter("書架")
        report(Status.PAUSED, 0L)
        StorageHealth.dismiss()
        assertTrue("暫停寫入" in StorageHealth.notices.value.getValue("書架").message)
        report(Status.OK, 0L)
        assertNull(StorageHealth.notices.value["書架"])

        report(Status.RESTORED, 0L)
        report(Status.OK, 0L)
        assertTrue("備份" in StorageHealth.notices.value.getValue("書架").message)
        StorageHealth.dismiss()
        assertNull(StorageHealth.notices.value["書架"])
    }
}
