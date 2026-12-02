package com.inkflow.reader.parser

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.inkflow.reader.data.DesktopPaths
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.sf.sevenzipjbinding.ISequentialOutStream
import net.sf.sevenzipjbinding.SevenZip
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.jetbrains.skia.Canvas as SkiaCanvas
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.Surface as SkiaSurface
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.zip.ZipFile

interface VisualBookSource {
    val pageCount: Int
    val defaultRtl: Boolean
    val isPdf: Boolean
    suspend fun renderPage(pageIndex: Int, targetMaxDim: Int, autoCrop: Boolean, nightInvert: Boolean = false): ImageBitmap?
    fun close()
}

object VisualBookSourceFactory {

    @Volatile
    private var sevenZipInitAttempted = false

    private fun ensureSevenZipInitialized() {
        if (sevenZipInitAttempted) return
        synchronized(this) {
            if (sevenZipInitAttempted) return
            sevenZipInitAttempted = true
            runCatching {
                if (!SevenZip.isInitializedSuccessfully()) {
                    SevenZip.initSevenZipFromPlatformJAR()
                }
            }
        }
    }

    suspend fun open(book: BookItem): VisualBookSource = withContext(Dispatchers.IO) {
        val file = File(book.localPath)
        when (book.format) {
            BookFormat.PDF -> PdfVisualSource(file)
            BookFormat.EPUB -> {
                val info = BookParser.inspectEpubComic(file, book.title)
                EpubComicSource(file, info.imagePaths, info.isRtl)
            }
            BookFormat.CBZ, BookFormat.ZIP -> ZipComicSource(file)
            BookFormat.CBR -> {
                runCatching {
                    ensureSevenZipInitialized()
                    val cacheDir = File(DesktopPaths.cacheDir, "cbr_cache/${book.id}")
                    RarComicSource(file, cacheDir)
                }.getOrElse {
                    ZipComicSource(file)
                }
            }
            BookFormat.MOBI, BookFormat.AZW3 -> {
                val idx = MobiAzw3Parser.getImageIndex(file)
                MobiComicSource(file, idx.imageRecordIndices)
            }
            BookFormat.TXT, BookFormat.ONLINE -> EmptyVisualSource
        }
    }

    fun extractZipComicCover(file: File): ByteArray? {
        return runCatching {
            ZipFile(file).use { zip ->
                val first = zip.entries().asSequence()
                    .filter { !it.isDirectory && NaturalSort.isSupportedImageName(it.name) }
                    .map { it.name }
                    .sortedWith(NaturalSort.COMPARATOR)
                    .firstOrNull() ?: return@use null
                val entry = zip.getEntry(first) ?: return@use null
                zip.getInputStream(entry).use { it.readBytes() }
            }
        }.getOrNull()
    }

    fun extractRarComicCover(file: File): ByteArray? {
        return runCatching {
            ensureSevenZipInitialized()
            RandomAccessFile(file, "r").use { raf ->
                SevenZip.openInArchive(null, RandomAccessFileInStream(raf)).use { inArchive ->
                    val simple = inArchive.simpleInterface
                    val items = simple.archiveItems
                        .filter { !it.isFolder && NaturalSort.isSupportedImageName(it.path.orEmpty()) }
                        .sortedWith(compareBy(NaturalSort.COMPARATOR) { it.path.orEmpty() })
                    val first = items.firstOrNull() ?: return@use null
                    val out = ByteArrayOutputStream()
                    first.extractSlow(object : ISequentialOutStream {
                        override fun write(data: ByteArray): Int {
                            out.write(data)
                            return data.size
                        }
                    })
                    out.toByteArray()
                }
            }
        }.getOrElse {
            extractZipComicCover(file)
        }
    }

