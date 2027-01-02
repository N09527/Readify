package com.inkflow.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.desktop.ui.PaperTexture
import com.inkflow.reader.desktop.ui.applyAppThemeChangeToSettings
import com.inkflow.reader.desktop.ui.readerThemeBackground
import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ReaderTheme
import org.jetbrains.skia.Image as SkiaImage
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

/** Verifies desktop PAPER and PAPER_SEPIA theme assets, seamlessness, contrast, persistence, and sync fallback. */
class PaperThemeTests {

    private val expectedOffwhiteSha = "c895a3394693602e006e571302c79218605d827a302383f10a68712e84c587ab"
    private val expectedSepiaSha = "b863ea69216fc0e96fa75f802d8669046199ff0a67df3997789af95d3ff82f32"

    private fun sha256(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun relativeLuminance(argb: Int): Double {
        fun channel(shift: Int): Double {
            val v = ((argb shr shift) and 0xFF) / 255.0
            return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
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
    fun `paper variants expose exact identifiers labels and colors`() {
        assertEquals("PAPER", ReaderTheme.PAPER.name)
        assertEquals(ReaderTheme.PAPER, ReaderTheme.valueOf("PAPER"))
        assertEquals("紙質米白", ReaderTheme.PAPER.label)
        assertEquals(0xFFF1EDE3.toInt(), ReaderTheme.PAPER.bgColor)
        assertEquals(0xFF26211B.toInt(), ReaderTheme.PAPER.textColor)
        assertEquals(0xFF5E5549.toInt(), ReaderTheme.PAPER.subTextColor)
        assertEquals(0xFFE5DFD2.toInt(), ReaderTheme.PAPER.pageBackColor)
        assertTrue(ReaderTheme.PAPER.isPaper)

        assertEquals("PAPER_SEPIA", ReaderTheme.PAPER_SEPIA.name)
        assertEquals(ReaderTheme.PAPER_SEPIA, ReaderTheme.valueOf("PAPER_SEPIA"))
        assertEquals("紙質米黃", ReaderTheme.PAPER_SEPIA.label)
        assertEquals(0xFFF5EFE0.toInt(), ReaderTheme.PAPER_SEPIA.bgColor)
        assertEquals(0xFF3B2F23.toInt(), ReaderTheme.PAPER_SEPIA.textColor)
        assertEquals(0xFF6A5948.toInt(), ReaderTheme.PAPER_SEPIA.subTextColor)
        assertEquals(0xFFEAE0CA.toInt(), ReaderTheme.PAPER_SEPIA.pageBackColor)
        assertTrue(ReaderTheme.PAPER_SEPIA.isPaper)

        val entries = ReaderTheme.entries
        assertEquals(entries.indexOf(ReaderTheme.PAPER) + 1, entries.indexOf(ReaderTheme.PAPER_SEPIA))
        assertEquals(PaperTexture.RESOURCE_NAME, PaperTexture.resourceNameFor(ReaderTheme.PAPER))
        assertEquals(PaperTexture.SEPIA_RESOURCE_NAME, PaperTexture.resourceNameFor(ReaderTheme.PAPER_SEPIA))
    }

    @Test
    fun `both paper texture resources are lightweight 512px squares matching base tones`() {
        val cases = listOf(
            Triple(ReaderTheme.PAPER, PaperTexture.RESOURCE_NAME, expectedOffwhiteSha),
            Triple(ReaderTheme.PAPER_SEPIA, PaperTexture.SEPIA_RESOURCE_NAME, expectedSepiaSha),
        )
        for ((theme, resourceName, expectedSha) in cases) {
            val bytes = PaperTexture.loadBytes(resourceName)
            assertNotNull(bytes, "Expected $resourceName on desktop classpath")
            assertTrue(bytes!!.size <= 100 * 1024, "$resourceName must stay <= 100KB, was ${bytes.size} bytes")
            assertEquals(expectedSha, sha256(bytes), "Unexpected SHA-256 for $resourceName")

            val img = ImageIO.read(ByteArrayInputStream(bytes))
            assertNotNull(img, "$resourceName must decode cleanly")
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
            val expectedR = (theme.bgColor shr 16) and 0xFF
            val expectedG = (theme.bgColor shr 8) and 0xFF
            val expectedB = theme.bgColor and 0xFF

            assertTrue(abs(sumR.toDouble() / total - expectedR) <= 3.0, "$resourceName mean R drift too large")
            assertTrue(abs(sumG.toDouble() / total - expectedG) <= 3.0, "$resourceName mean G drift too large")
            assertTrue(abs(sumB.toDouble() / total - expectedB) <= 3.0, "$resourceName mean B drift too large")
        }
    }

    @Test
    fun `both paper textures wrap seamlessly across both horizontal and vertical edges`() {
        for (resourceName in listOf(PaperTexture.RESOURCE_NAME, PaperTexture.SEPIA_RESOURCE_NAME)) {
            val img = ImageIO.read(ByteArrayInputStream(PaperTexture.loadBytes(resourceName)!!))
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

            assertTrue(lrSeam <= lrInterior * 1.15, "$resourceName horizontal seam ($lrSeam) exceeds interior ($lrInterior)")
            assertTrue(tbSeam <= tbInterior * 1.15, "$resourceName vertical seam ($tbSeam) exceeds interior ($tbInterior)")
        }
    }

    @Test
    fun `both paper variants keep readable contrast and honor theme resolution rules`() {
        for (theme in listOf(ReaderTheme.PAPER, ReaderTheme.PAPER_SEPIA)) {
            val bodyContrast = contrastRatio(theme.bgColor, theme.textColor)
            val subContrast = contrastRatio(theme.bgColor, theme.subTextColor)
            val backSubContrast = contrastRatio(theme.pageBackColor, theme.subTextColor)
            assertTrue(bodyContrast >= 7.0, "Expected WCAG AAA body contrast >= 7.0 for $theme, got $bodyContrast")
            assertTrue(subContrast >= 4.5, "Expected WCAG AA subtext contrast >= 4.5 for $theme, got $subContrast")
            assertTrue(backSubContrast >= 4.5, "Expected WCAG AA page-back subtext contrast >= 4.5 for $theme, got $backSubContrast")

            val settings = ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = theme, eInkMode = false)
            assertEquals(theme, settings.resolveReaderTheme(systemDark = true))
            assertEquals(theme, settings.resolveReaderTheme(systemDark = false))
            assertEquals(ReaderTheme.EINK, settings.copy(eInkMode = true).resolveReaderTheme(systemDark = false))

            val toggledOff = applyAppThemeChangeToSettings(
                current = ReaderSettings(appThemeMode = AppThemeMode.LIGHT, eInkMode = true, theme = theme),
                newMode = AppThemeMode.LIGHT,
                newEInk = false,
            )
            assertEquals(theme, toggledOff.theme)

            val modeChanged = applyAppThemeChangeToSettings(
                current = ReaderSettings(appThemeMode = AppThemeMode.LIGHT, eInkMode = true, theme = theme),
                newMode = AppThemeMode.DARK,
                newEInk = false,
            )
            assertEquals(ReaderTheme.NIGHT, modeChanged.theme)
        }
    }

    @Test
    fun `both paper variants persist and unknown theme IDs fall back safely`(@TempDir tempDir: File) {
        val repo = AppRepository(
            dataRootDir = File(tempDir, "data").apply { mkdirs() },
            cacheRootDir = File(tempDir, "cache").apply { mkdirs() },
        )
        for (theme in listOf(ReaderTheme.PAPER, ReaderTheme.PAPER_SEPIA)) {
            repo.saveSettings(ReaderSettings(theme = theme, eInkMode = false))
            assertEquals(theme, repo.loadSettings().theme)
            val portable = repo.serializePortableSettings(ReaderSettings(theme = theme, eInkMode = false))
            assertEquals(theme.name, portable.getString("theme"))
            val synced = repo.applySyncedSettingsJson(
                local = ReaderSettings(theme = ReaderTheme.DAY, eInkMode = false),
                obj = org.json.JSONObject().put("theme", theme.name),
            )
            assertEquals(theme, synced.theme)
        }

        val unknownSynced = repo.applySyncedSettingsJson(
            local = ReaderSettings(theme = ReaderTheme.DAY, eInkMode = false),
            obj = org.json.JSONObject().put("theme", "PAPER_UNKNOWN_FUTURE"),
        )
        assertEquals(ReaderTheme.DAY, unknownSynced.theme)
    }

    private fun renderBackgroundPixels(theme: ReaderTheme, width: Int, height: Int): IntArray {
        val scene = ImageComposeScene(
            width = width,
            height = height,
            density = Density(1f),
            content = {
                Box(modifier = Modifier.fillMaxSize().readerThemeBackground(theme))
            },
        )
        val rendered = try {
            scene.render()
        } finally {
            scene.close()
        }
        val bitmap = rendered.toComposeImageBitmap()
        assertEquals(width, bitmap.width)
        assertEquals(height, bitmap.height)
        return IntArray(width * height).also { bitmap.readPixels(it, 0, 0, width, height) }
    }

    private fun loadVerifiedTilePixels(resourceName: String, expectedSha: String): Triple<Int, Int, IntArray> {
        val bytes = PaperTexture.loadBytes(resourceName)
            ?: error("Missing desktop texture resource: $resourceName")
        assertEquals(expectedSha, sha256(bytes), "Unexpected SHA-256 for reference tile $resourceName")
        val bitmap = SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.readPixels(pixels, 0, 0, bitmap.width, bitmap.height)
        return Triple(bitmap.width, bitmap.height, pixels)
    }

    private fun channelMeanAbsAndMaxDiff(
        rendered: IntArray,
        renderW: Int,
        renderH: Int,
        tile: IntArray,
        tileW: Int,
        tileH: Int,
    ): Pair<Double, Int> {
        var diffSum = 0L
        var maxDiff = 0
        for (y in 0 until renderH) {
            val ty = y % tileH
            val rowOffset = y * renderW
            val tileRowOffset = ty * tileW
            for (x in 0 until renderW) {
                val p = rendered[rowOffset + x]
                val q = tile[tileRowOffset + (x % tileW)]
                val dr = abs(((p shr 16) and 0xFF) - ((q shr 16) and 0xFF))
                val dg = abs(((p shr 8) and 0xFF) - ((q shr 8) and 0xFF))
                val db = abs((p and 0xFF) - (q and 0xFF))
                diffSum += dr + dg + db
                val localMax = maxOf(dr, maxOf(dg, db))
                if (localMax > maxDiff) maxDiff = localMax
            }
        }
        val mae = diffSum.toDouble() / (renderW.toLong() * renderH * 3)
        return mae to maxDiff
    }

    private fun assertRenderedMatchesPaperTile(
        theme: ReaderTheme,
        expectedResource: String,
        expectedSha: String,
        wrongResource: String,
        wrongSha: String,
    ) {
        val renderW = 600
        val renderH = 600
        val rendered = renderBackgroundPixels(theme, renderW, renderH)

        val distinctRgb = HashSet<Int>(2048)
        var solidDiffSum = 0L
        val solidR = (theme.bgColor shr 16) and 0xFF
        val solidG = (theme.bgColor shr 8) and 0xFF
        val solidB = theme.bgColor and 0xFF
        for (px in rendered) {
            distinctRgb.add(px and 0xFFFFFF)
            solidDiffSum += abs(((px shr 16) and 0xFF) - solidR) +
                abs(((px shr 8) and 0xFF) - solidG) +
                abs((px and 0xFF) - solidB)
        }
        val solidMae = solidDiffSum.toDouble() / (renderW.toLong() * renderH * 3)
        assertTrue(
            distinctRgb.size > 100,
            "Expected $theme background to render textured pixels (> 100 distinct colors), got ${distinctRgb.size}",
        )
        assertTrue(
            solidMae >= 3.0,
            "Expected $theme background to differ from solid fill (MAE >= 3.0), got $solidMae",
        )

        val (ew, eh, expectedTile) = loadVerifiedTilePixels(expectedResource, expectedSha)
        val (ownMae, ownMax) = channelMeanAbsAndMaxDiff(rendered, renderW, renderH, expectedTile, ew, eh)
        assertTrue(
            ownMae <= 1.0 && ownMax <= 2,
            "Expected $theme rendered background to match repeating $expectedResource (MAE <= 1.0, max <= 2), got MAE=$ownMae, max=$ownMax",
        )

        val (ww, wh, wrongTile) = loadVerifiedTilePixels(wrongResource, wrongSha)
        val (wrongMae, _) = channelMeanAbsAndMaxDiff(rendered, renderW, renderH, wrongTile, ww, wh)
        assertTrue(
            wrongMae >= 2.0,
            "Expected $theme rendered background not to match wrong tile $wrongResource (MAE >= 2.0), got $wrongMae",
        )
    }

    @Test
    fun `paper offwhite background renders repeating offwhite texture and rejects sepia`() {
        assertRenderedMatchesPaperTile(
            theme = ReaderTheme.PAPER,
            expectedResource = "paper_texture.jpg",
            expectedSha = expectedOffwhiteSha,
            wrongResource = "paper_texture_sepia.jpg",
            wrongSha = expectedSepiaSha,
        )
    }

    @Test
    fun `paper sepia background renders repeating sepia texture and rejects offwhite`() {
        assertRenderedMatchesPaperTile(
            theme = ReaderTheme.PAPER_SEPIA,
            expectedResource = "paper_texture_sepia.jpg",
            expectedSha = expectedSepiaSha,
            wrongResource = "paper_texture.jpg",
            wrongSha = expectedOffwhiteSha,
        )
    }

    @Test
    fun `non-paper themes render solid background color without paper texture`() {
        for (theme in listOf(ReaderTheme.DAY, ReaderTheme.NIGHT, ReaderTheme.SEPIA, ReaderTheme.EINK)) {
            val rendered = renderBackgroundPixels(theme, 128, 128)
            val distinctRgb = rendered.mapTo(HashSet()) { it and 0xFFFFFF }
            assertEquals(
                setOf(theme.bgColor and 0xFFFFFF),
                distinctRgb,
                "Expected $theme to render strictly solid color without paper texture",
            )
        }
    }
}
