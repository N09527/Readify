package com.inkflow.reader.engine

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.inkflow.reader.data.FontManager
import com.inkflow.reader.desktop.ui.LocalAnimationsEnabled
import com.inkflow.reader.desktop.ui.ReadifyMotionTokens
import com.inkflow.reader.desktop.ui.readerThemeBackground
import com.inkflow.reader.model.PageTurnAnimation
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.TapAction
import com.inkflow.reader.model.WritingMode
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Shared realistic spine crease & gradient shadow for both Text Dual-Page and Comic Dual-Page spreads.
 */
@Composable
fun SpineShadowOverlay(
    showSpineShadow: Boolean,
    eInkMode: Boolean,
    backgroundColor: Color,
    spineFractionX: Float = 0.5f,
    modifier: Modifier = Modifier
) {
    if (!showSpineShadow && !eInkMode) return
    Canvas(modifier = modifier.fillMaxSize()) {
        val spineX = size.width * spineFractionX.coerceIn(0.05f, 0.95f)
        if (showSpineShadow && !eInkMode) {
            drawCenterSpineOnScope(spineX, size.height, density, backgroundColor)
        } else if (eInkMode) {
            drawLine(
                color = Color(0xFFCCCCCC),
                start = Offset(spineX, 24f),
                end = Offset(spineX, (size.height - 24f).coerceAtLeast(24f)),
                strokeWidth = 1f * density
            )
        }
    }
}

private fun DrawScope.drawCenterSpineOnScope(
    centerX: Float,
    height: Float,
    density: Float,
    bgColor: Color
) {
    val isDark = bgColor.luminance() < 0.25f
    val leftShadowWidth = 28f * density
    val rightShadowWidth = 20f * density
    val maxDarkAlpha = if (isDark) 0.52f else 0.23f
    val midDarkAlpha = if (isDark) 0.18f else 0.08f

    drawRect(
        brush = Brush.horizontalGradient(
            0f to Color.Transparent,
            0.72f to Color.Black.copy(alpha = midDarkAlpha),
            1f to Color.Black.copy(alpha = maxDarkAlpha),
            startX = centerX - leftShadowWidth,
            endX = centerX
        ),
        topLeft = Offset(centerX - leftShadowWidth, 0f),
        size = Size(leftShadowWidth, height)
    )
    drawRect(
        brush = Brush.horizontalGradient(
            0f to Color.Black.copy(alpha = maxDarkAlpha * 0.85f),
            0.35f to Color.Black.copy(alpha = midDarkAlpha),
            1f to Color.Transparent,
            startX = centerX,
            endX = centerX + rightShadowWidth
        ),
        topLeft = Offset(centerX, 0f),
        size = Size(rightShadowWidth, height)
    )
    drawLine(
        color = Color.Black.copy(alpha = if (isDark) 0.62f else 0.28f),
        start = Offset(centerX, 0f),
        end = Offset(centerX, height),
        strokeWidth = 1f * density
    )
}

/**
 * Reusable interactive page-turn container supporting:
 *  - PageTurnAnimation.SIMULATION (realistic curl fold + cast shadow + page back)
 *  - PageTurnAnimation.SLIDE (horizontal translation)
 *  - PageTurnAnimation.NONE (instant switch)
 *  - 9-grid tap zones, horizontal drag gesture, and mouse wheel navigation!
 */
