package com.inkflow.reader.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComicSpreadMathTest {

    @Test
    fun `rotating on page 3 opens pages 3 and 4 without even snapping`() {
        // 1-based Page 3 corresponds to 0-based index 2 -> (2, 3) = Pages 3 & 4
        val spread = ComicSpreadMath.spreadIndices(startIdx = 2, totalPages = 20, isDualPage = true)
        assertEquals(2 to 3, spread)
    }

    @Test
    fun `rotating on page 6 opens pages 6 and 7 without even snapping`() {
        // 1-based Page 6 corresponds to 0-based index 5 -> (5, 6) = Pages 6 & 7
        val spread = ComicSpreadMath.spreadIndices(startIdx = 5, totalPages = 20, isDualPage = true)
        assertEquals(5 to 6, spread)
    }

    @Test
    fun `last page in dual mode renders single page when no partner exists`() {
        val spread = ComicSpreadMath.spreadIndices(startIdx = 9, totalPages = 10, isDualPage = true)
        assertEquals(9 to null, spread)
        assertNull(ComicSpreadMath.spreadIndices(startIdx = 10, totalPages = 10, isDualPage = true))
    }

    @Test
    fun `prevStartIndex from page 2 reaches page 1 in dual mode`() {
        // When viewing (1, 2) = Pages 2 & 3, pressing Prev reaches index 0 = Pages 1 & 2
        assertEquals(0, ComicSpreadMath.prevStartIndex(currentIdx = 1, totalPages = 10, isDualPage = true))
        assertNull(ComicSpreadMath.prevStartIndex(currentIdx = 0, totalPages = 10, isDualPage = true))
        assertEquals(3, ComicSpreadMath.prevStartIndex(currentIdx = 5, totalPages = 10, isDualPage = true))
    }

    @Test
    fun `nextStartIndex advances by 2 in dual mode and stops at end`() {
        // From Pages 3 & 4 (idx 2) -> Pages 5 & 6 (idx 4)
        assertEquals(4, ComicSpreadMath.nextStartIndex(currentIdx = 2, totalPages = 10, isDualPage = true))
        // From Pages 9 & 10 (idx 8) -> null
        assertNull(ComicSpreadMath.nextStartIndex(currentIdx = 8, totalPages = 10, isDualPage = true))
        // From Page 9 & 10 in 11-page chapter (idx 8) -> Page 11 (idx 10)
        assertEquals(10, ComicSpreadMath.nextStartIndex(currentIdx = 8, totalPages = 11, isDualPage = true))
    }

    @Test
    fun `shiftSinglePage shifts spread alignment by 1 page safely`() {
        assertEquals(3, ComicSpreadMath.shiftSinglePage(currentIdx = 2, totalPages = 10, delta = 1))
        assertEquals(1, ComicSpreadMath.shiftSinglePage(currentIdx = 2, totalPages = 10, delta = -1))
        assertEquals(0, ComicSpreadMath.shiftSinglePage(currentIdx = 0, totalPages = 10, delta = -1))
        assertEquals(9, ComicSpreadMath.shiftSinglePage(currentIdx = 9, totalPages = 10, delta = 1))
    }

    @Test
    fun `theme resolution handles system light dark and eink modes`() {
        val systemSettings = ReaderSettings(appThemeMode = AppThemeMode.SYSTEM, eInkMode = false, theme = ReaderTheme.SYSTEM)
        assertFalse(systemSettings.isEffectiveDarkTheme(systemDark = false))
        assertTrue(systemSettings.isEffectiveDarkTheme(systemDark = true))
        assertEquals(ReaderTheme.DAY, systemSettings.resolveReaderTheme(systemDark = false))
        assertEquals(ReaderTheme.NIGHT, systemSettings.resolveReaderTheme(systemDark = true))

        val darkSettings = systemSettings.copy(appThemeMode = AppThemeMode.DARK)
        assertTrue(darkSettings.isEffectiveDarkTheme(systemDark = false))
        assertEquals(ReaderTheme.NIGHT, darkSettings.resolveReaderTheme(systemDark = false))

        val lightSettings = systemSettings.copy(appThemeMode = AppThemeMode.LIGHT)
        assertFalse(lightSettings.isEffectiveDarkTheme(systemDark = true))
        assertEquals(ReaderTheme.DAY, lightSettings.resolveReaderTheme(systemDark = true))

        val einkSettings = darkSettings.copy(eInkMode = true)
        assertFalse(einkSettings.isEffectiveDarkTheme(systemDark = true))
        assertEquals(ReaderTheme.EINK, einkSettings.resolveReaderTheme(systemDark = true))
    }
}
