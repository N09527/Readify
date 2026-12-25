package com.inkflow.reader

import com.inkflow.reader.data.StorageHealth
import com.inkflow.reader.desktop.ui.CLOUD_FILE_MISSING
import com.inkflow.reader.desktop.ui.ComicPanelItem
import com.inkflow.reader.desktop.ui.DesktopBackAction
import com.inkflow.reader.desktop.ui.DesktopTopRoute
import com.inkflow.reader.desktop.ui.DesktopTopTab
import com.inkflow.reader.desktop.ui.ReaderSettingsTab
import com.inkflow.reader.desktop.ui.ShelfEntry
import com.inkflow.reader.desktop.ui.ShelfSource
import com.inkflow.reader.desktop.ui.ShelfSources
import com.inkflow.reader.desktop.ui.SyncStripKind
import com.inkflow.reader.desktop.ui.TextPanelItem
import com.inkflow.reader.desktop.ui.applyAppThemeChangeToSettings
import com.inkflow.reader.desktop.ui.cloudBookDetails
import com.inkflow.reader.desktop.ui.cloudLibraryIdentity
import com.inkflow.reader.desktop.ui.extractStripSingleLine
import com.inkflow.reader.desktop.ui.formatStudyExtensionsSummary
import com.inkflow.reader.desktop.ui.resolveDesktopBackAction
import com.inkflow.reader.desktop.ui.resolveDesktopRoute
import com.inkflow.reader.desktop.ui.resolveProviderStatusSummary
import com.inkflow.reader.desktop.ui.resolveStudyExtensionCounts
import com.inkflow.reader.desktop.ui.resolveSyncStripModel
import com.inkflow.reader.engine.PageContent
import com.inkflow.reader.engine.ReadingAnchor
import com.inkflow.reader.extensions.DesktopCatalogueSource
import com.inkflow.reader.extensions.InstalledExtension
import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.BookContentType
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ReaderTheme
import com.inkflow.reader.model.ShelfSortField
import com.inkflow.reader.sync.CloudOnlyBook
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncCoordinator
import com.inkflow.reader.sync.GoogleDriveConfig
import com.inkflow.reader.sync.OneDriveConfig
import com.inkflow.reader.sync.WebDavConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * DP5 coverage-gap tests for DP1–DP4 pure logic.
 * Existing test suites remain completely unmodified.
 */
class DesktopDp5RegressionTests {

    private fun makeBook(
        id: String,
        title: String = "Book $id",
        author: String = "",
        format: BookFormat = BookFormat.EPUB,
        contentType: BookContentType = BookContentType.TEXT,
    ) = BookItem(
        id = id,
        title = title,
        author = author,
        format = format,
        contentType = contentType,
        localPath = "/books/$id",
    )

    private fun makePage(index: Int, start: Int, end: Int) = PageContent(
        pageIndex = index,
        startOffset = start,
        endOffset = end,
        lines = emptyList(),
    )

    // ---------------- DP1 gaps ----------------

    @Test
    fun `dp1 resolveDesktopRoute classifies PDF reflow and comic-typed text containers`() {
        val pdfBook = makeBook("p1", format = BookFormat.PDF, contentType = BookContentType.PDF)
        assertTrue(
            resolveDesktopRoute(
                showCloudSync = false,
                activeOnlineReader = null,
                activeBook = pdfBook,
                settings = ReaderSettings(pdfReflowMode = false),
                activeOnlineWork = null,
                activeBrowseSource = null,
                showExtensionsHub = false,
                topTab = DesktopTopTab.SHELF,
            ) is DesktopTopRoute.LocalVisualReader,
        )
        assertTrue(
            resolveDesktopRoute(
                showCloudSync = false,
                activeOnlineReader = null,
                activeBook = pdfBook,
                settings = ReaderSettings(pdfReflowMode = true),
                activeOnlineWork = null,
                activeBrowseSource = null,
                showExtensionsHub = false,
                topTab = DesktopTopTab.SHELF,
            ) is DesktopTopRoute.LocalTextReader,
        )

        for (fmt in listOf(BookFormat.EPUB, BookFormat.MOBI, BookFormat.AZW3)) {
            val comicContainer = makeBook("c-$fmt", format = fmt, contentType = BookContentType.COMIC)
            assertTrue(
                resolveDesktopRoute(
                    showCloudSync = false,
                    activeOnlineReader = null,
                    activeBook = comicContainer,
                    settings = ReaderSettings(),
                    activeOnlineWork = null,
                    activeBrowseSource = null,
                    showExtensionsHub = false,
                    topTab = DesktopTopTab.SHELF,
                ) is DesktopTopRoute.LocalVisualReader,
                "Expected LocalVisualReader for $fmt marked COMIC",
            )
        }

        val txtBook = makeBook("t1", format = BookFormat.TXT, contentType = BookContentType.TEXT)
        assertTrue(
            resolveDesktopRoute(
                showCloudSync = false,
                activeOnlineReader = null,
                activeBook = txtBook,
                settings = ReaderSettings(),
                activeOnlineWork = null,
                activeBrowseSource = null,
                showExtensionsHub = false,
                topTab = DesktopTopTab.SHELF,
            ) is DesktopTopRoute.LocalTextReader,
        )
    }