@Composable
fun InteractivePageTurnBox(
    stateKey: Any,
    animationMode: PageTurnAnimation,
    pageBackColor: Color,
    isRtlDirection: Boolean,
    tapZones: List<TapAction>,
    isDualPage: Boolean = false,
    showSpineShadow: Boolean = false,
    spineFractionX: Float = 0.5f,
    gestureEnabled: Boolean = true,
    enableWheelTurn: Boolean = true,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onToggleMenu: () -> Unit,
    onDoubleTap: ((Offset) -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val animationsEnabled = LocalAnimationsEnabled.current
    val effectiveAnimation = if (animationsEnabled) animationMode else PageTurnAnimation.NONE
    val scope = rememberCoroutineScope()
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    // Transition animation when stateKey changes (-1f..+1f -> 0f)
    val transitionProgress = remember { Animatable(0f) }
    var lastDirection by remember { mutableIntStateOf(1) } // +1 = forward, -1 = backward
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    var prevKey by remember { mutableStateOf(stateKey) }

    LaunchedEffect(stateKey, effectiveAnimation) {
        if (prevKey != stateKey) {
            prevKey = stateKey
            if (effectiveAnimation != PageTurnAnimation.NONE && boxSize.width > 40) {
                transitionProgress.snapTo(1f)
                transitionProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = ReadifyMotionTokens.PageTurnDesktopMs,
                        easing = FastOutSlowInEasing
                    )
                )
            } else {
                transitionProgress.snapTo(0f)
            }
        }
    }

    fun triggerPrev() {
        lastDirection = -1
        onPrevPage()
    }

    fun triggerNext() {
        lastDirection = 1
        onNextPage()
    }

    var wheelCooldownMs by remember { mutableLongStateOf(0L) }

    val widthF = boxSize.width.coerceAtLeast(1).toFloat()
    val dragFraction = (dragOffsetPx / widthF).coerceIn(-0.95f, 0.95f)

    // Slide offset calculation
    val slideTranslationX = when {
        abs(dragOffsetPx) > 1f && effectiveAnimation != PageTurnAnimation.NONE -> dragOffsetPx
        effectiveAnimation == PageTurnAnimation.SLIDE && transitionProgress.value > 0.001f -> {
            val sign = if (isRtlDirection) {
                if (lastDirection > 0) -1f else 1f
            } else {
                if (lastDirection > 0) 1f else -1f
            }
            sign * transitionProgress.value * widthF * 0.45f
        }
        else -> 0f
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { boxSize = it }
            .pointerInput(enableWheelTurn, gestureEnabled) {
                if (!enableWheelTurn || !gestureEnabled) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Scroll) {
                            val change = event.changes.firstOrNull() ?: continue
                            // Ignore Ctrl+Wheel so zoom handlers can use Ctrl+Wheel
                            val isCtrlPressed = event.keyboardModifiers.isCtrlPressed
                            if (!isCtrlPressed) {
                                val deltaY = change.scrollDelta.y
                                val now = System.currentTimeMillis()
                                if (abs(deltaY) > 0.15f && now - wheelCooldownMs > 180L) {
                                    wheelCooldownMs = now
                                    if (deltaY > 0f) triggerNext() else triggerPrev()
                                    change.consume()
                                }
                            }
                        }
                    }
                }
            }
            .pointerInput(tapZones, gestureEnabled, isRtlDirection, onDoubleTap) {
                if (!gestureEnabled) return@pointerInput
                detectTapGestures(
                    onDoubleTap = onDoubleTap,
                    onTap = { pos ->
                        val w = size.width.coerceAtLeast(1)
                        val h = size.height.coerceAtLeast(1)
                        val col = ((pos.x / w) * 3f).toInt().coerceIn(0, 2)
                        val row = ((pos.y / h) * 3f).toInt().coerceIn(0, 2)
                        val zoneIdx = row * 3 + col
                        when (tapZones.getOrElse(zoneIdx) { TapAction.TOGGLE_MENU }) {
                            TapAction.PREV_PAGE -> triggerPrev()
                            TapAction.NEXT_PAGE -> triggerNext()
                            TapAction.TOGGLE_MENU -> onToggleMenu()
                        }
                    }
                )
            }
            .pointerInput(gestureEnabled, isRtlDirection, effectiveAnimation) {
                if (!gestureEnabled) return@pointerInput
                detectDragGestures(
                    onDragEnd = {
                        val threshold = size.width * 0.12f
                        val dragged = dragOffsetPx
                        dragOffsetPx = 0f
                        if (abs(dragged) >= threshold) {
                            // Swiping left (dragged < 0): LTR -> Next, RTL -> Prev (unless natural swipe)
                            if (isRtlDirection) {
                                if (dragged > 0f) triggerNext() else triggerPrev()
                            } else {
                                if (dragged < 0f) triggerNext() else triggerPrev()
                            }
                        }
                    },
                    onDragCancel = { dragOffsetPx = 0f },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        dragOffsetPx += dragAmount.x
                    }
                )
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = slideTranslationX
                },
            content = content
        )

        // Simulation page-curl visual overlay during drag or page transition
        val activeCurlProgress = when {
            effectiveAnimation != PageTurnAnimation.SIMULATION -> 0f
            abs(dragFraction) > 0.01f -> abs(dragFraction)
            transitionProgress.value > 0.01f -> transitionProgress.value * 0.65f
            else -> 0f
        }
        if (activeCurlProgress > 0.01f) {
            if (isDualPage && showSpineShadow) {
                val fromLeft = when {
                    abs(dragFraction) > 0.01f -> dragFraction > 0f
                    isRtlDirection -> lastDirection > 0
                    else -> lastDirection < 0
                }
                val flipProgress = when {
                    abs(dragFraction) > 0.01f -> abs(dragFraction).coerceIn(0f, 1f)
                    else -> (1f - transitionProgress.value).coerceIn(0.01f, 0.99f)
                }
                DualPageSpineFlipOverlay(
                    progress = flipProgress,
                    fromLeft = fromLeft,
                    spineFractionX = spineFractionX,
                    pageBackColor = pageBackColor
                )
            } else {
                val fromRightEdge = when {
                    abs(dragFraction) > 0.01f -> dragFraction < 0f
                    isRtlDirection -> lastDirection < 0
                    else -> lastDirection > 0
                }
                SimulationCurlOverlay(
                    progress = activeCurlProgress.coerceIn(0f, 0.96f),
                    fromRightEdge = fromRightEdge,
                    pageBackColor = pageBackColor
                )
            }
        }
    }
}