    fun decodeImageBytes(bytes: ByteArray, targetMaxDim: Int = 2400): ImageBitmap? {
        if (bytes.isEmpty()) return null
        return runCatching {
            val skiaImg = SkiaImage.makeFromEncoded(bytes)
            val w = skiaImg.width
            val h = skiaImg.height
            if (w <= 0 || h <= 0) {
                skiaImg.close()
                return@runCatching null
            }
            val maxSide = maxOf(w, h)
            val limit = targetMaxDim.coerceAtLeast(400)
            if (maxSide <= limit) {
                return@runCatching skiaImg.toComposeImageBitmap()
            }
            val scale = limit.toFloat() / maxSide.toFloat()
            val outW = (w * scale).toInt().coerceAtLeast(1)
            val outH = (h * scale).toInt().coerceAtLeast(1)
            val surface = SkiaSurface.makeRaster(ImageInfo.makeN32Premul(outW, outH))
            val canvas: SkiaCanvas = surface.canvas
            val paint = SkiaPaint().apply { isAntiAlias = true }
            canvas.drawImageRect(
                skiaImg,
                SkiaRect.makeWH(w.toFloat(), h.toFloat()),
                SkiaRect.makeWH(outW.toFloat(), outH.toFloat()),
                FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR),
                paint,
                true
            )
            val snapshot = surface.makeImageSnapshot()
            paint.close()
            surface.close()
            skiaImg.close()
            snapshot.toComposeImageBitmap()
        }.getOrNull()
    }

    fun decodeImageFile(file: File, targetMaxDim: Int = 2400): ImageBitmap? {
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching { decodeImageBytes(file.readBytes(), targetMaxDim) }.getOrNull()
    }
}

private object EmptyVisualSource : VisualBookSource {
    override val pageCount: Int = 0
    override val defaultRtl: Boolean = true
    override val isPdf: Boolean = false
    override suspend fun renderPage(pageIndex: Int, targetMaxDim: Int, autoCrop: Boolean, nightInvert: Boolean): ImageBitmap? = null
    override fun close() {}
}

private class ZipComicSource(file: File) : VisualBookSource {
    private val zip = ZipFile(file)
    private val mutex = Mutex()
    private val imageNames: List<String> = zip.entries().asSequence()
        .filter { !it.isDirectory && NaturalSort.isSupportedImageName(it.name) }
        .map { it.name }
        .sortedWith(NaturalSort.COMPARATOR)
        .toList()

    override val pageCount: Int get() = imageNames.size
    override val defaultRtl: Boolean = true
    override val isPdf: Boolean = false

    override suspend fun renderPage(pageIndex: Int, targetMaxDim: Int, autoCrop: Boolean, nightInvert: Boolean): ImageBitmap? {
        if (pageIndex !in imageNames.indices) return null
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                val entry = zip.getEntry(imageNames[pageIndex]) ?: return@withLock null
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                VisualBookSourceFactory.decodeImageBytes(bytes, targetMaxDim)
            }
        }
    }

    override fun close() {
        runCatching { zip.close() }
    }
}

private class EpubComicSource(
    file: File,
    private val imagePaths: List<String>,
    override val defaultRtl: Boolean
) : VisualBookSource {
    private val zip = ZipFile(file)
    private val mutex = Mutex()

    override val pageCount: Int get() = imagePaths.size
    override val isPdf: Boolean = false

    override suspend fun renderPage(pageIndex: Int, targetMaxDim: Int, autoCrop: Boolean, nightInvert: Boolean): ImageBitmap? {
        if (pageIndex !in imagePaths.indices) return null
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                val entry = zip.getEntry(imagePaths[pageIndex]) ?: return@withLock null
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                VisualBookSourceFactory.decodeImageBytes(bytes, targetMaxDim)
            }
        }
    }

    override fun close() {
        runCatching { zip.close() }
    }
}

private class RarComicSource(file: File, cacheDir: File) : VisualBookSource {
    private val extractedFiles: List<File>

    init {
        cacheDir.mkdirs()
        val marker = File(cacheDir, ".extracted_ok")
        if (!marker.exists()) {
            cacheDir.listFiles()?.forEach { it.delete() }
            RandomAccessFile(file, "r").use { raf ->
                SevenZip.openInArchive(null, RandomAccessFileInStream(raf)).use { inArchive ->
                    val simple = inArchive.simpleInterface
                    val items = simple.archiveItems
                        .filter { !it.isFolder && NaturalSort.isSupportedImageName(it.path.orEmpty()) }
                        .sortedWith(compareBy(NaturalSort.COMPARATOR) { it.path.orEmpty() })

                    items.forEachIndexed { idx, item ->
                        val ext = item.path.orEmpty().substringAfterLast('.', "jpg").lowercase()
                        val outFile = File(cacheDir, "page_%05d.%s".format(idx, ext))
                        FileOutputStream(outFile).use { fos ->
                            item.extractSlow(object : ISequentialOutStream {
                                override fun write(data: ByteArray): Int {
                                    fos.write(data)
                                    return data.size
                                }
                            })
                        }
                    }
                }
            }
            marker.writeText("ok")
        }

        extractedFiles = cacheDir.listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") && NaturalSort.isSupportedImageName(it.name) }
            ?.sortedWith(compareBy(NaturalSort.COMPARATOR) { it.name })
            ?: emptyList()
    }

