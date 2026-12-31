@file:OptIn(InternalComposeUiApi::class, ExperimentalLayoutApi::class)

package com.inkflow.reader

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.scene.ComposeScene
import androidx.compose.ui.scene.ComposeSceneContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.ReadingProgressSaver
import com.inkflow.reader.desktop.ui.CaptionGlyph
import com.inkflow.reader.desktop.ui.ComicFeedInput
import com.inkflow.reader.desktop.ui.DesktopModalGuard
import com.inkflow.reader.desktop.ui.DesktopTitleBarHeight
import com.inkflow.reader.desktop.ui.LocalDesktopModalGuard
import com.inkflow.reader.desktop.ui.ReaderScreen
import com.inkflow.reader.desktop.ui.ResponsiveModalDialog
import com.inkflow.reader.desktop.ui.UnifiedComicReaderScreen
import com.inkflow.reader.desktop.ui.WindowBoundsRect
import com.inkflow.reader.desktop.ui.WindowCaptionButton
import com.inkflow.reader.desktop.ui.WindowResizeEdge
import com.inkflow.reader.desktop.ui.WindowResizeHandlesOverlay
import com.inkflow.reader.desktop.ui.computeResizedWindowBounds
import com.inkflow.reader.desktop.ui.computeRestoredBoundsForDrag
import com.inkflow.reader.desktop.ui.computeUsableMaximizedBounds
import com.inkflow.reader.desktop.ui.handleWindowKeyEvent
import com.inkflow.reader.desktop.ui.handleWindowPreviewKeyEvent
import com.inkflow.reader.desktop.ui.isWindowBackShortcut
import com.inkflow.reader.desktop.ui.isWindowSystemMenuShortcut
import com.inkflow.reader.desktop.ui.isWindowSystemMenuTypedSpace
import com.inkflow.reader.desktop.ui.resolveTitleBarLayout
import com.inkflow.reader.desktop.ui.shouldTurnPageOnSpace
import com.inkflow.reader.engine.ReaderLayoutMetrics
import com.inkflow.reader.engine.TextPaginator
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.ChineseConvertMode
import com.inkflow.reader.model.DualPageMode
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.WritingMode
import com.inkflow.reader.parser.BookParser
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.Component
import java.awt.event.InputEvent
import java.awt.event.KeyEvent as AwtKeyEvent
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext

/** Geometry, layout, and headless Compose behavioral tests for the custom undecorated desktop window chrome. */
class DesktopWindowChromeTest {

    private val base = WindowBoundsRect(x = 100, y = 80, width = 1000, height = 700)

    private val readerSettings = ReaderSettings(
        writingMode = WritingMode.HORIZONTAL,
        dualPageMode = DualPageMode.SINGLE,
        chineseConvertMode = ChineseConvertMode.ORIGINAL,
        paragraphIndentChars = 2,
    )

    @Test
    fun `resizing all 8 edges updates only intended sides`() {
        assertEquals(WindowBoundsRect(100, 80, 1050, 700), computeResizedWindowBounds(base, WindowResizeEdge.RIGHT, 50, 30))
        assertEquals(WindowBoundsRect(150, 80, 950, 700), computeResizedWindowBounds(base, WindowResizeEdge.LEFT, 50, 30))
        assertEquals(WindowBoundsRect(100, 120, 1000, 660), computeResizedWindowBounds(base, WindowResizeEdge.TOP, 50, 40))
        assertEquals(WindowBoundsRect(100, 80, 1000, 660), computeResizedWindowBounds(base, WindowResizeEdge.BOTTOM, 50, -40))
        assertEquals(WindowBoundsRect(130, 110, 970, 670), computeResizedWindowBounds(base, WindowResizeEdge.TOP_LEFT, 30, 30))
        assertEquals(WindowBoundsRect(100, 110, 1030, 670), computeResizedWindowBounds(base, WindowResizeEdge.TOP_RIGHT, 30, 30))
        assertEquals(WindowBoundsRect(130, 80, 970, 740), computeResizedWindowBounds(base, WindowResizeEdge.BOTTOM_LEFT, 30, 40))
        assertEquals(WindowBoundsRect(100, 80, 1030, 740), computeResizedWindowBounds(base, WindowResizeEdge.BOTTOM_RIGHT, 30, 40))
    }

    @Test
    fun `resizing left and top stops moving once minimum size is hit`() {
        val leftClamped = computeResizedWindowBounds(base, WindowResizeEdge.LEFT, deltaX = 950, deltaY = 0)
        assertEquals(280, leftClamped.width)
        assertEquals(base.x + base.width, leftClamped.x + leftClamped.width)

        val topClamped = computeResizedWindowBounds(base, WindowResizeEdge.TOP, deltaX = 0, deltaY = 600)
        assertEquals(320, topClamped.height)
        assertEquals(base.y + base.height, topClamped.y + topClamped.height)

        val rightClamped = computeResizedWindowBounds(base, WindowResizeEdge.RIGHT, deltaX = -950, deltaY = 0)
        assertEquals(280, rightClamped.width)
        assertEquals(base.x, rightClamped.x)

        val bottomClamped = computeResizedWindowBounds(base, WindowResizeEdge.BOTTOM, deltaX = 0, deltaY = -600)
        assertEquals(320, bottomClamped.height)
        assertEquals(base.y, bottomClamped.y)
    }

    @Test
    fun `drag restore from maximized anchors floating window under cursor`() {
        val restored = computeRestoredBoundsForDrag(
            cursorScreenX = 960,
            cursorScreenY = 24,
            floatingWidth = 1200,
            floatingHeight = 800,
            grabFractionX = 0.5f,
            grabOffsetY = 18,
        )
        assertEquals(360, restored.x)
        assertEquals(6, restored.y)
        assertEquals(1200, restored.width)
        assertEquals(800, restored.height)

        val tinyClamped = computeRestoredBoundsForDrag(
            cursorScreenX = 400,
            cursorScreenY = 20,
            floatingWidth = 100,
            floatingHeight = 100,
            grabFractionX = 0f,
        )
        assertEquals(280, tinyClamped.width)
        assertEquals(320, tinyClamped.height)
    }

    @Test
    fun `usable maximized bounds subtract taskbar insets on every side`() {
        val screen = WindowBoundsRect(x = 0, y = 0, width = 1920, height = 1080)
        val usable = computeUsableMaximizedBounds(screen, insetTop = 0, insetLeft = 0, insetBottom = 48, insetRight = 0)
        assertEquals(WindowBoundsRect(0, 0, 1920, 1032), usable)

        val secondary = WindowBoundsRect(x = 1920, y = 0, width = 2560, height = 1440)
        val usableSecondary = computeUsableMaximizedBounds(secondary, insetTop = 24, insetLeft = 0, insetBottom = 60, insetRight = 0)
        assertEquals(WindowBoundsRect(1920, 24, 2560, 1356), usableSecondary)
    }

