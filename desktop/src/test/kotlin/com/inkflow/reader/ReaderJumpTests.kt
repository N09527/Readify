@file:OptIn(InternalComposeUiApi::class)

package com.inkflow.reader

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.scene.ComposeScene
import androidx.compose.ui.scene.ComposeSceneContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.ReadingProgressSaver
import com.inkflow.reader.desktop.ui.ReaderScreen
import com.inkflow.reader.engine.PageContent
import com.inkflow.reader.engine.ReaderLayoutMetrics
import com.inkflow.reader.engine.TextPaginator
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.BookmarkItem
import com.inkflow.reader.model.Chapter
import com.inkflow.reader.model.ChineseConvertMode
import com.inkflow.reader.model.DualPageMode
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.WritingMode
import com.inkflow.reader.parser.BookParser
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext

/** Drives the real [ReaderScreen] and checks what a jump leaves on disk, with no page turn afterwards. */
class ReaderJumpTests {

    private val settings = ReaderSettings(
        writingMode = WritingMode.HORIZONTAL,
        dualPageMode = DualPageMode.SINGLE,
        chineseConvertMode = ChineseConvertMode.ORIGINAL,
        paragraphIndentChars = 2,
    )

    @Test
    fun searchJumpToAnotherChapterSavesThePageShowingTheHit(@TempDir dir: File) = reader(dir) {
        val page = pagesOf(1)[3]
        searchFor(page.firstBodyChar())
        awaitSaved(1, page.startOffset)
    }

    @Test
    fun searchJumpInsideTheChapterSavesThePageShowingTheHit(@TempDir dir: File) = reader(dir) {
        val page = pagesOf(0)[2]
        searchFor(page.firstBodyChar())
        awaitSaved(0, page.startOffset)
    }

    @Test
    fun bookmarkJumpToAnotherChapterIsSaved(@TempDir dir: File) = reader(dir) {
        openMenu()
        click("書籤 (")
        click("mark2")
        awaitSaved(2, pagesOf(2)[1].startOffset)
    }

    @Test
    fun bookmarkJumpInsideTheChapterIsSaved(@TempDir dir: File) = reader(dir) {
        openMenu()
        click("書籤 (")
        click("mark0")
        awaitSaved(0, pagesOf(0)[1].startOffset)
    }

    @Test
    fun chapterButtonsAreSaved(@TempDir dir: File) = reader(dir) {
        openMenu()
        click("下一章")
        awaitSaved(1, 0)
        click("上一章")
        awaitSaved(0, 0)
    }

    @Test
    fun turningBackIntoThePreviousChapterIsSaved(@TempDir dir: File) = reader(dir, startChapter = 1) {
        press(Key.PageUp)
        awaitSaved(0, pagesOf(0).last().startOffset)
    }

    // ---------------------------------------------------------------- harness

