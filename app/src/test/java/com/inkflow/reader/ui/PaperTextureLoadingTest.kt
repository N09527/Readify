package com.inkflow.reader.ui

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import com.inkflow.reader.R
import com.inkflow.reader.ReadifyApplication
import com.inkflow.reader.engine.ReaderCanvasView
import com.inkflow.reader.engine.VisualPageCanvasView
import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ReaderTheme
import com.inkflow.reader.ui.theme.PaperTexture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLegacyCanvas
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import javax.imageio.ImageIO
import kotlin.math.abs

/**
 * Custom shadow intercepting [BitmapFactory.decodeResource] so tests exercise the real
 * [PaperTexture.ensureLoaded] decoding path, verify exact drawable resource IDs/options/bytes,
 * and simulate decode failures without touching production logic.
 */
@Implements(BitmapFactory::class)
class RecordingBitmapFactoryShadow {
    data class DecodedCall(
        val resId: Int,
        val inScaled: Boolean?,
        val inPreferredConfig: Bitmap.Config?,
        val sha256: String?,
    )

    companion object {
        val decodedCalls = mutableListOf<DecodedCall>()
        var failWithNull = false
        var failWithException: RuntimeException? = null

        fun reset() {
            decodedCalls.clear()
            failWithNull = false
            failWithException = null
        }

        private fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

        @JvmStatic
        @Implementation
        fun decodeResource(res: Resources, id: Int, options: BitmapFactory.Options?): Bitmap? {
            failWithException?.let { ex ->
                decodedCalls += DecodedCall(id, options?.inScaled, options?.inPreferredConfig, null)
                throw ex
            }
            if (failWithNull) {
                decodedCalls += DecodedCall(id, options?.inScaled, options?.inPreferredConfig, null)
                return null
            }
            val bytes = res.openRawResource(id).use { it.readBytes() }
            decodedCalls += DecodedCall(id, options?.inScaled, options?.inPreferredConfig, sha256Hex(bytes))
            val buffered = ImageIO.read(ByteArrayInputStream(bytes))
                ?: error("Unable to decode raw resource $id")
            val pixels = IntArray(buffered.width * buffered.height)
            buffered.getRGB(0, 0, buffered.width, buffered.height, pixels, 0, buffered.width)
            return Bitmap.createBitmap(pixels, buffered.width, buffered.height, Bitmap.Config.ARGB_8888)
        }
    }
}

