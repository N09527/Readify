package com.inkflow.reader.parser

import com.inkflow.reader.model.BookContentType
import com.inkflow.reader.model.Chapter
import com.inkflow.reader.model.ParsedBook
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO

object PdfTextReflowParser {

    fun parseMetadataAndCover(file: File, fallbackTitle: String): ParsedBook {
        var resolvedTitle = fallbackTitle
        var resolvedAuthor = "PDF 文件"
        val coverBytes = runCatching {
            PDDocument.load(file).use { doc ->
                doc.documentInformation?.title?.takeIf { it.isNotBlank() }?.let { resolvedTitle = it }
                doc.documentInformation?.author?.takeIf { it.isNotBlank() }?.let { resolvedAuthor = it }
                if (doc.numberOfPages <= 0) return@use null
                val page0 = doc.getPage(0)
                val pw = page0.mediaBox?.width?.coerceAtLeast(72f) ?: 600f
                val dpi = (380f * 72f / pw).coerceIn(72f, 200f)
                val renderer = PDFRenderer(doc)
                val img = renderer.renderImageWithDPI(0, dpi, ImageType.RGB)
                val out = ByteArrayOutputStream()
                ImageIO.write(img, "jpg", out)
                out.toByteArray()
            }
        }.getOrNull()

        return ParsedBook(
            title = resolvedTitle,
            author = resolvedAuthor,
            chapters = emptyList(),
            coverBytes = coverBytes,
            contentType = BookContentType.PDF
        )
    }

    fun extractReflowChapters(file: File, fallbackTitle: String): ParsedBook {
        return runCatching {
            PDDocument.load(file).use { doc ->
                val totalPages = doc.numberOfPages
                if (totalPages <= 0) {
                    return ParsedBook(fallbackTitle, "PDF 文件", listOf(Chapter(0, fallbackTitle, "（此 PDF 沒有頁面）")), contentType = BookContentType.PDF)
                }

                val stripper = PDFTextStripper().apply {
                    sortByPosition = true
                    lineSeparator = "\n"
                }

                val chapters = mutableListOf<Chapter>()
                val pagesPerChunk = 10
                var startP = 1
                while (startP <= totalPages) {
                    val endP = (startP + pagesPerChunk - 1).coerceAtMost(totalPages)
                    stripper.startPage = startP
                    stripper.endPage = endP
                    val raw = runCatching { stripper.getText(doc) }.getOrDefault("")
                    val cleaned = cleanReflowText(raw)
                    if (cleaned.isNotBlank()) {
                        val title = if (startP == endP) "第 $startP 頁" else "第 $startP – $endP 頁"
                        chapters.add(
                            Chapter(
                                index = chapters.size,
                                title = title,
                                content = cleaned
                            )
                        )
                    }
                    startP = endP + 1
                }

                if (chapters.isEmpty()) {
                    chapters.add(
                        Chapter(
                            0,
                            fallbackTitle,
                            "此 PDF 偵測不到內嵌文字（可能為純圖片掃描版 PDF）。請切回「原版面」並搭配「自動裁邊」模式閱讀。"
                        )
                    )
                }

                ParsedBook(
                    title = doc.documentInformation?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle,
                    author = doc.documentInformation?.author?.takeIf { it.isNotBlank() } ?: "PDF 文件",
                    chapters = chapters,
                    contentType = BookContentType.PDF
                )
            }
        }.getOrElse { err ->
            ParsedBook(
                title = fallbackTitle,
                author = "PDF 文件",
                chapters = listOf(Chapter(0, fallbackTitle, "PDF 文字重排擷取失敗：${err.message}\n請切回原版面閱讀。")),
                contentType = BookContentType.PDF
            )
        }
    }

    private fun cleanReflowText(raw: String): String {
        val lines = raw.replace("\r\n", "\n").replace("\r", "\n")
            .split("\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (lines.isEmpty()) return ""
        val paragraphs = mutableListOf<String>()
        val sb = StringBuilder()
        val sentenceEnders = setOf('。', '！', '？', '」', '』', '”', '）', '.', '!', '?', ':', '：')

        for (line in lines) {
            if (sb.isEmpty()) {
                sb.append(line)
                continue
            }
            val prevLast = sb[sb.length - 1]
            val startsNewIndent = line.startsWith("　") || (line.startsWith("第") && line.length < 28)
            if (prevLast in sentenceEnders || startsNewIndent) {
                paragraphs.add(sb.toString())
                sb.clear()
                sb.append(line)
            } else {
                val needSpace = prevLast.code < 128 && line[0].code < 128
                if (needSpace) sb.append(' ')
                sb.append(line)
            }
        }
        if (sb.isNotEmpty()) paragraphs.add(sb.toString())
        return paragraphs.joinToString("\n")
    }
}