/**
 * Dual-page flip overlay hinged strictly at the book spine axis [spineFractionX].
 * Note: Compose Desktop 1.7.3 single-tree container does not retain previous-spread offscreen bitmaps,
 * so the turning leaf renders a paper-back plane with continuous cast shadow pinned at spineX.
 */
@Composable
private fun DualPageSpineFlipOverlay(
    progress: Float,
    fromLeft: Boolean,
    spineFractionX: Float,
    pageBackColor: Color
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val spineX = w * spineFractionX.coerceIn(0.05f, 0.95f)
        val frame = SpineFlipGeometry.computeFrame(progress, w, h, spineX, fromLeft)

        // 1. Continuous cast shadow radiating from spineX onto the moving-leaf half
        val shadowW = frame.castShadowWidthPx
        if (frame.castShadowAlpha > 0.005f) {
            if (frame.isLeafOnRightSide) {
                val endX = (frame.spineX + shadowW).coerceAtMost(w)
                drawRect(
                    brush = Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = frame.castShadowAlpha),
                        1f to Color.Transparent,
                        startX = frame.spineX,
                        endX = endX
                    ),
                    topLeft = Offset(frame.spineX, 0f),
                    size = Size((endX - frame.spineX).coerceAtLeast(1f), h)
                )
            } else {
                val startX = (frame.spineX - shadowW).coerceAtLeast(0f)
                drawRect(
                    brush = Brush.horizontalGradient(
                        0f to Color.Transparent,
                        1f to Color.Black.copy(alpha = frame.castShadowAlpha),
                        startX = startX,
                        endX = frame.spineX
                    ),
                    topLeft = Offset(startX, 0f),
                    size = Size((frame.spineX - startX).coerceAtLeast(1f), h)
                )
            }
        }

        // 2. Hinged paper leaf strictly pinned to spineX (zero outer-edge tear)
        if (frame.leafWidthPx >= 1.5f) {
            val topY = frame.outerTopY.coerceIn(0f, h * 0.08f)
            val botY = frame.outerBottomY.coerceIn(h * 0.92f, h)
            val leafPath = Path().apply {
                moveTo(frame.spineX, 0f)
                lineTo(frame.outerX, topY)
                lineTo(frame.outerX, botY)
                lineTo(frame.spineX, h)
                close()
            }
            drawPath(path = leafPath, color = pageBackColor.copy(alpha = 0.88f))
            val clipLeft = if (frame.isLeafOnRightSide) frame.spineX else frame.outerX
            val clipRight = if (frame.isLeafOnRightSide) frame.outerX else frame.spineX
            if (frame.leafShadeAlpha > 0.005f && clipRight - clipLeft >= 1f) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = if (frame.isLeafOnRightSide) frame.leafShadeAlpha else 0f),
                        1f to Color.Black.copy(alpha = if (frame.isLeafOnRightSide) 0f else frame.leafShadeAlpha),
                        startX = clipLeft,
                        endX = clipRight
                    ),
                    topLeft = Offset(clipLeft, 0f),
                    size = Size(clipRight - clipLeft, h)
                )
            }
        }

        // 3. Persistent spine crease line anchored on spineX
        drawLine(
            color = Color.Black.copy(alpha = frame.creaseAlpha.coerceIn(0f, 0.85f)),
            start = Offset(frame.spineX, 0f),
            end = Offset(frame.spineX, h),
            strokeWidth = 1.25f * density
        )
    }
}

