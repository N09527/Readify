package com.inkflow.reader.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.parser.VisualBookSourceFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object DesktopImageCache {
    private const val MAX_ENTRIES = 240
    private val map = object : LinkedHashMap<String, ImageBitmap>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean {
            return size > MAX_ENTRIES
        }
    }

    @Synchronized
    fun get(key: String): ImageBitmap? = map[key]

    @Synchronized
    fun put(key: String, bitmap: ImageBitmap) {
        map[key] = bitmap
    }
}

@Composable
fun LocalFileAsyncImage(
    filePath: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    maxDim: Int = 520,
    contentScale: ContentScale = ContentScale.Crop,
    fallback: @Composable BoxScope.() -> Unit = {}
) {
    var bitmap by remember(filePath) {
        mutableStateOf(filePath?.let { DesktopImageCache.get("file:$maxDim:$it") })
    }

    LaunchedEffect(filePath, maxDim) {
        if (filePath.isNullOrBlank()) {
            bitmap = null
            return@LaunchedEffect
        }
        val key = "file:$maxDim:$filePath"
        DesktopImageCache.get(key)?.let {
            bitmap = it
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            VisualBookSourceFactory.decodeImageFile(java.io.File(filePath), maxDim)
        }
        if (decoded != null) {
            DesktopImageCache.put(key, decoded)
            bitmap = decoded
        }
    }

    val current = bitmap
    if (current != null) {
        Image(
            bitmap = current,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier
        )
    } else {
        Box(modifier = modifier, contentAlignment = Alignment.Center, content = fallback)
    }
}

@Composable
fun ExtensionRemoteImage(
    sourceId: String,
    imageUrl: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    maxDim: Int = 520,
    contentScale: ContentScale = ContentScale.Crop,
    fallback: @Composable BoxScope.() -> Unit = {}
) {
    var bitmap by remember(sourceId, imageUrl) {
        mutableStateOf(imageUrl?.let { DesktopImageCache.get("ext:$sourceId:$maxDim:$it") })
    }

    LaunchedEffect(sourceId, imageUrl, maxDim) {
        if (imageUrl.isNullOrBlank()) {
            bitmap = null
            return@LaunchedEffect
        }
        val key = "ext:$sourceId:$maxDim:$imageUrl"
        DesktopImageCache.get(key)?.let {
            bitmap = it
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            val bytes = ExtensionManager.getInstance().fetchImageBytesForUrl(sourceId, imageUrl)
            if (bytes != null && bytes.isNotEmpty()) {
                VisualBookSourceFactory.decodeImageBytes(bytes, maxDim)
            } else null
        }
        if (decoded != null) {
            DesktopImageCache.put(key, decoded)
            bitmap = decoded
        }
    }

    val current = bitmap
    if (current != null) {
        Image(
            bitmap = current,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier
        )
    } else {
        Box(modifier = modifier, contentAlignment = Alignment.Center, content = fallback)
    }
}
