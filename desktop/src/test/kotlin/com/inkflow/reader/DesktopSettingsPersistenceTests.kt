package com.inkflow.reader

import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.SafeJsonFile
import com.inkflow.reader.model.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

/** Regression tests ensuring legacy, partially unknown, BOM-prefixed, or transiently damaged reader_settings.json never silently wipes layout settings. */
class DesktopSettingsPersistenceTests {

    @TempDir
    lateinit var tempDir: File

    private fun newRepo(name: String = "data", identity: AppRepository.DeviceSettingsIdentity? = null): AppRepository {
        val dataDir = File(tempDir, name).apply { mkdirs() }
        val cacheDir = File(tempDir, "${name}_cache").apply { mkdirs() }
        return AppRepository(dataDir, cacheDir, identity)
    }

    @Test
    fun `legacy reader_settings json missing newer keys preserves existing layout settings`() {
        val fontFile = File(tempDir, "TestFont.ttf").apply { writeBytes(byteArrayOf(0, 1, 2, 3)) }
        val dataDir = File(tempDir, "legacy").apply { mkdirs() }
        File(dataDir, "reader_settings.json").writeText(
            JSONObject()
                .put("writingMode", "HORIZONTAL")
                .put("theme", "SEPIA")
                .put("fontSizeSp", 26.0)
                .put("lineSpacingMultiplier", 2.05)
                .put("letterSpacingEm", 0.12)
                .put("marginHorizontalDp", 44.0)
                .put("marginVerticalDp", 38.0)
                .put("customFontPath", fontFile.absolutePath)
                .put("customFontName", "測試字體")
                .toString(2),
            Charsets.UTF_8,
        )

        val loaded = AppRepository(dataDir, File(tempDir, "legacy_cache").apply { mkdirs() }).loadSettings()
        assertEquals(WritingMode.HORIZONTAL, loaded.writingMode)
        assertEquals(ReaderTheme.SEPIA, loaded.theme)
        assertEquals(26f, loaded.fontSizeSp, 0.01f)
        assertEquals(2.05f, loaded.lineSpacingMultiplier, 0.01f)
        assertEquals(0.12f, loaded.letterSpacingEm, 0.01f)
        assertEquals(44f, loaded.marginHorizontalDp, 0.01f)
        assertEquals(38f, loaded.marginVerticalDp, 0.01f)
        assertEquals(fontFile.absolutePath, loaded.customFontPath)
        assertEquals("測試字體", loaded.customFontName)
        assertEquals(AppThemeMode.SYSTEM, loaded.appThemeMode)
        assertEquals(ShelfCoverSize.STANDARD, loaded.shelfCoverSize)
    }

    @Test
    fun `unknown enum values or single bad tap zone do not reset remaining layout settings`() {
        val dataDir = File(tempDir, "unknown_enum").apply { mkdirs() }
        val badTapZones = JSONArray(
            listOf(
                "PREV_PAGE", "TOGGLE_MENU", "NEXT_PAGE",
                "LEGACY_ACTION", "TOGGLE_MENU", "NEXT_PAGE",
                "PREV_PAGE", "NEXT_PAGE", "NEXT_PAGE",
            )
        )
        File(dataDir, "reader_settings.json").writeText(
            JSONObject()
                .put("writingMode", "OLD_VERTICAL_MODE")
                .put("dualPageMode", "LEGACY_SPREAD")
                .put("pageTurnAnimation", "CURL_V1")
                .put("chineseConvertMode", "HK_OLD")
                .put("theme", "SEPIA")
                .put("appThemeMode", "DARK")
                .put("fontSizeSp", 28.0)
                .put("lineSpacingMultiplier", 1.9)
                .put("marginHorizontalDp", 48.0)
                .put("marginVerticalDp", 32.0)
                .put("tapZones", badTapZones)
                .toString(2),
            Charsets.UTF_8,
        )

        val loaded = AppRepository(dataDir, File(tempDir, "unknown_enum_cache").apply { mkdirs() }).loadSettings()
        assertEquals(ReaderTheme.SEPIA, loaded.theme)
        assertEquals(AppThemeMode.DARK, loaded.appThemeMode)
        assertEquals(28f, loaded.fontSizeSp, 0.01f)
        assertEquals(1.9f, loaded.lineSpacingMultiplier, 0.01f)
        assertEquals(48f, loaded.marginHorizontalDp, 0.01f)
        assertEquals(32f, loaded.marginVerticalDp, 0.01f)
        // Unknown enum fields fall back individually without wiping the whole object.
        assertEquals(WritingMode.VERTICAL, loaded.writingMode)
        assertEquals(DualPageMode.AUTO, loaded.dualPageMode)
        assertEquals(PageTurnAnimation.SIMULATION, loaded.pageTurnAnimation)
        assertEquals(ChineseConvertMode.ORIGINAL, loaded.chineseConvertMode)
        assertEquals(TapAction.NEXT_PAGE, loaded.tapZones[3])
        assertEquals(TapAction.PREV_PAGE, loaded.tapZones[0])
    }

