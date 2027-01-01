package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.inkflow.reader.model.ReaderTheme
import org.jetbrains.skia.Image as SkiaImage

/**
 * Process-cached seamless paper texture brushes for [ReaderTheme.PAPER] and [ReaderTheme.PAPER_SEPIA].
 * Decodes each 512px tile once and renders through a repeating Skia shader
 * so page turns and scrolling allocate zero per-frame bitmaps.
 */
internal object PaperTexture {
    internal const val RESOURCE_NAME = "paper_texture.jpg"
    internal const val SEPIA_RESOURCE_NAME = "paper_texture_sepia.jpg"

    internal fun resourceNameFor(theme: ReaderTheme): String? = when (theme) {
        ReaderTheme.PAPER -> RESOURCE_NAME
        ReaderTheme.PAPER_SEPIA -> SEPIA_RESOURCE_NAME
        else -> null
    }

    internal fun loadBytes(resourceName: String = RESOURCE_NAME): ByteArray? = runCatching {
        val stream = Thread.currentThread().contextClassLoader.getResourceAsStream(resourceName)
            ?: PaperTexture::class.java.getResourceAsStream("/$resourceName")
        stream?.use { it.readBytes() }?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun buildBrush(resourceName: String): Brush? = runCatching {
        val bytes = loadBytes(resourceName) ?: return@runCatching null
        val bitmap = SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
        ShaderBrush(ImageShader(bitmap, TileMode.Repeated, TileMode.Repeated))
    }.getOrNull()

    val tileBrush: Brush? by lazy { buildBrush(RESOURCE_NAME) }
    val sepiaTileBrush: Brush? by lazy { buildBrush(SEPIA_RESOURCE_NAME) }

    fun tileBrushFor(theme: ReaderTheme): Brush? = when (theme) {
        ReaderTheme.PAPER -> tileBrush
        ReaderTheme.PAPER_SEPIA -> tileBrush // TEMP MUTATION: swapped sepia to offwhite
        else -> null
    }
}

/**
 * Paints solid theme background, adding the cached seamless paper tile underneath text
 * exclusively when [resolvedTheme] is a paper variant ([ReaderTheme.PAPER] or [ReaderTheme.PAPER_SEPIA]).
 */
internal fun Modifier.readerThemeBackground(resolvedTheme: ReaderTheme): Modifier {
    val baseColor = Color(resolvedTheme.bgColor)
    if (!resolvedTheme.isPaper) {
        return this.background(baseColor)
    }
    return this.drawBehind {
        drawRect(color = baseColor)
        if (resolvedTheme != ReaderTheme.PAPER) { // TEMP MUTATION: disabled PAPER draw
            PaperTexture.tileBrushFor(resolvedTheme)?.let { brush ->
                drawRect(brush = brush)
            }
        }
    }
}