    @Test
    fun `dp1 resolveDesktopBackAction covers middle overlay precedence branches`() {
        assertEquals(
            DesktopBackAction.CLOSE_ONLINE_WORK,
            resolveDesktopBackAction(false, false, false, true, true, true, DesktopTopTab.STUDY, "Sub"),
        )
        assertEquals(
            DesktopBackAction.CLOSE_BROWSE_SOURCE,
            resolveDesktopBackAction(false, false, false, false, true, true, DesktopTopTab.STUDY, "Sub"),
        )
        assertEquals(
            DesktopBackAction.CLOSE_EXTENSIONS_HUB,
            resolveDesktopBackAction(false, false, false, false, false, true, DesktopTopTab.STUDY, "Sub"),
        )
    }

    @Test
    fun `dp1 sync strip fallbacks preserve summary and skip blank leading lines`() {
        assertEquals("第二行", extractStripSingleLine("\n   \n  第二行  \n第三行", fallback = "預設"))
        assertEquals("預設", extractStripSingleLine(null, fallback = "預設"))
        assertEquals("預設", extractStripSingleLine("  \n  ", fallback = "預設"))

        val utc = TimeZone.getTimeZone("UTC")
        val now = Calendar.getInstance(utc).apply {
            clear()
            set(2026, Calendar.DECEMBER, 26, 12, 0, 0)
        }.timeInMillis

        val neverSyncedWithSummary = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(),
            config = CloudSyncConfig(
                activeProvider = CloudProviderType.WEBDAV,
                lastSyncTimeMs = 0L,
                lastSyncSummary = "初次連線",
                webDav = WebDavConfig(serverUrl = "https://dav.example.com"),
            ),
            storageNotices = emptyMap(),
            nowMs = now,
            zone = utc,
        )
        assertEquals(SyncStripKind.SYNCED, neverSyncedWithSummary.kind)
        assertEquals("已連線 · 尚未同步", neverSyncedWithSummary.primaryText)
        assertEquals("初次連線", neverSyncedWithSummary.summaryText)

