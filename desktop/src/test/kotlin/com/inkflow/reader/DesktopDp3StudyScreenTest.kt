package com.inkflow.reader

import com.inkflow.reader.desktop.ui.StudyDestination
import com.inkflow.reader.desktop.ui.StudyHomeSections
import com.inkflow.reader.desktop.ui.StudySubPage
import com.inkflow.reader.desktop.ui.SyncStripKind
import com.inkflow.reader.desktop.ui.applyAppThemeChangeToSettings
import com.inkflow.reader.desktop.ui.buildStudyAppearanceSummary
import com.inkflow.reader.desktop.ui.buildStudyReadingPrefsSummary
import com.inkflow.reader.desktop.ui.formatStudyBytes
import com.inkflow.reader.desktop.ui.formatStudyExtensionsSummary
import com.inkflow.reader.desktop.ui.resolveActiveRemoteFolder
import com.inkflow.reader.desktop.ui.resolveDesktopAppVersion
import com.inkflow.reader.desktop.ui.resolveProviderStatusSummary
import com.inkflow.reader.desktop.ui.resolveStudyBackTarget
import com.inkflow.reader.desktop.ui.resolveStudyExtensionCounts
import com.inkflow.reader.desktop.ui.resolveStudyHomeItemIndex
import com.inkflow.reader.desktop.ui.resolveStudySyncOverviewBadge
import com.inkflow.reader.desktop.ui.resolveSyncStripModel
import com.inkflow.reader.extensions.DesktopCatalogueSource
import com.inkflow.reader.extensions.ExtensionRepoItem
import com.inkflow.reader.extensions.InstalledExtension
import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.PageTurnAnimation
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ReaderTheme
import com.inkflow.reader.model.ShelfCoverSize
import com.inkflow.reader.model.WritingMode
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncCoordinator
import com.inkflow.reader.sync.GoogleDriveConfig
import com.inkflow.reader.sync.OneDriveConfig
import com.inkflow.reader.sync.WebDavConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DesktopDp3StudyScreenTest {

    private fun makeExt(
        pkg: String,
        sourceCount: Int,
        isTrusted: Boolean = true,
        isNsfw: Boolean = false,
    ): InstalledExtension {
        val sources = (1..sourceCount).map { idx ->
            DesktopCatalogueSource(
                id = "${pkg}_$idx",
                name = "Source $idx",
                lang = "zh",
                pkgName = pkg,
                baseUrl = "https://example.com/$idx",
                supportsLatest = true,
                isConfigurable = false,
                isNsfw = isNsfw,
            )
        }
        return InstalledExtension(
            name = pkg,
            pkgName = pkg,
            versionName = "1.0.0",
            versionCode = 1L,
            libVersion = "1.4",
            lang = "zh",
            isNsfw = isNsfw,
            isTrusted = isTrusted,
            signatureHash = "abc",
            repoIndexUrl = null,
            iconPath = null,
            sources = sources,
        )
    }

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
    fun `StudyHomeSections indices are contiguous and resolve destinations`() {
        val indices = listOf(
            StudyHomeSections.OVERVIEW_INDEX,
            StudyHomeSections.CLOUD_INDEX,
            StudyHomeSections.SYNC_SETTINGS_INDEX,
            StudyHomeSections.BACKUP_INDEX,
            StudyHomeSections.PREFERENCES_INDEX,
            StudyHomeSections.EXTENSIONS_INDEX,
        )
        assertEquals(listOf(0, 1, 2, 3, 4, 5), indices)
        assertEquals(StudyHomeSections.OVERVIEW_INDEX, resolveStudyHomeItemIndex(StudyDestination.HOME))
        assertEquals(StudyHomeSections.SYNC_SETTINGS_INDEX, resolveStudyHomeItemIndex(StudyDestination.SYNC_SETTINGS))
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

        val switchedToDark = applyAppThemeChangeToSettings(sepiaEink, AppThemeMode.DARK, newEInk = false)
        assertFalse(switchedToDark.eInkMode)
        assertEquals(AppThemeMode.DARK, switchedToDark.appThemeMode)
        assertEquals(ReaderTheme.NIGHT, switchedToDark.theme)

        val switchedToSystem = applyAppThemeChangeToSettings(switchedToDark, AppThemeMode.SYSTEM, newEInk = false)
        assertEquals(AppThemeMode.SYSTEM, switchedToSystem.appThemeMode)
        assertEquals(ReaderTheme.SYSTEM, switchedToSystem.theme)
    }

    @Test
    fun `resolveStudyExtensionCounts filters trusted extensions and respects nsfw and repo enabled flags`() {
        val installed = listOf(
            makeExt("com.example.safe", sourceCount = 2, isTrusted = true, isNsfw = false),
            makeExt("com.example.nsfw", sourceCount = 3, isTrusted = true, isNsfw = true),
            makeExt("com.example.untrusted", sourceCount = 5, isTrusted = false, isNsfw = false),
        )
        val repos = listOf(
            ExtensionRepoItem(baseUrl = "https://repo1.example.com", name = "R1", enabled = true),
            ExtensionRepoItem(baseUrl = "https://repo2.example.com", name = "R2", enabled = false),
            ExtensionRepoItem(baseUrl = "https://repo3.example.com", name = "R3", enabled = true),
        )

        val withNsfw = resolveStudyExtensionCounts(installed, showNsfw = true, repos = repos)
        assertEquals(5, withNsfw.enabledSources)
        assertEquals(2, withNsfw.enabledRepos)

        val withoutNsfw = resolveStudyExtensionCounts(installed, showNsfw = false, repos = repos)
        assertEquals(2, withoutNsfw.enabledSources)
        assertEquals(2, withoutNsfw.enabledRepos)
    }

    @Test
    fun `shared CloudSyncConfig immediately updates SyncStatusStrip state without waiting for sync`() {
        val idle = CloudSyncCoordinator.UiState()
        val initialCfg = CloudSyncConfig(
            activeProvider = CloudProviderType.WEBDAV,
            webDav = WebDavConfig(serverUrl = ""),
        )
        val before = resolveSyncStripModel(idle, initialCfg, emptyMap())
        assertEquals(SyncStripKind.UNCONFIGURED, before.kind)

        val afterWebDavSaved = initialCfg.copy(
            webDav = WebDavConfig(serverUrl = "https://dav.example.com/dav"),
        )
        val immediate = resolveSyncStripModel(idle, afterWebDavSaved, emptyMap())
        assertEquals(SyncStripKind.SYNCED, immediate.kind)
        assertTrue(immediate.panelTitle.contains("WebDAV"))

        val switchedToUnconfiguredGDrive = afterWebDavSaved.copy(activeProvider = CloudProviderType.GOOGLE_DRIVE)
        val afterSwitch = resolveSyncStripModel(idle, switchedToUnconfiguredGDrive, emptyMap())
        assertEquals(SyncStripKind.UNCONFIGURED, afterSwitch.kind)
    }

    @Test
    fun `summaries byte formatting and desktop version fallback match expectations`() {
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
        assertTrue(buildStudyAppearanceSummary(settings.copy(customFontName = null)).contains("系統預設字型"))

        assertEquals("0 B", formatStudyBytes(0L))
        assertEquals("0 B", formatStudyBytes(-10L))
        assertEquals("512 B", formatStudyBytes(512L))
        assertEquals("1.5 KB", formatStudyBytes(1536L))
        assertEquals("2.00 MB", formatStudyBytes(2L * 1024L * 1024L))

        assertEquals("1.7.0", resolveDesktopAppVersion(null))
        assertEquals("1.7.0", resolveDesktopAppVersion("   "))
        assertEquals("1.8.0", resolveDesktopAppVersion("1.8.0"))
    }
}
