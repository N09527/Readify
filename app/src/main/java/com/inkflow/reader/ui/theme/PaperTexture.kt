package com.inkflow.reader.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.inkflow.reader.R
import com.inkflow.reader.model.ReaderTheme

/**
 * Process-cached seamless paper textures for [ReaderTheme.PAPER] and [ReaderTheme.PAPER_SEPIA].
 * Decodes each `drawable-nodpi` 512px JPEG lazily once (only when that variant is actually rendered)
 * and reuses a repeating [BitmapShader] / Compose [ShaderBrush] with zero per-frame allocations.
 */
internal object PaperTexture {
    private class CacheEntry {
        @Volatile
        var initialized = false

        @Volatile
        var bitmap: Bitmap? = null

        @Volatile
        var androidShader: BitmapShader? = null

        @Volatile
        var composeBrush: Brush? = null
    }

    private val lock = Any()
    private val offwhiteEntry = CacheEntry()
    private val sepiaEntry = CacheEntry()

    private val threadLocalPaint = object : ThreadLocal<Paint>() {
        override fun initialValue(): Paint = Paint(Paint.FILTER_BITMAP_FLAG)
    }

    private fun entryFor(theme: ReaderTheme): CacheEntry? = when (theme) {
        ReaderTheme.PAPER -> offwhiteEntry
        ReaderTheme.PAPER_SEPIA -> sepiaEntry
        else -> null
    }

    private fun drawableResFor(theme: ReaderTheme): Int? = when (theme) {
        ReaderTheme.PAPER -> R.drawable.paper_texture
        ReaderTheme.PAPER_SEPIA -> R.drawable.paper_texture // TEMP MUTATION: wrong drawable
        else -> null
    }

    /** Ensures the bitmap and repeating shaders for [theme] are decoded once using [context]. */
    fun ensureLoaded(context: Context, theme: ReaderTheme = ReaderTheme.PAPER) {
        val entry = entryFor(theme) ?: return
        val resId = drawableResFor(theme) ?: return
        if (entry.initialized) return
        synchronized(lock) {
            if (entry.initialized) return
            val appContext = context.applicationContext ?: context
            val decoded = runCatching {
                val opts = BitmapFactory.Options().apply {
                    inScaled = false
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeResource(appContext.resources, resId, opts)
            }.getOrNull()
            entry.bitmap = decoded
            entry.androidShader = decoded?.let {
                BitmapShader(it, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            }
            entry.composeBrush = decoded?.let {
                runCatching {
                    ShaderBrush(ImageShader(it.asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
                }.getOrNull()
            }
            entry.initialized = true
        }
    }

    fun tileBrush(context: Context, theme: ReaderTheme = ReaderTheme.PAPER): Brush? {
        val entry = entryFor(theme) ?: return null
        ensureLoaded(context, theme)
        return entry.composeBrush
    }

    /**
     * Fills [canvas] with [theme]'s solid base color, adding the cached seamless paper tile
     * underneath text exclusively when [theme] is a paper variant.
     */
    fun drawCanvasBackground(
        canvas: Canvas,
        width: Float,
        height: Float,
        theme: ReaderTheme,
    ) {
        canvas.drawColor(theme.bgColor)
        val entry = entryFor(theme) ?: return
        val shader = entry.androidShader ?: return
        val paint = threadLocalPaint.get() ?: return
        paint.shader = shader
        canvas.drawRect(0f, 0f, width, height, paint)
    }

    internal fun loadedBitmapForTest(theme: ReaderTheme): Bitmap? = entryFor(theme)?.bitmap

    internal fun loadedShaderForTest(theme: ReaderTheme): BitmapShader? = entryFor(theme)?.androidShader

    internal fun installShaderForTest(shader: BitmapShader?, theme: ReaderTheme = ReaderTheme.PAPER) {
        val entry = entryFor(theme) ?: return
        synchronized(lock) {
            entry.androidShader = shader
            entry.initialized = true
        }
    }

    internal fun resetForTest() {
        synchronized(lock) {
            for (entry in listOf(offwhiteEntry, sepiaEntry)) {
                entry.initialized = false
                entry.bitmap = null
                entry.androidShader = null
                entry.composeBrush = null
            }
        }
    }
}

/**
 * Paints solid theme background, adding the cached seamless paper tile underneath text
 * exclusively when [resolvedTheme] is a paper variant ([ReaderTheme.PAPER] or [ReaderTheme.PAPER_SEPIA]).
 */
@Composable
internal fun Modifier.readerThemeBackground(resolvedTheme: ReaderTheme): Modifier {
    val baseColor = Color(resolvedTheme.bgColor)
    if (!resolvedTheme.isPaper) {
        return this.background(baseColor)
    }
    val context = LocalContext.current
    val brush = remember(context, resolvedTheme) { PaperTexture.tileBrush(context, resolvedTheme) }
    return this.drawBehind {
        drawRect(color = baseColor)
        if (brush != null) {
            drawRect(brush = brush)
        }
    }
}
