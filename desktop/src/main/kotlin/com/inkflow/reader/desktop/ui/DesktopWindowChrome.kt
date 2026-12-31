package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import java.awt.Cursor
import java.awt.Frame
import java.awt.MouseInfo
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window as AwtWindow
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.KeyEvent as AwtKeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.event.WindowStateListener
import java.beans.PropertyChangeListener
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.math.roundToInt

internal val DesktopTitleBarHeight: Dp = 36.dp
internal const val DESKTOP_MIN_WINDOW_WIDTH = 280
internal const val DESKTOP_MIN_WINDOW_HEIGHT = 320

internal enum class WindowResizeEdge(val awtCursorType: Int) {
    LEFT(Cursor.W_RESIZE_CURSOR),
    RIGHT(Cursor.E_RESIZE_CURSOR),
    TOP(Cursor.N_RESIZE_CURSOR),
    BOTTOM(Cursor.S_RESIZE_CURSOR),
    TOP_LEFT(Cursor.NW_RESIZE_CURSOR),
    TOP_RIGHT(Cursor.NE_RESIZE_CURSOR),
    BOTTOM_LEFT(Cursor.SW_RESIZE_CURSOR),
    BOTTOM_RIGHT(Cursor.SE_RESIZE_CURSOR),
}

internal data class WindowBoundsRect(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
) {
    fun toAwtRectangle(): Rectangle = Rectangle(x, y, width, height)

    companion object {
        fun fromAwt(rect: Rectangle): WindowBoundsRect = WindowBoundsRect(rect.x, rect.y, rect.width, rect.height)
    }
}

internal data class TitleBarLayoutSpec(
    val showIcon: Boolean,
    val showVersion: Boolean,
    val buttonWidthDp: Int,
)

/** Adapts title bar density cleanly down to the 280dp minimum window width. */
internal fun resolveTitleBarLayout(windowWidthDp: Float): TitleBarLayoutSpec = when {
    windowWidthDp < 320f -> TitleBarLayoutSpec(showIcon = true, showVersion = false, buttonWidthDp = 38)
    windowWidthDp < 390f -> TitleBarLayoutSpec(showIcon = true, showVersion = false, buttonWidthDp = 42)
    else -> TitleBarLayoutSpec(showIcon = true, showVersion = true, buttonWidthDp = 44)
}

/**
 * Computes resized window bounds in screen coordinates while keeping the opposite edge anchored
 * when hitting [minWidth] / [minHeight].
 */
internal fun computeResizedWindowBounds(
    start: WindowBoundsRect,
    edge: WindowResizeEdge,
    deltaX: Int,
    deltaY: Int,
    minWidth: Int = DESKTOP_MIN_WINDOW_WIDTH,
    minHeight: Int = DESKTOP_MIN_WINDOW_HEIGHT,
): WindowBoundsRect {
    var left = start.x
    var top = start.y
    var right = start.x + start.width
    var bottom = start.y + start.height

    val resizesLeft = edge == WindowResizeEdge.LEFT || edge == WindowResizeEdge.TOP_LEFT || edge == WindowResizeEdge.BOTTOM_LEFT
    val resizesRight = edge == WindowResizeEdge.RIGHT || edge == WindowResizeEdge.TOP_RIGHT || edge == WindowResizeEdge.BOTTOM_RIGHT
    val resizesTop = edge == WindowResizeEdge.TOP || edge == WindowResizeEdge.TOP_LEFT || edge == WindowResizeEdge.TOP_RIGHT
    val resizesBottom = edge == WindowResizeEdge.BOTTOM || edge == WindowResizeEdge.BOTTOM_LEFT || edge == WindowResizeEdge.BOTTOM_RIGHT

    if (resizesLeft) {
        left = (start.x + deltaX).coerceAtMost(right - minWidth)
    }
    if (resizesRight) {
        right = (start.x + start.width + deltaX).coerceAtLeast(left + minWidth)
    }
    if (resizesTop) {
        top = (start.y + deltaY).coerceAtMost(bottom - minHeight)
    }
    if (resizesBottom) {
        bottom = (start.y + start.height + deltaY).coerceAtLeast(top + minHeight)
    }

    return WindowBoundsRect(
        x = left,
        y = top,
        width = right - left,
        height = bottom - top,
    )
}

