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
 * Process-cached seamless paper texture for [ReaderTheme.PAPER].
 * Decodes `drawable-nodpi/paper_texture.jpg` lazily once (only when PAPER is actually rendered)
 * and reuses a repeating [BitmapShader] / Compose [ShaderBrush] with zero per-frame allocations.
 */
internal object PaperTexture {
    private val lock = Any()

    @Volatile
    private var initialized = false

    @Volatile
    private var cachedBitmap: Bitmap? = null

    @Volatile
    private var cachedAndroidShader: BitmapShader? = null

    @Volatile
    private var cachedComposeBrush: Brush? = null

    private val threadLocalPaint = object : ThreadLocal<Paint>() {
        override fun initialValue(): Paint = Paint(Paint.FILTER_BITMAP_FLAG)
    }

    /** Ensures the paper bitmap and repeating shaders are decoded once using [context]. */
    fun ensureLoaded(context: Context) {
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            val appContext = context.applicationContext ?: context
            val decoded = runCatching {
                val opts = BitmapFactory.Options().apply {
                    inScaled = false
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeResource(appContext.resources, R.drawable.paper_texture, opts)
            }.getOrNull()
            cachedBitmap = decoded
            cachedAndroidShader = decoded?.let {
                BitmapShader(it, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            }
            cachedComposeBrush = decoded?.let {
                runCatching {
                    ShaderBrush(ImageShader(it.asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
                }.getOrNull()
            }
            initialized = true
        }
    }

    fun tileBrush(context: Context): Brush? {
        ensureLoaded(context)
        return cachedComposeBrush
    }

    /**
     * Fills [canvas] with [theme]'s solid base color, adding the cached seamless paper tile
     * underneath text exclusively when [theme] is [ReaderTheme.PAPER].
     */
    fun drawCanvasBackground(
        canvas: Canvas,
        width: Float,
        height: Float,
        theme: ReaderTheme,
    ) {
        canvas.drawColor(theme.bgColor)
        if (theme != ReaderTheme.PAPER) return
        val shader = cachedAndroidShader ?: return
        val paint = threadLocalPaint.get() ?: return
        paint.shader = shader
        canvas.drawRect(0f, 0f, width, height, paint)
    }

    internal fun installShaderForTest(shader: BitmapShader?) {
        synchronized(lock) {
            cachedAndroidShader = shader
            initialized = true
        }
    }

    internal fun resetForTest() {
        synchronized(lock) {
            initialized = false
            cachedBitmap = null
            cachedAndroidShader = null
            cachedComposeBrush = null
        }
    }
}

/**
 * Paints solid theme background, adding the cached seamless paper tile underneath text
 * exclusively when [resolvedTheme] is [ReaderTheme.PAPER].
 */
@Composable
internal fun Modifier.readerThemeBackground(resolvedTheme: ReaderTheme): Modifier {
    val baseColor = Color(resolvedTheme.bgColor)
    if (resolvedTheme != ReaderTheme.PAPER) {
        return this.background(baseColor)
    }
    val context = LocalContext.current
    val brush = remember(context) { PaperTexture.tileBrush(context) }
    return this.drawBehind {
        drawRect(color = baseColor)
        if (brush != null) {
            drawRect(brush = brush)
        }
    }
}
