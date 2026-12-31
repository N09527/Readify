package com.inkflow.reader.ui

import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ReaderTheme
import com.inkflow.reader.ui.theme.ReadifyPaperColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.pow

/** Verifies Android PAPER theme parity with desktop PR #85: ID, asset, seamlessness, contrast, and rules. */
class PaperThemeTest {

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
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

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

    private fun composeColorToArgb(color: androidx.compose.ui.graphics.Color): Int {
        val a = (color.alpha * 255f + 0.5f).toInt().coerceIn(0, 255)
        val r = (color.red * 255f + 0.5f).toInt().coerceIn(0, 255)
        val g = (color.green * 255f + 0.5f).toInt().coerceIn(0, 255)
        val b = (color.blue * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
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
    fun `paper texture drawable matches desktop asset and wraps seamlessly`() {
        val file = resolveAssetFile()
        assertNotNull("Expected app/src/main/res/drawable-nodpi/paper_texture.jpg", file)
        val bytes = file!!.readBytes()
        assertTrue("Texture must stay <= 200KB, was ${bytes.size} bytes", bytes.size <= 200 * 1024)

        resolveDesktopAssetFile()?.let { desktopFile ->
            assertEquals("Android texture must be byte-identical to desktop PR #85", sha256(desktopFile.readBytes()), sha256(bytes))
        }

        val img = ImageIO.read(file)
        assertNotNull("Texture must decode cleanly", img)
        assertEquals(512, img.width)
        assertEquals(512, img.height)

        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        val total = img.width * img.height
        for (y in 0 until img.height) {
            for (x in 0 until img.width) {
                val rgb = img.getRGB(x, y)
                sumR += (rgb shr 16) and 0xFF
                sumG += (rgb shr 8) and 0xFF
                sumB += rgb and 0xFF
            }
        }
        val expectedR = (ReaderTheme.PAPER.bgColor shr 16) and 0xFF
        val expectedG = (ReaderTheme.PAPER.bgColor shr 8) and 0xFF
        val expectedB = ReaderTheme.PAPER.bgColor and 0xFF

        assertTrue("Mean R drift too large", abs(sumR.toDouble() / total - expectedR) <= 3.0)
        assertTrue("Mean G drift too large", abs(sumG.toDouble() / total - expectedG) <= 3.0)
        assertTrue("Mean B drift too large", abs(sumB.toDouble() / total - expectedB) <= 3.0)

        fun rgbDiff(a: Int, b: Int): Int =
            abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) +
                abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) +
                abs((a and 0xFF) - (b and 0xFF))

        val w = img.width
        val h = img.height
        val lrSeam = (0 until h).sumOf { y -> rgbDiff(img.getRGB(0, y), img.getRGB(w - 1, y)) }.toDouble() / (h * 3)
        val lrInterior = (0 until h).sumOf { y -> rgbDiff(img.getRGB(w / 2, y), img.getRGB(w / 2 - 1, y)) }.toDouble() / (h * 3)
        val tbSeam = (0 until w).sumOf { x -> rgbDiff(img.getRGB(x, 0), img.getRGB(x, h - 1)) }.toDouble() / (w * 3)
        val tbInterior = (0 until w).sumOf { x -> rgbDiff(img.getRGB(x, h / 2), img.getRGB(x, h / 2 - 1)) }.toDouble() / (w * 3)

        assertTrue("Horizontal seam ($lrSeam) exceeds interior ($lrInterior)", lrSeam <= lrInterior * 1.15)
        assertTrue("Vertical seam ($tbSeam) exceeds interior ($tbInterior)", tbSeam <= tbInterior * 1.15)
    }

    @Test
    fun `paper theme keeps readable contrast and honors theme resolution rules`() {
        val bodyContrast = contrastRatio(ReaderTheme.PAPER.bgColor, ReaderTheme.PAPER.textColor)
        val subContrast = contrastRatio(ReaderTheme.PAPER.bgColor, ReaderTheme.PAPER.subTextColor)
        assertTrue("Expected WCAG AAA body contrast >= 7.0, got $bodyContrast", bodyContrast >= 7.0)
        assertTrue("Expected WCAG AA subtext contrast >= 4.5, got $subContrast", subContrast >= 4.5)

        val scheme = ReadifyPaperColorScheme
        val grounds = listOf(scheme.background, scheme.surface, scheme.surfaceContainer)
        grounds.forEach { ground ->
            val groundArgb = composeColorToArgb(ground)
            assertTrue(
                "onSurface contrast on ground must be AAA",
                contrastRatio(composeColorToArgb(scheme.onSurface), groundArgb) >= 7.0,
            )
            assertTrue(
                "onSurfaceVariant contrast on ground must be AA",
                contrastRatio(composeColorToArgb(scheme.onSurfaceVariant), groundArgb) >= 4.5,
            )
        }
        assertTrue(
            "onPrimary contrast on primary must be AAA",
            contrastRatio(composeColorToArgb(scheme.onPrimary), composeColorToArgb(scheme.primary)) >= 7.0,
        )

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
}
