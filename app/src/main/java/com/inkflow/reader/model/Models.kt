package com.inkflow.reader.model

enum class BookFormat(val label: String) {
    TXT("TXT"),
    EPUB("EPUB"),
    PDF("PDF"),
    CBZ("CBZ"),
    CBR("CBR"),
    ZIP("ZIP"),
    MOBI("MOBI"),
    AZW3("AZW3"),
    ONLINE("線上")
}

enum class BookContentType(val label: String) {
    TEXT("文字"),
    COMIC("漫畫"),
    PDF("PDF")
}

enum class ReadStatusFilter(val label: String) {
    ALL("全部"),
    UNREAD("未讀"),
    READING("閱讀中"),
    FINISHED("已讀")
}

enum class ShelfSortField(val label: String) {
    ADDED_TIME("加入時間"),
    TITLE("書名"),
    AUTHOR("作者")
}

enum class ShelfCoverSize(val label: String, val minWidthDp: Int) {
    COMPACT("緊湊", 95),
    STANDARD("標準", 115),
    MEDIUM("中", 150),
    LARGE("大", 200),
    EXTRA_LARGE("特大", 265);

    fun stepLarger(): ShelfCoverSize {
        val idx = entries.indexOf(this)
        return if (idx in 0 until entries.lastIndex) entries[idx + 1] else this
    }

    fun stepSmaller(): ShelfCoverSize {
        val idx = entries.indexOf(this)
        return if (idx > 0) entries[idx - 1] else this
    }
}

object FolderPaths {
    const val ROOT = ""
    const val ROOT_LABEL = "書架根目錄"

    fun sanitizeSegmentName(raw: String): String {
        val cleaned = raw.trim()
            .replace('/', '／')
            .replace('\\', '＼')
        return if (cleaned == "." || cleaned == "..") "" else cleaned
    }

    fun normalize(rawPath: String): String {
        if (rawPath.isBlank()) return ROOT
        return rawPath
            .replace('\\', '/')
            .split('/')
            .map { sanitizeSegmentName(it) }
            .filter { it.isNotBlank() }
            .joinToString("/")
    }

    fun join(parentPath: String, childRelativePath: String): String {
        val parent = normalize(parentPath)
        val child = normalize(childRelativePath)
        return when {
            parent.isEmpty() -> child
            child.isEmpty() -> parent
            else -> "$parent/$child"
        }
    }

    fun joinSegment(parentPath: String, rawSegmentName: String): String {
        val seg = sanitizeSegmentName(rawSegmentName)
        val parent = normalize(parentPath)
        if (seg.isEmpty()) return parent
        return if (parent.isEmpty()) seg else "$parent/$seg"
    }

    fun parentOf(path: String): String {
        val norm = normalize(path)
        return if (norm.isEmpty() || !norm.contains('/')) ROOT else norm.substringBeforeLast('/')
    }

    fun nameOf(path: String): String {
        val norm = normalize(path)
        return if (norm.isEmpty()) ROOT_LABEL else norm.substringAfterLast('/')
    }

    fun depthOf(path: String): Int {
        val norm = normalize(path)
        return if (norm.isEmpty()) 0 else norm.count { it == '/' } + 1
    }

    fun ancestorsAndSelf(path: String): List<String> {
        val norm = normalize(path)
        if (norm.isEmpty()) return emptyList()
        val parts = norm.split('/')
        return parts.indices.map { idx -> parts.subList(0, idx + 1).joinToString("/") }
    }

    fun isInsideOrEqual(candidatePath: String, folderPath: String): Boolean {
        val candidate = normalize(candidatePath)
        val folder = normalize(folderPath)
        if (folder.isEmpty()) return true
        return candidate == folder || candidate.startsWith("$folder/")
    }

    fun isStrictDescendant(candidatePath: String, folderPath: String): Boolean {
        val candidate = normalize(candidatePath)
        val folder = normalize(folderPath)
        if (folder.isEmpty()) return candidate.isNotEmpty()
        return candidate.startsWith("$folder/")
    }