    override val pageCount: Int get() = extractedFiles.size
    override val defaultRtl: Boolean = true
    override val isPdf: Boolean = false

    override suspend fun renderPage(pageIndex: Int, targetMaxDim: Int, autoCrop: Boolean, nightInvert: Boolean): ImageBitmap? {
        if (pageIndex !in extractedFiles.indices) return null
        return withContext(Dispatchers.IO) {
            VisualBookSourceFactory.decodeImageFile(extractedFiles[pageIndex], targetMaxDim)
        }
    }

    override fun close() {}
}

private class MobiComicSource(
    private val file: File,
    private val imageRecordIndices: List<Int>
) : VisualBookSource {

    override val pageCount: Int get() = imageRecordIndices.size
    override val defaultRtl: Boolean = true
    override val isPdf: Boolean = false

    override suspend fun renderPage(pageIndex: Int, targetMaxDim: Int, autoCrop: Boolean, nightInvert: Boolean): ImageBitmap? {
        if (pageIndex !in imageRecordIndices.indices) return null
        return withContext(Dispatchers.IO) {
            val bytes = MobiAzw3Parser.readImageRecordBytes(file, imageRecordIndices[pageIndex])
                ?: return@withContext null
            VisualBookSourceFactory.decodeImageBytes(bytes, targetMaxDim)
        }
    }

    override fun close() {}
}

private class PdfVisualSource(file: File) : VisualBookSource {
    private val doc = PDDocument.load(file)
    private val renderer = PDFRenderer(doc)
    private val mutex = Mutex()

    override val pageCount: Int get() = doc.numberOfPages
    override val defaultRtl: Boolean = false
    override val isPdf: Boolean = true

    override suspend fun renderPage(pageIndex: Int, targetMaxDim: Int, autoCrop: Boolean, nightInvert: Boolean): ImageBitmap? {
        if (pageIndex !in 0 until pageCount) return null
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    val page = doc.getPage(pageIndex)
                    val box = page.cropBox ?: page.mediaBox
                    val pw = (box?.width ?: 600f).coerceAtLeast(36f)
                    val ph = (box?.height ?: 800f).coerceAtLeast(36f)
                    val dpi = (targetMaxDim.coerceIn(800, 2600).toFloat() * 72f / maxOf(pw, ph)).coerceIn(96f, 280f)
                    var buffered = renderer.renderImageWithDPI(pageIndex, dpi, ImageType.RGB)
                    if (autoCrop) {
                        buffered = cropWhitespace(buffered)
                    }
                    if (nightInvert) {
                        invertBufferedImageInPlace(buffered)
                    }
                    buffered.toComposeImageBitmap()
                }.getOrNull()
            }
        }
    }

    private fun cropWhitespace(src: BufferedImage): BufferedImage {
        val w = src.width
        val h = src.height
        if (w < 40 || h < 40) return src
        val pixels = src.getRGB(0, 0, w, h, null, 0, w)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        val borderX = (w * 0.01f).toInt()
        val borderY = (h * 0.01f).toInt()

        for (y in borderY until (h - borderY) step 2) {
            val rowOff = y * w
            for (x in borderX until (w - borderX) step 2) {
                val p = pixels[rowOff + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (r < 242 || g < 242 || b < 242) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX <= minX || maxY <= minY) return src
        val padX = (w * 0.025f).toInt()
        val padY = (h * 0.025f).toInt()
        val x0 = (minX - padX).coerceAtLeast(0)
        val y0 = (minY - padY).coerceAtLeast(0)
        val x1 = (maxX + padX).coerceAtMost(w)
        val y1 = (maxY + padY).coerceAtMost(h)
        val cw = x1 - x0
        val ch = y1 - y0
        if (cw < w * 0.15f || ch < h * 0.15f) return src
        val sub = BufferedImage(cw, ch, BufferedImage.TYPE_INT_RGB)
        val g2 = sub.createGraphics()
        g2.drawImage(src, 0, 0, cw, ch, x0, y0, x1, y1, null)
        g2.dispose()
        return sub
    }

    private fun invertBufferedImageInPlace(img: BufferedImage) {
        val w = img.width
        val h = img.height
        val pixels = img.getRGB(0, 0, w, h, null, 0, w)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = 255 - ((p shr 16) and 0xFF)
            val g = 255 - ((p shr 8) and 0xFF)
            val b = 255 - (p and 0xFF)
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        img.setRGB(0, 0, w, h, pixels, 0, w)
    }

    override fun close() {
        runCatching { doc.close() }
    }
}
