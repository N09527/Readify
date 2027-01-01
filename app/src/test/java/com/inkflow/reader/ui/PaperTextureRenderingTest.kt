package com.inkflow.reader.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Shader
import com.inkflow.reader.ReadifyApplication
import com.inkflow.reader.model.ReaderTheme
import com.inkflow.reader.ui.theme.PaperTexture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLegacyCanvas

/**
 * Verifies [PaperTexture.drawCanvasBackground] actually issues the distinct repeating texture overlay draw
 * for [ReaderTheme.PAPER] and [ReaderTheme.PAPER_SEPIA], and skips it for all other themes or when unavailable.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = ReadifyApplication::class, sdk = [36])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class PaperTextureRenderingTest {

    @After
    fun tearDown() {
        PaperTexture.resetForTest()
    }

    @Test
    fun `paper variants draw their own full-canvas repeating texture rect over base color`() {
        val offwhiteShader = BitmapShader(
            Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888),
            Shader.TileMode.REPEAT,
            Shader.TileMode.REPEAT,
        )
        val sepiaShader = BitmapShader(
            Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888),
            Shader.TileMode.REPEAT,
            Shader.TileMode.REPEAT,
        )
        PaperTexture.installShaderForTest(offwhiteShader, ReaderTheme.PAPER)
        PaperTexture.installShaderForTest(sepiaShader, ReaderTheme.PAPER_SEPIA)

        for ((theme, expectedShader) in listOf(
            ReaderTheme.PAPER to offwhiteShader,
            ReaderTheme.PAPER_SEPIA to sepiaShader,
        )) {
            val target = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(target)
            PaperTexture.drawCanvasBackground(canvas, 600f, 800f, theme)

            val shadowCanvas = Shadow.extract<ShadowLegacyCanvas>(canvas)
            assertEquals("Expected $theme background to draw texture overlay rect", 1, shadowCanvas.rectPaintHistoryCount)
            val event = shadowCanvas.getDrawnRect(0)
            assertEquals(0f, event.left, 0f)
            assertEquals(0f, event.top, 0f)
            assertEquals(600f, event.right, 0f)
            assertEquals(800f, event.bottom, 0f)
            assertSame("Expected $theme drawRect paint to carry its own repeating BitmapShader", expectedShader, event.paint.shader)
        }
    }

    @Test
    fun `non-paper themes skip paper texture overlay`() {
        val offwhiteShader = BitmapShader(
            Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888),
            Shader.TileMode.REPEAT,
            Shader.TileMode.REPEAT,
        )
        val sepiaShader = BitmapShader(
            Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888),
            Shader.TileMode.REPEAT,
            Shader.TileMode.REPEAT,
        )
        PaperTexture.installShaderForTest(offwhiteShader, ReaderTheme.PAPER)
        PaperTexture.installShaderForTest(sepiaShader, ReaderTheme.PAPER_SEPIA)

        for (theme in listOf(ReaderTheme.SYSTEM, ReaderTheme.DAY, ReaderTheme.NIGHT, ReaderTheme.SEPIA, ReaderTheme.EINK)) {
            val target = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(target)
            PaperTexture.drawCanvasBackground(canvas, 600f, 800f, theme)

            val shadowCanvas = Shadow.extract<ShadowLegacyCanvas>(canvas)
            assertEquals("Expected $theme to skip paper texture overlay", 0, shadowCanvas.rectPaintHistoryCount)
        }
    }

    @Test
    fun `paper variants skip overlay rect safely when shader is unavailable`() {
        for (theme in listOf(ReaderTheme.PAPER, ReaderTheme.PAPER_SEPIA)) {
            PaperTexture.installShaderForTest(null, theme)
            val target = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(target)
            PaperTexture.drawCanvasBackground(canvas, 600f, 800f, theme)

            val shadowCanvas = Shadow.extract<ShadowLegacyCanvas>(canvas)
            assertEquals("Expected $theme with null shader to skip overlay rect", 0, shadowCanvas.rectPaintHistoryCount)
        }
    }
}