/** Computes floating bounds when tearing a maximized window off the top edge via drag. */
internal fun computeRestoredBoundsForDrag(
    cursorScreenX: Int,
    cursorScreenY: Int,
    floatingWidth: Int,
    floatingHeight: Int,
    grabFractionX: Float,
    grabOffsetY: Int = 18,
    minWidth: Int = DESKTOP_MIN_WINDOW_WIDTH,
    minHeight: Int = DESKTOP_MIN_WINDOW_HEIGHT,
): WindowBoundsRect {
    val w = floatingWidth.coerceAtLeast(minWidth)
    val h = floatingHeight.coerceAtLeast(minHeight)
    val clampedFrac = grabFractionX.coerceIn(0.1f, 0.9f)
    val newX = cursorScreenX - (w * clampedFrac).roundToInt()
    val newY = cursorScreenY - grabOffsetY.coerceIn(6, 30)
    return WindowBoundsRect(x = newX, y = newY, width = w, height = h)
}

/** Computes usable maximized bounds excluding taskbar / dock insets on the current screen. */
internal fun computeUsableMaximizedBounds(
    screenBounds: WindowBoundsRect,
    insetTop: Int,
    insetLeft: Int,
    insetBottom: Int,
    insetRight: Int,
): WindowBoundsRect {
    val x = screenBounds.x + insetLeft.coerceAtLeast(0)
    val y = screenBounds.y + insetTop.coerceAtLeast(0)
    val width = (screenBounds.width - insetLeft.coerceAtLeast(0) - insetRight.coerceAtLeast(0)).coerceAtLeast(DESKTOP_MIN_WINDOW_WIDTH)
    val height = (screenBounds.height - insetTop.coerceAtLeast(0) - insetBottom.coerceAtLeast(0)).coerceAtLeast(DESKTOP_MIN_WINDOW_HEIGHT)
    return WindowBoundsRect(x = x, y = y, width = width, height = height)
}

/** Returns true for Alt+Space (window system menu shortcut), excluding Ctrl/Meta chords. */
internal fun isWindowSystemMenuShortcut(event: KeyEvent): Boolean =
    event.type == KeyEventType.KeyDown &&
        event.key == Key.Spacebar &&
        event.isAltPressed &&
        !event.isCtrlPressed &&
        !event.isMetaPressed

/**
 * Returns true for the character-typed space emitted alongside Alt+Space
 * (AWT `KEY_TYPED` with `' '` while Alt is pressed, excluding Ctrl/Meta chords).
 * Consuming it at the window preview layer keeps focused text fields from inserting
 * a stray space after opening the system menu.
 */
internal fun isWindowSystemMenuTypedSpace(event: KeyEvent): Boolean {
    if (!event.isAltPressed || event.isCtrlPressed || event.isMetaPressed) return false
    val awt = event.awtEventOrNull
    return if (awt != null) {
        awt.id == AwtKeyEvent.KEY_TYPED && awt.keyChar == ' '
    } else {
        event.type == KeyEventType.Unknown && event.utf16CodePoint == ' '.code
    }
}

/** Returns true for Alt+Left (desktop back navigation shortcut), excluding Ctrl/Meta chords. */
internal fun isWindowBackShortcut(event: KeyEvent): Boolean =
    event.type == KeyEventType.KeyDown &&
        event.key == Key.DirectionLeft &&
        event.isAltPressed &&
        !event.isCtrlPressed &&
        !event.isMetaPressed

/**
 * Window-level preview key handler reserved for shortcuts that must beat focused inputs and readers:
 * - Alt+Space opens the system menu on `KeyDown` and consumes the paired `KEY_TYPED` space.
 *
 * Alt+Left is intentionally handled later in [handleWindowKeyEvent] so focused text fields and
 * open modal dialogs receive it first without leaving the current screen.
 */
internal fun handleWindowPreviewKeyEvent(
    event: KeyEvent,
    onOpenSystemMenu: () -> Unit,
): Boolean = when {
    isWindowSystemMenuShortcut(event) -> {
        onOpenSystemMenu()
        true
    }
    isWindowSystemMenuTypedSpace(event) -> true
    else -> false
}

