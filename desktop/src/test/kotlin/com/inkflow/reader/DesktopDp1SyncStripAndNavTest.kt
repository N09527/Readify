package com.inkflow.reader

import com.inkflow.reader.data.StorageHealth
import com.inkflow.reader.desktop.ui.DesktopBackAction
import com.inkflow.reader.desktop.ui.DesktopTopRoute
import com.inkflow.reader.desktop.ui.DesktopTopTab
import com.inkflow.reader.desktop.ui.SyncStripKind
import com.inkflow.reader.desktop.ui.findLatestUnfinishedBook
import com.inkflow.reader.desktop.ui.hasActiveDesktopOverlay
import com.inkflow.reader.desktop.ui.isDesktopReaderRoute
import com.inkflow.reader.desktop.ui.isDesktopTopNavVisible
import com.inkflow.reader.desktop.ui.resolveDesktopBackAction
import com.inkflow.reader.desktop.ui.resolveDesktopBackTargetOnRoot
import com.inkflow.reader.desktop.ui.resolveDesktopRoute
import com.inkflow.reader.desktop.ui.resolveSyncStripModel
import com.inkflow.reader.extensions.DesktopCatalogueSource
import com.inkflow.reader.extensions.OnlineChapterRecord
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.BookContentType
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncCoordinator
import com.inkflow.reader.sync.WebDavConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Calendar
import java.util.TimeZone