    fun rewritePrefix(path: String, oldPrefix: String, newPrefix: String): String {
        val norm = normalize(path)
        val oldNorm = normalize(oldPrefix)
        val newNorm = normalize(newPrefix)
        if (oldNorm.isEmpty()) return norm
        return when {
            norm == oldNorm -> newNorm
            norm.startsWith("$oldNorm/") -> {
                val remainder = norm.removePrefix("$oldNorm/")
                if (newNorm.isEmpty()) remainder else "$newNorm/$remainder"
            }
            else -> norm
        }
    }
}

data class BookItem(
    val id: String,
    val title: String,
    val author: String = "未知作者",
    val format: BookFormat,
    val contentType: BookContentType = BookContentType.TEXT,
    val localPath: String,
    val coverPath: String? = null,
    val tags: List<String> = emptyList(),
    val folderPath: String = "",
    val lastChapterIndex: Int = 0,
    val lastCharOffset: Int = 0,
    val lastPageIndex: Int = 0,
    val lastReadTime: Long = System.currentTimeMillis(),
    val addedTime: Long = System.currentTimeMillis(),
    val sourceFileName: String = "",
    val fileSizeBytes: Long = 0L,
    val contentHash: String = "",
    val readingProgress: Float = 0f,
    val isRead: Boolean = false,
    val hasStartedReading: Boolean = false
) {
    val isMarkedOrFinishedRead: Boolean
        get() = isRead || readingProgress >= 0.99f

    val isInProgress: Boolean
        get() = !isMarkedOrFinishedRead && (hasStartedReading || readingProgress > 0f)

    val isUnread: Boolean
        get() = !isMarkedOrFinishedRead && !isInProgress

    val displayProgressPercent: Int
        get() = (readingProgress * 100f).toInt().coerceIn(1, 98)
}

data class BatchImportResult(
    val importedCount: Int,
    val skippedDuplicateCount: Int,
    val unsupportedCount: Int,
    val failedCount: Int,
    val lastImportedTitle: String? = null
)

data class LocalFontItem(
    val displayName: String,
    val pathOrUri: String,
    val sourceLabel: String
)

data class Chapter(
    val index: Int,
    val title: String,
    val content: String
)

data class ParsedBook(
    val title: String,
    val author: String,
    val chapters: List<Chapter>,
    val coverBytes: ByteArray? = null,
    val contentType: BookContentType = BookContentType.TEXT
)