    /**
     * Runs on the AWT event thread, like the app. Compose sends its state change notifications from there, and a
     * scene driven by another thread at the same time occasionally misses one and stops updating.
     */
    private fun reader(dir: File, startChapter: Int = 0, block: Harness.() -> Unit) {
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            failure = runCatching { Harness(dir, startChapter).use { it.block() } }.exceptionOrNull()
        }
        failure?.let { throw it }
    }

    /** Every body character occurs once in the book, so searching for one gives exactly one hit. */
    private fun PageContent.firstBodyChar(): String =
        lines.first { !it.isTitleLine }.text.first { it != '　' }.toString()

    private inner class Harness(dir: File, startChapter: Int) : AutoCloseable {
        private val size = IntSize(1000, 800)
        private val repo = AppRepository(dir, File(dir, "cache"))
        private val chapters: List<Chapter>
        private val tasks = LinkedBlockingQueue<Runnable>()
        private val owners = mutableListOf<SemanticsOwner>()
        private val canvas = Canvas(ImageBitmap(size.width, size.height))
        private val scene: ComposeScene

        init {
            var next = 0x5400
            val text = (1..3).joinToString("\n") { chapter ->
                "第${chapter}章 測試\n" + (0 until 40).joinToString("\n") { paragraph ->
                    buildString { repeat(12 + (paragraph * 7) % 41) { append((next++).toChar()) } }
                }
            }
            val file = File(dir, "book.txt").apply { writeText(text) }
            chapters = BookParser.parseFullBook(file, BookFormat.TXT, "書").chapters
            assertEquals(3, chapters.size)
            val book = BookItem(
                id = "b", title = "書", format = BookFormat.TXT, localPath = file.path, lastChapterIndex = startChapter
            )
            repo.saveBooks(listOf(book))
            (0..2).forEach { chapter ->
                val page = pagesOf(chapter)[1]
                repo.addBookmark(
                    BookmarkItem("m$chapter", "b", chapter, "mark$chapter", page.startOffset, "preview$chapter")
                )
            }

            val platform = object : PlatformContext by PlatformContext.Empty {
                override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                    override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                    override fun onSemanticsChange(semanticsOwner: SemanticsOwner) = Unit
                    override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) = Unit
                }
            }
            val dispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) { tasks += block }
            }
            scene = CanvasLayersComposeScene(
                density = Density(1f),
                size = size,
                coroutineContext = dispatcher,
                composeSceneContext = object : ComposeSceneContext { override val platformContext = platform },
            )
            scene.setContent {
                ReaderScreen(book = book, repository = repo, settings = settings, onUpdateSettings = {}, onBack = {})
            }
            awaitReady(startChapter)
        }

        /** The menu opens only once the book is parsed, and its page counter is right only once it is paginated. */
        private fun awaitReady(chapter: Int) {
            openMenu()
            val counter = "1 / ${pagesOf(chapter).size}"
            await("page counter '$counter'") { nodes().any { counter in it.labels() } }
            press(Key.Escape)
            await("menu to close") { find("目錄") == null }
        }

        fun pagesOf(chapter: Int): List<PageContent> {
            val metrics = ReaderLayoutMetrics.compute(size.width, size.height, 1f, settings)
            return TextPaginator.paginate(
                chapterTitle = chapters[chapter].title,
                chapterContent = chapters[chapter].content,
                writingMode = settings.writingMode,
                contentWidthPx = metrics.contentWidthPx,
                contentHeightPx = metrics.contentHeightPx,
                fontSizePx = settings.fontSizeSp,
                fontBold = settings.fontBold,
                customFontPath = settings.customFontPath,
                lineSpacingMultiplier = settings.lineSpacingMultiplier,
                letterSpacingEm = settings.letterSpacingEm,
                paragraphSpacingEm = settings.paragraphSpacingEm,
                paragraphIndentChars = settings.paragraphIndentChars,
            ).also { assertTrue(it.size >= 3, "test chapter needs several pages, got ${it.size}") }
        }

        fun press(key: Key, ctrl: Boolean = false) {
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp, isCtrlPressed = ctrl))
        }

        fun openMenu() {
            val center = Offset(size.width / 2f, size.height / 2f)
            var nextTap = 0L
            await("menu") {
                // Taps before the book is parsed reach nothing, so repeat them until one opens the menu.
                if (find("目錄") == null && System.nanoTime() >= nextTap) {
                    scene.sendPointerEvent(PointerEventType.Press, center)
                    scene.sendPointerEvent(PointerEventType.Release, center)
                    nextTap = System.nanoTime() + TAP_RETRY_NS
                }
                find("目錄") != null
            }
        }

        fun click(label: String) {
            await("'$label'") { find(label) != null }
            find(label)!!.config[SemanticsActions.OnClick].action!!.invoke()
        }

        fun searchFor(text: String) {
            press(Key.F, ctrl = true)
            await("search field") { nodes().any { SemanticsActions.SetText in it.config } }
            nodes().first { SemanticsActions.SetText in it.config }
                .config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text))
            await("search button") { find("搜尋")?.let { SemanticsProperties.Disabled !in it.config } == true }
            click("搜尋")
            // The hit is the only clickable row naming its chapter inside the dialog.
            await("search hit") { hitRow(text) != null }
            hitRow(text)!!.config[SemanticsActions.OnClick].action!!.invoke()
        }

        fun awaitSaved(chapter: Int, charOffset: Int) {
            val deadline = System.nanoTime() + TIMEOUT_NS
            var saved: Pair<Int, Int>
            do {
                pump()
                ReadingProgressSaver.flush()
                saved = repo.loadBooks().single().let { it.lastChapterIndex to it.lastCharOffset }
            } while (saved != chapter to charOffset && System.nanoTime() < deadline)
            assertEquals(chapter to charOffset, saved, "saved (chapter, offset) after the jump")
        }

        private fun hitRow(text: String) = nodes().firstOrNull {
            SemanticsActions.OnClick in it.config && SemanticsActions.SetText !in it.config &&
                it.labels().any { label -> text in label && label.length > text.length }
        }

        private fun find(label: String) =
            nodes().firstOrNull { SemanticsActions.OnClick in it.config && it.labels().any { l -> l.startsWith(label) } }

        private fun SemanticsNode.labels(): List<String> =
            config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

        private fun nodes(): List<SemanticsNode> =
            owners.toList().asReversed().flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }

        private fun await(what: String, condition: () -> Boolean) {
            val deadline = System.nanoTime() + TIMEOUT_NS
            while (!condition()) {
                assertTrue(System.nanoTime() < deadline, "timed out waiting for $what")
                pump()
            }
        }

        private fun pump() {
            tasks.poll(5, TimeUnit.MILLISECONDS)?.run()
            while (true) (tasks.poll() ?: break).run()
            scene.render(canvas, System.nanoTime())
        }

        override fun close() = scene.close()
    }

    private companion object {
        const val TIMEOUT_NS = 30_000_000_000L
        const val TAP_RETRY_NS = 2_000_000_000L
    }
}