    @Test
    fun `utf8 bom and non-numeric single field preserve all other layout settings`() {
        val dataDir = File(tempDir, "bom").apply { mkdirs() }
        val json = JSONObject()
            .put("writingMode", "HORIZONTAL")
            .put("theme", "NIGHT")
            .put("fontSizeSp", 25.0)
            .put("lineSpacingMultiplier", "broken")
            .put("marginHorizontalDp", 36.0)
            .put("paragraphIndentChars", "NaN")
            .toString(2)
        File(dataDir, "reader_settings.json").writeText("\uFEFF$json", Charsets.UTF_8)

        val loaded = AppRepository(dataDir, File(tempDir, "bom_cache").apply { mkdirs() }).loadSettings()
        assertEquals(WritingMode.HORIZONTAL, loaded.writingMode)
        assertEquals(ReaderTheme.NIGHT, loaded.theme)
        assertEquals(25f, loaded.fontSizeSp, 0.01f)
        assertEquals(36f, loaded.marginHorizontalDp, 0.01f)
        assertEquals(1.65f, loaded.lineSpacingMultiplier, 0.01f)
        assertEquals(2, loaded.paragraphIndentChars)
    }

    @Test
    fun `corrupt reader_settings json restores from backup created on previous good read`() {
        val repo = newRepo("backup")
        val custom = ReaderSettings(
            writingMode = WritingMode.HORIZONTAL,
            theme = ReaderTheme.SEPIA,
            appThemeMode = AppThemeMode.DARK,
            fontSizeSp = 27f,
            lineSpacingMultiplier = 2.1f,
            marginHorizontalDp = 40f,
            marginVerticalDp = 30f,
        )
        repo.saveSettings(custom)

        SafeJsonFile.forgetSessionForTest()
        assertEquals(27f, repo.loadSettings().fontSizeSp, 0.01f)

        val settingsFile = File(tempDir, "backup/reader_settings.json")
        assertTrue(File(settingsFile.path + ".bak").isFile, "Expected backup file after good read")

        // Simulate truncated/corrupted write right after an update.
        settingsFile.writeText("{ \"fontSizeSp\": 27", Charsets.UTF_8)

        val recovered = repo.loadSettings()
        assertEquals(WritingMode.HORIZONTAL, recovered.writingMode)
        assertEquals(ReaderTheme.SEPIA, recovered.theme)
        assertEquals(AppThemeMode.DARK, recovered.appThemeMode)
        assertEquals(27f, recovered.fontSizeSp, 0.01f)
        assertEquals(2.1f, recovered.lineSpacingMultiplier, 0.01f)
        assertEquals(40f, recovered.marginHorizontalDp, 0.01f)
        assertEquals(30f, recovered.marginVerticalDp, 0.01f)
    }

    @Test
    fun `unreadable reader_settings json pauses writes so defaults do not overwrite disk`() {
        val repo = newRepo("paused")
        val original = ReaderSettings(
            fontSizeSp = 29f,
            marginHorizontalDp = 50f,
            theme = ReaderTheme.SEPIA,
        )
        repo.saveSettings(original)
        val settingsFile = File(tempDir, "paused/reader_settings.json")
        val originalContent = settingsFile.readText(Charsets.UTF_8)

        // Trigger SafeJsonFile PAUSED via unreadable readBytes hook directly on the same path.
        val readResult = SafeJsonFile.read(
            target = settingsFile,
            empty = ReaderSettings(),
            onStatus = { _, _ -> },
            parse = { SafeJsonFile.Parsed(ReaderSettings()) },
            readBytes = { throw IOException("simulated Windows lock") },
        )
        assertEquals(ReaderSettings(), readResult)
        assertTrue(SafeJsonFile.isPaused(settingsFile))

        // Saving defaults while paused must not wipe the file on disk.
        repo.saveSettingsWithTimestamp(ReaderSettings(), timestampMs = 999_999L)
        assertEquals(originalContent, settingsFile.readText(Charsets.UTF_8))
        assertNotEquals(999_999L, repo.loadSettingsUpdatedAtMs())

        // Once readable again, loadSettings recovers the intact original file and lifts the pause.
        val recovered = repo.loadSettings()
        assertFalse(SafeJsonFile.isPaused(settingsFile))
        assertEquals(29f, recovered.fontSizeSp, 0.01f)
        assertEquals(50f, recovered.marginHorizontalDp, 0.01f)
        assertEquals(ReaderTheme.SEPIA, recovered.theme)
    }

