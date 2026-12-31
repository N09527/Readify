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
 * Process-cached seamless paper texture brush for [ReaderTheme.PAPER].
 * Decodes `paper_texture.jpg` once and renders through a repeating Skia shader
 * so page turns and scrolling allocate zero per-frame bitmaps.
 */
internal object PaperTexture {
    internal const val RESOURCE_NAME = "paper_texture.jpg"

    internal fun loadBytes(): ByteArray? = runCatching {
        val stream = Thread.currentThread().contextClassLoader.getResourceAsStream(RESOURCE_NAME)
            ?: PaperTexture::class.java.getResourceAsStream("/$RESOURCE_NAME")
        stream?.use { it.readBytes() }?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    val tileBrush: Brush? by lazy {
        runCatching {
            val bytes = loadBytes() ?: return@lazy null
            val bitmap = SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
            ShaderBrush(ImageShader(bitmap, TileMode.Repeated, TileMode.Repeated))
        }.getOrNull()
    }
}

/**
 * Paints solid theme background, adding the cached seamless paper tile underneath text
 * exclusively when [resolvedTheme] is [ReaderTheme.PAPER].
 */
internal fun Modifier.readerThemeBackground(resolvedTheme: ReaderTheme): Modifier {
    val baseColor = Color(resolvedTheme.bgColor)
    if (resolvedTheme != ReaderTheme.PAPER) {
        return this.background(baseColor)
    }
    return this.drawBehind {
        drawRect(color = baseColor)
        PaperTexture.tileBrush?.let { brush ->
            drawRect(brush = brush)
        }
    }
}