@Composable
private fun SimulationCurlOverlay(
    progress: Float,
    fromRightEdge: Boolean,
    pageBackColor: Color
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val curlSpan = w * progress * 0.68f
        val foldX = if (fromRightEdge) (w - curlSpan) else curlSpan
        val flapWidth = (curlSpan * 0.42f).coerceIn(18f, w * 0.28f)
        val shadowWidth = (curlSpan * 0.28f).coerceIn(14f, 68f)

        if (fromRightEdge) {
            // Cast shadow onto underlying page to the left of foldX
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to Color.Transparent,
                    1f to Color.Black.copy(alpha = 0.28f * (1f - progress * 0.4f)),
                    startX = (foldX - shadowWidth).coerceAtLeast(0f),
                    endX = foldX
                ),
                topLeft = Offset((foldX - shadowWidth).coerceAtLeast(0f), 0f),
                size = Size(shadowWidth, h)
            )
            // Curved page-back polygon
            val path = Path().apply {
                moveTo(foldX, 0f)
                quadraticTo(foldX + flapWidth * 1.12f, h * 0.5f, foldX, h)
                lineTo((foldX + flapWidth).coerceAtMost(w), h)
                quadraticTo((foldX + flapWidth * 1.18f).coerceAtMost(w), h * 0.5f, (foldX + flapWidth).coerceAtMost(w), 0f)
                close()
            }
            drawPath(path = path, color = pageBackColor)
            // Crease highlight & inner shadow on page back
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to Color.White.copy(alpha = 0.35f),
                    0.3f to pageBackColor,
                    1f to Color.Black.copy(alpha = 0.16f),
                    startX = foldX,
                    endX = (foldX + flapWidth).coerceAtMost(w)
                ),
                topLeft = Offset(foldX, 0f),
                size = Size(flapWidth.coerceAtMost(w - foldX), h)
            )
        } else {
            val foldClamped = foldX.coerceIn(0f, w)
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 0.28f * (1f - progress * 0.4f)),
                    1f to Color.Transparent,
                    startX = foldClamped,
                    endX = (foldClamped + shadowWidth).coerceAtMost(w)
                ),
                topLeft = Offset(foldClamped, 0f),
                size = Size(shadowWidth.coerceAtMost(w - foldClamped), h)
            )
            val leftStart = (foldClamped - flapWidth).coerceAtLeast(0f)
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 0.16f),
                    0.7f to pageBackColor,
                    1f to Color.White.copy(alpha = 0.35f),
                    startX = leftStart,
                    endX = foldClamped
                ),
                topLeft = Offset(leftStart, 0f),
                size = Size(foldClamped - leftStart, h)
            )
        }
    }
}