        val errFallbackToCfg = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(isError = true, statusMessage = "   "),
            config = CloudSyncConfig(lastSyncSummary = "上次失敗紀錄"),
            storageNotices = emptyMap(),
            nowMs = now,
            zone = utc,
        )
        assertEquals(SyncStripKind.ERROR, errFallbackToCfg.kind)
        assertEquals("上次失敗紀錄", errFallbackToCfg.primaryText)

        val errDefault = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(isError = true, statusMessage = ""),
            config = CloudSyncConfig(lastSyncSummary = "  "),
            storageNotices = emptyMap(),
            nowMs = now,
            zone = utc,
        )
        assertEquals("同步發生異常", errDefault.primaryText)

        val pausedWithHistory = resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(),
            config = CloudSyncConfig(
                activeProvider = CloudProviderType.WEBDAV,
                lastSyncTimeMs = now,
                lastSyncSummary = "ok",
                webDav = WebDavConfig(serverUrl = "https://dav.example.com"),
            ),
            storageNotices = mapOf("書庫" to StorageHealth.Notice("敏感細節不重複", canDismiss = false)),
            nowMs = now,
            zone = utc,
        )
        assertEquals(SyncStripKind.STORAGE_ALERT, pausedWithHistory.kind)
        assertTrue(pausedWithHistory.isStoragePaused)
        assertTrue(pausedWithHistory.summaryText!!.contains("上次同步：12:00 · ok"))
        assertFalse(pausedWithHistory.summaryText!!.contains("敏感細節不重複"))
    }

    // ---------------- DP2 gaps ----------------

    @Test
    fun `dp2 cloudLibraryIdentity tracks OneDrive library fields and ignores token renewal`() {
        val base = CloudSyncConfig(
            activeProvider = CloudProviderType.ONEDRIVE,
            oneDrive = OneDriveConfig(
                clientId = "client-a",
                tenantId = "common",
                remoteFolder = "Readify",
                accessToken = "tok-1",
                refreshToken = "ref-1",
                tokenExpiresAtMs = 100L,
            ),
        )
        val renewed = base.copy(
            oneDrive = base.oneDrive.copy(
                accessToken = "tok-2",
                refreshToken = "ref-2",
                tokenExpiresAtMs = 999L,
            ),
        )
        assertEquals(cloudLibraryIdentity(base), cloudLibraryIdentity(renewed))
        assertNotEquals(
            cloudLibraryIdentity(base),
            cloudLibraryIdentity(base.copy(oneDrive = base.oneDrive.copy(clientId = "client-b"))),
        )
        assertNotEquals(
            cloudLibraryIdentity(base),
            cloudLibraryIdentity(base.copy(oneDrive = base.oneDrive.copy(tenantId = "org-1"))),
        )
        assertNotEquals(
            cloudLibraryIdentity(base),
            cloudLibraryIdentity(base.copy(oneDrive = base.oneDrive.copy(remoteFolder = "Books"))),
        )
    }

    @Test
    fun `dp2 visibleCloudBooks combines tag filter with search query and deduplicates identical entries`() {
        val dupA = CloudOnlyBook("c1", "Dune", "Herbert", BookFormat.EPUB, "dune.epub", 100L, true)
        val sameIdOtherFile = dupA.copy(fileName = "dune-alt.epub")
        assertEquals(
            emptyList<CloudOnlyBook>(),
            ShelfSources.visibleCloudBooks(
                source = ShelfSource.ALL,
                cloudBooks = listOf(dupA),
                localIds = emptySet(),
                hasTagFilter = true,
                query = "Dune",
            ),
        )
        val cloudOnly = ShelfSources.visibleCloudBooks(
            source = ShelfSource.CLOUD,
            cloudBooks = listOf(dupA, dupA.copy(), sameIdOtherFile),
            localIds = emptySet(),
            hasTagFilter = true,
            query = " dune ",
        )
        assertEquals(2, cloudOnly.size)
        val keys = ShelfSources.merge(
            source = ShelfSource.CLOUD,
            localBooks = emptyList(),
            cloudBooks = cloudOnly,
            sortField = ShelfSortField.AUTHOR,
            ascending = true,
            finishedLast = true,
        ).map(ShelfEntry::key)
        assertEquals(listOf("cloud_c1/dune-alt.epub", "cloud_c1/dune.epub"), keys)
    }

    @Test
    fun `dp2 cloudBookDetails formats author size and missing-file notice`() {
        val full = CloudOnlyBook("1", "書名", "作者甲", BookFormat.EPUB, "1.epub", 2L * 1024L * 1024L, true)
        assertEquals("作者甲 · EPUB · ${"%.1f MB".format(2.0)}", cloudBookDetails(full))

        val small = full.copy(sizeBytes = 500L)
        assertEquals("作者甲 · EPUB · 1 KB", cloudBookDetails(small))

        val missing = CloudOnlyBook("2", "無檔書", "   ", BookFormat.EPUB, "2.epub", 0L, false)
        assertEquals("EPUB · $CLOUD_FILE_MISSING", cloudBookDetails(missing))
    }

    // ---------------- DP3 gaps ----------------

    @Test
    fun `dp3 applyAppThemeChangeToSettings clears sepia when switching mode while disabling eInk`() {
        val sepiaEink = ReaderSettings(appThemeMode = AppThemeMode.LIGHT, eInkMode = true, theme = ReaderTheme.SEPIA)
        val toSystem = applyAppThemeChangeToSettings(sepiaEink, AppThemeMode.SYSTEM, newEInk = false)
        assertFalse(toSystem.eInkMode)
        assertEquals(AppThemeMode.SYSTEM, toSystem.appThemeMode)
        assertEquals(ReaderTheme.SYSTEM, toSystem.theme)

        val darkEink = ReaderSettings(appThemeMode = AppThemeMode.DARK, eInkMode = true, theme = ReaderTheme.EINK)
        val backToDark = applyAppThemeChangeToSettings(darkEink, AppThemeMode.DARK, newEInk = false)
        assertFalse(backToDark.eInkMode)
        assertEquals(ReaderTheme.NIGHT, backToDark.theme)
    }

    @Test
    fun `dp3 provider summaries cover Google temp token and OneDrive long-lived token`() {
        val cfg = CloudSyncConfig(
            googleDrive = GoogleDriveConfig(accessToken = "acc", refreshToken = "", remoteFolder = "GD"),
            oneDrive = OneDriveConfig(accessToken = "acc", refreshToken = "ref", remoteFolder = "OD"),
        )
        val gd = resolveProviderStatusSummary(cfg, CloudProviderType.GOOGLE_DRIVE)
        assertTrue(gd.isConfigured)
        assertTrue(gd.statusLabel.contains("暫時權杖"))
        assertEquals("GD", gd.remoteFolder)

        val od = resolveProviderStatusSummary(cfg, CloudProviderType.ONEDRIVE)
        assertTrue(od.isConfigured)
        assertTrue(od.statusLabel.contains("長期權杖"))
        assertEquals("OD", od.remoteFolder)
    }

    @Test
    fun `dp3 extension counts handle empty lists and zero-source trusted extensions`() {
        val emptyCounts = resolveStudyExtensionCounts(emptyList(), showNsfw = true, repos = emptyList())
        assertEquals(0, emptyCounts.enabledSources)
        assertEquals(0, emptyCounts.enabledRepos)

        val zeroSourceTrusted = InstalledExtension(
            name = "empty",
            pkgName = "com.example.empty",
            versionName = "1.0.0",
            versionCode = 1L,
            libVersion = "1.4",
            lang = "zh",
            isNsfw = false,
            isTrusted = true,
            signatureHash = "hash",
            repoIndexUrl = null,
            iconPath = null,
            sources = emptyList<DesktopCatalogueSource>(),
        )
        val counts = resolveStudyExtensionCounts(listOf(zeroSourceTrusted), showNsfw = false, repos = emptyList())
        assertEquals(0, counts.enabledSources)
        assertEquals(
            "已啟用來源：3 個 · 管理儲存庫與擴充套件",
            formatStudyExtensionsSummary(enabledSources = 3, enabledRepos = 0),
        )
    }

    // ---------------- DP4 gaps ----------------

    @Test
    fun `dp4 ReadingAnchor aligns dual spreads and clamps edge offsets`() {
        val pages = listOf(
            makePage(0, 0, 100),
            makePage(1, 100, 200),
            makePage(2, 200, 300),
            makePage(3, 300, 400),
            makePage(4, 400, 500),
        )
        assertEquals(0, ReadingAnchor.pageIndexFor(pages, offset = -10, dual = true))
        assertEquals(0, ReadingAnchor.pageIndexFor(pages, offset = 150, dual = true))
        assertEquals(2, ReadingAnchor.pageIndexFor(pages, offset = 350, dual = true))
        assertEquals(4, ReadingAnchor.pageIndexFor(pages, offset = Int.MAX_VALUE, dual = true))

        // retain keeps offsets inside [first.startOffset, second.endOffset) and resets outside.
        assertEquals(150, ReadingAnchor.retain(anchor = 150, first = pages[0], second = pages[1]))
        assertEquals(0, ReadingAnchor.retain(anchor = 200, first = pages[0], second = pages[1]))
        assertEquals(200, ReadingAnchor.retain(anchor = 50, first = pages[2], second = pages[3]))
        assertEquals(450, ReadingAnchor.retain(anchor = 450, first = pages[4], second = null))
        assertEquals(400, ReadingAnchor.retain(anchor = 500, first = pages[4], second = null))
    }

    @Test
    fun `dp4 panel visibility hides dimming in eInk and toggles comic direction and PDF controls`() {
        assertEquals(
            listOf(ComicPanelItem.THEME_SWATCHES),
            ComicPanelItem.visible(quick = true, eInk = true, isPdf = false, isStripMode = false),
        )
        val comicStripFull = ComicPanelItem.visible(quick = false, eInk = true, isPdf = false, isStripMode = true)
        assertFalse(ComicPanelItem.COMIC_DIRECTION in comicStripFull)
        assertFalse(ComicPanelItem.PDF_ENHANCEMENTS in comicStripFull)

        val pdfFull = ComicPanelItem.visible(quick = false, eInk = false, isPdf = true, isStripMode = false)
        assertFalse(ComicPanelItem.COMIC_DIRECTION in pdfFull)
        assertTrue(ComicPanelItem.PDF_ENHANCEMENTS in pdfFull)

        assertEquals(
            listOf(TextPanelItem.FONT_SIZE, TextPanelItem.FONT, TextPanelItem.THEME_SWATCHES),
            TextPanelItem.visible(tab = null, eInk = true, vertical = false),
        )
        assertFalse(
            TextPanelItem.VERTICAL_NATURAL_SWIPE in TextPanelItem.visible(
                tab = ReaderSettingsTab.LAYOUT,
                eInk = false,
                vertical = false,
            ),
        )
    }
}
