package com.inkflow.reader.ui

import com.inkflow.reader.data.StorageHealth
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncCoordinator
import com.inkflow.reader.sync.WebDavConfig
import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wp1SyncStripAndNavTest {

    private val utc: TimeZone = TimeZone.getTimeZone("UTC")

    private fun configuredConfig(
        lastSyncTimeMs: Long = 0L,
        lastSyncSummary: String = "",
    ) = CloudSyncConfig(
        activeProvider = CloudProviderType.WEBDAV,
        lastSyncTimeMs = lastSyncTimeMs,
        lastSyncSummary = lastSyncSummary,
        webDav = WebDavConfig(serverUrl = "https://dav.example.com"),
    )

    private fun makeBook(
        id: String,
        lastReadTime: Long,
        addedTime: Long = 100L,
        hasStartedReading: Boolean = true,
        readingProgress: Float = 0.3f,
        isRead: Boolean = false,
        format: BookFormat = BookFormat.EPUB,
    ) = BookItem(
        id = id,
        title = "Book $id",
        format = format,
        localPath = "/books/$id.epub",
        lastReadTime = lastReadTime,
        addedTime = addedTime,
        readingProgress = readingProgress,
        isRead = isRead,
        hasStartedReading = hasStartedReading,
    )

    private fun utcMs(year: Int, monthZeroBased: Int, day: Int, hour: Int, minute: Int): Long {
        return Calendar.getInstance(utc).apply {
            clear()
            set(year, monthZeroBased, day, hour, minute, 0)
        }.timeInMillis
    }

    @Test
    fun `unconfigured provider shows neutral state without error`() {
        val model = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(),
            config = CloudSyncConfig(),
            storageNotices = emptyMap(),
        )
        assertEquals(SyncStripKind.UNCONFIGURED, model.kind)
        assertEquals("未設定雲端同步", model.primaryText)
        assertFalse(model.isStoragePaused)
    }

    @Test
    fun `synced state formats same-day and cross-day timestamps and handles zero timestamp`() {
        val now = utcMs(2026, Calendar.DECEMBER, 25, 14, 30)
        val sameDay = utcMs(2026, Calendar.DECEMBER, 25, 9, 5)
        val prevDay = utcMs(2026, Calendar.DECEMBER, 24, 21, 45)

        val mSame = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(),
            config = configuredConfig(lastSyncTimeMs = sameDay, lastSyncSummary = "[WebDAV] 已同步 3 本進度"),
            storageNotices = emptyMap(),
            nowMs = now,
            zone = utc,
        )
        assertEquals(SyncStripKind.SYNCED, mSame.kind)
        assertEquals("已同步 · 09:05", mSame.primaryText)
        assertTrue(mSame.summaryText!!.contains("09:05"))
        assertTrue(mSame.summaryText!!.contains("[WebDAV] 已同步 3 本進度"))

        val mPrev = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(),
            config = configuredConfig(lastSyncTimeMs = prevDay),
            storageNotices = emptyMap(),
            nowMs = now,
            zone = utc,
        )
        assertEquals(SyncStripKind.SYNCED, mPrev.kind)
        assertEquals("已同步 · 12/24 21:45", mPrev.primaryText)

        val mNever = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(),
            config = configuredConfig(lastSyncTimeMs = 0L),
            storageNotices = emptyMap(),
            nowMs = now,
            zone = utc,
        )
        assertEquals(SyncStripKind.SYNCED, mNever.kind)
        assertEquals("已連線 · 尚未同步", mNever.primaryText)
    }

    @Test
    fun `syncing state preserves live statusMessage and provides fallback`() {
        val live = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(
                isSyncing = true,
                statusMessage = "正在上傳書檔 2/5…",
            ),
            config = configuredConfig(),
            storageNotices = emptyMap(),
        )
        assertEquals(SyncStripKind.SYNCING, live.kind)
        assertEquals("正在上傳書檔 2/5…", live.primaryText)

        val fallback = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(isSyncing = true, statusMessage = "  "),
            config = configuredConfig(),
            storageNotices = emptyMap(),
        )
        assertEquals(SyncStripKind.SYNCING, fallback.kind)
        assertEquals("正在背景同步…", fallback.primaryText)
    }

    @Test
    fun `error state shows single-line headline and keeps full detail plus repair hint`() {
        val raw = "同步失敗：HTTP 500\n詳細原因 line 2\nline 3"
        val model = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(
                isError = true,
                statusMessage = raw,
                corruptStateProvider = CloudProviderType.WEBDAV,
            ),
            config = configuredConfig(),
            storageNotices = emptyMap(),
        )
        assertEquals(SyncStripKind.ERROR, model.kind)
        assertEquals("同步失敗：HTTP 500", model.primaryText)
        assertTrue(model.summaryText!!.contains("line 2"))
        assertTrue(model.summaryText!!.contains("修復"))
    }

    @Test
    fun `storage alert does not duplicate StorageNoticeBar message text and respects pause priority`() {
        val pausedMsg = "「書庫」暫時無法讀取，已暫停寫入。恢復之前的變更不會儲存，也不會同步。"
        val restoredMsg = "「設定」資料檔損壞或遺失，已還原為 2026/12/25 10:00 的備份。"

        val pausedModel = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(isSyncing = true, statusMessage = "同步中…"),
            config = configuredConfig(),
            storageNotices = mapOf("書庫" to StorageHealth.Notice(pausedMsg, canDismiss = false)),
        )
        assertEquals(SyncStripKind.STORAGE_ALERT, pausedModel.kind)
        assertTrue(pausedModel.isStoragePaused)
        assertFalse(pausedModel.primaryText.contains(pausedMsg))
        assertFalse(pausedModel.summaryText!!.contains(pausedMsg))

        val dismissibleIdle = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(isSyncing = false),
            config = configuredConfig(),
            storageNotices = mapOf("設定" to StorageHealth.Notice(restoredMsg, canDismiss = true)),
        )
        assertEquals(SyncStripKind.STORAGE_ALERT, dismissibleIdle.kind)
        assertFalse(dismissibleIdle.isStoragePaused)
        assertFalse(dismissibleIdle.primaryText.contains(restoredMsg))
        assertFalse(dismissibleIdle.summaryText!!.contains(restoredMsg))

        val dismissibleWhileSyncing = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(isSyncing = true, statusMessage = "正在同步進度…"),
            config = configuredConfig(),
            storageNotices = mapOf("設定" to StorageHealth.Notice(restoredMsg, canDismiss = true)),
        )
        assertEquals(SyncStripKind.SYNCING, dismissibleWhileSyncing.kind)
    }

    @Test
    fun `findLatestUnfinishedBook excludes unread and finished books and uses deterministic tie break`() {
        assertNull(findLatestUnfinishedBook(emptyList()))

        val unreadNew = makeBook(id = "unread", lastReadTime = 9999L, hasStartedReading = false, readingProgress = 0f)
        val finishedByFlag = makeBook(id = "done-flag", lastReadTime = 8888L, hasStartedReading = true, readingProgress = 0.5f, isRead = true)
        val finishedByProgress = makeBook(id = "done-pct", lastReadTime = 7777L, hasStartedReading = true, readingProgress = 0.99f)
        assertNull(findLatestUnfinishedBook(listOf(unreadNew, finishedByFlag, finishedByProgress)))

        val older = makeBook(id = "old", lastReadTime = 1000L)
        val tieA = makeBook(id = "a", lastReadTime = 5000L, addedTime = 10L)
        val tieB = makeBook(id = "b", lastReadTime = 5000L, addedTime = 20L)
        val winner = findLatestUnfinishedBook(listOf(unreadNew, finishedByFlag, older, tieA, tieB))
        assertEquals("b", winner?.id)
    }

    @Test
    fun `overlay flags hide bottom nav and root back targets return to shelf`() {
        assertFalse(
            hasActiveOverlay(
                showCloudSync = false,
                hasActiveOnlineReader = false,
                hasActiveOnlineWork = false,
                hasActiveBrowseSource = false,
                showExtensionsHub = false,
                hasActiveBook = false,
            )
        )
        assertTrue(hasActiveOverlay(true, false, false, false, false, false))
        assertTrue(hasActiveOverlay(false, true, false, false, false, false))
        assertTrue(hasActiveOverlay(false, false, true, false, false, false))
        assertTrue(hasActiveOverlay(false, false, false, true, false, false))
        assertTrue(hasActiveOverlay(false, false, false, false, true, false))
        assertTrue(hasActiveOverlay(false, false, false, false, false, true))

        assertEquals("bookshelf", resolveActiveRoute(false, false, false, false, false, false, TopTab.SHELF))
        assertEquals("reading_empty", resolveActiveRoute(false, false, false, false, false, false, TopTab.READING))
        assertEquals("study", resolveActiveRoute(false, false, false, false, false, false, TopTab.STUDY))
        assertEquals("local_reader", resolveActiveRoute(false, false, false, false, false, true, TopTab.STUDY))
        assertEquals("extensions_hub", resolveActiveRoute(false, false, false, false, true, false, TopTab.STUDY))
        assertEquals("cloud_sync", resolveActiveRoute(true, false, false, false, false, true, TopTab.SHELF))

        assertNull(resolveBackTargetOnRoot(TopTab.SHELF))
        assertEquals(TopTab.SHELF, resolveBackTargetOnRoot(TopTab.READING))
        assertEquals(TopTab.SHELF, resolveBackTargetOnRoot(TopTab.STUDY))
    }

    @Test
    fun `findLatestUnfinishedBook breaks full timestamp ties by id and keeps zero to 98 pct`() {
        val zeroPct = makeBook(id = "a", lastReadTime = 5000L, addedTime = 10L, hasStartedReading = true, readingProgress = 0f)
        val ninetyEightPct = makeBook(id = "b", lastReadTime = 5000L, addedTime = 10L, hasStartedReading = true, readingProgress = 0.98f)
        val ninetyNinePct = makeBook(id = "z", lastReadTime = 5000L, addedTime = 10L, hasStartedReading = true, readingProgress = 0.99f)
        assertEquals("b", findLatestUnfinishedBook(listOf(zeroPct, ninetyEightPct, ninetyNinePct))?.id)
        assertEquals("a", findLatestUnfinishedBook(listOf(zeroPct, ninetyNinePct))?.id)
    }

    @Test
    fun `resolveActiveRoute enforces overlay precedence for online reader work and browse source`() {
        assertEquals("online_reader", resolveActiveRoute(false, true, true, true, true, true, TopTab.STUDY))
        assertEquals("online_work", resolveActiveRoute(false, false, true, true, true, true, TopTab.STUDY))
        assertEquals("source_browse", resolveActiveRoute(false, false, false, true, true, true, TopTab.STUDY))
        assertEquals("cloud_sync", resolveActiveRoute(true, true, true, true, true, true, TopTab.STUDY))
    }
}