    @Test
    fun `applySyncedSettingsJson keeps valid fields when one tap zone is unrecognized`() {
        val repo = newRepo("sync_tap")
        val local = ReaderSettings(fontSizeSp = 18f, marginHorizontalDp = 20f)
        val remote = JSONObject()
            .put("fontSizeSp", 24.0)
            .put("marginHorizontalDp", 38.0)
            .put("theme", "SEPIA")
            .put(
                "tapZones",
                JSONArray(
                    listOf(
                        "PREV_PAGE", "FUTURE_TAP", "NEXT_PAGE",
                        "PREV_PAGE", "TOGGLE_MENU", "NEXT_PAGE",
                        "PREV_PAGE", "NEXT_PAGE", "NEXT_PAGE",
                    )
                )
            )

        val merged = repo.applySyncedSettingsJson(local, remote)
        assertEquals(24f, merged.fontSizeSp, 0.01f)
        assertEquals(38f, merged.marginHorizontalDp, 0.01f)
        assertEquals(ReaderTheme.SEPIA, merged.theme)
        assertEquals(local.tapZones[1], merged.tapZones[1])
    }

    @Test
    fun `existing local reader_settings without timestamp is not overwritten by another desktop fallback profile`() {
        val otherPc = AppRepository.DeviceSettingsIdentity("windows_other_pc", "windows", "desktop", "Windows 11 (OTHER)")
        val thisPc = AppRepository.DeviceSettingsIdentity("windows_this_pc", "windows", "desktop", "Windows 11 (THIS)")

        val otherRepo = newRepo("other_pc", otherPc)
        otherRepo.saveSettings(
            ReaderSettings(fontSizeSp = 15f, marginHorizontalDp = 12f, theme = ReaderTheme.NIGHT)
        )
        val cloudJson = JSONObject().put(
            "deviceSettingsProfiles",
            otherRepo.resolveAndMergeDeviceSettingsProfiles(null, syncEnabled = true).mergedProfilesJson
        )

        // Existing PC has customized reader_settings.json on disk, but sync_meta.json lost settingsUpdatedAtMs (0L).
        val thisRepo = newRepo("this_pc", thisPc)
        thisRepo.saveSettingsWithTimestamp(
            ReaderSettings(fontSizeSp = 27f, marginHorizontalDp = 44f, lineSpacingMultiplier = 2.0f, theme = ReaderTheme.SEPIA),
            timestampMs = 0L,
        )
        assertEquals(0L, thisRepo.loadSettingsUpdatedAtMs())

        val mergeRes = thisRepo.resolveAndMergeDeviceSettingsProfiles(cloudJson, syncEnabled = true)
        assertFalse(mergeRes.appliedFromRemote, "Existing local settings must not be overwritten by another device's fallback profile")
        val after = thisRepo.loadSettings()
        assertEquals(27f, after.fontSizeSp, 0.01f)
        assertEquals(44f, after.marginHorizontalDp, 0.01f)
        assertEquals(2.0f, after.lineSpacingMultiplier, 0.01f)
        assertEquals(ReaderTheme.SEPIA, after.theme)

        // Fresh install with NO reader_settings.json still adopts the fallback profile as before.
        val freshRepo = newRepo("fresh_pc", AppRepository.DeviceSettingsIdentity("windows_fresh_pc", "windows", "desktop", "Windows 11 (FRESH)"))
        val freshMerge = freshRepo.resolveAndMergeDeviceSettingsProfiles(cloudJson, syncEnabled = true)
        assertTrue(freshMerge.appliedFromRemote)
        assertEquals(15f, freshRepo.loadSettings().fontSizeSp, 0.01f)
    }
}
