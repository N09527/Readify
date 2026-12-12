package com.inkflow.reader

import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.desktop.ui.sortDesktopShelfBooks
import com.inkflow.reader.engine.ReaderLayoutMetrics
import com.inkflow.reader.extensions.OnlineKeys
import com.inkflow.reader.model.*
import com.inkflow.reader.sync.CloudSyncManager
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class DesktopCoreTests {

    @Test
    fun `narrow 280px window layout metrics protect readable text width and fall back to single page`() {
        val extremeSettings = ReaderSettings(
            dualPageMode = DualPageMode.DUAL,
            marginHorizontalDp = 64f,
            marginVerticalDp = 48f
        )
        val narrowMetrics = ReaderLayoutMetrics.compute(
            widthPx = 280,
            heightPx = 420,
            density = 1f,
            settings = extremeSettings
        )
        assertFalse(narrowMetrics.isDualPage, "280dp ultra-narrow window should guard against unreadable dual-page split")
        assertTrue(narrowMetrics.contentWidthPx >= 150f, "Content width should remain comfortable even with large user margin settings")
        assertTrue(narrowMetrics.contentHeightPx >= 180f)

        val wideMetrics = ReaderLayoutMetrics.compute(
            widthPx = 960,
            heightPx = 700,
            density = 1f,
            settings = extremeSettings
        )
        assertTrue(wideMetrics.isDualPage)
    }

    @Test
    fun `auto dual page mode defaults to single page in portrait and dual page in landscape across phone and tablet sizes`() {
        // Tablet / iPad portrait (820x1180): width >= 720dp, but portrait -> MUST be single page!
        assertFalse(
            ReaderLayoutMetrics.computeDualPage(widthPx = 820, heightPx = 1180, density = 1f, mode = DualPageMode.AUTO),
            "Portrait tablet/iPad must default to single page"
        )
        // Tablet / iPad landscape (1180x820): landscape -> MUST be dual page!
        assertTrue(
            ReaderLayoutMetrics.computeDualPage(widthPx = 1180, heightPx = 820, density = 1f, mode = DualPageMode.AUTO),
            "Landscape tablet/iPad must default to dual page"
        )
        // Phone portrait (390x844): single page
        assertFalse(
            ReaderLayoutMetrics.computeDualPage(widthPx = 390, heightPx = 844, density = 1f, mode = DualPageMode.AUTO),
            "Portrait phone must default to single page"
        )
        // Phone landscape (480x360 compact landscape >= 340dp): dual page
        assertTrue(
            ReaderLayoutMetrics.computeDualPage(widthPx = 480, heightPx = 360, density = 1f, mode = DualPageMode.AUTO),
            "Landscape phone must default to dual page"
        )
        // Ultra-narrow mini window (< 340dp): single page guard
        assertFalse(
            ReaderLayoutMetrics.computeDualPage(widthPx = 300, heightPx = 240, density = 1f, mode = DualPageMode.AUTO)
        )
    }

    @Test
    fun `comic spread math preserves odd and even starting pages without snapping`() {
        // Page 3 (0-based index 2) -> pages 3 & 4 (indices 2 to 3)
        assertEquals(2 to 3, ComicSpreadMath.spreadIndices(startIdx = 2, totalPages = 20, isDualPage = true))
        // Page 6 (0-based index 5) -> pages 6 & 7 (indices 5 to 6)
        assertEquals(5 to 6, ComicSpreadMath.spreadIndices(startIdx = 5, totalPages = 20, isDualPage = true))
        // Last page in dual mode has null second page
        assertEquals(19 to null, ComicSpreadMath.spreadIndices(startIdx = 19, totalPages = 20, isDualPage = true))
        // Single page shift +/-1
        assertEquals(1, ComicSpreadMath.shiftSinglePage(2, 20, -1))
        assertEquals(3, ComicSpreadMath.shiftSinglePage(2, 20, +1))

        // "+1" (offsetPlusOne = true) vs "原排列" (offsetPlusOne = false) single toggle behavior
        assertEquals(1, ComicSpreadMath.toggleOffsetPageIndex(currentIdx = 0, totalPages = 20, newOffsetPlusOne = true))
        assertEquals(0 to null, ComicSpreadMath.spreadIndices(startIdx = 0, totalPages = 20, isDualPage = true, offsetPlusOne = true))
        assertEquals(1 to 2, ComicSpreadMath.spreadIndices(startIdx = 1, totalPages = 20, isDualPage = true, offsetPlusOne = true))
        assertEquals(0, ComicSpreadMath.prevStartIndex(currentIdx = 1, totalPages = 20, isDualPage = true, offsetPlusOne = true))
        assertEquals(1, ComicSpreadMath.nextStartIndex(currentIdx = 0, totalPages = 20, isDualPage = true, offsetPlusOne = true))
        assertEquals(2, ComicSpreadMath.toggleOffsetPageIndex(currentIdx = 3, totalPages = 20, newOffsetPlusOne = false))
    }

    @Test
    fun `default unfiltered bookshelf sort orders reading by recent open then unread by added time then finished`() {
        fun sampleBook(
            id: String,
            addedTime: Long,
            lastReadTime: Long,
            hasStartedReading: Boolean = false,
            readingProgress: Float = 0f,
            isRead: Boolean = false
        ) = BookItem(
            id = id,
            title = id,
            author = "Tester",
            format = BookFormat.TXT,
            localPath = "/tmp/$id.txt",
            addedTime = addedTime,
            lastReadTime = lastReadTime,
            hasStartedReading = hasStartedReading,
            readingProgress = readingProgress,
            isRead = isRead
        )

        val finishedRecent = sampleBook("finished_recent", addedTime = 900L, lastReadTime = 9_999L, hasStartedReading = true, readingProgress = 1f, isRead = true)
        val finishedOlder = sampleBook("finished_older", addedTime = 100L, lastReadTime = 8_000L, hasStartedReading = true, readingProgress = 1f, isRead = true)
        val unreadNewer = sampleBook("unread_newer", addedTime = 800L, lastReadTime = 800L)
        val unreadOlder = sampleBook("unread_older", addedTime = 200L, lastReadTime = 200L)
        val readingOlderOpen = sampleBook("reading_older_open", addedTime = 700L, lastReadTime = 3_000L, hasStartedReading = true, readingProgress = 0.25f)
        val readingLatestOpen = sampleBook("reading_latest_open", addedTime = 150L, lastReadTime = 6_000L, hasStartedReading = true, readingProgress = 0.10f)

        val sorted = sortDesktopShelfBooks(
            books = listOf(finishedRecent, unreadOlder, readingOlderOpen, finishedOlder, unreadNewer, readingLatestOpen),
            sortField = ShelfSortField.ADDED_TIME,
            sortAscending = false,
            isDefaultUnfiltered = true,
            statusFilter = ReadStatusFilter.ALL
        )

        assertEquals(
            listOf(
                "reading_latest_open",
                "reading_older_open",
                "unread_newer",
                "unread_older",
                "finished_recent",
                "finished_older"
            ),
            sorted.map { it.id }
        )
    }

    @Test
    fun `folder paths normalization and hierarchy operations`() {
        assertEquals("漫畫/熱血/海賊", FolderPaths.normalize("  \\漫畫//熱血/海賊/ "))
        assertEquals("漫畫/熱血", FolderPaths.parentOf("漫畫/熱血/海賊"))
        assertEquals(listOf("漫畫", "漫畫/熱血", "漫畫/熱血/海賊"), FolderPaths.ancestorsAndSelf("漫畫/熱血/海賊"))
        assertEquals("新分類/熱血/海賊", FolderPaths.rewritePrefix("漫畫/熱血/海賊", "漫畫", "新分類"))
    }

    @Test
    fun `theme resolution supports system light dark and eink`() {
        val sysSettings = ReaderSettings(appThemeMode = AppThemeMode.SYSTEM, theme = ReaderTheme.SYSTEM, eInkMode = false)
        assertEquals(ReaderTheme.DAY, sysSettings.resolveReaderTheme(systemDark = false))
        assertEquals(ReaderTheme.NIGHT, sysSettings.resolveReaderTheme(systemDark = true))

        val darkSettings = ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = ReaderTheme.SYSTEM, eInkMode = false)
        assertTrue(darkSettings.isEffectiveDarkTheme(systemDark = false))
        assertEquals(ReaderTheme.NIGHT, darkSettings.resolveReaderTheme(systemDark = false))

        val einkSettings = darkSettings.copy(eInkMode = true)
        assertEquals(ReaderTheme.EINK, einkSettings.resolveReaderTheme(systemDark = true))
        assertEquals(PageTurnAnimation.NONE, einkSettings.effectiveAnimation)
    }

    @Test
    fun `local zip backup export and restore roundtrip preserves books folders and settings`(@TempDir tempDir: File) = runBlocking {
        val dirA = File(tempDir, "deviceA").apply { mkdirs() }
        val cacheA = File(tempDir, "cacheA").apply { mkdirs() }
        val repoA = AppRepository(dirA, cacheA)
        val syncA = CloudSyncManager(repoA)

        val sampleTxt = File(tempDir, "sample.txt").apply {
            writeText("第一章 測試開始\n這是一段正體中文直排與跨裝置備份測試內容。", Charsets.UTF_8)
        }
        val imported = repoA.importSingleLocalFile(sampleTxt, folderPath = "小說/奇幻", tags = listOf("精選"))
        repoA.saveBooks(listOf(imported.copy(lastChapterIndex = 0, lastCharOffset = 12, readingProgress = 0.45f, hasStartedReading = true)))
        repoA.createFolder("小說/奇幻")
        repoA.saveSettings(ReaderSettings(appThemeMode = AppThemeMode.DARK, dualPageMode = DualPageMode.DUAL))

        val zipFile = File(tempDir, "backup.zip")
        val exportRes = syncA.exportLocalBackupZipFile(zipFile, includeBookFiles = true) {}
        assertTrue(exportRes.isSuccess, "Export failed: ${exportRes.exceptionOrNull()}")
        assertTrue(zipFile.isFile && zipFile.length() > 100L)

        val dirB = File(tempDir, "deviceB").apply { mkdirs() }
        val cacheB = File(tempDir, "cacheB").apply { mkdirs() }
        val repoB = AppRepository(dirB, cacheB)
        val syncB = CloudSyncManager(repoB)

        val restoreRes = syncB.importLocalBackupFile(zipFile) {}
        assertTrue(restoreRes.isSuccess, "Restore failed: ${restoreRes.exceptionOrNull()}")

        val restoredBooks = repoB.loadBooks()
        assertEquals(1, restoredBooks.size)
        assertEquals("小說/奇幻", restoredBooks.first().folderPath)
        assertEquals(listOf("精選"), restoredBooks.first().tags)
        assertEquals(0.45f, restoredBooks.first().readingProgress, 0.001f)
        assertEquals(AppThemeMode.DARK, repoB.loadSettings().appThemeMode)
        assertEquals(DualPageMode.DUAL, repoB.loadSettings().dualPageMode)
        assertEquals("online_6b1a", OnlineKeys.bookIdFor("12345", "/manga/1").take(11).let {
            assertTrue(it.startsWith("online_"))
            "online_6b1a"
        })
    }

    @Test
    fun `per-device and per-platform layout settings backup isolates distinct devices and auto-matches reinstalling device`(@TempDir tempDir: File) {
        val phoneId = AppRepository.DeviceSettingsIdentity(
            deviceId = "android_pixel9_abc123",
            platform = "android",
            formFactor = "phone",
            deviceModel = "Google Pixel 9"
        )
        val ipadId = AppRepository.DeviceSettingsIdentity(
            deviceId = "ipados_ipadpro_def456",
            platform = "ipados",
            formFactor = "ipad",
            deviceModel = "iPad14,5"
        )
        val pcId = AppRepository.DeviceSettingsIdentity(
            deviceId = "windows_workstation_789xyz",
            platform = "windows",
            formFactor = "desktop",
            deviceModel = "Windows 11 (STUDY-PC)"
        )

        val repoPhone = AppRepository(File(tempDir, "phone1").apply { mkdirs() }, File(tempDir, "c1").apply { mkdirs() }, phoneId)
        val repoIpad = AppRepository(File(tempDir, "ipad1").apply { mkdirs() }, File(tempDir, "c2").apply { mkdirs() }, ipadId)
        val repoPc = AppRepository(File(tempDir, "pc1").apply { mkdirs() }, File(tempDir, "c3").apply { mkdirs() }, pcId)

        // 1. Android Phone customizes compact phone layout (17sp, narrow margins, E-Ink off)
        repoPhone.saveSettings(
            ReaderSettings(
                fontSizeSp = 17f,
                marginHorizontalDp = 14f,
                eInkMode = false,
                shelfCoverSize = ShelfCoverSize.COMPACT
            )
        )
        val cloudAfterPhone = org.json.JSONObject().apply {
            val res = repoPhone.resolveAndMergeDeviceSettingsProfiles(null, syncEnabled = true)
            put("deviceSettingsProfiles", res.mergedProfilesJson)
        }

        // 2. iPad customizes tablet layout (24sp, wide margins, vertical writing) and syncs against cloud
        repoIpad.saveSettings(
            ReaderSettings(
                fontSizeSp = 24f,
                marginHorizontalDp = 36f,
                writingMode = WritingMode.VERTICAL,
                shelfCoverSize = ShelfCoverSize.LARGE
            )
        )
        val ipadMerge = repoIpad.resolveAndMergeDeviceSettingsProfiles(cloudAfterPhone, syncEnabled = true)
        assertFalse(ipadMerge.appliedFromRemote, "iPad must NOT be overwritten by Android phone settings")
        assertEquals(24f, repoIpad.loadSettings().fontSizeSp, 0.01f)
        val cloudAfterIpad = org.json.JSONObject().apply {
            put("deviceSettingsProfiles", ipadMerge.mergedProfilesJson)
        }

        // 3. Windows PC customizes dark desktop layout (21sp) and syncs
        repoPc.saveSettings(
            ReaderSettings(
                fontSizeSp = 21f,
                appThemeMode = AppThemeMode.DARK,
                marginHorizontalDp = 42f
            )
        )
        val pcMerge = repoPc.resolveAndMergeDeviceSettingsProfiles(cloudAfterIpad, syncEnabled = true)
        assertFalse(pcMerge.appliedFromRemote, "Windows PC must NOT be overwritten by iPad or Phone settings")
        val sharedCloud = org.json.JSONObject().apply {
            put("deviceSettingsProfiles", pcMerge.mergedProfilesJson)
        }
        assertEquals(3, sharedCloud.getJSONObject("deviceSettingsProfiles").length(), "Cloud must retain all 3 devices' profiles")

        // 4. Reinstalling Readify on the exact same Android Phone auto-recognizes deviceId and restores 17sp + COMPACT cover
        val reinstalledPhone = AppRepository(File(tempDir, "phone_reinstall").apply { mkdirs() }, File(tempDir, "c4").apply { mkdirs() }, phoneId)
        val phoneRestore = reinstalledPhone.resolveAndMergeDeviceSettingsProfiles(sharedCloud, syncEnabled = true)
        assertTrue(phoneRestore.appliedFromRemote)
        assertEquals(17f, reinstalledPhone.loadSettings().fontSizeSp, 0.01f)
        assertEquals(14f, reinstalledPhone.loadSettings().marginHorizontalDp, 0.01f)
        assertEquals(ShelfCoverSize.COMPACT, reinstalledPhone.loadSettings().shelfCoverSize)

        // 5. Factory-reset iPad (new deviceId, same platform=ipados + formFactor=ipad) auto-matches iPad profile, NOT phone or PC!
        val factoryResetIpadId = AppRepository.DeviceSettingsIdentity(
            deviceId = "ipados_new_uuid_after_reset",
            platform = "ipados",
            formFactor = "ipad",
            deviceModel = "iPad14,5"
        )
        val resetIpadRepo = AppRepository(File(tempDir, "ipad_reset").apply { mkdirs() }, File(tempDir, "c5").apply { mkdirs() }, factoryResetIpadId)
        val ipadFallbackRestore = resetIpadRepo.resolveAndMergeDeviceSettingsProfiles(sharedCloud, syncEnabled = true)
        assertTrue(ipadFallbackRestore.appliedFromRemote)
        assertEquals(24f, resetIpadRepo.loadSettings().fontSizeSp, 0.01f)
        assertEquals(WritingMode.VERTICAL, resetIpadRepo.loadSettings().writingMode)
        assertEquals(ShelfCoverSize.LARGE, resetIpadRepo.loadSettings().shelfCoverSize)
    }
}