/**
 * Native Compose Desktop Canvas spread renderer for Horizontal & Vertical CJK typography.
 */
@Composable
fun TextSpreadCanvas(
    settings: ReaderSettings,
    systemDark: Boolean,
    bookTitle: String,
    chapterTitle: String,
    firstPage: PageContent?,
    secondPage: PageContent?,
    totalPagesInChapter: Int,
    chapterIndex: Int,
    totalChapters: Int,
    overallProgressPercent: Int = 0,
    modifier: Modifier = Modifier
) {
    val textMeasurer = rememberTextMeasurer(cacheSize = 2048)
    val densityObj = LocalDensity.current
    val resolvedTheme = settings.resolveReaderTheme(systemDark)
    val bgColor = Color(resolvedTheme.bgColor)
    val textColor = Color(resolvedTheme.textColor)
    val subTextColor = Color(resolvedTheme.subTextColor)
    val fontFamily = remember(settings.customFontPath) {
        FontManager.resolveComposeFontFamily(settings.customFontPath)
    }

    val bodyStyle = remember(
        settings.fontSizeSp,
        settings.fontBold,
        settings.letterSpacingEm,
        settings.writingMode,
        textColor,
        fontFamily
    ) {
        TextStyle(
            color = textColor,
            fontSize = settings.fontSizeSp.sp,
            fontWeight = if (settings.fontBold) FontWeight.SemiBold else FontWeight.Normal,
            fontFamily = fontFamily,
            letterSpacing = if (settings.writingMode == WritingMode.HORIZONTAL) {
                (settings.fontSizeSp * settings.letterSpacingEm).sp
            } else 0.sp
        )
    }

    val titleStyle = remember(bodyStyle) {
        bodyStyle.copy(fontWeight = FontWeight.Bold)
    }

    val headerStyle = remember(subTextColor, fontFamily) {
        TextStyle(
            color = subTextColor,
            fontSize = 12.sp,
            fontFamily = fontFamily
        )
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .readerThemeBackground(resolvedTheme)
    ) {
        val widthPx = size.width.toInt().coerceAtLeast(1)
        val heightPx = size.height.toInt().coerceAtLeast(1)
        val dens = densityObj.density
        val fontSizePx = settings.fontSizeSp * dens
        val metrics = ReaderLayoutMetrics.compute(widthPx, heightPx, dens, settings)

        if (!metrics.isDualPage) {
            firstPage?.let { page ->
                drawPageTextContent(
                    textMeasurer = textMeasurer,
                    page = page,
                    rect = metrics.singleRect,
                    settings = settings,
                    fontSizePx = fontSizePx,
                    bodyStyle = bodyStyle,
                    titleStyle = titleStyle
                )
            }
            val pageLabel = if (firstPage != null) "${firstPage.pageIndex + 1} / $totalPagesInChapter" else ""
            drawSpreadHeaderFooter(
                textMeasurer = textMeasurer,
                headerStyle = headerStyle,
                width = size.width,
                height = size.height,
                density = dens,
                marginH = metrics.effectiveMarginH,
                marginV = metrics.effectiveMarginV,
                bookTitle = bookTitle,
                chapterTitle = chapterTitle,
                pageLabel = pageLabel,
                chapterProgress = "${chapterIndex + 1}/$totalChapters 章",
                totalProgressLabel = "${overallProgressPercent.coerceIn(0, 100)}%",
                isDualPage = false,
                writingMode = settings.writingMode
            )
        } else {
            val spineX = SpineFlipGeometry.computeGutterSpineX(metrics.leftRect.right, metrics.rightRect.left)
            when (settings.writingMode) {
                WritingMode.HORIZONTAL -> {
                    firstPage?.let {
                        drawPageTextContent(textMeasurer, it, metrics.leftRect, settings, fontSizePx, bodyStyle, titleStyle)
                    }
                    secondPage?.let {
                        drawPageTextContent(textMeasurer, it, metrics.rightRect, settings, fontSizePx, bodyStyle, titleStyle)
                    }
                }
                WritingMode.VERTICAL -> {
                    firstPage?.let {
                        drawPageTextContent(textMeasurer, it, metrics.rightRect, settings, fontSizePx, bodyStyle, titleStyle)
                    }
                    secondPage?.let {
                        drawPageTextContent(textMeasurer, it, metrics.leftRect, settings, fontSizePx, bodyStyle, titleStyle)
                    }
                }
            }

            if (settings.effectiveSpineShadow) {
                drawCenterSpineOnScope(spineX, size.height, dens, bgColor)
            } else if (settings.eInkMode) {
                drawLine(
                    color = Color(0xFFCCCCCC),
                    start = Offset(spineX, metrics.effectiveMarginV),
                    end = Offset(spineX, size.height - metrics.effectiveMarginV),
                    strokeWidth = 1f * dens
                )
            }

            val pageLabel = when {
                firstPage != null && secondPage != null ->
                    "${firstPage.pageIndex + 1}-${secondPage.pageIndex + 1} / $totalPagesInChapter"
                firstPage != null ->
                    "${firstPage.pageIndex + 1} / $totalPagesInChapter"
                else -> ""
            }
            drawSpreadHeaderFooter(
                textMeasurer = textMeasurer,
                headerStyle = headerStyle,
                width = size.width,
                height = size.height,
                density = dens,
                marginH = metrics.effectiveMarginH,
                marginV = metrics.effectiveMarginV,
                bookTitle = bookTitle,
                chapterTitle = chapterTitle,
                pageLabel = pageLabel,
                chapterProgress = "${chapterIndex + 1}/$totalChapters 章",
                totalProgressLabel = "${overallProgressPercent.coerceIn(0, 100)}%",
                isDualPage = true,
                writingMode = settings.writingMode
            )
        }
    }
}

