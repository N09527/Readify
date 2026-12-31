package com.inkflow.reader.ui

import com.inkflow.reader.engine.resolveVisualCanvasColors
import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ReaderTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import kotlin.math.pow

/** Verifies Android PAPER theme parity with desktop PR #85: ID, asset identity/dimensions, contrast, and rules. */
class PaperThemeTest {

    private companion object {
        const val EXPECTED_TEXTURE_SHA256 = "0a322aac515538d80d3d1147b6085382091ff6443cfe563f42a5311ce923f1c2"
    }

    private fun resolveAssetFile(): File? {
        val candidates = listOf(
            File("src/main/res/drawable-nodpi/paper_texture.jpg"),
            File("app/src/main/res/drawable-nodpi/paper_texture.jpg"),
        )
        return candidates.firstOrNull { it.isFile }
    }

    private fun resolveDesktopAssetFile(): File? {
        val candidates = listOf(
            File("../desktop/src/main/resources/paper_texture.jpg"),
            File("desktop/src/main/resources/paper_texture.jpg"),
        )
        return candidates.firstOrNull { it.isFile }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    /** Reads (width, height, colorComponents) from a JPEG SOF0/SOF1/SOF2 marker using pure stdlib. */
    private fun parseJpegHeader(bytes: ByteArray): Triple<Int, Int, Int>? {
        if (bytes.size < 4 || (bytes[0].toInt() and 0xFF) != 0xFF || (bytes[1].toInt() and 0xFF) != 0xD8) {
            return null
        }
        var i = 2
        while (i < bytes.size) {
            if ((bytes[i].toInt() and 0xFF) != 0xFF) return null
            while (i < bytes.size && (bytes[i].toInt() and 0xFF) == 0xFF) i++
            if (i >= bytes.size) return null
            val marker = bytes[i].toInt() and 0xFF
            i++
            if (marker == 0xD9 || marker == 0xDA || i + 1 >= bytes.size) return null
            val segLen = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
            if (segLen < 2 || i + segLen > bytes.size) return null
            if ((marker == 0xC0 || marker == 0xC1 || marker == 0xC2) && i + 7 < bytes.size) {
                val height = ((bytes[i + 3].toInt() and 0xFF) shl 8) or (bytes[i + 4].toInt() and 0xFF)
                val width = ((bytes[i + 5].toInt() and 0xFF) shl 8) or (bytes[i + 6].toInt() and 0xFF)
                val components = bytes[i + 7].toInt() and 0xFF
                return Triple(width, height, components)
            }
            i += segLen
        }
        return null
    }

    private fun relativeLuminance(argb: Int): Double {
        fun channel(shift: Int): Double {
            val v = ((argb shr shift) and 0xFF) / 255.0
            return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    private fun contrastRatio(c1: Int, c2: Int): Double {
        val l1 = relativeLuminance(c1)
        val l2 = relativeLuminance(c2)
        return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
    }

    @Test
    fun `paper theme enum identifier and colors match desktop PR 85`() {
        assertEquals("PAPER", ReaderTheme.PAPER.name)
        assertEquals(ReaderTheme.PAPER, ReaderTheme.valueOf("PAPER"))
        assertEquals("紙質底稿", ReaderTheme.PAPER.label)
        assertEquals(0xFFF1EDE3.toInt(), ReaderTheme.PAPER.bgColor)
        assertEquals(0xFF26211B.toInt(), ReaderTheme.PAPER.textColor)
        assertEquals(0xFF635A4E.toInt(), ReaderTheme.PAPER.subTextColor)
        assertEquals(0xFFE5DFD2.toInt(), ReaderTheme.PAPER.pageBackColor)
    }

    @Test
    fun `paper texture drawable is lightweight 512px JPEG identical to desktop PR 85`() {
        val file = resolveAssetFile()
        assertNotNull("Expected app/src/main/res/drawable-nodpi/paper_texture.jpg", file)
        val bytes = file!!.readBytes()
        assertTrue("Texture must stay <= 200KB, was ${bytes.size} bytes", bytes.size <= 200 * 1024)
        assertEquals(EXPECTED_TEXTURE_SHA256, sha256(bytes))

        resolveDesktopAssetFile()?.let { desktopFile ->
            assertEquals("Android texture must be byte-identical to desktop PR #85", sha256(desktopFile.readBytes()), sha256(bytes))
        }

        val header = parseJpegHeader(bytes)
        assertNotNull("Expected valid JPEG SOF header", header)
        assertEquals(Triple(512, 512, 3), header)
    }

    @Test
    fun `paper theme keeps readable contrast and honors theme resolution rules`() {
        val bodyContrast = contrastRatio(ReaderTheme.PAPER.bgColor, ReaderTheme.PAPER.textColor)
        val subContrast = contrastRatio(ReaderTheme.PAPER.bgColor, ReaderTheme.PAPER.subTextColor)
        assertTrue("Expected WCAG AAA body contrast >= 7.0, got $bodyContrast", bodyContrast >= 7.0)
        assertTrue("Expected WCAG AA subtext contrast >= 4.5, got $subContrast", subContrast >= 4.5)

        val paper = ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = ReaderTheme.PAPER, eInkMode = false)
        assertEquals(ReaderTheme.PAPER, paper.resolveReaderTheme(systemDark = true))
        assertEquals(ReaderTheme.PAPER, paper.resolveReaderTheme(systemDark = false))
        assertEquals(ReaderTheme.EINK, paper.copy(eInkMode = true).resolveReaderTheme(systemDark = false))

        val toggledOff = applyAppThemeChangeToSettings(
            current = ReaderSettings(appThemeMode = AppThemeMode.LIGHT, eInkMode = true, theme = ReaderTheme.PAPER),
            newMode = AppThemeMode.LIGHT,
            newEInk = false,
        )
        assertFalse(toggledOff.eInkMode)
        assertEquals(ReaderTheme.PAPER, toggledOff.theme)

        val modeChanged = applyAppThemeChangeToSettings(
            current = ReaderSettings(appThemeMode = AppThemeMode.LIGHT, eInkMode = true, theme = ReaderTheme.PAPER),
            newMode = AppThemeMode.DARK,
            newEInk = false,
        )
        assertEquals(ReaderTheme.NIGHT, modeChanged.theme)
    }

    @Test
    fun `visual canvas uses paper subtext and page back colors with AA contrast across appearances`() {
        val scenarios = listOf(
            ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = ReaderTheme.PAPER, eInkMode = false) to true,
            ReaderSettings(appThemeMode = AppThemeMode.SYSTEM, theme = ReaderTheme.PAPER, eInkMode = false) to true,
            ReaderSettings(appThemeMode = AppThemeMode.LIGHT, theme = ReaderTheme.PAPER, eInkMode = false) to false,
            ReaderSettings(appThemeMode = AppThemeMode.SYSTEM, theme = ReaderTheme.PAPER, eInkMode = false) to false,
        )

        for ((settings, systemDark) in scenarios) {
            val colors = resolveVisualCanvasColors(settings, systemDark = systemDark, invertColors = false)
            assertTrue("Expected PAPER canvas for $settings systemDark=$systemDark", colors.isPaperCanvas)
            assertFalse("PAPER canvas must not be treated as dark for $settings systemDark=$systemDark", colors.isDarkCanvas)
            assertEquals(ReaderTheme.PAPER.bgColor, colors.backgroundColor)
            assertEquals(ReaderTheme.PAPER.subTextColor, colors.loadingTextColor)
            assertEquals(ReaderTheme.PAPER.subTextColor, colors.loadingSlotTextColor)
            assertEquals(ReaderTheme.PAPER.subTextColor, colors.footerTextColor)
            assertEquals(ReaderTheme.PAPER.pageBackColor, colors.pageBackColor)

            assertTrue(
                "Expected loading text AA >= 4.5 on PAPER",
                contrastRatio(colors.backgroundColor, colors.loadingTextColor) >= 4.5,
            )
            assertTrue(
                "Expected loading slot text AA >= 4.5 on PAPER",
                contrastRatio(colors.backgroundColor, colors.loadingSlotTextColor) >= 4.5,
            )
            assertTrue(
                "Expected footer page/progress AA >= 4.5 on PAPER",
                contrastRatio(colors.backgroundColor, colors.footerTextColor) >= 4.5,
            )
        }
    }

    @Test
    fun `visual canvas preserves existing non-paper eink and invert colors`() {
        val sepiaDark = resolveVisualCanvasColors(
            ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = ReaderTheme.SEPIA, eInkMode = false),
            systemDark = true,
            invertColors = false,
        )
        assertFalse(sepiaDark.isPaperCanvas)
        assertTrue(sepiaDark.isDarkCanvas)
        assertEquals(0xFF14171A.toInt(), sepiaDark.backgroundColor)
        assertEquals(0xFFCCCCCC.toInt(), sepiaDark.loadingTextColor)
        assertEquals(0xFFCCCCCC.toInt(), sepiaDark.loadingSlotTextColor)
        assertEquals(0xFF9AA4B2.toInt(), sepiaDark.footerTextColor)
        assertEquals(0xFF24292F.toInt(), sepiaDark.pageBackColor)

        val dayLight = resolveVisualCanvasColors(
            ReaderSettings(appThemeMode = AppThemeMode.LIGHT, theme = ReaderTheme.DAY, eInkMode = false),
            systemDark = false,
            invertColors = false,
        )
        assertFalse(dayLight.isPaperCanvas)
        assertFalse(dayLight.isDarkCanvas)
        assertEquals(0xFFF4F5F7.toInt(), dayLight.backgroundColor)
        assertEquals(0xFF4B5563.toInt(), dayLight.loadingTextColor)
        assertEquals(0xFF6B7280.toInt(), dayLight.loadingSlotTextColor)
        assertEquals(0xFF64748B.toInt(), dayLight.footerTextColor)
        assertEquals(0xFFE8E6E1.toInt(), dayLight.pageBackColor)

        val paperEInk = resolveVisualCanvasColors(
            ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = ReaderTheme.PAPER, eInkMode = true),
            systemDark = true,
            invertColors = false,
        )
        assertFalse(paperEInk.isPaperCanvas)
        assertFalse(paperEInk.isDarkCanvas)
        assertEquals(0xFFFFFFFF.toInt(), paperEInk.backgroundColor)
        assertEquals(0xFF000000.toInt(), paperEInk.loadingTextColor)
        assertEquals(0xFF000000.toInt(), paperEInk.loadingSlotTextColor)
        assertEquals(0xFF444444.toInt(), paperEInk.footerTextColor)
        assertEquals(0xFFFFFFFF.toInt(), paperEInk.pageBackColor)

        val paperInvert = resolveVisualCanvasColors(
            ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = ReaderTheme.PAPER, eInkMode = false),
            systemDark = true,
            invertColors = true,
        )
        assertFalse(paperInvert.isPaperCanvas)
        assertTrue(paperInvert.isDarkCanvas)
        assertEquals(0xFF121212.toInt(), paperInvert.backgroundColor)
        assertEquals(0xFFCCCCCC.toInt(), paperInvert.loadingTextColor)
        assertEquals(0xFFCCCCCC.toInt(), paperInvert.loadingSlotTextColor)
        assertEquals(0xFF9AA4B2.toInt(), paperInvert.footerTextColor)
        assertEquals(0xFF24292F.toInt(), paperInvert.pageBackColor)
    }
}