/**
 * Window-level bubble key handler invoked only after focused inputs, dialogs, and screens
 * have declined the key event:
 * - Alt+Left invokes global back navigation when no input/dialog consumed it and [isModalOpen] is false.
 * - Escape (without Alt) invokes global back navigation when [allowEscapeBack] is true.
 */
internal fun handleWindowKeyEvent(
    event: KeyEvent,
    allowEscapeBack: Boolean,
    onNavigateBack: () -> Boolean,
    isModalOpen: Boolean = false,
): Boolean = when {
    isWindowBackShortcut(event) -> if (isModalOpen) false else onNavigateBack()
    event.type == KeyEventType.KeyDown &&
        event.key == Key.Escape &&
        !event.isAltPressed &&
        allowEscapeBack -> onNavigateBack()
    else -> false
}

/** Tracks active in-window modal dialogs so window-level Alt+Left never closes the screen behind them. */
internal class DesktopModalGuard {
    var openCount by mutableIntStateOf(0)
        private set

    val isAnyModalOpen: Boolean
        get() = openCount > 0

    fun enter() {
        openCount += 1
    }

    fun exit() {
        openCount = (openCount - 1).coerceAtLeast(0)
    }
}

internal val LocalDesktopModalGuard = staticCompositionLocalOf<DesktopModalGuard?> { null }

@Composable
internal fun TrackDesktopModalOpen() {
    val guard = LocalDesktopModalGuard.current ?: return
    DisposableEffect(guard) {
        guard.enter()
        onDispose { guard.exit() }
    }
}

/** Returns true when a Spacebar press should turn a reader page (Alt+Space belongs to the window menu). */
internal fun shouldTurnPageOnSpace(event: KeyEvent): Boolean =
    event.type == KeyEventType.KeyDown &&
        event.key == Key.Spacebar &&
        !event.isAltPressed

private fun AwtWindow.isFloatingFrame(): Boolean {
    val frame = this as? Frame ?: return false
    return (frame.extendedState and (Frame.MAXIMIZED_BOTH or Frame.ICONIFIED)) == 0
}

/** Applies the usable work area to an undecorated AWT Frame so maximizing avoids covering the taskbar. */
internal fun applyMaximizedWorkArea(window: AwtWindow) {
    val frame = window as? Frame ?: return
    val gc = window.graphicsConfiguration ?: return
    val insets = runCatching { Toolkit.getDefaultToolkit().getScreenInsets(gc) }.getOrNull() ?: return
    val usable = computeUsableMaximizedBounds(
        screenBounds = WindowBoundsRect.fromAwt(gc.bounds),
        insetTop = insets.top,
        insetLeft = insets.left,
        insetBottom = insets.bottom,
        insetRight = insets.right,
    ).toAwtRectangle()
    if (frame.maximizedBounds != usable) {
        frame.maximizedBounds = usable
    }
}

/**
 * Keeps [Frame.maximizedBounds] aligned with the active display configuration and taskbar insets
 * across monitor changes, moves/resizes, window reactivation, deiconify, and maximize transitions.
 * Returns a cleanup callback to detach all AWT listeners on dispose.
 */
internal fun installMaximizedWorkAreaListener(window: AwtWindow): () -> Unit {
    val frame = window as? Frame ?: return {}
    applyMaximizedWorkArea(frame)

    val gcListener = PropertyChangeListener {
        applyMaximizedWorkArea(frame)
    }
    val componentListener = object : ComponentAdapter() {
        override fun componentMoved(e: ComponentEvent?) {
            if (frame.isFloatingFrame()) applyMaximizedWorkArea(frame)
        }

        override fun componentResized(e: ComponentEvent?) {
            if (frame.isFloatingFrame()) applyMaximizedWorkArea(frame)
        }
    }
    val windowListener = object : WindowAdapter() {
        override fun windowActivated(e: WindowEvent?) {
            if (frame.isFloatingFrame()) applyMaximizedWorkArea(frame)
        }

        override fun windowDeiconified(e: WindowEvent?) {
            if (frame.isFloatingFrame()) applyMaximizedWorkArea(frame)
        }
    }
    val windowStateListener = WindowStateListener { e ->
        val enteringMaximized = (e.newState and Frame.MAXIMIZED_BOTH) != 0 &&
            (e.oldState and Frame.MAXIMIZED_BOTH) == 0
        if (enteringMaximized) {
            applyMaximizedWorkArea(frame)
        }
    }

    frame.addPropertyChangeListener("graphicsConfiguration", gcListener)
    frame.addComponentListener(componentListener)
    frame.addWindowListener(windowListener)
    frame.addWindowStateListener(windowStateListener)
    return {
        frame.removePropertyChangeListener("graphicsConfiguration", gcListener)
        frame.removeComponentListener(componentListener)
        frame.removeWindowListener(windowListener)
        frame.removeWindowStateListener(windowStateListener)
    }
}