private fun DrawScope.drawPageTextContent(
    textMeasurer: TextMeasurer,
    page: PageContent,
    rect: FloatRect,
    settings: ReaderSettings,
    fontSizePx: Float,
    bodyStyle: TextStyle,
    titleStyle: TextStyle
) {
    clipRect(rect.left - fontSizePx * 0.5f, rect.top - fontSizePx * 0.5f, rect.right + fontSizePx * 0.5f, rect.bottom + fontSizePx * 0.5f) {
        when (settings.writingMode) {
            WritingMode.HORIZONTAL -> drawHorizontalLines(textMeasurer, page, rect, fontSizePx, bodyStyle, titleStyle)
            WritingMode.VERTICAL -> drawVerticalColumns(textMeasurer, page, rect, settings, fontSizePx, bodyStyle, titleStyle)
        }
    }
}

private fun DrawScope.drawHorizontalLines(
    textMeasurer: TextMeasurer,
    page: PageContent,
    rect: FloatRect,
    fontSizePx: Float,
    bodyStyle: TextStyle,
    titleStyle: TextStyle
) {
    val singleLineHeight = fontSizePx * 1.22f
    val extraScaleY = if (page.isFullPage && page.lines.size >= 2) {
        val slackY = (rect.height - page.usedSpanPx).coerceAtLeast(0f)
        if (slackY > 0.5f && slackY < singleLineHeight * 1.5f) {
            slackY / (page.lines.size - 1)
        } else 0f
    } else 0f

    for ((lineIdx, line) in page.lines.withIndex()) {
        val topY = rect.top + line.positionPx + extraScaleY * lineIdx
        if (topY > rect.bottom + 4f) break
        if (line.text.isEmpty()) continue

        val activeStyle = if (line.isTitleLine) titleStyle else bodyStyle
        val measured = textMeasurer.measure(line.text, style = activeStyle, softWrap = false, maxLines = 1)
        val naturalWidth = measured.size.width.toFloat()
        val slackX = rect.width - naturalWidth

        if (!line.isParagraphEnd && !line.isTitleLine && line.text.length >= 2 && slackX > 1f && slackX < fontSizePx * 2.8f) {
            val charLayouts = line.text.map { ch ->
                textMeasurer.measure(ch.toString(), style = activeStyle.copy(letterSpacing = 0.sp), softWrap = false, maxLines = 1)
            }
            val sumCharW = charLayouts.sumOf { it.size.width }.toFloat()
            val gap = (rect.width - sumCharW) / (line.text.length - 1).coerceAtLeast(1)
            var drawX = rect.left
            for (cl in charLayouts) {
                drawText(cl, topLeft = Offset(drawX, topY))
                drawX += cl.size.width + gap
            }
        } else {
            drawText(measured, topLeft = Offset(rect.left, topY))
        }
    }
}