/**
 * Verifies the real [PaperTexture.ensureLoaded] loading path (distinct drawables, pixel content,
 * independent cache entries, decode failure safety) and verifies comic/PDF ([VisualPageCanvasView])
 * and text reader ([ReaderCanvasView]) canvases invoke loading for both paper variants under dark mode.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    application = ReadifyApplication::class,
    sdk = [36],
    shadows = [RecordingBitmapFactoryShadow::class],
)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class PaperTextureLoadingTest {

    private companion object {
        const val EXPECTED_OFFWHITE_SHA256 = "c895a3394693602e006e571302c79218605d827a302383f10a68712e84c587ab"
        const val EXPECTED_SEPIA_SHA256 = "b863ea69216fc0e96fa75f802d8669046199ff0a67df3997789af95d3ff82f32"
    }

    @Before
    fun setUp() {
        PaperTexture.resetForTest()
        RecordingBitmapFactoryShadow.reset()
    }

    @After
    fun tearDown() {
        PaperTexture.resetForTest()
        RecordingBitmapFactoryShadow.reset()
    }

    private fun readRawPixels(resId: Int): Triple<Int, Int, IntArray> {
        val bytes = RuntimeEnvironment.getApplication().resources.openRawResource(resId).use { it.readBytes() }
        val buffered = ImageIO.read(ByteArrayInputStream(bytes))
            ?: error("Unable to decode expected resource $resId")
        val pixels = IntArray(buffered.width * buffered.height)
        buffered.getRGB(0, 0, buffered.width, buffered.height, pixels, 0, buffered.width)
        return Triple(buffered.width, buffered.height, pixels)
    }

    private fun channelMae(a: IntArray, b: IntArray): Double {
        assertEquals(a.size, b.size)
        var diffSum = 0L
        for (i in a.indices) {
            val p = a[i]
            val q = b[i]
            diffSum += abs(((p shr 16) and 0xFF) - ((q shr 16) and 0xFF)) +
                abs(((p shr 8) and 0xFF) - ((q shr 8) and 0xFF)) +
                abs((p and 0xFF) - (q and 0xFF))
        }
        return diffSum.toDouble() / (a.size.toLong() * 3)
    }

    private fun assertLoadedBitmapMatches(
        theme: ReaderTheme,
        expectedResId: Int,
        wrongResId: Int,
    ) {
        val bitmap = PaperTexture.loadedBitmapForTest(theme)
        assertNotNull("Expected $theme bitmap to be loaded", bitmap)
        val (ew, eh, expectedPixels) = readRawPixels(expectedResId)
        val (_, _, wrongPixels) = readRawPixels(wrongResId)
        assertEquals(ew, bitmap!!.width)
        assertEquals(eh, bitmap.height)
        val actualPixels = IntArray(ew * eh)
        bitmap.getPixels(actualPixels, 0, ew, 0, 0, ew, eh)

        val ownMae = channelMae(actualPixels, expectedPixels)
        val wrongMae = channelMae(actualPixels, wrongPixels)
        assertTrue("Expected $theme bitmap to match own drawable (MAE <= 0.01), got $ownMae", ownMae <= 0.01)
        assertTrue("Expected $theme bitmap not to match wrong drawable (MAE >= 2.0), got $wrongMae", wrongMae >= 2.0)
    }

    private fun assertDrawUsesLoadedShader(theme: ReaderTheme) {
        val expectedShader = PaperTexture.loadedShaderForTest(theme)
        assertNotNull("Expected $theme shader to be created from decoded bitmap", expectedShader)
        val target = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)
        PaperTexture.drawCanvasBackground(canvas, 600f, 800f, theme)

        val shadowCanvas = Shadow.extract<ShadowLegacyCanvas>(canvas)
        assertEquals("Expected $theme background to draw overlay rect", 1, shadowCanvas.rectPaintHistoryCount)
        assertSame(
            "Expected $theme overlay rect to carry its own loaded shader",
            expectedShader,
            shadowCanvas.getDrawnRect(0).paint.shader,
        )
    }

    @Test
    fun `ensureLoaded decodes distinct drawables for PAPER and PAPER_SEPIA independently and caches them`() {
        val app = RuntimeEnvironment.getApplication()

        PaperTexture.ensureLoaded(app, ReaderTheme.PAPER)
        assertEquals(1, RecordingBitmapFactoryShadow.decodedCalls.size)
        val offwhiteCall = RecordingBitmapFactoryShadow.decodedCalls[0]
        assertEquals(R.drawable.paper_texture, offwhiteCall.resId)
        assertEquals(false, offwhiteCall.inScaled)
        assertEquals(Bitmap.Config.ARGB_8888, offwhiteCall.inPreferredConfig)
        assertEquals(EXPECTED_OFFWHITE_SHA256, offwhiteCall.sha256)
        assertLoadedBitmapMatches(ReaderTheme.PAPER, R.drawable.paper_texture, R.drawable.paper_texture_sepia)
        assertDrawUsesLoadedShader(ReaderTheme.PAPER)
        assertNotNull(PaperTexture.tileBrush(app, ReaderTheme.PAPER))
        assertEquals("Expected tileBrush to reuse cached entry", 1, RecordingBitmapFactoryShadow.decodedCalls.size)

        // Loading PAPER_SEPIA after PAPER must still decode its own resource into a separate cache entry.
        PaperTexture.ensureLoaded(app, ReaderTheme.PAPER_SEPIA)
        assertEquals(2, RecordingBitmapFactoryShadow.decodedCalls.size)
        val sepiaCall = RecordingBitmapFactoryShadow.decodedCalls[1]
        assertEquals(R.drawable.paper_texture_sepia, sepiaCall.resId)
        assertEquals(false, sepiaCall.inScaled)
        assertEquals(Bitmap.Config.ARGB_8888, sepiaCall.inPreferredConfig)
        assertEquals(EXPECTED_SEPIA_SHA256, sepiaCall.sha256)
        assertLoadedBitmapMatches(ReaderTheme.PAPER_SEPIA, R.drawable.paper_texture_sepia, R.drawable.paper_texture)
        assertDrawUsesLoadedShader(ReaderTheme.PAPER_SEPIA)
        assertNotNull(PaperTexture.tileBrush(app, ReaderTheme.PAPER_SEPIA))
        assertEquals("Expected tileBrush to reuse cached sepia entry", 2, RecordingBitmapFactoryShadow.decodedCalls.size)

        assertNotSame(
            PaperTexture.loadedShaderForTest(ReaderTheme.PAPER),
            PaperTexture.loadedShaderForTest(ReaderTheme.PAPER_SEPIA),
        )
    }

    @Test
    fun `ensureLoaded handles null decode failure safely without crashing or drawing overlay`() {
        val app = RuntimeEnvironment.getApplication()
        RecordingBitmapFactoryShadow.failWithNull = true

        for (theme in listOf(ReaderTheme.PAPER, ReaderTheme.PAPER_SEPIA)) {
            PaperTexture.ensureLoaded(app, theme)
            assertNull(PaperTexture.loadedBitmapForTest(theme))
            assertNull(PaperTexture.loadedShaderForTest(theme))
            assertNull(PaperTexture.tileBrush(app, theme))

            val target = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(target)
            PaperTexture.drawCanvasBackground(canvas, 600f, 800f, theme)
            val shadowCanvas = Shadow.extract<ShadowLegacyCanvas>(canvas)
            assertEquals("Expected failed decode for $theme to skip overlay rect", 0, shadowCanvas.rectPaintHistoryCount)
        }
        assertEquals(2, RecordingBitmapFactoryShadow.decodedCalls.size)
    }

    @Test
    fun `ensureLoaded handles decode exception safely without crashing or drawing overlay`() {
        val app = RuntimeEnvironment.getApplication()
        RecordingBitmapFactoryShadow.failWithException = RuntimeException("simulated corrupt JPEG")

        for (theme in listOf(ReaderTheme.PAPER, ReaderTheme.PAPER_SEPIA)) {
            PaperTexture.ensureLoaded(app, theme)
            assertNull(PaperTexture.loadedBitmapForTest(theme))
            assertNull(PaperTexture.loadedShaderForTest(theme))
            assertNull(PaperTexture.tileBrush(app, theme))

            val target = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(target)
            PaperTexture.drawCanvasBackground(canvas, 600f, 800f, theme)
            val shadowCanvas = Shadow.extract<ShadowLegacyCanvas>(canvas)
            assertEquals("Expected exception during decode for $theme to skip overlay rect", 0, shadowCanvas.rectPaintHistoryCount)
        }
        assertEquals(2, RecordingBitmapFactoryShadow.decodedCalls.size)
    }

    @Test
    @Config(qualifiers = "+night")
    fun `visual comic pdf canvas loads matching texture for PAPER under system dark`() {
        val app = RuntimeEnvironment.getApplication()
        val view = VisualPageCanvasView(app)
        view.updateState(
            newSettings = ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = ReaderTheme.PAPER, eInkMode = false),
            rtlFlow = false,
            invertPdfColors = false,
            current = null,
            next = null,
            prev = null,
        )
        view.layout(0, 0, 600, 800)

        assertEquals(1, RecordingBitmapFactoryShadow.decodedCalls.size)
        assertEquals(R.drawable.paper_texture, RecordingBitmapFactoryShadow.decodedCalls[0].resId)
        assertLoadedBitmapMatches(ReaderTheme.PAPER, R.drawable.paper_texture, R.drawable.paper_texture_sepia)
    }

    @Test
    @Config(qualifiers = "+night")
    fun `visual comic pdf canvas loads matching texture for PAPER_SEPIA under system dark`() {
        val app = RuntimeEnvironment.getApplication()
        val view = VisualPageCanvasView(app)
        view.updateState(
            newSettings = ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = ReaderTheme.PAPER_SEPIA, eInkMode = false),
            rtlFlow = false,
            invertPdfColors = false,
            current = null,
            next = null,
            prev = null,
        )
        view.layout(0, 0, 600, 800)

        assertEquals(1, RecordingBitmapFactoryShadow.decodedCalls.size)
        assertEquals(R.drawable.paper_texture_sepia, RecordingBitmapFactoryShadow.decodedCalls[0].resId)
        assertLoadedBitmapMatches(ReaderTheme.PAPER_SEPIA, R.drawable.paper_texture_sepia, R.drawable.paper_texture)
    }

    @Test
    @Config(qualifiers = "+night")
    fun `visual comic pdf canvas skips texture loading for eink and inverted modes`() {
        val app = RuntimeEnvironment.getApplication()
        for (theme in listOf(ReaderTheme.PAPER, ReaderTheme.PAPER_SEPIA)) {
            val eInkView = VisualPageCanvasView(app)
            eInkView.updateState(
                newSettings = ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = theme, eInkMode = true),
                rtlFlow = false,
                invertPdfColors = false,
                current = null,
                next = null,
                prev = null,
            )
            eInkView.layout(0, 0, 600, 800)

            val invertView = VisualPageCanvasView(app)
            invertView.updateState(
                newSettings = ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = theme, eInkMode = false),
                rtlFlow = false,
                invertPdfColors = true,
                current = null,
                next = null,
                prev = null,
            )
            invertView.layout(0, 0, 600, 800)
        }
        assertTrue(
            "Expected eink and inverted comic/PDF canvases not to decode paper textures",
            RecordingBitmapFactoryShadow.decodedCalls.isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "+night")
    fun `reader canvas loads matching texture for both paper variants under system dark`() {
        val app = RuntimeEnvironment.getApplication()
        val cases = listOf(
            Triple(ReaderTheme.PAPER, R.drawable.paper_texture, R.drawable.paper_texture_sepia),
            Triple(ReaderTheme.PAPER_SEPIA, R.drawable.paper_texture_sepia, R.drawable.paper_texture),
        )
        for ((theme, expectedResId, wrongResId) in cases) {
            PaperTexture.resetForTest()
            RecordingBitmapFactoryShadow.reset()
            val view = ReaderCanvasView(app)
            view.updateState(
                newSettings = ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = theme, eInkMode = false),
                bookTitle = "紙質測試",
                totalChapters = 1,
                currentSpread = null,
                nextSpread = null,
                prevSpread = null,
            )
            view.layout(0, 0, 600, 800)

            assertEquals("Expected $theme reader canvas to decode its texture", 1, RecordingBitmapFactoryShadow.decodedCalls.size)
            assertEquals(expectedResId, RecordingBitmapFactoryShadow.decodedCalls[0].resId)
            assertLoadedBitmapMatches(theme, expectedResId, wrongResId)
        }
    }

    @Test
    @Config(qualifiers = "+night")
    fun `reader canvas skips texture loading for non-paper and eink modes`() {
        val app = RuntimeEnvironment.getApplication()
        val cases = listOf(
            ReaderSettings(appThemeMode = AppThemeMode.LIGHT, theme = ReaderTheme.DAY, eInkMode = false),
            ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = ReaderTheme.SEPIA, eInkMode = false),
            ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = ReaderTheme.PAPER, eInkMode = true),
            ReaderSettings(appThemeMode = AppThemeMode.DARK, theme = ReaderTheme.PAPER_SEPIA, eInkMode = true),
        )
        for (settings in cases) {
            val view = ReaderCanvasView(app)
            view.updateState(
                newSettings = settings,
                bookTitle = "測試",
                totalChapters = 1,
                currentSpread = null,
                nextSpread = null,
                prevSpread = null,
            )
            view.layout(0, 0, 600, 800)
        }
        assertTrue(
            "Expected non-paper and eink reader canvases not to decode paper textures",
            RecordingBitmapFactoryShadow.decodedCalls.isEmpty(),
        )
    }
}