private fun toggleMaximizeRestore(
    window: AwtWindow,
    windowState: WindowState,
    lastFloatingBounds: WindowBoundsRect?,
    onSaveFloatingBounds: (WindowBoundsRect) -> Unit,
) {
    if (windowState.placement == WindowPlacement.Maximized) {
        windowState.placement = WindowPlacement.Floating
        lastFloatingBounds?.let { prev ->
            SwingUtilities.invokeLater {
                window.setBounds(prev.x, prev.y, prev.width, prev.height)
            }
        }
    } else {
        onSaveFloatingBounds(WindowBoundsRect.fromAwt(window.bounds))
        applyMaximizedWorkArea(window)
        windowState.placement = WindowPlacement.Maximized
    }
}

internal enum class CaptionGlyph {
    MINIMIZE,
    MAXIMIZE,
    RESTORE,
    CLOSE,
}

@Composable
internal fun WindowCaptionButton(
    glyph: CaptionGlyph,
    label: String,
    widthDp: Dp,
    isClose: Boolean,
    eInkMode: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val latestOnClick by rememberUpdatedState(onClick)

    val bgColor = when {
        isClose && eInkMode && (pressed || hovered) -> Color.Black
        isClose && pressed -> Color(0xFFB3261E)
        isClose && hovered -> Color(0xFFC42B1C)
        eInkMode && pressed -> Color.Black.copy(alpha = 0.16f)
        eInkMode && hovered -> Color.Black.copy(alpha = 0.08f)
        pressed -> cs.onSurface.copy(alpha = 0.14f)
        hovered -> cs.onSurface.copy(alpha = 0.08f)
        else -> Color.Transparent
    }
    val fgColor = when {
        isClose && (hovered || pressed) -> Color.White
        eInkMode -> Color.Black
        else -> cs.onSurface
    }

    // Use non-focusing pointer handling instead of .clickable so window chrome buttons
    // never steal keyboard focus away from the active reader view.
    Box(
        modifier = Modifier
            .width(widthDp)
            .fillMaxHeight()
            .background(bgColor)
            .focusProperties { canFocus = false }
            .hoverable(interactionSource)
            .pointerHoverIcon(PointerIcon.Default)
            .semantics {
                contentDescription = label
                role = Role.Button
                onClick(label = label) {
                    latestOnClick()
                    true
                }
            }
            .pointerInput(interactionSource) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val isAllowedDown = currentEvent.buttons.isPrimaryPressed || down.type != PointerType.Mouse
                    if (!isAllowedDown) {
                        return@awaitEachGesture
                    }
                    down.consume()
                    val press = PressInteraction.Press(down.position)
                    interactionSource.tryEmit(press)
                    val up = waitForUpOrCancellation()
                    if (up != null) {
                        up.consume()
                        interactionSource.tryEmit(PressInteraction.Release(press))
                        latestOnClick()
                    } else {
                        interactionSource.tryEmit(PressInteraction.Cancel(press))
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(10.dp)) {
            val strokeW = (if (eInkMode) 1.35f else 1.1f) * density
            val stroke = Stroke(width = strokeW, cap = StrokeCap.Square)
            when (glyph) {
                CaptionGlyph.MINIMIZE -> {
                    val y = size.height * 0.52f
                    drawLine(
                        color = fgColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = strokeW,
                        cap = StrokeCap.Square,
                    )
                }
                CaptionGlyph.MAXIMIZE -> {
                    val inset = strokeW * 0.5f
                    drawRect(
                        color = fgColor,
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - strokeW, size.height - strokeW),
                        style = stroke,
                    )
                }
                CaptionGlyph.RESTORE -> {
                    val offset = size.width * 0.22f
                    val boxSize = size.width - offset - strokeW
                    val inset = strokeW * 0.5f
                    // Back square (top-right)
                    drawLine(
                        color = fgColor,
                        start = Offset(offset + inset, inset),
                        end = Offset(size.width - inset, inset),
                        strokeWidth = strokeW,
                    )
                    drawLine(
                        color = fgColor,
                        start = Offset(size.width - inset, inset),
                        end = Offset(size.width - inset, boxSize + inset),
                        strokeWidth = strokeW,
                    )
                    // Front square (bottom-left)
                    drawRect(
                        color = fgColor,
                        topLeft = Offset(inset, offset + inset),
                        size = Size(boxSize, boxSize),
                        style = stroke,
                    )
                }
                CaptionGlyph.CLOSE -> {
                    val inset = strokeW * 0.45f
                    drawLine(
                        color = fgColor,
                        start = Offset(inset, inset),
                        end = Offset(size.width - inset, size.height - inset),
                        strokeWidth = strokeW,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = fgColor,
                        start = Offset(size.width - inset, inset),
                        end = Offset(inset, size.height - inset),
                        strokeWidth = strokeW,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}

/**
 * Antigravity-inspired integrated desktop title bar replacing Windows native window chrome.
 * Supports smooth screen-coordinate dragging, drag-down unmaximize, double-click maximize/restore,
 * right-click / Alt+Space system menu fallback, and custom vector caption buttons.
 */
@Composable
internal fun DesktopTitleBar(
    window: AwtWindow,
    windowState: WindowState,
    appIconPainter: Painter?,
    showSystemMenu: Boolean,
    onShowSystemMenuChange: (Boolean) -> Unit,
    onCloseRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val isMaximized = windowState.placement == WindowPlacement.Maximized
    val appVersion = remember { resolveDesktopAppVersion() }
    var lastFloatingBounds by remember { mutableStateOf<WindowBoundsRect?>(null) }

    val bgColor = if (eInk) Color.White else cs.surfaceContainerLow
    val dividerColor = if (eInk) Color.Black else cs.outlineVariant
    val titleColor = if (eInk) Color.Black else cs.onSurface
    val versionColor = if (eInk) Color(0xFF222222) else cs.onSurfaceVariant

    val latestIsMaximized by rememberUpdatedState(isMaximized)
    val latestLastFloating by rememberUpdatedState(lastFloatingBounds)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(DesktopTitleBarHeight)
            .background(bgColor),
    ) {
        val layout = resolveTitleBarLayout(maxWidth.value)

        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left identity cluster + center drag zone
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val evt = awaitPointerEvent(PointerEventPass.Initial)
                                if (evt.type == PointerEventType.Press && evt.buttons.isSecondaryPressed) {
                                    onShowSystemMenuChange(true)
                                }
                            }
                        }
                    }
                    .pointerInput(window) {
                        detectTapGestures(
                            onDoubleTap = {
                                toggleMaximizeRestore(
                                    window = window,
                                    windowState = windowState,
                                    lastFloatingBounds = latestLastFloating,
                                    onSaveFloatingBounds = { lastFloatingBounds = it },
                                )
                            }
                        )
                    }
                    .pointerInput(window) {
                        var startCursorX = 0
                        var startCursorY = 0
                        var startWinBounds = WindowBoundsRect(0, 0, 1280, 840)
                        var startedMaximized = false
                        var restoredDuringDrag = false

                        detectDragGestures(
                            onDragStart = {
                                val pt = MouseInfo.getPointerInfo()?.location ?: return@detectDragGestures
                                startCursorX = pt.x
                                startCursorY = pt.y
                                startWinBounds = WindowBoundsRect.fromAwt(window.bounds)
                                startedMaximized = latestIsMaximized
                                restoredDuringDrag = false
                                if (!startedMaximized) {
                                    lastFloatingBounds = startWinBounds
                                }
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val pt = MouseInfo.getPointerInfo()?.location ?: return@detectDragGestures
                                val dx = pt.x - startCursorX
                                val dy = pt.y - startCursorY

                                if (startedMaximized && !restoredDuringDrag) {
                                    if (abs(dx) < 6 && abs(dy) < 6) return@detectDragGestures
                                    val saved = latestLastFloating ?: WindowBoundsRect(
                                        x = startWinBounds.x,
                                        y = startWinBounds.y,
                                        width = 1280.coerceAtMost(startWinBounds.width),
                                        height = 840.coerceAtMost(startWinBounds.height),
                                    )
                                    val grabFrac = (startCursorX - startWinBounds.x).toFloat() / startWinBounds.width.coerceAtLeast(1)
                                    val restored = computeRestoredBoundsForDrag(
                                        cursorScreenX = pt.x,
                                        cursorScreenY = pt.y,
                                        floatingWidth = saved.width,
                                        floatingHeight = saved.height,
                                        grabFractionX = grabFrac,
                                    )
                                    restoredDuringDrag = true
                                    startCursorX = pt.x
                                    startCursorY = pt.y
                                    startWinBounds = restored
                                    windowState.placement = WindowPlacement.Floating
                                    SwingUtilities.invokeLater {
                                        window.setBounds(restored.x, restored.y, restored.width, restored.height)
                                    }
                                } else {
                                    val nextX = startWinBounds.x + dx
                                    val nextY = startWinBounds.y + dy
                                    window.setLocation(nextX, nextY)
                                }
                            },
                            onDragEnd = {
                                if (!latestIsMaximized) {
                                    lastFloatingBounds = WindowBoundsRect.fromAwt(window.bounds)
                                    applyMaximizedWorkArea(window)
                                }
                            },
                        )
                    },
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (layout.showIcon && appIconPainter != null) {
                        Image(
                            painter = appIconPainter,
                            contentDescription = null,
                            modifier = Modifier
                                .size(16.dp)
                                .clip(RoundedCornerShape(3.dp)),
                        )
                    }
                    Text(
                        text = "Readify",
                        color = titleColor,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (layout.showVersion) {
                        Text(
                            text = "v$appVersion",
                            color = versionColor,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }

                // Application-level fallback for Alt+Space / right-click system menu on undecorated frames.
                DropdownMenu(
                    expanded = showSystemMenu,
                    onDismissRequest = { onShowSystemMenuChange(false) },
                ) {
                    DropdownMenuItem(
                        text = { Text("還原") },
                        enabled = isMaximized || windowState.isMinimized,
                        onClick = {
                            onShowSystemMenuChange(false)
                            if (windowState.isMinimized) {
                                windowState.isMinimized = false
                            } else if (isMaximized) {
                                toggleMaximizeRestore(window, windowState, lastFloatingBounds) { lastFloatingBounds = it }
                            }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("最小化") },
                        onClick = {
                            onShowSystemMenuChange(false)
                            windowState.isMinimized = true
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("最大化") },
                        enabled = !isMaximized,
                        onClick = {
                            onShowSystemMenuChange(false)
                            if (!isMaximized) {
                                toggleMaximizeRestore(window, windowState, lastFloatingBounds) { lastFloatingBounds = it }
                            }
                        },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("關閉") },
                        onClick = {
                            onShowSystemMenuChange(false)
                            onCloseRequest()
                        },
                    )
                }
            }

            // Right-aligned integrated caption buttons (minimize / maximize-restore / close)
            Row(modifier = Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                WindowCaptionButton(
                    glyph = CaptionGlyph.MINIMIZE,
                    label = "最小化",
                    widthDp = layout.buttonWidthDp.dp,
                    isClose = false,
                    eInkMode = eInk,
                    onClick = { windowState.isMinimized = true },
                )
                WindowCaptionButton(
                    glyph = if (isMaximized) CaptionGlyph.RESTORE else CaptionGlyph.MAXIMIZE,
                    label = if (isMaximized) "還原" else "最大化",
                    widthDp = layout.buttonWidthDp.dp,
                    isClose = false,
                    eInkMode = eInk,
                    onClick = {
                        toggleMaximizeRestore(
                            window = window,
                            windowState = windowState,
                            lastFloatingBounds = lastFloatingBounds,
                            onSaveFloatingBounds = { lastFloatingBounds = it },
                        )
                    },
                )
                WindowCaptionButton(
                    glyph = CaptionGlyph.CLOSE,
                    label = "關閉",
                    widthDp = layout.buttonWidthDp.dp,
                    isClose = true,
                    eInkMode = eInk,
                    onClick = onCloseRequest,
                )
            }
        }

        HorizontalDivider(
            modifier = Modifier.align(Alignment.BottomCenter),
            thickness = if (eInk) 1.25.dp else 1.dp,
            color = dividerColor,
        )
    }
}

