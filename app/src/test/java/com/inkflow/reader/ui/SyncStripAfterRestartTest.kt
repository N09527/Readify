package com.inkflow.reader.ui

import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncCoordinator
import com.inkflow.reader.sync.SyncReport
import com.inkflow.reader.sync.WebDavConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** After the app is reopened, only the stored configuration is left to tell how the last sync went. */
class SyncStripAfterRestartTest {

    private val at0905 = 9 * 3_600_000L + 5 * 60_000L

    private fun reopened(errors: List<String>): SyncStripUiModel {
        val report = SyncReport(CloudProviderType.WEBDAV, 1, 0, 0, 3, 2, settingsSynced = true, errors = errors)
        return resolveSyncStripModel(
            syncState = CloudSyncCoordinator.UiState(),
            config = CloudSyncConfig(
                lastSyncTimeMs = at0905,
                lastSyncSummary = report.toDisplaySummary(),
                webDav = WebDavConfig(serverUrl = "https://dav.example.com"),
            ),
            storageNotices = emptyMap(),
            nowMs = at0905 + 1,
            zone = TimeZone.getTimeZone("UTC"),
        )
    }

    @Test
    fun `errors of the last sync are visible without opening the panel`() {
        val model = reopened(List(12) { "上傳失敗" })
        assertEquals(SyncStripKind.ERROR, model.kind)
        assertEquals("上次同步有 12 項異常 · 09:05", model.primaryText)
        assertTrue(model.summaryText!!.contains("已同步 3 本進度"))
    }

    @Test
    fun `a clean last sync still shows as synced`() {
        val model = reopened(emptyList())
        assertEquals(SyncStripKind.SYNCED, model.kind)
        assertEquals("已同步 · 09:05", model.primaryText)
    }
}