class DesktopDp1SyncStripAndNavTest {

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
        contentType: BookContentType = BookContentType.TEXT,
    ) = BookItem(
        id = id,
        title = "Book $id",
        format = format,
        contentType = contentType,
        localPath = "/books/$id.epub",
        lastReadTime = lastReadTime,
        addedTime = addedTime,
        readingProgress = readingProgress,
        isRead = isRead,
        hasStartedReading = hasStartedReading,
    )

    private fun makeOnlineWork() = OnlineWorkRecord(
        sourceId = "src1",
        sourceName = "TestSource",
        workUrl = "https://example.com/work/1",
        title = "Test Online Work",
    )

    private fun makeOnlineChapter() = OnlineChapterRecord(
        url = "https://example.com/work/1/ch1",
        name = "Ch 1",
    )

    private fun makeSource() = DesktopCatalogueSource(
        id = "src1",
        name = "TestSource",
        lang = "zh",
        pkgName = "com.example.ext",
        baseUrl = "https://example.com",
        supportsLatest = true,
        isConfigurable = false,
        isNsfw = false,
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
        val now = utcMs(2026, Calendar.DECEMBER, 26, 14, 30)
        val sameDay = utcMs(2026, Calendar.DECEMBER, 26, 9, 5)
        val prevDay = utcMs(2026, Calendar.DECEMBER, 25, 21, 45)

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
        assertEquals("已同步 · 12/25 21:45", mPrev.primaryText)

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
            syncState = CloudSyncCoordinator.UiState(isSyncing = true, statusMessage = "   "),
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
    fun `storage alert does not duplicate StorageNoticeBar copy and respects pause priority`() {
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

        val multiPaused = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(),
            config = configuredConfig(),
            storageNotices = mapOf(
                "書庫" to StorageHealth.Notice(pausedMsg, canDismiss = false),
                "設定" to StorageHealth.Notice(restoredMsg, canDismiss = true),
            ),
        )
        assertTrue(multiPaused.primaryText.contains("2 項"))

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
    fun `findLatestUnfinishedBook breaks full timestamp ties by id and keeps zero to 98 pct`() {
        val zeroPct = makeBook(id = "a", lastReadTime = 5000L, addedTime = 10L, hasStartedReading = true, readingProgress = 0f)
        val ninetyEightPct = makeBook(id = "b", lastReadTime = 5000L, addedTime = 10L, hasStartedReading = true, readingProgress = 0.98f)
        val ninetyNinePct = makeBook(id = "z", lastReadTime = 5000L, addedTime = 10L, hasStartedReading = true, readingProgress = 0.99f)
        assertEquals("b", findLatestUnfinishedBook(listOf(zeroPct, ninetyEightPct, ninetyNinePct))?.id)
        assertEquals("a", findLatestUnfinishedBook(listOf(zeroPct, ninetyNinePct))?.id)
    }

    @Test
    fun `top tab switching and overlay flags control route and top nav visibility`() {
        val settings = ReaderSettings()
        val textBook = makeBook(id = "t1", lastReadTime = 200L, format = BookFormat.EPUB, contentType = BookContentType.TEXT)
        val comicBook = makeBook(id = "c1", lastReadTime = 300L, format = BookFormat.CBZ, contentType = BookContentType.COMIC)
        val work = makeOnlineWork()
        val chapter = makeOnlineChapter()
        val source = makeSource()

        assertFalse(hasActiveDesktopOverlay(false, false, false, false, false, false))
        assertTrue(isDesktopTopNavVisible(false, false, false, false, false, false))
        assertFalse(isDesktopTopNavVisible(true, false, false, false, false, false))
        assertFalse(isDesktopTopNavVisible(false, true, false, false, false, false))
        assertFalse(isDesktopTopNavVisible(false, false, true, false, false, false))
        assertFalse(isDesktopTopNavVisible(false, false, false, true, false, false))
        assertFalse(isDesktopTopNavVisible(false, false, false, false, true, false))
        assertFalse(isDesktopTopNavVisible(false, false, false, false, false, true))

        assertEquals(
            DesktopTopRoute.Bookshelf,
            resolveDesktopRoute(false, null, null, settings, null, null, false, DesktopTopTab.SHELF),
        )
        assertEquals(
            DesktopTopRoute.ReadingEmpty,
            resolveDesktopRoute(false, null, null, settings, null, null, false, DesktopTopTab.READING),
        )
        assertEquals(
            DesktopTopRoute.Study,
            resolveDesktopRoute(false, null, null, settings, null, null, false, DesktopTopTab.STUDY),
        )

        // Overlay precedence: CloudSync > OnlineReader > LocalReader > OnlineWork > BrowseSource > ExtensionsHub
        assertEquals(
            DesktopTopRoute.CloudSync,
            resolveDesktopRoute(true, Triple(work, chapter, 0), textBook, settings, work, source, true, DesktopTopTab.STUDY),
        )
        assertEquals(
            DesktopTopRoute.OnlineReader(work, chapter, 0),
            resolveDesktopRoute(false, Triple(work, chapter, 0), textBook, settings, work, source, true, DesktopTopTab.STUDY),
        )
        assertEquals(
            DesktopTopRoute.LocalTextReader(textBook),
            resolveDesktopRoute(false, null, textBook, settings, work, source, true, DesktopTopTab.STUDY),
        )
        assertEquals(
            DesktopTopRoute.LocalVisualReader(comicBook),
            resolveDesktopRoute(false, null, comicBook, settings, work, source, true, DesktopTopTab.STUDY),
        )
        assertEquals(
            DesktopTopRoute.OnlineWorkDetail(work),
            resolveDesktopRoute(false, null, null, settings, work, source, true, DesktopTopTab.STUDY),
        )
        assertEquals(
            DesktopTopRoute.BrowseSource(source),
            resolveDesktopRoute(false, null, null, settings, null, source, true, DesktopTopTab.STUDY),
        )
        assertEquals(
            DesktopTopRoute.ExtensionsHub,
            resolveDesktopRoute(false, null, null, settings, null, null, true, DesktopTopTab.STUDY),
        )
    }

    @Test
    fun `reader routes hide window-level sync status strip while non-reader routes keep it`() {
        val textBook = makeBook(id = "t1", lastReadTime = 200L)
        val work = makeOnlineWork()
        val chapter = makeOnlineChapter()
        val source = makeSource()

        assertTrue(isDesktopReaderRoute(DesktopTopRoute.LocalTextReader(textBook)))
        assertTrue(isDesktopReaderRoute(DesktopTopRoute.LocalVisualReader(textBook)))
        assertTrue(isDesktopReaderRoute(DesktopTopRoute.OnlineReader(work, chapter, 0)))

        assertFalse(isDesktopReaderRoute(DesktopTopRoute.Bookshelf))
        assertFalse(isDesktopReaderRoute(DesktopTopRoute.ReadingEmpty))
        assertFalse(isDesktopReaderRoute(DesktopTopRoute.Study))
        assertFalse(isDesktopReaderRoute(DesktopTopRoute.CloudSync))
        assertFalse(isDesktopReaderRoute(DesktopTopRoute.ExtensionsHub))
        assertFalse(isDesktopReaderRoute(DesktopTopRoute.BrowseSource(source)))
        assertFalse(isDesktopReaderRoute(DesktopTopRoute.OnlineWorkDetail(work)))
    }

    @Test
    fun `back actions respect overlay precedence and return non-shelf tabs to shelf`() {
        assertNull(resolveDesktopBackTargetOnRoot(DesktopTopTab.SHELF))
        assertEquals(DesktopTopTab.SHELF, resolveDesktopBackTargetOnRoot(DesktopTopTab.READING))
        assertEquals(DesktopTopTab.SHELF, resolveDesktopBackTargetOnRoot(DesktopTopTab.STUDY))

        assertEquals(
            DesktopBackAction.CLOSE_CLOUD_SYNC,
            resolveDesktopBackAction(true, true, true, true, true, true, DesktopTopTab.STUDY, "Sub"),
        )
        assertEquals(
            DesktopBackAction.CLOSE_ONLINE_READER,
            resolveDesktopBackAction(false, true, true, true, true, true, DesktopTopTab.STUDY, "Sub"),
        )
        assertEquals(
            DesktopBackAction.CLOSE_LOCAL_READER,
            resolveDesktopBackAction(false, false, true, true, true, true, DesktopTopTab.STUDY, "Sub"),
        )
        assertEquals(
            DesktopBackAction.RETURN_TO_SHELF_TAB,
            resolveDesktopBackAction(false, false, false, false, false, false, DesktopTopTab.STUDY, "Sub"),
        )
        assertEquals(
            DesktopBackAction.RETURN_TO_SHELF_TAB,
            resolveDesktopBackAction(false, false, false, false, false, false, DesktopTopTab.READING, ""),
        )
        assertEquals(
            DesktopBackAction.NAVIGATE_FOLDER_UP,
            resolveDesktopBackAction(false, false, false, false, false, false, DesktopTopTab.SHELF, "小說/奇幻"),
        )
        assertEquals(
            DesktopBackAction.NONE,
            resolveDesktopBackAction(false, false, false, false, false, false, DesktopTopTab.SHELF, ""),
        )
    }
}
