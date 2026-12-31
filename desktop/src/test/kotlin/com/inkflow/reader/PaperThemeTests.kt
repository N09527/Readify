package com.inkflow.reader

import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.desktop.ui.PaperTexture
import com.inkflow.reader.desktop.ui.applyAppThemeChangeToSettings
import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ReaderTheme
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.pow

/** Verifies desktop PAPER theme asset weight, seamlessness, readability contrast, and persistence. */
class PaperThemeTests {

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
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    @Test
    fun `paper texture resource is lightweight 512px square and matches paper base tone`() {
        val bytes = PaperTexture.loadBytes()
        assertNotNull(bytes, "Expected ${PaperTexture.RESOURCE_NAME} on desktop classpath")
        assertTrue(bytes!!.size <= 200 * 1024, "Texture must stay <= 200KB, was ${bytes.size} bytes")

        val img = ImageIO.read(ByteArrayInputStream(bytes))
        assertNotNull(img, "Texture must decode cleanly")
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

        assertTrue(abs(sumR.toDouble() / total - expectedR) <= 3.0, "Mean R drift too large")
        assertTrue(abs(sumG.toDouble() / total - expectedG) <= 3.0, "Mean G drift too large")
        assertTrue(abs(sumB.toDouble() / total - expectedB) <= 3.0, "Mean B drift too large")
    }

    @Test
    fun `paper texture wraps seamlessly across both horizontal and vertical edges`() {
        val img = ImageIO.read(ByteArrayInputStream(PaperTexture.loadBytes()!!))
        val w = img.width
        val h = img.height

        fun rgbDiff(a: Int, b: Int): Int =
            abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) +
                abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) +
                abs((a and 0xFF) - (b and 0xFF))

        val lrSeam = (0 until h).sumOf { y -> rgbDiff(img.getRGB(0, y), img.getRGB(w - 1, y)) }.toDouble() / (h * 3)
        val lrInterior = (0 until h).sumOf { y -> rgbDiff(img.getRGB(w / 2, y), img.getRGB(w / 2 - 1, y)) }.toDouble() / (h * 3)
        val tbSeam = (0 until w).sumOf { x -> rgbDiff(img.getRGB(x, 0), img.getRGB(x, h - 1)) }.toDouble() / (w * 3)
        val tbInterior = (0 until w).sumOf { x -> rgbDiff(img.getRGB(x, h / 2), img.getRGB(x, h / 2 - 1)) }.toDouble() / (w * 3)

        assertTrue(lrSeam <= lrInterior * 1.15, "Horizontal seam ($lrSeam) exceeds interior ($lrInterior)")
        assertTrue(tbSeam <= tbInterior * 1.15, "Vertical seam ($tbSeam) exceeds interior ($tbInterior)")
    }

    @Test
    fun `paper theme keeps readable contrast and honors theme resolution rules`() {
        val bodyContrast = contrastRatio(ReaderTheme.PAPER.bgColor, ReaderTheme.PAPER.textColor)
        val subContrast = contrastRatio(ReaderTheme.PAPER.bgColor, ReaderTheme.PAPER.subTextColor)
        assertTrue(bodyContrast >= 7.0, "Expected WCAG AAA body contrast >= 7.0, got $bodyContrast")
        assertTrue(subContrast >= 4.5, "Expected WCAG AA subtext contrast >= 4.5, got $subContrast")

        val paper = ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = ReaderTheme.PAPER, eInkMode = false)
        assertEquals(ReaderTheme.PAPER, paper.resolveReaderTheme(systemDark = true))
        assertEquals(ReaderTheme.PAPER, paper.resolveReaderTheme(systemDark = false))
        assertEquals(ReaderTheme.EINK, paper.copy(eInkMode = true).resolveReaderTheme(systemDark = false))

        val toggledOff = applyAppThemeChangeToSettings(
            current = ReaderSettings(appThemeMode = AppThemeMode.LIGHT, eInkMode = true, theme = ReaderTheme.PAPER),
            newMode = AppThemeMode.LIGHT,
            newEInk = false,
        )
        assertEquals(ReaderTheme.PAPER, toggledOff.theme)
    }

    @Test
    fun `paper theme persists through AppRepository save and load`(@TempDir tempDir: File) {
        val repo = AppRepository(
            dataRootDir = File(tempDir, "data").apply { mkdirs() },
            cacheRootDir = File(tempDir, "cache").apply { mkdirs() },
        )
        repo.saveSettings(ReaderSettings(theme = ReaderTheme.PAPER, eInkMode = false))
        assertEquals(ReaderTheme.PAPER, repo.loadSettings().theme)
    }
}