data class BookmarkItem(
    val id: String,
    val bookId: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val charOffset: Int,
    val preview: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class SearchHit(
    val chapterIndex: Int,
    val chapterTitle: String,
    val charOffset: Int,
    val snippet: String
)

enum class WritingMode(val label: String) {
    HORIZONTAL("橫排"),
    VERTICAL("直排")
}

enum class DualPageMode(val label: String) {
    AUTO("自動雙頁"),
    SINGLE("強制單頁"),
    DUAL("強制左右雙頁")
}

enum class PageTurnAnimation(val label: String) {
    SIMULATION("仿真翻頁"),
    SLIDE("左右滑動"),
    NONE("無動畫")
}

enum class ChineseConvertMode(val label: String) {
    ORIGINAL("原文"),
    TO_TRADITIONAL_TW("轉繁體(台灣)"),
    TO_SIMPLIFIED("轉簡體")
}

enum class AppThemeMode(val label: String) {
    SYSTEM("跟隨系統"),
    LIGHT("淺色主題"),
    DARK("深色主題")
}

enum class ReaderTheme(
    val label: String,
    val bgColor: Int,
    val textColor: Int,
    val subTextColor: Int,
    val pageBackColor: Int
) {
    SYSTEM(
        label = "跟隨系統",
        bgColor = 0xFFFAF8F5.toInt(),
        textColor = 0xFF1B1F1E.toInt(),
        subTextColor = 0xFF575E5C.toInt(),
        pageBackColor = 0xFFEDE9E2.toInt()
    ),
    DAY(
        label = "淺色主題",
        bgColor = 0xFFFAF8F5.toInt(),
        textColor = 0xFF1B1F1E.toInt(),
        subTextColor = 0xFF575E5C.toInt(),
        pageBackColor = 0xFFEDE9E2.toInt()
    ),
    NIGHT(
        label = "深色主題",
        bgColor = 0xFF111415.toInt(),
        textColor = 0xFFE3E6E5.toInt(),
        subTextColor = 0xFF9AA3A1.toInt(),
        pageBackColor = 0xFF1D2225.toInt()
    ),
    SEPIA(
        label = "護眼米黃",
        bgColor = 0xFFF5EFE0.toInt(),
        textColor = 0xFF3B2F23.toInt(),
        subTextColor = 0xFF756452.toInt(),
        pageBackColor = 0xFFEAE0CA.toInt()
    ),
    PAPER(
        label = "紙質米白",
        bgColor = 0xFFF1EDE3.toInt(),
        textColor = 0xFF26211B.toInt(),
        subTextColor = 0xFF635A4E.toInt(),
        pageBackColor = 0xFFE5DFD2.toInt()
    ),
    PAPER_SEPIA(
        label = "紙質米黃",
        bgColor = 0xFFF5EFE0.toInt(),
        textColor = 0xFF3B2F23.toInt(),
        subTextColor = 0xFF756452.toInt(),
        pageBackColor = 0xFFEAE0CA.toInt()
    ),
    EINK(
        label = "電子紙高對比",
        bgColor = 0xFFFFFFFF.toInt(),
        textColor = 0xFF000000.toInt(),
        subTextColor = 0xFF222222.toInt(),
        pageBackColor = 0xFFFFFFFF.toInt()
    );

    val isPaper: Boolean
        get() = this == PAPER || this == PAPER_SEPIA
}

object ComicSpreadMath {
    /**
     * Returns (firstPageIndex, secondPageIndex) for [startIdx] (0-based).
     * When [offsetPlusOne] is true ("加一" mode), page 0 (cover) is shown solo (0 to null),
     * and subsequent spreads pair odd-even indices (1 to 2, 3 to 4, ...).
     */
    fun spreadIndices(
        startIdx: Int,
        totalPages: Int,
        isDualPage: Boolean,
        offsetPlusOne: Boolean = false
    ): Pair<Int, Int?>? {
        if (totalPages <= 0 || startIdx !in 0 until totalPages) return null
        if (!isDualPage) return startIdx to null
        if (offsetPlusOne && startIdx == 0) return 0 to null
        val second = if (startIdx + 1 < totalPages) startIdx + 1 else null
        return startIdx to second
    }

    fun nextStartIndex(
        currentIdx: Int,
        totalPages: Int,
        isDualPage: Boolean,
        offsetPlusOne: Boolean = false
    ): Int? {
        if (totalPages <= 0) return null
        if (!isDualPage) return (currentIdx + 1).takeIf { it in 0 until totalPages }
        if (offsetPlusOne && currentIdx == 0) return 1.takeIf { it < totalPages }
        val candidate = currentIdx + 2
        return candidate.takeIf { it in 0 until totalPages }
    }

    fun prevStartIndex(
        currentIdx: Int,
        totalPages: Int,
        isDualPage: Boolean,
        offsetPlusOne: Boolean = false
    ): Int? {
        if (totalPages <= 0 || currentIdx <= 0) return null
        if (!isDualPage) return currentIdx - 1
        if (offsetPlusOne && currentIdx == 1) return 0
        return (currentIdx - 2).coerceAtLeast(if (offsetPlusOne) 1 else 0)
    }

    fun alignIndex(
        rawIdx: Int,
        totalPages: Int,
        isDualPage: Boolean,
        offsetPlusOne: Boolean
    ): Int {
        if (totalPages <= 0) return 0
        val idx = rawIdx.coerceIn(0, totalPages - 1)
        if (!isDualPage || totalPages <= 1) return idx
        return if (!offsetPlusOne) {
            (idx / 2) * 2
        } else {
            if (idx == 0) 0 else if (idx % 2 == 1) idx else (idx - 1).coerceAtLeast(1)
        }
    }

    fun toggleOffsetPageIndex(
        currentIdx: Int,
        totalPages: Int,
        newOffsetPlusOne: Boolean
    ): Int {
        if (totalPages <= 1) return 0
        val clamped = currentIdx.coerceIn(0, totalPages - 1)
        return if (newOffsetPlusOne) {
            if (clamped == 0) 1
            else if (clamped % 2 == 0) (clamped + 1).coerceAtMost(totalPages - 1)
            else clamped
        } else {
            if (clamped == 0) 0
            else if (clamped % 2 == 1) (clamped - 1).coerceAtLeast(0)
            else clamped
        }
    }

    fun shiftSinglePage(currentIdx: Int, totalPages: Int, delta: Int): Int {
        if (totalPages <= 0) return 0
        return (currentIdx + delta).coerceIn(0, totalPages - 1)
    }
}

enum class TapAction(val label: String) {
    PREV_PAGE("上一頁"),
    NEXT_PAGE("下一頁"),
    TOGGLE_MENU("選單")
}

data class ReaderSettings(
    val writingMode: WritingMode = WritingMode.VERTICAL,
    val verticalNaturalSwipe: Boolean = true,
    val dualPageMode: DualPageMode = DualPageMode.AUTO,
    val showSpineShadow: Boolean = true,
    val pageTurnAnimation: PageTurnAnimation = PageTurnAnimation.SIMULATION,
    val eInkMode: Boolean = false,
    val appThemeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val theme: ReaderTheme = ReaderTheme.SYSTEM,
    val fontSizeSp: Float = 20f,
    val fontBold: Boolean = false,
    val letterSpacingEm: Float = 0.04f,
    val lineSpacingMultiplier: Float = 1.65f,
    val paragraphSpacingEm: Float = 0.45f,
    val paragraphIndentChars: Int = 2,
    val marginHorizontalDp: Float = 20f,
    val marginVerticalDp: Float = 24f,
    val customFontPath: String? = null,
    val customFontName: String? = null,
    val customFontFolderUri: String? = null,
    val chineseConvertMode: ChineseConvertMode = ChineseConvertMode.ORIGINAL,
    val volumeKeyPageTurn: Boolean = true,
    val comicRtl: Boolean = true,
    val pdfAutoCrop: Boolean = false,
    val pdfReflowMode: Boolean = false,
    val pdfNightInvert: Boolean = false,
    val shelfSortField: ShelfSortField = ShelfSortField.ADDED_TIME,
    val shelfSortAscending: Boolean = false,
    val shelfCoverSize: ShelfCoverSize = ShelfCoverSize.STANDARD,
    val tapZones: List<TapAction> = defaultVerticalTapZones()
) {
    fun isEffectiveDarkTheme(systemDark: Boolean = false): Boolean {
        if (eInkMode) return false
        return when (appThemeMode) {
            AppThemeMode.SYSTEM -> systemDark
            AppThemeMode.LIGHT -> false
            AppThemeMode.DARK -> true
        }
    }

    fun resolveReaderTheme(systemDark: Boolean = false): ReaderTheme {
        if (eInkMode) return ReaderTheme.EINK
        return when (theme) {
            ReaderTheme.SYSTEM -> if (isEffectiveDarkTheme(systemDark)) ReaderTheme.NIGHT else ReaderTheme.DAY
            else -> theme
        }
    }

    val effectiveTheme: ReaderTheme
        get() = resolveReaderTheme(systemDark = false)

    val effectiveAnimation: PageTurnAnimation
        get() = if (eInkMode) PageTurnAnimation.NONE else pageTurnAnimation

    val effectiveSpineShadow: Boolean
        get() = showSpineShadow && !eInkMode

    companion object {
        fun defaultHorizontalTapZones(): List<TapAction> = listOf(
            TapAction.PREV_PAGE, TapAction.TOGGLE_MENU, TapAction.NEXT_PAGE,
            TapAction.PREV_PAGE, TapAction.TOGGLE_MENU, TapAction.NEXT_PAGE,
            TapAction.PREV_PAGE, TapAction.NEXT_PAGE,   TapAction.NEXT_PAGE
        )

        fun defaultVerticalTapZones(): List<TapAction> = listOf(
            TapAction.NEXT_PAGE, TapAction.TOGGLE_MENU, TapAction.PREV_PAGE,
            TapAction.NEXT_PAGE, TapAction.TOGGLE_MENU, TapAction.PREV_PAGE,
            TapAction.NEXT_PAGE, TapAction.NEXT_PAGE,   TapAction.PREV_PAGE
        )
    }
}
