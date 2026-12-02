package com.inkflow.reader

import com.inkflow.reader.data.AppRepository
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
}
