package com.inkflow.reader.ui

import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.PageTurnAnimation
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ReaderTheme
import com.inkflow.reader.model.ShelfCoverSize
import com.inkflow.reader.model.WritingMode
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.GoogleDriveConfig
import com.inkflow.reader.sync.OneDriveConfig
import com.inkflow.reader.sync.WebDavConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wp3StudyScreenTest {

    @Test
    fun `resolveProviderStatusSummary covers all three providers and blank folder fallback`() {
        val empty = CloudSyncConfig(
            webDav = WebDavConfig(serverUrl = "   ", remoteFolder = ""),
            googleDrive = GoogleDriveConfig(remoteFolder = ""),
            oneDrive = OneDriveConfig(remoteFolder = ""),
        )
        val wdEmpty = resolveProviderStatusSummary(empty, CloudProviderType.WEBDAV)
        assertFalse(wdEmpty.isConfigured)
        assertEquals("尚未設定", wdEmpty.statusLabel)
        assertEquals("Readify", wdEmpty.remoteFolder)

        val gdEmpty = resolveProviderStatusSummary(empty, CloudProviderType.GOOGLE_DRIVE)
        assertFalse(gdEmpty.isConfigured)
        assertEquals("尚未授權登入", gdEmpty.statusLabel)
        assertEquals("Readify", gdEmpty.remoteFolder)

        val odEmpty = resolveProviderStatusSummary(empty, CloudProviderType.ONEDRIVE)
        assertFalse(odEmpty.isConfigured)
        assertEquals("尚未授權登入", odEmpty.statusLabel)
        assertEquals("Readify", odEmpty.remoteFolder)

        val configured = CloudSyncConfig(
            webDav = WebDavConfig(serverUrl = "https://dav.example.com", remoteFolder = "Books"),
            googleDrive = GoogleDriveConfig(accessToken = "acc", refreshToken = "ref", remoteFolder = "GDriveBooks"),
            oneDrive = OneDriveConfig(accessToken = "acc-only", refreshToken = "", remoteFolder = "OneBooks"),
        )
        val wdOk = resolveProviderStatusSummary(configured, CloudProviderType.WEBDAV)
        assertTrue(wdOk.isConfigured)
        assertEquals("已設定伺服器", wdOk.statusLabel)
        assertEquals("Books", wdOk.remoteFolder)

        val gdOk = resolveProviderStatusSummary(configured, CloudProviderType.GOOGLE_DRIVE)
        assertTrue(gdOk.isConfigured)
        assertTrue(gdOk.statusLabel.contains("長期權杖"))
        assertEquals("GDriveBooks", gdOk.remoteFolder)

        val odTemp = resolveProviderStatusSummary(configured, CloudProviderType.ONEDRIVE)
        assertTrue(odTemp.isConfigured)
        assertTrue(odTemp.statusLabel.contains("暫時權杖"))
        assertEquals("OneBooks", odTemp.remoteFolder)
    }

    @Test
    fun `resolveActiveRemoteFolder follows activeProvider and defaults blank to Readify`() {
        val base = CloudSyncConfig(
            webDav = WebDavConfig(remoteFolder = "WD"),
            googleDrive = GoogleDriveConfig(remoteFolder = ""),
            oneDrive = OneDriveConfig(remoteFolder = "OD"),
        )
        assertEquals("WD", resolveActiveRemoteFolder(base.copy(activeProvider = CloudProviderType.WEBDAV)))
        assertEquals("Readify", resolveActiveRemoteFolder(base.copy(activeProvider = CloudProviderType.GOOGLE_DRIVE)))
        assertEquals("OD", resolveActiveRemoteFolder(base.copy(activeProvider = CloudProviderType.ONEDRIVE)))
    }

    @Test
    fun `resolveStudyBackTarget returns Home from all subpages and null from Home`() {
        assertNull(resolveStudyBackTarget(StudySubPage.Home))
        assertEquals(StudySubPage.Home, resolveStudyBackTarget(StudySubPage.CloudLibrary))
        assertEquals(StudySubPage.Home, resolveStudyBackTarget(StudySubPage.Provider(CloudProviderType.WEBDAV)))
        assertEquals(StudySubPage.Home, resolveStudyBackTarget(StudySubPage.Provider(CloudProviderType.GOOGLE_DRIVE)))
        assertEquals(StudySubPage.Home, resolveStudyBackTarget(StudySubPage.Provider(CloudProviderType.ONEDRIVE)))
        assertEquals(StudySubPage.Home, resolveStudyBackTarget(StudySubPage.ReadingPreferences))
        assertEquals(StudySubPage.Home, resolveStudyBackTarget(StudySubPage.AppearanceAndFont))
    }

    @Test
    fun `resolveStudyHomeItemIndex maps destinations accurately`() {
        assertEquals(StudyHomeSections.OVERVIEW_INDEX, resolveStudyHomeItemIndex(StudyDestination.HOME))
        assertEquals(StudyHomeSections.SYNC_SETTINGS_INDEX, resolveStudyHomeItemIndex(StudyDestination.SYNC_SETTINGS))
        assertEquals(2, StudyHomeSections.SYNC_SETTINGS_INDEX)
    }

    @Test
    fun `applyAppThemeChangeToSettings keeps ReaderSettings consistent across E-ink and theme switches`() {
        val start = ReaderSettings(appThemeMode = AppThemeMode.LIGHT, eInkMode = false, theme = ReaderTheme.DAY)

        val einkOn = applyAppThemeChangeToSettings(start, AppThemeMode.LIGHT, newEInk = true)
        assertTrue(einkOn.eInkMode)
        assertEquals(ReaderTheme.EINK, einkOn.theme)
        assertEquals(PageTurnAnimation.NONE, einkOn.effectiveAnimation)
        assertFalse(einkOn.effectiveSpineShadow)

        val sepiaEink = ReaderSettings(appThemeMode = AppThemeMode.LIGHT, eInkMode = true, theme = ReaderTheme.SEPIA)
        val sepiaRestored = applyAppThemeChangeToSettings(sepiaEink, AppThemeMode.LIGHT, newEInk = false)
        assertFalse(sepiaRestored.eInkMode)
        assertEquals(ReaderTheme.SEPIA, sepiaRestored.theme)

        val dark = applyAppThemeChangeToSettings(einkOn, AppThemeMode.DARK, newEInk = false)
        assertFalse(dark.eInkMode)
        assertEquals(AppThemeMode.DARK, dark.appThemeMode)
        assertEquals(ReaderTheme.NIGHT, dark.theme)

        val system = applyAppThemeChangeToSettings(dark, AppThemeMode.SYSTEM, newEInk = false)
        assertEquals(AppThemeMode.SYSTEM, system.appThemeMode)
        assertEquals(ReaderTheme.SYSTEM, system.theme)
    }

    @Test
    fun `summaries and byte formatting match expected outputs`() {
        assertEquals("● 已連線", resolveStudySyncOverviewBadge(true))
        assertEquals("○ 尚未授權", resolveStudySyncOverviewBadge(false))

        assertEquals(
            "已啟用來源：0 個 · 管理儲存庫與擴充套件",
            formatStudyExtensionsSummary(enabledSources = 0, enabledRepos = 0),
        )
        assertEquals(
            "已啟用來源：5 個 · 2 個儲存庫",
            formatStudyExtensionsSummary(enabledSources = 5, enabledRepos = 2),
        )

        val settings = ReaderSettings(
            writingMode = WritingMode.VERTICAL,
            pageTurnAnimation = PageTurnAnimation.SIMULATION,
            fontSizeSp = 22f,
            volumeKeyPageTurn = true,
            appThemeMode = AppThemeMode.DARK,
            eInkMode = false,
            shelfCoverSize = ShelfCoverSize.LARGE,
            customFontName = "Noto Serif TC",
        )
        assertEquals("直排 · 仿真翻頁 · 22sp · 音量鍵翻頁", buildStudyReadingPrefsSummary(settings))
        assertEquals("深色主題 · 大書封 · Noto Serif TC", buildStudyAppearanceSummary(settings))
        assertTrue(buildStudyReadingPrefsSummary(settings.copy(eInkMode = true)).contains("E-Ink"))
        assertTrue(buildStudyAppearanceSummary(settings.copy(eInkMode = true, customFontName = null)).contains("電子紙模式"))

        assertEquals("0 B", formatStudyBytes(0L))
        assertEquals("0 B", formatStudyBytes(-10L))
        assertEquals("512 B", formatStudyBytes(512L))
        assertEquals("1.5 KB", formatStudyBytes(1536L))
        assertEquals("2.00 MB", formatStudyBytes(2L * 1024L * 1024L))
    }

    @Test
    fun `StudyHomeSections indices are contiguous in display order`() {
        val indices = listOf(
            StudyHomeSections.OVERVIEW_INDEX,
            StudyHomeSections.CLOUD_INDEX,
            StudyHomeSections.SYNC_SETTINGS_INDEX,
            StudyHomeSections.BACKUP_INDEX,
            StudyHomeSections.PREFERENCES_INDEX,
            StudyHomeSections.EXTENSIONS_INDEX,
        )
        assertEquals(listOf(0, 1, 2, 3, 4, 5), indices)
    }

    @Test
    fun `applyAppThemeChangeToSettings drops sepia when turning eink off with mode change`() {
        val sepiaEink = ReaderSettings(appThemeMode = AppThemeMode.LIGHT, eInkMode = true, theme = ReaderTheme.SEPIA)
        val switchedToDark = applyAppThemeChangeToSettings(sepiaEink, AppThemeMode.DARK, newEInk = false)
        assertFalse(switchedToDark.eInkMode)
        assertEquals(AppThemeMode.DARK, switchedToDark.appThemeMode)
        assertEquals(ReaderTheme.NIGHT, switchedToDark.theme)

        val sepiaEinkFromDark = ReaderSettings(appThemeMode = AppThemeMode.DARK, eInkMode = true, theme = ReaderTheme.SEPIA)
        val switchedToLight = applyAppThemeChangeToSettings(sepiaEinkFromDark, AppThemeMode.LIGHT, newEInk = false)
        assertFalse(switchedToLight.eInkMode)
        assertEquals(AppThemeMode.LIGHT, switchedToLight.appThemeMode)
        assertEquals(ReaderTheme.DAY, switchedToLight.theme)

        val lightDefault = ReaderSettings(appThemeMode = AppThemeMode.LIGHT, eInkMode = false, customFontName = null)
        assertEquals("淺色主題 · 標準書封 · 系統預設明體", buildStudyAppearanceSummary(lightDefault))
    }
}
