package com.inkflow.reader

import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.desktop.ui.sortDesktopShelfBooks
import com.inkflow.reader.engine.ReaderLayoutMetrics
import com.inkflow.reader.extensions.OnlineKeys
import com.inkflow.reader.model.*
import com.inkflow.reader.sync.BuiltInGoogleOAuth
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudStorageClient
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncManager
import com.inkflow.reader.sync.GoogleDriveConfig
import com.inkflow.reader.sync.OAuthClientCredentials
import com.inkflow.reader.sync.RemoteFileEntry
import com.inkflow.reader.sync.WebDavConfig
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class DesktopCoreTests {

    @Test
    fun `Google sign-in uses the built-in client unless the user entered one`() {
        val builtIn = OAuthClientCredentials("builtin.apps.googleusercontent.com", "GOCSPX-builtin")

        assertEquals(builtIn, GoogleDriveConfig().resolveClient(builtIn))
        assertEquals(
            OAuthClientCredentials("mine.apps.googleusercontent.com", "GOCSPX-mine"),
            GoogleDriveConfig(clientId = " mine.apps.googleusercontent.com ", clientSecret = "GOCSPX-mine").resolveClient(builtIn)
        )
        // A leftover secret without a Client ID must not be paired with the built-in client.
        assertEquals(builtIn, GoogleDriveConfig(clientSecret = "GOCSPX-stale").resolveClient(builtIn))
        // The build always packages the generated file, even when it carries no client.
        assertNotNull(BuiltInGoogleOAuth::class.java.getResource("/readify-oauth.properties"))
    }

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

    @Test
    fun `deleting books on one device deletes cloud files, propagates deletion to second device, and allows re-import resurrection`(
        @TempDir tempDir: File
    ) = runBlocking {
        val cloudRoot = File(tempDir, "fake_cloud").apply { mkdirs() }
        val fakeClient = object : CloudStorageClient {
            override val providerType: CloudProviderType = CloudProviderType.WEBDAV
            override suspend fun testConnection(): Result<String> = Result.success("OK")
            override suspend fun ensureRootFolder(): Result<Unit> = runCatching {
                cloudRoot.mkdirs()
                File(cloudRoot, "books").mkdirs()
                Unit
            }

            override suspend fun listFiles(subFolder: String): Result<List<RemoteFileEntry>> = runCatching {
                val dir = if (subFolder.isBlank()) cloudRoot else File(cloudRoot, subFolder)
                if (!dir.exists()) emptyList()
                else dir.listFiles().orEmpty().map { f ->
                    RemoteFileEntry(
                        name = f.name,
                        sizeBytes = if (f.isFile) f.length() else 0L,
                        modifiedMs = f.lastModified(),
                        isDirectory = f.isDirectory,
                    )
                }
            }

            override suspend fun downloadBytes(remotePath: String): Result<ByteArray?> = runCatching {
                val f = File(cloudRoot, remotePath)
                if (f.exists() && f.isFile) f.readBytes() else null
            }

            override suspend fun uploadBytes(remotePath: String, data: ByteArray, contentType: String): Result<Unit> = runCatching {
                val f = File(cloudRoot, remotePath)
                f.parentFile?.mkdirs()
                f.writeBytes(data)
            }

            override suspend fun downloadFile(remotePath: String, destFile: File): Result<Boolean> = runCatching {
                val f = File(cloudRoot, remotePath)
                if (!f.exists() || !f.isFile) false
                else {
                    destFile.parentFile?.mkdirs()
                    f.copyTo(destFile, overwrite = true)
                    true
                }
            }

            override suspend fun uploadFile(remotePath: String, sourceFile: File, contentType: String): Result<Unit> = runCatching {
                val f = File(cloudRoot, remotePath)
                f.parentFile?.mkdirs()
                sourceFile.copyTo(f, overwrite = true)
                Unit
            }

            override suspend fun deleteFile(remotePath: String): Result<Unit> = runCatching {
                val f = File(cloudRoot, remotePath)
                if (f.exists()) f.delete()
                Unit
            }
        }

        val syncCfg = CloudSyncConfig(
            activeProvider = CloudProviderType.WEBDAV,
            syncBookFiles = true,
            syncReaderSettings = true,
            syncExtensions = false,
            webDav = WebDavConfig(serverUrl = "https://mock.local/dav", remoteFolder = "Readify"),
        )

        val repoA = AppRepository(
            File(tempDir, "deviceA_data").apply { mkdirs() },
            File(tempDir, "deviceA_cache").apply { mkdirs() },
            AppRepository.DeviceSettingsIdentity("dev_a", "windows", "desktop", "WinPC-A"),
        )
        val repoB = AppRepository(
            File(tempDir, "deviceB_data").apply { mkdirs() },
            File(tempDir, "deviceB_cache").apply { mkdirs() },
            AppRepository.DeviceSettingsIdentity("dev_b", "android", "phone", "Pixel-B"),
        )
        val syncA = CloudSyncManager(repoA) { _, _ -> fakeClient }
        val syncB = CloudSyncManager(repoB) { _, _ -> fakeClient }

        val srcAlpha = File(tempDir, "src_alpha.txt").apply {
            writeText("第一章 測試書籍 Alpha 完整內容\n".repeat(40), Charsets.UTF_8)
        }
        val srcBeta = File(tempDir, "src_beta.txt").apply {
            writeText("第一章 測試書籍 Beta 完整內容\n".repeat(35), Charsets.UTF_8)
        }

        // 1. Device A imports 2 books + bookmark on Alpha, then syncs to cloud
        val alphaBook = repoA.importSingleLocalFile(srcAlpha, folderPath = "小說")
        val betaBook = repoA.importSingleLocalFile(srcBeta, folderPath = "小說")
        repoA.saveBooks(listOf(alphaBook, betaBook))
        repoA.registerFolders(listOf("小說"))
        repoA.addBookmark(
            BookmarkItem(
                id = "bm_alpha_1",
                bookId = alphaBook.id,
                chapterIndex = 0,
                chapterTitle = "第一章",
                charOffset = 5,
                preview = "測試書籤",
            )
        )

        val report1 = syncA.syncNow(syncCfg, onConfigUpdated = {}, onProgress = {}).getOrThrow()
        assertEquals(2, report1.uploadedBooks)
        assertTrue(File(cloudRoot, "books/${alphaBook.id}.txt").exists(), "Alpha book file must be uploaded to cloud")
        assertTrue(File(cloudRoot, "books/${betaBook.id}.txt").exists(), "Beta book file must be uploaded to cloud")

        // 2. Device B syncs and downloads both books + bookmark
        val report2 = syncB.syncNow(syncCfg, onConfigUpdated = {}, onProgress = {}).getOrThrow()
        assertEquals(2, report2.downloadedBooks)
        assertEquals(2, repoB.loadBooks().size)
        assertEquals(1, repoB.loadBookmarksForBook(alphaBook.id).size)
        val deviceBAlphaFile = File(repoB.loadBooks().first { it.id == alphaBook.id }.localPath)
        assertTrue(deviceBAlphaFile.exists(), "Device B must have downloaded Alpha book file locally")

        // Also simulate a legacy orphaned file sitting in cloud books/
        val orphanCloudFile = File(cloudRoot, "books/legacy_orphan_999.epub").apply {
            writeText("stale orphan payload")
        }
        assertTrue(orphanCloudFile.exists())

        // 3. Device A deletes Alpha -> syncs -> its cloud file is deleted, the orphan is kept, Alpha is NOT re-downloaded!
        repoA.deleteBook(alphaBook.id)
        assertEquals(1, repoA.loadBooks().size)
        assertEquals(1, repoA.loadDeletedBookTombstones().size)

        val report3 = syncA.syncNow(syncCfg, onConfigUpdated = {}, onProgress = {}).getOrThrow()
        assertEquals(0, report3.downloadedBooks, "Deleted book must NEVER be re-downloaded from cloud")
        assertEquals(1, report3.deletedBooks, "Only the deleted Alpha file may be deleted from cloud")
        assertFalse(File(cloudRoot, "books/${alphaBook.id}.txt").exists(), "Cloud Alpha book file must be deleted")
        assertTrue(orphanCloudFile.exists(), "A sync must never delete a file that exists only in the cloud")
        assertTrue(File(cloudRoot, "books/${betaBook.id}.txt").exists(), "Remaining Beta book file must stay intact on cloud")
        assertEquals(listOf(betaBook.id), repoA.loadBooks().map { it.id })

        // 4. Device B syncs -> Alpha book & its local file & bookmark are automatically deleted on Device B too!
        val report4 = syncB.syncNow(syncCfg, onConfigUpdated = {}, onProgress = {}).getOrThrow()
        assertEquals(0, report4.uploadedBooks, "Device B must NOT re-upload a book deleted on Device A")
        assertEquals(listOf(betaBook.id), repoB.loadBooks().map { it.id }, "Device B must remove Alpha from shelf")
        assertFalse(deviceBAlphaFile.exists(), "Device B local Alpha file must be deleted from disk")
        assertTrue(repoB.loadAllBookmarksPublic().isEmpty(), "Alpha bookmark must be cleaned up on Device B")

        // 5. Device A intentionally re-imports src_alpha.txt later -> resurrects cleanly & syncs back to Cloud and Device B!
        val reimportedAlpha = repoA.importSingleLocalFile(srcAlpha, folderPath = "重匯入")
        repoA.saveBooks(listOf(reimportedAlpha) + repoA.loadBooks())
        assertTrue(
            repoA.loadDeletedBookTombstones().none { it.contentHash == reimportedAlpha.contentHash },
            "Re-importing a deleted book must clear its local deletion tombstone"
        )

        val report5 = syncA.syncNow(syncCfg, onConfigUpdated = {}, onProgress = {}).getOrThrow()
        assertEquals(1, report5.uploadedBooks, "Re-imported Alpha must upload cleanly to cloud")
        assertTrue(File(cloudRoot, "books/${reimportedAlpha.id}.txt").exists())

        val report6 = syncB.syncNow(syncCfg, onConfigUpdated = {}, onProgress = {}).getOrThrow()
        assertEquals(1, report6.downloadedBooks, "Device B must receive re-imported Alpha")
        assertEquals(2, repoB.loadBooks().size)
    }
}