    @Test
    fun `title bar layout adapts compactly down to 280dp minimum width`() {
        val ultra = resolveTitleBarLayout(280f)
        assertTrue(ultra.showIcon)
        assertFalse(ultra.showVersion)
        assertEquals(38, ultra.buttonWidthDp)

        val compact = resolveTitleBarLayout(360f)
        assertTrue(compact.showIcon)
        assertFalse(compact.showVersion)
        assertEquals(42, compact.buttonWidthDp)

        val wide = resolveTitleBarLayout(1280f)
        assertTrue(wide.showIcon)
        assertTrue(wide.showVersion)
        assertEquals(44, wide.buttonWidthDp)
    }

    @Test
    fun `alt space shortcut helper separates system menu from reader page turns`() {
        val altSpaceDown = KeyEvent(Key.Spacebar, KeyEventType.KeyDown, isAltPressed = true)
        val altSpaceUp = KeyEvent(Key.Spacebar, KeyEventType.KeyUp, isAltPressed = true)
        val plainSpaceDown = KeyEvent(Key.Spacebar, KeyEventType.KeyDown)
        val ctrlAltSpaceDown = KeyEvent(Key.Spacebar, KeyEventType.KeyDown, isCtrlPressed = true, isAltPressed = true)
        val metaAltSpaceDown = KeyEvent(Key.Spacebar, KeyEventType.KeyDown, isMetaPressed = true, isAltPressed = true)

        assertTrue(isWindowSystemMenuShortcut(altSpaceDown))
        assertFalse(isWindowSystemMenuShortcut(altSpaceUp))
        assertFalse(isWindowSystemMenuShortcut(plainSpaceDown))
        assertFalse(isWindowSystemMenuShortcut(ctrlAltSpaceDown))
        assertFalse(isWindowSystemMenuShortcut(metaAltSpaceDown))

        assertFalse(shouldTurnPageOnSpace(altSpaceDown))
        assertFalse(shouldTurnPageOnSpace(altSpaceUp))
        assertTrue(shouldTurnPageOnSpace(plainSpaceDown))

        // Paired KEY_TYPED space events emitted alongside Alt+Space must be suppressed.
        assertTrue(isWindowSystemMenuTypedSpace(awtTypedKeyEvent(' ', alt = true)))
        assertFalse(isWindowSystemMenuTypedSpace(awtTypedKeyEvent(' ', alt = false)))
        assertFalse(isWindowSystemMenuTypedSpace(awtTypedKeyEvent(' ', alt = true, ctrl = true)))
        assertFalse(isWindowSystemMenuTypedSpace(awtTypedKeyEvent(' ', alt = true, meta = true)))
        assertFalse(isWindowSystemMenuTypedSpace(awtTypedKeyEvent('a', alt = true)))
        assertFalse(isWindowSystemMenuTypedSpace(altSpaceDown))
        assertFalse(isWindowSystemMenuTypedSpace(altSpaceUp))
        assertTrue(isWindowSystemMenuTypedSpace(KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = ' '.code, isAltPressed = true)))
        assertFalse(isWindowSystemMenuTypedSpace(KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = ' '.code, isAltPressed = false)))

        // Alt+Left back shortcut helper excludes KeyUp, plain Left, and Ctrl/Meta chords.
        val altLeftDown = KeyEvent(Key.DirectionLeft, KeyEventType.KeyDown, isAltPressed = true)
        val altLeftUp = KeyEvent(Key.DirectionLeft, KeyEventType.KeyUp, isAltPressed = true)
        val plainLeftDown = KeyEvent(Key.DirectionLeft, KeyEventType.KeyDown)
        val ctrlAltLeftDown = KeyEvent(Key.DirectionLeft, KeyEventType.KeyDown, isCtrlPressed = true, isAltPressed = true)
        val metaAltLeftDown = KeyEvent(Key.DirectionLeft, KeyEventType.KeyDown, isMetaPressed = true, isAltPressed = true)

        assertTrue(isWindowBackShortcut(altLeftDown))
        assertFalse(isWindowBackShortcut(altLeftUp))
        assertFalse(isWindowBackShortcut(plainLeftDown))
        assertFalse(isWindowBackShortcut(ctrlAltLeftDown))
        assertFalse(isWindowBackShortcut(metaAltLeftDown))

        // Alt+Left must NOT be intercepted at the window preview layer (reserved for Alt+Space).
        var previewMenuCalls = 0
        assertFalse(handleWindowPreviewKeyEvent(altLeftDown) { previewMenuCalls += 1 })
        assertEquals(0, previewMenuCalls)
        assertTrue(handleWindowPreviewKeyEvent(altSpaceDown) { previewMenuCalls += 1 })
        assertEquals(1, previewMenuCalls)
        assertTrue(handleWindowPreviewKeyEvent(awtTypedKeyEvent(' ', alt = true)) { previewMenuCalls += 1 })
        assertEquals(1, previewMenuCalls)

        // Window bubble handler runs Alt+Left only when no modal dialog is open, and Escape only when allowed.
        var backCalls = 0
        assertTrue(handleWindowKeyEvent(altLeftDown, allowEscapeBack = false, onNavigateBack = { backCalls += 1; true }, isModalOpen = false))
        assertEquals(1, backCalls)
        assertFalse(handleWindowKeyEvent(altLeftDown, allowEscapeBack = true, onNavigateBack = { backCalls += 1; true }, isModalOpen = true))
        assertEquals(1, backCalls)
        val escDown = KeyEvent(Key.Escape, KeyEventType.KeyDown)
        val altEscDown = KeyEvent(Key.Escape, KeyEventType.KeyDown, isAltPressed = true)
        assertFalse(handleWindowKeyEvent(escDown, allowEscapeBack = false, onNavigateBack = { backCalls += 1; true }))
        assertFalse(handleWindowKeyEvent(altEscDown, allowEscapeBack = true, onNavigateBack = { backCalls += 1; true }))
        assertTrue(handleWindowKeyEvent(escDown, allowEscapeBack = true, onNavigateBack = { backCalls += 1; true }))
        assertEquals(2, backCalls)
    }

    /**
     * Guards against re-enabling Compose's built-in 8dp undecorated resizer in `Main.kt`
     * (e.g. reverting to `undecorated = true` or a non-zero `resizerThickness`), which
     * would overlap the custom [WindowResizeHandlesOverlay] and cover the maximized close button.
     */
    @Test
    fun `main window disables built-in undecorated resizer to prevent double resize overlay`() {
        val mainKt = listOf(
            File("src/main/kotlin/com/inkflow/reader/desktop/Main.kt"),
            File("desktop/src/main/kotlin/com/inkflow/reader/desktop/Main.kt"),
        ).firstOrNull { it.isFile }
        assertNotNull(mainKt, "Main.kt should be readable from desktop test working directory")
        val code = stripKotlinComments(mainKt!!.readText())
        val windowArgs = extractCallArguments(code, "Window(")
        assertNotNull(windowArgs, "Main.kt must contain a Window(...) invocation")

        assertFalse(
            Regex("""\bundecorated\s*=\s*true\b""").containsMatchIn(windowArgs!!),
            "Main.kt must not use undecorated = true (defaults to an 8dp built-in resizer)",
        )
        assertTrue(
            Regex("""\bdecoration\s*=\s*WindowDecoration\.Undecorated\(\s*resizerThickness\s*=\s*0\.dp\s*\)""")
                .containsMatchIn(windowArgs),
            "Main.kt must explicitly pass WindowDecoration.Undecorated(resizerThickness = 0.dp)",
        )
        assertTrue(
            Regex("""\bval\s+isFloating\s*=\s*windowState\.placement\s*==\s*WindowPlacement\.Floating\b""")
                .containsMatchIn(code),
            "Main.kt must derive isFloating from WindowPlacement.Floating",
        )
        assertTrue(
            Regex("""\bWindowResizeHandles\(\s*window\s*=\s*window\s*,\s*enabled\s*=\s*isFloating\s*\)""")
                .containsMatchIn(code),
            "Main.kt must enable WindowResizeHandles only while floating",
        )
    }

    // Verifies the custom WindowResizeHandlesOverlay layer in isolation (Compose's built-in resizer
    // contract is guarded separately by `main window disables built-in undecorated resizer ...`).
    @Test
    fun `maximized window disables resize overlay and exposes full close button hit area`() = withScene(IntSize(800, 600)) {
        var isFloating by mutableStateOf(false)
        var closeClicks = 0
        var resizeCalls = 0
        var lastBounds = WindowBoundsRect(100, 100, 800, 600)
        var simulatedCursor: Pair<Int, Int>? = 400 to 2

        setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().height(DesktopTitleBarHeight),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f).height(DesktopTitleBarHeight))
                            WindowCaptionButton(
                                glyph = CaptionGlyph.CLOSE,
                                label = "關閉",
                                widthDp = 44.dp,
                                isClose = true,
                                eInkMode = false,
                                onClick = { closeClicks += 1 },
                            )
                        }
                    }
                    WindowResizeHandlesOverlay(
                        enabled = isFloating,
                        currentBounds = { lastBounds },
                        onApplyBounds = { next ->
                            resizeCalls += 1
                            lastBounds = next
                        },
                        pointerLocation = { simulatedCursor },
                    )
                }
            }
        }
        pump()

        // Maximized: top-edge downward drag must not trigger resize handles.
        simulatedCursor = 400 to 2
        scene.sendPointerEvent(
            PointerEventType.Press,
            Offset(400f, 2f),
            type = PointerType.Mouse,
            buttons = PointerButtons(isPrimaryPressed = true),
            button = PointerButton.Primary,
        )
        pump()
        for (y in listOf(20, 45, 90, 122)) {
            simulatedCursor = 400 to y
            scene.sendPointerEvent(
                PointerEventType.Move,
                Offset(400f, y.toFloat()),
                type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = true),
            )
            pump()
        }
        scene.sendPointerEvent(
            PointerEventType.Release,
            Offset(400f, 122f),
            type = PointerType.Mouse,
            buttons = PointerButtons(),
            button = PointerButton.Primary,
        )
        pump()
        assertEquals(0, resizeCalls, "maximized top-edge drag must not trigger resize handles")

        // Maximized: all 5 tested close-button positions (including extreme top-right, 2px, 6px) must trigger close.
        val maximizedPositions = listOf(
            Offset(799f, 0f),
            Offset(798f, 10f),
            Offset(794f, 10f),
            Offset(788f, 10f),
            Offset(778f, 10f),
        )
        maximizedPositions.forEachIndexed { idx, pos ->
            clickPrimary(pos)
            assertEquals(idx + 1, closeClicks, "maximized close button must respond at $pos")
        }

        // Floating: our single custom resize layer handles top-edge drag and reserves the outer edge strip.
        isFloating = true
        pump()
        simulatedCursor = 400 to 2
        scene.sendPointerEvent(
            PointerEventType.Press,
            Offset(400f, 2f),
            type = PointerType.Mouse,
            buttons = PointerButtons(isPrimaryPressed = true),
            button = PointerButton.Primary,
        )
        pump()
        for (y in listOf(20, 45, 90, 122)) {
            simulatedCursor = 400 to y
            scene.sendPointerEvent(
                PointerEventType.Move,
                Offset(400f, y.toFloat()),
                type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = true),
            )
            pump()
        }
        scene.sendPointerEvent(
            PointerEventType.Release,
            Offset(400f, 122f),
            type = PointerType.Mouse,
            buttons = PointerButtons(),
            button = PointerButton.Primary,
        )
        pump()
        assertTrue(resizeCalls > 0, "floating top-edge drag should invoke WindowResizeHandlesOverlay")
        assertEquals(100, lastBounds.x, "top-edge resize must not shift x")
        assertEquals(800, lastBounds.width, "top-edge resize must not change width")
        assertEquals(700, lastBounds.y + lastBounds.height, "top-edge resize must keep bottom edge anchored")
        assertTrue(lastBounds.y > 100, "downward top-edge drag must move top edge down, got $lastBounds")
        assertTrue(lastBounds.height < 600, "downward top-edge drag must shrink height, got $lastBounds")

        val clicksBeforeFloating = closeClicks
        clickPrimary(Offset(798f, 10f))
        assertEquals(clicksBeforeFloating, closeClicks, "floating right edge strip belongs to resize handle")
        clickPrimary(Offset(788f, 10f))
        clickPrimary(Offset(778f, 10f))
        assertEquals(clicksBeforeFloating + 2, closeClicks, "floating close button interior must respond")
    }

    @Test
    fun `caption button preserves reader focus ignores secondary click and cancels drag off`() = withScene(IntSize(400, 200)) {
        var maximized by mutableStateOf(false)
        var maximizeClicks = 0
        var pageDownTurns = 0
        var spaceTurns = 0

        setContent {
            val readerFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                readerFocus.requestFocus()
            }
            MaterialTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(modifier = Modifier.fillMaxWidth().height(DesktopTitleBarHeight)) {
                        WindowCaptionButton(
                            glyph = if (maximized) CaptionGlyph.RESTORE else CaptionGlyph.MAXIMIZE,
                            label = if (maximized) "還原" else "最大化",
                            widthDp = 44.dp,
                            isClose = false,
                            eInkMode = false,
                            onClick = {
                                maximizeClicks += 1
                                maximized = !maximized
                            },
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .focusRequester(readerFocus)
                            .focusable()
                            .onPreviewKeyEvent { evt ->
                                if (evt.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when {
                                    evt.key == Key.PageDown -> {
                                        pageDownTurns += 1
                                        true
                                    }
                                    shouldTurnPageOnSpace(evt) -> {
                                        spaceTurns += 1
                                        true
                                    }
                                    else -> false
                                }
                            }
                    )
                }
            }
        }
        pump()

        pressKey(Key.PageDown)
        pressKey(Key.Spacebar)
        assertEquals(1, pageDownTurns)
        assertEquals(1, spaceTurns)

        // Primary click toggles maximize without stealing focus from the reader area.
        clickPrimary(Offset(22f, 18f))
        assertEquals(1, maximizeClicks)
        assertTrue(maximized)

        pressKey(Key.PageDown)
        pressKey(Key.Spacebar)
        assertEquals(2, pageDownTurns, "PageDown must keep turning pages after clicking maximize")
        assertEquals(2, spaceTurns, "Space must keep turning pages instead of restoring the window")
        assertTrue(maximized, "Space must not restore the maximized window after clicking the button")

        // Secondary click must be ignored.
        scene.sendPointerEvent(
            PointerEventType.Press,
            Offset(22f, 18f),
            type = PointerType.Mouse,
            buttons = PointerButtons(isSecondaryPressed = true),
            button = PointerButton.Secondary,
        )
        pump()
        scene.sendPointerEvent(
            PointerEventType.Release,
            Offset(22f, 18f),
            type = PointerType.Mouse,
            buttons = PointerButtons(),
            button = PointerButton.Secondary,
        )
        pump()
        assertEquals(1, maximizeClicks)

        // Pressing inside and dragging outside before release cancels the click.
        scene.sendPointerEvent(
            PointerEventType.Press,
            Offset(22f, 18f),
            type = PointerType.Mouse,
            buttons = PointerButtons(isPrimaryPressed = true),
            button = PointerButton.Primary,
        )
        pump()
        scene.sendPointerEvent(
            PointerEventType.Move,
            Offset(22f, 80f),
            type = PointerType.Mouse,
            buttons = PointerButtons(isPrimaryPressed = true),
        )
        pump()
        scene.sendPointerEvent(
            PointerEventType.Release,
            Offset(22f, 80f),
            type = PointerType.Mouse,
            buttons = PointerButtons(),
            button = PointerButton.Primary,
        )
        pump()
        assertEquals(1, maximizeClicks)

        // Accessibility semantics remain intact without .clickable.
        val buttonNode = nodes().first { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("還原") == true }
        assertEquals(Role.Button, buttonNode.config.getOrNull(SemanticsProperties.Role))
        assertTrue(SemanticsActions.OnClick in buttonNode.config)
        buttonNode.config[SemanticsActions.OnClick].action!!.invoke()
        pump()
        assertEquals(2, maximizeClicks)
        assertFalse(maximized)
    }

    @Test
    fun `text reader alt space opens window menu without turning page`(@TempDir dir: File) = withScene(IntSize(1000, 800)) {
        val repo = AppRepository(dir, File(dir, "cache"))
        var next = 0x5400
        val text = "第1章 測試\n" + (0 until 40).joinToString("\n") { paragraph ->
            buildString { repeat(12 + (paragraph * 7) % 41) { append((next++).toChar()) } }
        }
        val file = File(dir, "book.txt").apply { writeText(text) }
        val chapters = BookParser.parseFullBook(file, BookFormat.TXT, "書").chapters
        val metrics = ReaderLayoutMetrics.compute(size.width, size.height, 1f, readerSettings)
        val pages = TextPaginator.paginate(
            chapterTitle = chapters[0].title,
            chapterContent = chapters[0].content,
            writingMode = readerSettings.writingMode,
            contentWidthPx = metrics.contentWidthPx,
            contentHeightPx = metrics.contentHeightPx,
            fontSizePx = readerSettings.fontSizeSp,
            fontBold = readerSettings.fontBold,
            customFontPath = readerSettings.customFontPath,
            lineSpacingMultiplier = readerSettings.lineSpacingMultiplier,
            letterSpacingEm = readerSettings.letterSpacingEm,
            paragraphSpacingEm = readerSettings.paragraphSpacingEm,
            paragraphIndentChars = readerSettings.paragraphIndentChars,
        )
        assertTrue(pages.size >= 3, "test chapter needs several pages, got ${pages.size}")
        val book = BookItem(id = "txt-test", title = "書", format = BookFormat.TXT, localPath = file.path)
        repo.saveBooks(listOf(book))

        setContent {
            ReaderScreen(book = book, repository = repo, settings = readerSettings, onUpdateSettings = {}, onBack = {})
        }

        // Wait until parsed, paginated, and focused after closing menu (same handshake as ReaderJumpTests).
        val firstCounter = "1 / ${pages.size}"
        openReaderMenu()
        await("page counter '$firstCounter'") { nodes().any { firstCounter in it.textLabels() } }
        pressKey(Key.Escape)
        await("menu to close") { findClickable("目錄") == null }
        repeat(3) { pump() }

        // 1. Window-layer preview intercepts Alt+Space and opens system menu before ReaderScreen sees it.
        var windowMenuOpened = false
        val previewConsumed = pressWithWindowKeyHandlers(Key.Spacebar, alt = true) { windowMenuOpened = true }
        assertTrue(previewConsumed)
        assertTrue(windowMenuOpened)

        // 2. Reader-level guard independently ignores Alt+Space even if dispatched directly to the scene.
        val readerConsumed = scene.sendKeyEvent(KeyEvent(Key.Spacebar, KeyEventType.KeyDown, isAltPressed = true))
        scene.sendKeyEvent(KeyEvent(Key.Spacebar, KeyEventType.KeyUp, isAltPressed = true))
        pump()
        assertFalse(readerConsumed, "ReaderScreen must not consume Alt+Space")

        repeat(10) { pump() }
        ReadingProgressSaver.flush()
        assertEquals(0, repo.loadBooks().single().lastCharOffset, "Alt+Space must not advance ReaderScreen page")

        // 3. Plain Spacebar still turns to page 2.
        pressKey(Key.Spacebar)
        val deadline = System.nanoTime() + TIMEOUT_NS
        var savedOffset: Int
        do {
            pump()
            ReadingProgressSaver.flush()
            savedOffset = repo.loadBooks().single().lastCharOffset
        } while (savedOffset != pages[1].startOffset && System.nanoTime() < deadline)
        assertEquals(pages[1].startOffset, savedOffset, "plain Spacebar must still advance ReaderScreen")
    }

    @Test
    fun `comic reader alt space opens window menu without turning page`(@TempDir dir: File) = withScene(IntSize(800, 600)) {
        val cbzFile = File(dir, "sample.cbz")
        val pngBytes = ByteArrayOutputStream().use { out ->
            ImageIO.write(BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB), "png", out)
            out.toByteArray()
        }
        ZipOutputStream(cbzFile.outputStream()).use { zip ->
            listOf("001.png", "002.png", "003.png").forEach { name ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(pngBytes)
                zip.closeEntry()
            }
        }
        val book = BookItem(id = "cbz-test", title = "漫畫", format = BookFormat.CBZ, localPath = cbzFile.path)
        var savedPage = -1

        setContent {
            UnifiedComicReaderScreen(
                input = ComicFeedInput.LocalBook(book),
                settings = readerSettings,
                onUpdateSettings = {},
                onSaveLocalProgress = { pageIdx, _ -> savedPage = pageIdx },
                onBack = {},
            )
        }

        await("CBZ reader initial progress report") { savedPage == 0 }
        repeat(5) { pump() }

        // 1. Window-layer preview intercepts Alt+Space and opens system menu before UnifiedComicReaderScreen sees it.
        var windowMenuOpened = false
        val previewConsumed = pressWithWindowKeyHandlers(Key.Spacebar, alt = true) { windowMenuOpened = true }
        assertTrue(previewConsumed)
        assertTrue(windowMenuOpened)

        // 2. Reader-level guard independently ignores Alt+Space even if dispatched directly to the scene.
        val readerConsumed = scene.sendKeyEvent(KeyEvent(Key.Spacebar, KeyEventType.KeyDown, isAltPressed = true))
        scene.sendKeyEvent(KeyEvent(Key.Spacebar, KeyEventType.KeyUp, isAltPressed = true))
        pump()
        assertFalse(readerConsumed, "UnifiedComicReaderScreen must not consume Alt+Space")

        repeat(10) { pump() }
        assertEquals(0, savedPage, "Alt+Space must not advance UnifiedComicReaderScreen page")

        // 3. Plain Spacebar still turns to page index 1.
        pressKey(Key.Spacebar)
        await("comic page advance to index 1") { savedPage == 1 }
    }

    @Test
    fun `search field alt space opens menu without inserting stray space`() {
        // Without window-layer preview interception, OutlinedTextField receives AWT KEY_TYPED ' ' even with Alt down.
        withScene(IntSize(400, 120)) {
            var text by mutableStateOf("")
            setContent {
                val inputFocus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { inputFocus.requestFocus() } }
                MaterialTheme {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        modifier = Modifier.fillMaxWidth().focusRequester(inputFocus),
                    )
                }
            }
            repeat(3) { pump() }
            clickPrimary(Offset(200f, 28f))
            repeat(3) { pump() }
            typeChar('a')
            typeChar('b')
            assertEquals("ab", text)
            typeChar(' ', alt = true)
            assertEquals("ab ", text, "unguarded OutlinedTextField should reproduce the stray Alt+Space character")
        }

        // With handleWindowPreviewKeyEvent wired ahead of the text field, Alt+Space opens the menu once and inserts no space.
        withScene(IntSize(400, 120)) {
            var text by mutableStateOf("")
            var menuOpened = 0
            setContent {
                val inputFocus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { inputFocus.requestFocus() } }
                MaterialTheme {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .onPreviewKeyEvent { evt ->
                                handleWindowPreviewKeyEvent(
                                    event = evt,
                                    onOpenSystemMenu = { menuOpened += 1 },
                                )
                            }
                    ) {
                        OutlinedTextField(
                            value = text,
                            onValueChange = { text = it },
                            modifier = Modifier.fillMaxWidth().focusRequester(inputFocus),
                        )
                    }
                }
            }
            repeat(3) { pump() }
            clickPrimary(Offset(200f, 28f))
            repeat(3) { pump() }
            typeChar('a')
            typeChar('b')
            assertEquals("ab", text)

            typeChar(' ', alt = true)
            assertEquals(1, menuOpened, "Alt+Space must open the window menu once on KeyDown")
            assertEquals("ab", text, "Alt+Space must not insert a stray space into the search field")

            typeChar('c')
            assertEquals("abc", text)

            typeChar(' ', alt = false)
            typeChar('d')
            assertEquals("abc d", text, "plain Spacebar must keep inserting spaces normally")
            assertEquals(1, menuOpened)
        }
    }

    @Test
    fun `text reader alt left navigates back without turning page`(@TempDir dir: File) = withScene(IntSize(1000, 800)) {
        val repo = AppRepository(dir, File(dir, "cache"))
        var next = 0x5400
        val text = "第1章 測試\n" + (0 until 40).joinToString("\n") { paragraph ->
            buildString { repeat(12 + (paragraph * 7) % 41) { append((next++).toChar()) } }
        }
        val file = File(dir, "book.txt").apply { writeText(text) }
        val chapters = BookParser.parseFullBook(file, BookFormat.TXT, "書").chapters
        val metrics = ReaderLayoutMetrics.compute(size.width, size.height, 1f, readerSettings)
        val pages = TextPaginator.paginate(
            chapterTitle = chapters[0].title,
            chapterContent = chapters[0].content,
            writingMode = readerSettings.writingMode,
            contentWidthPx = metrics.contentWidthPx,
            contentHeightPx = metrics.contentHeightPx,
            fontSizePx = readerSettings.fontSizeSp,
            fontBold = readerSettings.fontBold,
            customFontPath = readerSettings.customFontPath,
            lineSpacingMultiplier = readerSettings.lineSpacingMultiplier,
            letterSpacingEm = readerSettings.letterSpacingEm,
            paragraphSpacingEm = readerSettings.paragraphSpacingEm,
            paragraphIndentChars = readerSettings.paragraphIndentChars,
        )
        assertTrue(pages.size >= 3, "test chapter needs several pages, got ${pages.size}")
        val book = BookItem(id = "txt-back-test", title = "書", format = BookFormat.TXT, localPath = file.path)
        repo.saveBooks(listOf(book))
        var readerOnBackCalls = 0

        setContent {
            ReaderScreen(
                book = book,
                repository = repo,
                settings = readerSettings,
                onUpdateSettings = {},
                onBack = { readerOnBackCalls += 1 },
            )
        }

        val firstCounter = "1 / ${pages.size}"
        openReaderMenu()
        await("page counter '$firstCounter'") { nodes().any { firstCounter in it.textLabels() } }
        pressKey(Key.Escape)
        await("menu to close") { findClickable("目錄") == null }
        repeat(3) { pump() }

        // 1. Window-layer preview does NOT intercept Alt+Left; it bubbles to handleWindowKeyEvent after ReaderScreen ignores Alt.
        assertFalse(
            handleWindowPreviewKeyEvent(KeyEvent(Key.DirectionLeft, KeyEventType.KeyDown, isAltPressed = true)) {},
            "Alt+Left must not be intercepted at the window preview layer",
        )
        var windowBackCalls = 0
        val backConsumed = pressWithWindowKeyHandlers(
            key = Key.DirectionLeft,
            alt = true,
            onNavigateBack = {
                windowBackCalls += 1
                true
            },
        )
        assertTrue(backConsumed)
        assertEquals(1, windowBackCalls)

        // 2. ReaderScreen independently ignores Alt chords even when dispatched directly.
        listOf(Key.DirectionLeft, Key.DirectionRight, Key.PageDown, Key.Escape).forEach { key ->
            val consumed = scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown, isAltPressed = true))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp, isAltPressed = true))
            pump()
            assertFalse(consumed, "ReaderScreen must not consume Alt+$key")
        }
        repeat(10) { pump() }
        ReadingProgressSaver.flush()
        assertEquals(0, readerOnBackCalls, "Alt+Escape must not trigger ReaderScreen onBack")
        assertEquals(0, repo.loadBooks().single().lastCharOffset, "Alt chords must not turn ReaderScreen pages")

        // 3. Plain Right / Left arrows still turn pages normally.
        pressKey(Key.DirectionRight)
        awaitTextOffset(repo, pages[1].startOffset, "plain DirectionRight must advance ReaderScreen")
        pressKey(Key.DirectionLeft)
        awaitTextOffset(repo, 0, "plain DirectionLeft must return ReaderScreen to page 1")
    }

    @Test
    fun `comic reader alt left navigates back without turning page`(@TempDir dir: File) = withScene(IntSize(800, 600)) {
        val cbzFile = File(dir, "sample-back.cbz")
        val pngBytes = ByteArrayOutputStream().use { out ->
            ImageIO.write(BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB), "png", out)
            out.toByteArray()
        }
        ZipOutputStream(cbzFile.outputStream()).use { zip ->
            listOf("001.png", "002.png", "003.png").forEach { name ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(pngBytes)
                zip.closeEntry()
            }
        }
        val book = BookItem(id = "cbz-back-test", title = "漫畫", format = BookFormat.CBZ, localPath = cbzFile.path)
        var savedPage = -1
        var readerOnBackCalls = 0

        setContent {
            UnifiedComicReaderScreen(
                input = ComicFeedInput.LocalBook(book),
                settings = readerSettings,
                onUpdateSettings = {},
                onSaveLocalProgress = { pageIdx, _ -> savedPage = pageIdx },
                onBack = { readerOnBackCalls += 1 },
            )
        }

        await("CBZ reader initial progress report") { savedPage == 0 }
        repeat(5) { pump() }

        // Default ReaderSettings.comicRtl is true, so DirectionLeft normally advances page 0 -> 1.
        // 1. Window-layer preview does NOT intercept Alt+Left; it bubbles to handleWindowKeyEvent after UnifiedComicReaderScreen ignores Alt.
        assertFalse(
            handleWindowPreviewKeyEvent(KeyEvent(Key.DirectionLeft, KeyEventType.KeyDown, isAltPressed = true)) {},
            "Alt+Left must not be intercepted at the window preview layer",
        )
        var windowBackCalls = 0
        val backConsumed = pressWithWindowKeyHandlers(
            key = Key.DirectionLeft,
            alt = true,
            onNavigateBack = {
                windowBackCalls += 1
                true
            },
        )
        assertTrue(backConsumed)
        assertEquals(1, windowBackCalls)

        // 2. UnifiedComicReaderScreen independently ignores Alt chords even when dispatched directly.
        listOf(Key.DirectionLeft, Key.DirectionRight, Key.PageDown, Key.Escape, Key.Equals, Key.Minus, Key.Zero).forEach { key ->
            val consumed = scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown, isAltPressed = true))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp, isAltPressed = true))
            pump()
            assertFalse(consumed, "UnifiedComicReaderScreen must not consume Alt+$key")
        }
        repeat(10) { pump() }
        assertEquals(0, readerOnBackCalls, "Alt+Escape must not trigger UnifiedComicReaderScreen onBack")
        assertEquals(0, savedPage, "Alt chords must not turn UnifiedComicReaderScreen pages")

        // 3. Plain Left arrow still advances to page index 1 under default RTL reading order.
        pressKey(Key.DirectionLeft)
        await("comic page advance to index 1") { savedPage == 1 }
    }

    @Test
    fun `reader search dialog alt left preserves dialog reader and typed text`(@TempDir dir: File) = withScene(IntSize(1000, 800)) {
        val repo = AppRepository(dir, File(dir, "cache"))
        var next = 0x5400
        val text = "第1章 測試\n" + (0 until 40).joinToString("\n") { paragraph ->
            buildString { repeat(12 + (paragraph * 7) % 41) { append((next++).toChar()) } }
        }
        val file = File(dir, "book-search.txt").apply { writeText(text) }
        val chapters = BookParser.parseFullBook(file, BookFormat.TXT, "書").chapters
        val metrics = ReaderLayoutMetrics.compute(size.width, size.height, 1f, readerSettings)
        val pages = TextPaginator.paginate(
            chapterTitle = chapters[0].title,
            chapterContent = chapters[0].content,
            writingMode = readerSettings.writingMode,
            contentWidthPx = metrics.contentWidthPx,
            contentHeightPx = metrics.contentHeightPx,
            fontSizePx = readerSettings.fontSizeSp,
            fontBold = readerSettings.fontBold,
            customFontPath = readerSettings.customFontPath,
            lineSpacingMultiplier = readerSettings.lineSpacingMultiplier,
            letterSpacingEm = readerSettings.letterSpacingEm,
            paragraphSpacingEm = readerSettings.paragraphSpacingEm,
            paragraphIndentChars = readerSettings.paragraphIndentChars,
        )
        assertTrue(pages.size >= 2, "test chapter needs multiple pages, got ${pages.size}")
        val book = BookItem(id = "txt-search-alt-left", title = "書", format = BookFormat.TXT, localPath = file.path)
        repo.saveBooks(listOf(book))
        val modalGuard = DesktopModalGuard()
        var readerOnBackCalls = 0

        setContent {
            CompositionLocalProvider(LocalDesktopModalGuard provides modalGuard) {
                ReaderScreen(
                    book = book,
                    repository = repo,
                    settings = readerSettings,
                    onUpdateSettings = {},
                    onBack = { readerOnBackCalls += 1 },
                )
            }
        }

        val firstCounter = "1 / ${pages.size}"
        openReaderMenu()
        await("page counter '$firstCounter'") { nodes().any { firstCounter in it.textLabels() } }
        pressKey(Key.Escape)
        await("menu to close") { findClickable("目錄") == null }
        repeat(3) { pump() }
        assertFalse(modalGuard.isAnyModalOpen)

        scene.sendKeyEvent(KeyEvent(Key.F, KeyEventType.KeyDown, isCtrlPressed = true))
        scene.sendKeyEvent(KeyEvent(Key.F, KeyEventType.KeyUp, isCtrlPressed = true))
        pump()
        await("search dialog to open") { nodes().any { "全書內容搜尋" in it.textLabels() } }
        assertTrue(modalGuard.isAnyModalOpen, "ResponsiveModalDialog must register with DesktopModalGuard")

        val searchField = nodes().first { SemanticsProperties.EditableText in it.config }
        clickPrimary(searchField.boundsInRoot.center)
        repeat(3) { pump() }
        typeChar('a')
        typeChar('b')
        typeChar('c')
        await("search text 'abc'") {
            nodes().firstOrNull { SemanticsProperties.EditableText in it.config }
                ?.config?.getOrNull(SemanticsProperties.EditableText)?.text == "abc"
        }

        var windowBackCalls = 0
        val consumed = pressWithWindowKeyHandlers(
            key = Key.DirectionLeft,
            alt = true,
            allowEscapeBack = true,
            isModalOpen = modalGuard.isAnyModalOpen,
            onNavigateBack = {
                windowBackCalls += 1
                true
            },
        )
        assertTrue(consumed, "focused search OutlinedTextField should consume Alt+Left")
        assertEquals(0, windowBackCalls, "Alt+Left while typing in search dialog must not navigate back")
        assertEquals(0, readerOnBackCalls, "Alt+Left while typing in search dialog must not close ReaderScreen")
        assertTrue(nodes().any { "全書內容搜尋" in it.textLabels() }, "search dialog must stay open after Alt+Left")
        assertEquals(
            "abc",
            nodes().first { SemanticsProperties.EditableText in it.config }
                .config.getOrNull(SemanticsProperties.EditableText)?.text,
            "search dialog text must be preserved after Alt+Left",
        )
        assertTrue(modalGuard.isAnyModalOpen, "modal guard must stay active while search dialog is open")

        val closeBtn = findClickable("關閉")
        assertNotNull(closeBtn, "search dialog close button should be clickable")
        closeBtn!!.config[SemanticsActions.OnClick].action!!.invoke()
        await("search dialog to close") { nodes().none { "全書內容搜尋" in it.textLabels() } }
        assertFalse(modalGuard.isAnyModalOpen, "closing search dialog must release DesktopModalGuard")
    }

    @Test
    fun `settings text field alt left keeps page open and preserves text`() {
        // Non-dialog account field with text (mirrors WebDAV settings username input).
        withScene(IntSize(400, 120)) {
            var username by mutableStateOf("")
            setContent {
                val inputFocus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { inputFocus.requestFocus() } }
                MaterialTheme {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        modifier = Modifier.fillMaxWidth().focusRequester(inputFocus),
                    )
                }
            }
            repeat(3) { pump() }
            clickPrimary(Offset(200f, 28f))
            repeat(3) { pump() }
            typeChar('a')
            typeChar('b')
            typeChar('c')
            assertEquals("abc", username)

            var windowBackCalls = 0
            val consumed = pressWithWindowKeyHandlers(
                key = Key.DirectionLeft,
                alt = true,
                isModalOpen = false,
                onNavigateBack = {
                    windowBackCalls += 1
                    true
                },
            )
            assertTrue(consumed, "focused settings OutlinedTextField must consume Alt+Left")
            assertEquals(0, windowBackCalls, "Alt+Left inside settings field must not navigate back")
            assertEquals("abc", username, "settings field text must be preserved after Alt+Left")
        }

        // Empty settings field (cursor at 0) and password field must also absorb Alt+Left.
        withScene(IntSize(400, 120)) {
            var password by mutableStateOf("")
            setContent {
                val inputFocus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { inputFocus.requestFocus() } }
                MaterialTheme {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().focusRequester(inputFocus),
                    )
                }
            }
            repeat(3) { pump() }
            clickPrimary(Offset(200f, 28f))
            repeat(3) { pump() }

            var windowBackCalls = 0
            val emptyConsumed = pressWithWindowKeyHandlers(
                key = Key.DirectionLeft,
                alt = true,
                isModalOpen = false,
                onNavigateBack = {
                    windowBackCalls += 1
                    true
                },
            )
            assertTrue(emptyConsumed, "empty focused OutlinedTextField must consume Alt+Left")
            assertEquals(0, windowBackCalls)
            assertEquals("", password)

            typeChar('a')
            typeChar('b')
            assertEquals("ab", password)
            val passwordConsumed = pressWithWindowKeyHandlers(
                key = Key.DirectionLeft,
                alt = true,
                isModalOpen = false,
                onNavigateBack = {
                    windowBackCalls += 1
                    true
                },
            )
            assertTrue(passwordConsumed, "password OutlinedTextField must consume Alt+Left")
            assertEquals(0, windowBackCalls)
            assertEquals("ab", password)
        }
    }

    @Test
    fun `modal dialog without focused text field blocks alt left back shortcut`() = withScene(IntSize(600, 400)) {
        val modalGuard = DesktopModalGuard()
        var dialogOpen by mutableStateOf(true)
        setContent {
            CompositionLocalProvider(LocalDesktopModalGuard provides modalGuard) {
                MaterialTheme {
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (dialogOpen) {
                            ResponsiveModalDialog(
                                title = "確認對話框",
                                onDismissRequest = { dialogOpen = false },
                                buttons = {
                                    Button(onClick = { dialogOpen = false }) { Text("確定") }
                                },
                            ) {
                                Text("對話框內容")
                            }
                        }
                    }
                }
            }
        }
        await("modal dialog registered") { modalGuard.isAnyModalOpen }
        pressKey(Key.Tab)
        repeat(3) { pump() }

        var windowBackCalls = 0
        val blockedConsumed = pressWithWindowKeyHandlers(
            key = Key.DirectionLeft,
            alt = true,
            isModalOpen = modalGuard.isAnyModalOpen,
            onNavigateBack = {
                windowBackCalls += 1
                true
            },
        )
        assertFalse(blockedConsumed, "non-input dialog should not invoke window back on Alt+Left")
        assertEquals(0, windowBackCalls, "Alt+Left must not navigate back while a modal dialog is open")
        assertTrue(dialogOpen, "modal dialog must stay open after Alt+Left")

        dialogOpen = false
        await("modal dialog guard released") { !modalGuard.isAnyModalOpen }

        val unblockedConsumed = pressWithWindowKeyHandlers(
            key = Key.DirectionLeft,
            alt = true,
            isModalOpen = modalGuard.isAnyModalOpen,
            onNavigateBack = {
                windowBackCalls += 1
                true
            },
        )
        assertTrue(unblockedConsumed, "Alt+Left should navigate back once no modal dialog is open")
        assertEquals(1, windowBackCalls)
    }

    // ---------------------------------------------------------------- headless Compose harness

    private fun withScene(size: IntSize, block: SceneHarness.() -> Unit) {
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            failure = runCatching { SceneHarness(size).use { it.block() } }.exceptionOrNull()
        }
        failure?.let { throw it }
    }

    private fun awtTypedKeyEvent(
        ch: Char,
        alt: Boolean = false,
        ctrl: Boolean = false,
        meta: Boolean = false,
    ): KeyEvent {
        var mods = 0
        if (alt) mods = mods or InputEvent.ALT_DOWN_MASK
        if (ctrl) mods = mods or InputEvent.CTRL_DOWN_MASK
        if (meta) mods = mods or InputEvent.META_DOWN_MASK
        val awt = AwtKeyEvent(
            dummyAwtSource,
            AwtKeyEvent.KEY_TYPED,
            System.currentTimeMillis(),
            mods,
            AwtKeyEvent.VK_UNDEFINED,
            ch,
        )
        return KeyEvent(
            key = Key.Unknown,
            type = KeyEventType.Unknown,
            codePoint = ch.code,
            isCtrlPressed = ctrl,
            isMetaPressed = meta,
            isAltPressed = alt,
            nativeEvent = awt,
        )
    }

    private fun stripKotlinComments(source: String): String = buildString {
        var i = 0
        var inLineComment = false
        var inBlockComment = false
        var inString = false
        var inRawString = false
        var inChar = false
        while (i < source.length) {
            val c = source[i]
            val next = if (i + 1 < source.length) source[i + 1] else '\u0000'
            when {
                inLineComment -> if (c == '\n') {
                    inLineComment = false
                    append(c)
                }
                inBlockComment -> if (c == '*' && next == '/') {
                    inBlockComment = false
                    i += 1
                }
                inRawString -> if (c == '"' && source.startsWith("\"\"\"", i)) {
                    inRawString = false
                    append("\"\"\"")
                    i += 2
                } else append(c)
                inString -> {
                    append(c)
                    if (c == '\\' && i + 1 < source.length) {
                        append(next)
                        i += 1
                    } else if (c == '"') {
                        inString = false
                    }
                }
                inChar -> {
                    append(c)
                    if (c == '\\' && i + 1 < source.length) {
                        append(next)
                        i += 1
                    } else if (c == '\'') {
                        inChar = false
                    }
                }
                c == '/' && next == '/' -> {
                    inLineComment = true
                    i += 1
                }
                c == '/' && next == '*' -> {
                    inBlockComment = true
                    i += 1
                }
                c == '"' && source.startsWith("\"\"\"", i) -> {
                    inRawString = true
                    append("\"\"\"")
                    i += 2
                }
                c == '"' -> {
                    inString = true
                    append(c)
                }
                c == '\'' -> {
                    inChar = true
                    append(c)
                }
                else -> append(c)
            }
            i += 1
        }
    }

    private fun extractCallArguments(code: String, callName: String): String? {
        val match = Regex("""\b${Regex.escape(callName.removeSuffix("("))}\s*\(""").find(code) ?: return null
        val start = match.range.last + 1
        var depth = 1
        var i = start
        var inString = false
        var inChar = false
        while (i < code.length && depth > 0) {
            val c = code[i]
            when {
                inString -> {
                    if (c == '\\' && i + 1 < code.length) i += 1
                    else if (c == '"') inString = false
                }
                inChar -> {
                    if (c == '\\' && i + 1 < code.length) i += 1
                    else if (c == '\'') inChar = false
                }
                c == '"' -> inString = true
                c == '\'' -> inChar = true
                c == '(' -> depth += 1
                c == ')' -> depth -= 1
            }
            i += 1
        }
        return if (depth == 0) code.substring(start, i - 1) else null
    }

    private inner class SceneHarness(val size: IntSize) : AutoCloseable {
        private val tasks = LinkedBlockingQueue<Runnable>()
        private val owners = mutableListOf<SemanticsOwner>()
        private val canvas = Canvas(ImageBitmap(size.width, size.height))
        val scene: ComposeScene

        init {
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
        }

        fun setContent(content: @androidx.compose.runtime.Composable () -> Unit) {
            scene.setContent(content)
            pump()
        }

        fun clickPrimary(position: Offset) {
            scene.sendPointerEvent(
                PointerEventType.Press,
                position,
                type = PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = true),
                button = PointerButton.Primary,
            )
            pump()
            scene.sendPointerEvent(
                PointerEventType.Release,
                position,
                type = PointerType.Mouse,
                buttons = PointerButtons(),
                button = PointerButton.Primary,
            )
            pump()
        }

        fun pressKey(key: Key, alt: Boolean = false) {
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown, isAltPressed = alt))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp, isAltPressed = alt))
            pump()
        }

        fun typeChar(ch: Char, alt: Boolean = false) {
            val key = when (ch) {
                'a' -> Key.A
                'b' -> Key.B
                'c' -> Key.C
                'd' -> Key.D
                ' ' -> Key.Spacebar
                else -> Key.Unknown
            }
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown, codePoint = ch.code, isAltPressed = alt))
            scene.sendKeyEvent(awtTypedKeyEvent(ch, alt = alt))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp, codePoint = ch.code, isAltPressed = alt))
            pump()
        }

        fun pressWithWindowKeyHandlers(
            key: Key,
            alt: Boolean,
            allowEscapeBack: Boolean = false,
            isModalOpen: Boolean = false,
            onNavigateBack: () -> Boolean = { false },
            onOpenSystemMenu: () -> Unit = {},
        ): Boolean {
            val down = KeyEvent(key, KeyEventType.KeyDown, isAltPressed = alt)
            val consumed = handleWindowPreviewKeyEvent(down, onOpenSystemMenu) ||
                scene.sendKeyEvent(down) ||
                handleWindowKeyEvent(down, allowEscapeBack, onNavigateBack, isModalOpen)
            val up = KeyEvent(key, KeyEventType.KeyUp, isAltPressed = alt)
            if (!handleWindowPreviewKeyEvent(up, onOpenSystemMenu) && !scene.sendKeyEvent(up)) {
                handleWindowKeyEvent(up, allowEscapeBack, onNavigateBack, isModalOpen)
            }
            pump()
            return consumed
        }

        fun awaitTextOffset(repo: AppRepository, expectedOffset: Int, message: String) {
            val deadline = System.nanoTime() + TIMEOUT_NS
            var savedOffset: Int
            do {
                pump()
                ReadingProgressSaver.flush()
                savedOffset = repo.loadBooks().single().lastCharOffset
            } while (savedOffset != expectedOffset && System.nanoTime() < deadline)
            assertEquals(expectedOffset, savedOffset, message)
        }

        fun openReaderMenu() {
            val center = Offset(size.width / 2f, size.height / 2f)
            var nextTap = 0L
            await("reader menu") {
                if (findClickable("目錄") == null && System.nanoTime() >= nextTap) {
                    scene.sendPointerEvent(PointerEventType.Press, center)
                    scene.sendPointerEvent(PointerEventType.Release, center)
                    nextTap = System.nanoTime() + TAP_RETRY_NS
                }
                findClickable("目錄") != null
            }
        }

        fun findClickable(label: String) =
            nodes().firstOrNull { SemanticsActions.OnClick in it.config && it.textLabels().any { l -> l.startsWith(label) } }

        fun SemanticsNode.textLabels(): List<String> =
            config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

        fun nodes(): List<SemanticsNode> =
            owners.toList().asReversed().flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }

        fun await(what: String, condition: () -> Boolean) {
            val deadline = System.nanoTime() + TIMEOUT_NS
            while (!condition()) {
                assertTrue(System.nanoTime() < deadline, "timed out waiting for $what")
                pump()
            }
        }

        fun pump() {
            tasks.poll(5, TimeUnit.MILLISECONDS)?.run()
            while (true) (tasks.poll() ?: break).run()
            scene.render(canvas, System.nanoTime())
        }

        override fun close() = scene.close()
    }

    private companion object {
        const val TIMEOUT_NS = 30_000_000_000L
        const val TAP_RETRY_NS = 2_000_000_000L
        val dummyAwtSource: Component = object : Component() {}
    }
}