private fun DrawScope.drawVerticalColumns(
    textMeasurer: TextMeasurer,
    page: PageContent,
    rect: FloatRect,
    settings: ReaderSettings,
    fontSizePx: Float,
    bodyStyle: TextStyle,
    titleStyle: TextStyle
) {
    val baseCharStepY = fontSizePx * (1.06f + settings.letterSpacingEm.coerceAtLeast(0f))
    val extraColGapX = if (page.isFullPage && page.lines.size >= 2) {
        val slackX = (rect.width - page.usedSpanPx).coerceAtLeast(0f)
        if (slackX > 0.5f && slackX < fontSizePx * settings.lineSpacingMultiplier * 1.4f) {
            slackX / (page.lines.size - 1)
        } else 0f
    } else 0f

    for ((colIdx, col) in page.lines.withIndex()) {
        val colRightX = rect.right - col.positionPx - extraColGapX * colIdx
        val colCenterX = colRightX - fontSizePx / 2f
        if (colCenterX < rect.left - fontSizePx * 0.3f) break

        val text = col.text
        if (text.isEmpty()) continue
        val activeStyle = if (col.isTitleLine) titleStyle else bodyStyle

        val charStepY = if (!col.isParagraphEnd && !col.isTitleLine && text.length >= 2) {
            val naturalH = (text.length - 1) * baseCharStepY + fontSizePx
            val slackY = rect.height - naturalH
            if (slackY > 0.5f && slackY < baseCharStepY * 1.6f) {
                baseCharStepY + slackY / (text.length - 1)
            } else baseCharStepY
        } else baseCharStepY

        var charCenterY = rect.top + fontSizePx / 2f
        for (rawCh in text) {
            if (rawCh != '\u3000' && rawCh != ' ') {
                val ch = VerticalPunctuationHelper.mapForVertical(rawCh)
                val layout = textMeasurer.measure(ch.toString(), style = activeStyle, softWrap = false, maxLines = 1)
                val gw = layout.size.width.toFloat()
                val gh = layout.size.height.toFloat()

                if (VerticalPunctuationHelper.shouldRotate90InVertical(rawCh)) {
                    withTransform({
                        rotate(degrees = 90f, pivot = Offset(colCenterX, charCenterY))
                    }) {
                        drawText(layout, topLeft = Offset(colCenterX - gw / 2f, charCenterY - gh / 2f))
                    }
                } else if (VerticalPunctuationHelper.needsTopRightShift(rawCh)) {
                    drawText(
                        layout,
                        topLeft = Offset(
                            colCenterX - gw / 2f + fontSizePx * 0.24f,
                            charCenterY - gh / 2f - fontSizePx * 0.20f
                        )
                    )
                } else {
                    drawText(layout, topLeft = Offset(colCenterX - gw / 2f, charCenterY - gh / 2f))
                }
            }
            charCenterY += charStepY
        }
    }
}

