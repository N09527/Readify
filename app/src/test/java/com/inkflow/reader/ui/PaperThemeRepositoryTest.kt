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

/** Verifies PAPER and PAPER_SEPIA persist through AppRepository, survive sync JSON, and unknown IDs fall back safely. */
@RunWith(RobolectricTestRunner::class)
@Config(application = ReadifyApplication::class, sdk = [36])
class PaperThemeRepositoryTest {

    @Test
    fun `both paper variants persist locally sync without fallback and unknown IDs fall back safely`() {
        val repo = AppRepository(RuntimeEnvironment.getApplication())
        val original = repo.loadSettings()
        try {
            for (theme in listOf(ReaderTheme.PAPER, ReaderTheme.PAPER_SEPIA)) {
                repo.saveSettings(ReaderSettings(theme = theme, eInkMode = false))
                val loaded = repo.loadSettings()
                assertEquals(theme, loaded.theme)

                val portable = repo.serializePortableSettings(loaded)
                assertEquals(theme.name, portable.getString("theme"))

                val synced = repo.applySyncedSettingsJson(
                    local = ReaderSettings(theme = ReaderTheme.DAY, eInkMode = false),
                    obj = JSONObject().put("theme", theme.name),
                )
                assertEquals(theme, synced.theme)
            }

            val unknownSynced = repo.applySyncedSettingsJson(
                local = ReaderSettings(theme = ReaderTheme.DAY, eInkMode = false),
                obj = JSONObject().put("theme", "PAPER_UNKNOWN_FUTURE"),
            )
            assertEquals(ReaderTheme.DAY, unknownSynced.theme)
        } finally {
            repo.saveSettings(original)
        }
    }
}
