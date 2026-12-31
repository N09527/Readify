package com.inkflow.reader

import com.inkflow.reader.SyncOverwriteWindowTests.Device
import com.inkflow.reader.SyncOverwriteWindowTests.FakeCloud
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.SafeJsonFile
import com.inkflow.reader.data.StoragePausedException
import com.inkflow.reader.desktop.DesktopSettingsHolder
import com.inkflow.reader.model.*
import com.inkflow.reader.sync.SyncCommitAbortedException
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

    private fun whileUnreadable(file: File, block: () -> Unit) {
        val aside = File(file.path + ".aside")
        assertTrue(file.renameTo(aside))
        File(file, "occupied").mkdirs()
        try {
            block()
        } finally {
            file.deleteRecursively()
            assertTrue(aside.renameTo(file))
        }
    }

    // ---------------- Finding 1: pause lifted after unreadable startup ----------------

    @Test
    fun `settings holder reloads recovered settings after sync lifts pause instead of overwriting disk with defaults`() {
        val repo = newRepo("finding1_sync_reload")
        val original = ReaderSettings(
            fontSizeSp = 29f,
            marginHorizontalDp = 50f,
            theme = ReaderTheme.SEPIA,
            verticalNaturalSwipe = true,
        )
        repo.saveSettings(original)
        val settingsFile = File(tempDir, "finding1_sync_reload/reader_settings.json")

        lateinit var holder: DesktopSettingsHolder
        whileUnreadable(settingsFile) {
            holder = DesktopSettingsHolder(repo)
            assertTrue(holder.loadedWhilePaused)
            assertEquals(ReaderSettings(), holder.settings)
        }

        // Background sync reads reader_settings.json successfully and lifts PAUSED,
        // without reporting that settings came from the cloud (updatedFromRemote = false).
        val syncedRead = repo.loadSettings()
        assertEquals(29f, syncedRead.fontSizeSp, 0.01f)
        assertFalse(repo.isSettingsWritePaused())

        holder.onSyncCompleted(updatedFromRemote = false)
        assertFalse(holder.loadedWhilePaused)
        assertEquals(29f, holder.settings.fontSizeSp, 0.01f)
        assertEquals(50f, holder.settings.marginHorizontalDp, 0.01f)
        assertEquals(ReaderTheme.SEPIA, holder.settings.theme)

        assertTrue(holder.updateAndSave(holder.settings.copy(verticalNaturalSwipe = false)))
        val after = repo.loadSettings()
        assertEquals(29f, after.fontSizeSp, 0.01f)
        assertEquals(50f, after.marginHorizontalDp, 0.01f)
        assertEquals(ReaderTheme.SEPIA, after.theme)
        assertFalse(after.verticalNaturalSwipe)
    }

    @Test
    fun `settings holder refuses to save stale defaults when user edits after pause lifts before sync callback`() {
        val repo = newRepo("finding1_edit_guard")
        val original = ReaderSettings(
            fontSizeSp = 29f,
            marginHorizontalDp = 50f,
            theme = ReaderTheme.SEPIA,
        )
        repo.saveSettings(original)
        val settingsFile = File(tempDir, "finding1_edit_guard/reader_settings.json")
        val originalDiskJson = settingsFile.readText(Charsets.UTF_8)

        lateinit var holder: DesktopSettingsHolder
        whileUnreadable(settingsFile) {
            holder = DesktopSettingsHolder(repo)
            assertTrue(holder.loadedWhilePaused)
        }

        // Pause is lifted by another caller (e.g. CloudSyncManager) before onSyncCompleted runs.
        repo.loadSettings()
        assertFalse(repo.isSettingsWritePaused())

        // User edits a single setting on the stale default state; save must be rejected and real settings reloaded.
        val saved = holder.updateAndSave(holder.settings.copy(fontSizeSp = 22f))
        assertFalse(saved)
        assertFalse(holder.loadedWhilePaused)
        assertEquals(originalDiskJson, settingsFile.readText(Charsets.UTF_8))
        assertEquals(29f, holder.settings.fontSizeSp, 0.01f)
        assertEquals(50f, holder.settings.marginHorizontalDp, 0.01f)
        assertEquals(ReaderTheme.SEPIA, holder.settings.theme)
    }

    @Test
    fun `settings holder keeps good in-memory settings across mid-session transient pause`() {
        val repo = newRepo("finding1_mid_session")
        val original = ReaderSettings(
            fontSizeSp = 29f,
            marginHorizontalDp = 50f,
            theme = ReaderTheme.SEPIA,
        )
        repo.saveSettings(original)
        val holder = DesktopSettingsHolder(repo)
        val settingsFile = File(tempDir, "finding1_mid_session/reader_settings.json")

        whileUnreadable(settingsFile) {
            // Simulate sync attempting to read the unreadable file (marking it PAUSED).
            repo.loadSettings()
            assertTrue(repo.isSettingsWritePaused())
            holder.onSyncCompleted(updatedFromRemote = false)
            assertTrue(holder.loadedWhilePaused)
            assertEquals(29f, holder.settings.fontSizeSp, 0.01f)
            assertFalse(holder.updateAndSave(holder.settings.copy(fontSizeSp = 31f)))
        }

        holder.onSyncCompleted(updatedFromRemote = false)
        assertFalse(holder.loadedWhilePaused)
        assertTrue(holder.updateAndSave(holder.settings.copy(fontSizeSp = 31f)))
        assertEquals(31f, repo.loadSettings().fontSizeSp, 0.01f)
    }

    @Test
    fun `settings holder reloads cloud-restored file after corrupt settings with no backup even when timestamp stays equal`() {
        val cloud = FakeCloud(File(tempDir, "finding1_lost_cloud").apply { mkdirs() })
        val device = Device(tempDir, "finding1_lost_pc", cloud)
        val original = ReaderSettings(fontSizeSp = 29f, marginHorizontalDp = 50f, theme = ReaderTheme.SEPIA)
        device.repo.saveSettings(original)
        device.sync()

        // Corrupt without any backup, so startup loadSettings() moves the file aside (Status.LOST, no file on disk).
        device.dataDir.listFiles { f -> f.name.startsWith("reader_settings.json.bak") }!!.forEach { it.delete() }
        File(device.dataDir, "reader_settings.json").writeText("{ broken", Charsets.UTF_8)

        val holder = DesktopSettingsHolder(device.repo)
        assertTrue(holder.loadedWithoutFile)
        assertFalse(holder.loadedWhilePaused)
        assertEquals(ReaderSettings(), holder.settings)

        val tsBefore = device.repo.loadSettingsUpdatedAtMs()
        device.sync()
        val tsAfter = device.repo.loadSettingsUpdatedAtMs()
        assertEquals(tsBefore, tsAfter, "Cloud restore of same-timestamp profile does not bump timestamp")

        // Even with updatedFromRemote = false, holder detects the restored file and reloads it.
        holder.onSyncCompleted(updatedFromRemote = false)
        assertFalse(holder.loadedWithoutFile)
        assertEquals(29f, holder.settings.fontSizeSp, 0.01f)
        assertEquals(50f, holder.settings.marginHorizontalDp, 0.01f)
        assertEquals(ReaderTheme.SEPIA, holder.settings.theme)

        // Brand-new offline install with no file still saves edits normally.
        val freshRepo = newRepo("finding1_fresh_offline")
        val freshHolder = DesktopSettingsHolder(freshRepo)
        assertTrue(freshHolder.loadedWithoutFile)
        assertTrue(freshHolder.updateAndSave(freshHolder.settings.copy(fontSizeSp = 23f)))
        assertFalse(freshHolder.loadedWithoutFile)
        assertTrue(freshHolder.updateAndSave(freshHolder.settings.copy(fontSizeSp = 24f)))
        assertEquals(24f, freshRepo.loadSettings().fontSizeSp, 0.01f)
    }

    @Test
    fun `settings holder refuses to overwrite cloud-restored file when user edits before sync callback`() {
        val cloud = FakeCloud(File(tempDir, "finding1_lost_guard_cloud").apply { mkdirs() })
        val device = Device(tempDir, "finding1_lost_guard_pc", cloud)
        device.repo.saveSettings(ReaderSettings(fontSizeSp = 29f, marginHorizontalDp = 50f, theme = ReaderTheme.SEPIA))
        device.sync()

        device.dataDir.listFiles { f -> f.name.startsWith("reader_settings.json.bak") }!!.forEach { it.delete() }
        File(device.dataDir, "reader_settings.json").writeText("{ broken", Charsets.UTF_8)

        val holder = DesktopSettingsHolder(device.repo)
        assertTrue(holder.loadedWithoutFile)
        device.sync()

        // User edits stale defaults before onSyncCompleted runs: must reject save and reload restored file.
        assertFalse(holder.updateAndSave(holder.settings.copy(marginHorizontalDp = 30f)))
        assertFalse(holder.loadedWithoutFile)
        assertEquals(29f, holder.settings.fontSizeSp, 0.01f)
        assertEquals(50f, holder.settings.marginHorizontalDp, 0.01f)
        assertEquals(ReaderTheme.SEPIA, holder.settings.theme)
        assertEquals(29f, device.repo.loadSettings().fontSizeSp, 0.01f)
    }

    // ---------------- Finding 2: unreadable or corrupt reader_settings.json during sync ----------------

    @Test
    fun `sync stops and leaves cloud unchanged when reader_settings json is unreadable at start`() {
        val cloud = FakeCloud(File(tempDir, "finding2_paused_cloud").apply { mkdirs() })
        val device = Device(tempDir, "finding2_paused_pc", cloud)
        device.repo.saveSettings(ReaderSettings(fontSizeSp = 29f, marginHorizontalDp = 50f, theme = ReaderTheme.SEPIA))
        device.sync()

        val stateBefore = cloud.stateBytes()
        val settingsFile = File(device.dataDir, "reader_settings.json")
        var syncResult: Result<*>? = null
        whileUnreadable(settingsFile) {
            syncResult = device.trySync()
        }

        assertNotNull(syncResult)
        assertTrue(syncResult!!.exceptionOrNull() is StoragePausedException, "Expected StoragePausedException, got ${syncResult!!.exceptionOrNull()}")
        assertArrayEquals(stateBefore, cloud.stateBytes())

        device.sync()
        assertEquals(29f, device.repo.loadSettings().fontSizeSp, 0.01f)
    }

    @Test
    fun `sync stops when reader_settings json is restored from backup while sync is running`() {
        val cloud = FakeCloud(File(tempDir, "finding2_replace_cloud").apply { mkdirs() })
        val device = Device(tempDir, "finding2_replace_pc", cloud)
        device.repo.saveSettings(ReaderSettings(fontSizeSp = 29f, marginHorizontalDp = 50f, theme = ReaderTheme.SEPIA))
        SafeJsonFile.forgetSessionForTest()
        assertEquals(29f, device.repo.loadSettings().fontSizeSp, 0.01f)
        device.sync()

        val stateBefore = cloud.stateBytes()
        val settingsFile = File(device.dataDir, "reader_settings.json")
        cloud.duringStateDownload = {
            settingsFile.writeText("{ \"fontSizeSp\": 29", Charsets.UTF_8)
        }

        val syncResult = device.trySync()
        assertTrue(
            syncResult.exceptionOrNull() is SyncCommitAbortedException,
            "Expected SyncCommitAbortedException, got ${syncResult.exceptionOrNull()}"
        )
        assertArrayEquals(stateBefore, cloud.stateBytes())
    }

    @Test
    fun `corrupt reader_settings json without backup restores cloud profile instead of overwriting cloud with defaults`() {
        val cloud = FakeCloud(File(tempDir, "finding2_lost_cloud").apply { mkdirs() })
        val device = Device(tempDir, "finding2_lost_pc", cloud)
        device.repo.saveSettings(ReaderSettings(fontSizeSp = 29f, marginHorizontalDp = 50f, theme = ReaderTheme.SEPIA))
        device.sync()

        val beforeProfiles = cloud.state().getJSONObject("deviceSettingsProfiles").getJSONObject("finding2_lost_pc")
        val beforeTs = beforeProfiles.getLong("updatedAtMs")
        assertEquals(29.0, beforeProfiles.getJSONObject("settings").getDouble("fontSizeSp"), 0.01)

        // Delete backups and corrupt reader_settings.json so SafeJsonFile moves it aside (Status.LOST).
        device.dataDir.listFiles { f -> f.name.startsWith("reader_settings.json.bak") }!!.forEach { it.delete() }
        val settingsFile = File(device.dataDir, "reader_settings.json")
        settingsFile.writeText("{ corrupt without backup", Charsets.UTF_8)

        device.sync()

        val afterProfile = cloud.state().getJSONObject("deviceSettingsProfiles").getJSONObject("finding2_lost_pc")
        val afterSettings = afterProfile.getJSONObject("settings")
        assertEquals(29.0, afterSettings.getDouble("fontSizeSp"), 0.01)
        assertEquals(50.0, afterSettings.getDouble("marginHorizontalDp"), 0.01)
        assertEquals("SEPIA", afterSettings.getString("theme"))
        assertEquals(beforeTs, afterProfile.getLong("updatedAtMs"))

        assertTrue(settingsFile.isFile, "Expected reader_settings.json to be restored from cloud")
        val localAfter = device.repo.loadSettings()
        assertEquals(29f, localAfter.fontSizeSp, 0.01f)
        assertEquals(50f, localAfter.marginHorizontalDp, 0.01f)
        assertEquals(ReaderTheme.SEPIA, localAfter.theme)
    }

    @Test
    fun `resolveAndMergeDeviceSettingsProfiles refuses to proceed when reader_settings json is paused`() {
        val id = AppRepository.DeviceSettingsIdentity("windows_paused_merge", "windows", "desktop", "Windows 11")
        val repo = newRepo("finding2_merge_paused", id)
        repo.saveSettings(ReaderSettings(fontSizeSp = 29f, marginHorizontalDp = 50f, theme = ReaderTheme.SEPIA))
        val cloudJson = JSONObject().put(
            "deviceSettingsProfiles",
            repo.resolveAndMergeDeviceSettingsProfiles(null, syncEnabled = true).mergedProfilesJson
        )

        val settingsFile = File(tempDir, "finding2_merge_paused/reader_settings.json")
        whileUnreadable(settingsFile) {
            assertThrows(StoragePausedException::class.java) {
                repo.resolveAndMergeDeviceSettingsProfiles(cloudJson, syncEnabled = true)
            }
        }
    }

    @Test
    fun `custom tapZones survive unreadable startup then sync lifts pause then editing another setting`() {
        val repo = newRepo("finding1_custom_tap_zones")
        val customTapZones = listOf(
            TapAction.PREV_PAGE, TapAction.PREV_PAGE, TapAction.NEXT_PAGE,
            TapAction.TOGGLE_MENU, TapAction.NEXT_PAGE, TapAction.TOGGLE_MENU,
            TapAction.PREV_PAGE, TapAction.TOGGLE_MENU, TapAction.NEXT_PAGE,
        )
        assertNotEquals(ReaderSettings().tapZones, customTapZones)

        val original = ReaderSettings(
            fontSizeSp = 29f,
            marginHorizontalDp = 50f,
            theme = ReaderTheme.SEPIA,
            verticalNaturalSwipe = true,
            tapZones = customTapZones,
        )
        repo.saveSettings(original)
        val settingsFile = File(tempDir, "finding1_custom_tap_zones/reader_settings.json")

        lateinit var holder: DesktopSettingsHolder
        whileUnreadable(settingsFile) {
            holder = DesktopSettingsHolder(repo)
            assertTrue(holder.loadedWhilePaused)
            assertEquals(ReaderSettings().tapZones, holder.settings.tapZones)
        }

        // Background sync reads reader_settings.json successfully and lifts PAUSED (updatedFromRemote = false).
        val syncedRead = repo.loadSettings()
        assertEquals(customTapZones, syncedRead.tapZones)
        assertFalse(repo.isSettingsWritePaused())

        holder.onSyncCompleted(updatedFromRemote = false)
        assertFalse(holder.loadedWhilePaused)
        assertEquals(customTapZones, holder.settings.tapZones)

        // User modifies another setting and saves; custom 9-cell tapZones must remain intact on disk.
        assertTrue(holder.updateAndSave(holder.settings.copy(verticalNaturalSwipe = false)))
        val after = repo.loadSettings()
        assertEquals(customTapZones, after.tapZones)
        assertEquals(29f, after.fontSizeSp, 0.01f)
        assertEquals(50f, after.marginHorizontalDp, 0.01f)
        assertEquals(ReaderTheme.SEPIA, after.theme)
        assertFalse(after.verticalNaturalSwipe)
    }
}