private fun DrawScope.drawSpreadHeaderFooter(
    textMeasurer: TextMeasurer,
    headerStyle: TextStyle,
    width: Float,
    height: Float,
    density: Float,
    marginH: Float,
    marginV: Float,
    bookTitle: String,
    chapterTitle: String,
    pageLabel: String,
    chapterProgress: String,
    totalProgressLabel: String,
    isDualPage: Boolean,
    writingMode: WritingMode
) {
    val topY = (marginV * 0.45f).coerceAtLeast(4f * density)
    val bottomY = (height - (marginV * 0.45f).coerceAtLeast(4f * density) - 15f * density).coerceAtLeast(topY + 18f)
    val availW = (width - 2f * marginH).coerceAtLeast(40f)
    val widthDp = width / density.coerceAtLeast(0.5f)

    if (widthDp < 360f) {
        // Ultra-compact narrow window: show single clean header & single clean footer without overlap
        val compactTop = chapterTitle.ifBlank { bookTitle }.let { if (it.length > 14) it.take(14) + "…" else it }
        if (compactTop.isNotBlank()) {
            val m = textMeasurer.measure(compactTop, style = headerStyle, maxLines = 1)
            drawText(m, topLeft = Offset(marginH, topY))
        }
        val compactBottom = buildList {
            if (chapterProgress.isNotBlank()) add(chapterProgress)
            if (totalProgressLabel.isNotBlank()) add(totalProgressLabel)
            if (pageLabel.isNotBlank()) add(pageLabel)
        }.joinToString(" · ")
        if (compactBottom.isNotBlank()) {
            val m = textMeasurer.measure(compactBottom, style = headerStyle, maxLines = 1)
            drawText(m, topLeft = Offset(((width - m.size.width) / 2f).coerceAtLeast(marginH), bottomY))
        }
        return
    }

    val maxChars = ((availW / (13f * density)).toInt() / 2 - 2).coerceIn(6, 28)
    val truncatedTitle = if (bookTitle.length > maxChars) bookTitle.take(maxChars) + "…" else bookTitle
    val truncatedChapter = if (chapterTitle.length > maxChars) chapterTitle.take(maxChars) + "…" else chapterTitle

    val leftHeaderText = if (isDualPage && writingMode == WritingMode.VERTICAL) truncatedChapter else truncatedTitle
    val rightHeaderText = if (isDualPage && writingMode == WritingMode.VERTICAL) truncatedTitle else truncatedChapter

    if (leftHeaderText.isNotBlank()) {
        val m = textMeasurer.measure(leftHeaderText, style = headerStyle, maxLines = 1)
        drawText(m, topLeft = Offset(marginH, topY))
    }
    if (rightHeaderText.isNotBlank()) {
        val m = textMeasurer.measure(rightHeaderText, style = headerStyle, maxLines = 1)
        drawText(m, topLeft = Offset((width - marginH - m.size.width).coerceAtLeast(marginH), topY))
    }
    if (chapterProgress.isNotBlank()) {
        val m = textMeasurer.measure(chapterProgress, style = headerStyle, maxLines = 1)
        drawText(m, topLeft = Offset(marginH, bottomY))
    }
    if (totalProgressLabel.isNotBlank()) {
        val m = textMeasurer.measure(totalProgressLabel, style = headerStyle, maxLines = 1)
        drawText(m, topLeft = Offset(((width - m.size.width) / 2f).coerceAtLeast(marginH), bottomY))
    }
    if (pageLabel.isNotBlank()) {
        val m = textMeasurer.measure(pageLabel, style = headerStyle, maxLines = 1)
        drawText(m, topLeft = Offset((width - marginH - m.size.width).coerceAtLeast(marginH), bottomY))
    }
}
