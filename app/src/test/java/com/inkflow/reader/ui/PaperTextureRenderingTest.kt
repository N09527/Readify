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
 * Verifies [PaperTexture.drawCanvasBackground] actually issues the repeating texture overlay draw
 * for [ReaderTheme.PAPER] and skips it for all other themes or when no shader is loaded.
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
    fun `paper theme draws full-canvas repeating texture rect over base color`() {
        val tile = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        PaperTexture.installShaderForTest(shader)

        val target = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)
        PaperTexture.drawCanvasBackground(canvas, 600f, 800f, ReaderTheme.PAPER)

        val shadowCanvas = Shadow.extract<ShadowLegacyCanvas>(canvas)
        assertEquals("Expected PAPER background to draw texture overlay rect", 1, shadowCanvas.rectPaintHistoryCount)
        val event = shadowCanvas.getDrawnRect(0)
        assertEquals(0f, event.left, 0f)
        assertEquals(0f, event.top, 0f)
        assertEquals(600f, event.right, 0f)
        assertEquals(800f, event.bottom, 0f)
        assertSame("Expected texture drawRect paint to carry repeating paper BitmapShader", shader, event.paint.shader)
    }

    @Test
    fun `non-paper themes skip paper texture overlay`() {
        val tile = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        PaperTexture.installShaderForTest(shader)

        for (theme in listOf(ReaderTheme.SYSTEM, ReaderTheme.DAY, ReaderTheme.NIGHT, ReaderTheme.SEPIA, ReaderTheme.EINK)) {
            val target = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(target)
            PaperTexture.drawCanvasBackground(canvas, 600f, 800f, theme)

            val shadowCanvas = Shadow.extract<ShadowLegacyCanvas>(canvas)
            assertEquals("Expected $theme to skip paper texture overlay", 0, shadowCanvas.rectPaintHistoryCount)
        }
    }

    @Test
    fun `paper theme skips overlay rect safely when shader is unavailable`() {
        PaperTexture.installShaderForTest(null)

        val target = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)
        PaperTexture.drawCanvasBackground(canvas, 600f, 800f, ReaderTheme.PAPER)

        val shadowCanvas = Shadow.extract<ShadowLegacyCanvas>(canvas)
        assertEquals(0, shadowCanvas.rectPaintHistoryCount)
    }
}