/**
 * 8-direction edge and corner resize strips for undecorated floating windows,
 * using screen-space pointer coordinates so left/top edge drags never jitter.
 */
@Composable
internal fun BoxScope.WindowResizeHandles(
    window: AwtWindow,
    enabled: Boolean,
) {
    WindowResizeHandlesOverlay(
        enabled = enabled,
        currentBounds = { WindowBoundsRect.fromAwt(window.bounds) },
        onApplyBounds = { next -> window.setBounds(next.x, next.y, next.width, next.height) },
        pointerLocation = { MouseInfo.getPointerInfo()?.location?.let { it.x to it.y } },
    )
}

@Composable
internal fun BoxScope.WindowResizeHandlesOverlay(
    enabled: Boolean,
    currentBounds: () -> WindowBoundsRect,
    onApplyBounds: (WindowBoundsRect) -> Unit,
    pointerLocation: () -> Pair<Int, Int>?,
) {
    if (!enabled) return
    val latestCurrentBounds by rememberUpdatedState(currentBounds)
    val latestOnApplyBounds by rememberUpdatedState(onApplyBounds)
    val latestPointerLocation by rememberUpdatedState(pointerLocation)
    val edgeSize = 5.dp
    val topEdgeSize = 4.dp
    val cornerSize = 9.dp
    val topRightCornerSize = 6.dp

    @Composable
    fun ResizeZone(edge: WindowResizeEdge, modifier: Modifier) {
        Box(
            modifier = modifier
                .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(edge.awtCursorType)))
                .pointerInput(edge) {
                    var dragging = false
                    var startCursorX = 0
                    var startCursorY = 0
                    var startBounds = WindowBoundsRect(0, 0, 1280, 840)

                    detectDragGestures(
                        onDragStart = {
                            val pt = latestPointerLocation() ?: return@detectDragGestures
                            dragging = true
                            startCursorX = pt.first
                            startCursorY = pt.second
                            startBounds = latestCurrentBounds()
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                        onDrag = { change, _ ->
                            if (!dragging) return@detectDragGestures
                            change.consume()
                            val pt = latestPointerLocation() ?: return@detectDragGestures
                            val next = computeResizedWindowBounds(
                                start = startBounds,
                                edge = edge,
                                deltaX = pt.first - startCursorX,
                                deltaY = pt.second - startCursorY,
                            )
                            latestOnApplyBounds(next)
                        },
                    )
                },
        )
    }

    // Edges
    ResizeZone(WindowResizeEdge.LEFT, Modifier.align(Alignment.CenterStart).fillMaxHeight().width(edgeSize).padding(vertical = cornerSize))
    ResizeZone(WindowResizeEdge.RIGHT, Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(edgeSize).padding(vertical = cornerSize))
    ResizeZone(WindowResizeEdge.TOP, Modifier.align(Alignment.TopCenter).fillMaxWidth().height(topEdgeSize).padding(horizontal = cornerSize))
    ResizeZone(WindowResizeEdge.BOTTOM, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(edgeSize).padding(horizontal = cornerSize))

    // Corners (keep top-right slightly tighter so the Close button remains easy to click)
    ResizeZone(WindowResizeEdge.TOP_LEFT, Modifier.align(Alignment.TopStart).size(cornerSize))
    ResizeZone(WindowResizeEdge.TOP_RIGHT, Modifier.align(Alignment.TopEnd).size(topRightCornerSize))
    ResizeZone(WindowResizeEdge.BOTTOM_LEFT, Modifier.align(Alignment.BottomStart).size(cornerSize))
    ResizeZone(WindowResizeEdge.BOTTOM_RIGHT, Modifier.align(Alignment.BottomEnd).size(cornerSize))
}

/** Subtle outer 1dp frame when floating so an undecorated window keeps crisp edge separation without DWM shadow. */
@Composable
internal fun Modifier.floatingWindowBorder(isFloating: Boolean, eInkMode: Boolean): Modifier {
    if (!isFloating) return this
    val borderColor = if (eInkMode) Color.Black else MaterialTheme.colorScheme.outlineVariant
    return this.border(width = if (eInkMode) 1.25.dp else 1.dp, color = borderColor)
}
