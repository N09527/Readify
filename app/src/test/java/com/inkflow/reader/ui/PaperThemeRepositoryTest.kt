package com.inkflow.reader.ui

import com.inkflow.reader.ReadifyApplication
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ReaderTheme
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Verifies PAPER theme persists through AppRepository and survives cross-platform sync JSON. */
@RunWith(RobolectricTestRunner::class)
@Config(application = ReadifyApplication::class, sdk = [36])
class PaperThemeRepositoryTest {

    @Test
    fun `paper theme persists locally and syncs without fallback`() {
        val repo = AppRepository(RuntimeEnvironment.getApplication())
        val original = repo.loadSettings()
        try {
            repo.saveSettings(ReaderSettings(theme = ReaderTheme.PAPER, eInkMode = false))
            val loaded = repo.loadSettings()
            assertEquals(ReaderTheme.PAPER, loaded.theme)

            val portable = repo.serializePortableSettings(loaded)
            assertEquals("PAPER", portable.getString("theme"))

            val synced = repo.applySyncedSettingsJson(
                local = ReaderSettings(theme = ReaderTheme.DAY, eInkMode = false),
                obj = JSONObject().put("theme", "PAPER"),
            )
            assertEquals(ReaderTheme.PAPER, synced.theme)
        } finally {
            repo.saveSettings(original)
        }
    }
}
