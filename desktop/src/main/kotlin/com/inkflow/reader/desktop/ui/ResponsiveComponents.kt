package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ReaderTheme
import com.inkflow.reader.model.TapAction

/**
 * Pine Ink & Archival Paper (松墨青黛 · 典藏宣紙) — Cross-Platform Material 3 Color Schemes.
 */
val ReadifyLightScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF0D5C54),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD4EBE8),
    onPrimaryContainer = Color(0xFF062E2A),
    secondary = Color(0xFF4A635F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE6E4),
    onSecondaryContainer = Color(0xFF142623),
    tertiary = Color(0xFF9A5B25),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF7E5D0),
    onTertiaryContainer = Color(0xFF331B04),
    background = Color(0xFFFAF8F5),
    onBackground = Color(0xFF1B1F1E),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1B1F1E),
    surfaceVariant = Color(0xFFE5E0D8),
    onSurfaceVariant = Color(0xFF575E5C),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F1EC),
    surfaceContainer = Color(0xFFEDE9E2),
    surfaceContainerHigh = Color(0xFFE6E1D9),
    surfaceContainerHighest = Color(0xFFDFDAD0),
    outline = Color(0xFF878E8C),
    outlineVariant = Color(0xFFD6D2C9)
)

val ReadifyDarkScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFF5EC4B8),
    onPrimary = Color(0xFF042E29),
    primaryContainer = Color(0xFF124B45),
    onPrimaryContainer = Color(0xFFC6F0EA),
    secondary = Color(0xFFA8C4BF),
    onSecondary = Color(0xFF143531),
    secondaryContainer = Color(0xFF2B3E3B),
    onSecondaryContainer = Color(0xFFD4EAE6),
    tertiary = Color(0xFFE5B583),
    onTertiary = Color(0xFF442606),
    tertiaryContainer = Color(0xFF5E3C17),
    onTertiaryContainer = Color(0xFFFFDDB8),
    background = Color(0xFF111415),
    onBackground = Color(0xFFE3E6E5),
    surface = Color(0xFF181C1E),
    onSurface = Color(0xFFE3E6E5),
    surfaceVariant = Color(0xFF283032),
    onSurfaceVariant = Color(0xFF9AA3A1),
    surfaceContainerLowest = Color(0xFF0C0F10),
    surfaceContainerLow = Color(0xFF161A1C),
    surfaceContainer = Color(0xFF1D2225),
    surfaceContainerHigh = Color(0xFF252B2E),
    surfaceContainerHighest = Color(0xFF2E3539),
    outline = Color(0xFF6B7573),
    outlineVariant = Color(0xFF2E3638)
)

val ReadifySepiaScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF7D4E24),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEADBC4),
    onPrimaryContainer = Color(0xFF2E1A08),
    secondary = Color(0xFF6B5844),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE5D6BE),
    onSecondaryContainer = Color(0xFF261C10),
    tertiary = Color(0xFF8C4F19),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF2DFC4),
    onTertiaryContainer = Color(0xFF301803),
    background = Color(0xFFF5EFE0),
    onBackground = Color(0xFF3B2F23),
    surface = Color(0xFFEFE6D2),
    onSurface = Color(0xFF3B2F23),
    surfaceVariant = Color(0xFFE5D8BF),
    onSurfaceVariant = Color(0xFF756452),
    surfaceContainerLowest = Color(0xFFF9F4E8),
    surfaceContainerLow = Color(0xFFF3EBDA),
    surfaceContainer = Color(0xFFEAE0CA),
    surfaceContainerHigh = Color(0xFFE2D5BC),
    surfaceContainerHighest = Color(0xFFD9CAAE),
    outline = Color(0xFFB8A68E),
    outlineVariant = Color(0xFFD3C3A8)
)

val ReadifyPaperScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF5E4632),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE4D9C7),
    onPrimaryContainer = Color(0xFF23180E),
    secondary = Color(0xFF5C5348),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE0D8CA),
    onSecondaryContainer = Color(0xFF221D16),
    tertiary = Color(0xFF6B533E),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFEBE0CE),
    onTertiaryContainer = Color(0xFF281A0D),
    background = Color(0xFFF1EDE3),
    onBackground = Color(0xFF26211B),
    surface = Color(0xFFECE7DB),
    onSurface = Color(0xFF26211B),
    surfaceVariant = Color(0xFFE2DBCD),
    onSurfaceVariant = Color(0xFF5E5549),
    surfaceContainerLowest = Color(0xFFF6F3EB),
    surfaceContainerLow = Color(0xFFEEE9DE),
    surfaceContainer = Color(0xFFE5DFD2),
    surfaceContainerHigh = Color(0xFFDDD6C8),
    surfaceContainerHighest = Color(0xFFD4CCBC),
    outline = Color(0xFFB3A996),
    outlineVariant = Color(0xFFCFC7B6)
)

val ReadifyPaperSepiaScheme: ColorScheme = ReadifySepiaScheme.copy(
    onSurfaceVariant = Color(0xFF6A5948)
)

val ReadifyEInkScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF000000),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEDEDED),
    onPrimaryContainer = Color(0xFF000000),
    secondary = Color(0xFF000000),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEDEDED),
    onSecondaryContainer = Color(0xFF000000),
    tertiary = Color(0xFF000000),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFEDEDED),
    onTertiaryContainer = Color(0xFF000000),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF000000),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF000000),
    surfaceVariant = Color(0xFFF5F5F5),
    onSurfaceVariant = Color(0xFF222222),
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFF2F2F2),
    outline = Color(0xFF000000),
    outlineVariant = Color(0xFF444444),
    error = Color(0xFF000000),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFEDEDED),
    onErrorContainer = Color(0xFF000000)
)

val LocalEInkMode = compositionLocalOf { false }

val ReadifyDesktopTypography: Typography = Typography(
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum"
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum"
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontFeatureSettings = "tnum"
    )
)

/**
 * Root Desktop theme wrapper providing the Pine Ink / Archival Paper color scheme and [LocalEInkMode].
 */
@Composable
fun ReadifyAppTheme(
    settings: ReaderSettings,
    systemDark: Boolean,
    content: @Composable () -> Unit
) {
    val isEInk = settings.eInkMode
    val reducedMotion = rememberSystemReducedMotion()
    val animationsEnabled = ReadifyMotionTokens.isMotionAllowed(isEInk, reducedMotion)
    val colorScheme = when {
        isEInk -> ReadifyEInkScheme
        settings.isEffectiveDarkTheme(systemDark) -> ReadifyDarkScheme
        else -> ReadifyLightScheme
    }
    CompositionLocalProvider(
        LocalEInkMode provides isEInk,
        LocalReducedMotion provides reducedMotion,
        LocalAnimationsEnabled provides animationsEnabled
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ReadifyDesktopTypography,
            content = content
        )
    }
}

/**
 * Reader-scoped theme wrapper that harmonizes HUD bars, inspector drawers, and dialogs with
 * Day (Archival Paper), Sepia (羊皮紙), Night (玄墨青瓷), and E-Ink (電子紙純白黑框).
 */
@Composable
fun ReadifyReaderTheme(
    resolvedTheme: ReaderTheme,
    eInkMode: Boolean,
    content: @Composable () -> Unit
) {
    val isEInk = eInkMode || resolvedTheme == ReaderTheme.EINK
    val reducedMotion = rememberSystemReducedMotion()
    val animationsEnabled = ReadifyMotionTokens.isMotionAllowed(isEInk, reducedMotion)
    val scheme = when {
        isEInk -> ReadifyEInkScheme
        resolvedTheme == ReaderTheme.SEPIA -> ReadifySepiaScheme
        resolvedTheme == ReaderTheme.PAPER -> ReadifyPaperScheme
        resolvedTheme == ReaderTheme.PAPER_SEPIA -> ReadifyPaperSepiaScheme
        resolvedTheme == ReaderTheme.NIGHT -> ReadifyDarkScheme
        else -> ReadifyLightScheme
    }
    CompositionLocalProvider(
        LocalEInkMode provides isEInk,
        LocalReducedMotion provides reducedMotion,
        LocalAnimationsEnabled provides animationsEnabled
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = ReadifyDesktopTypography,
            content = content
        )
    }
}

/**
 * Adaptive dialog that scales down smoothly down to 260dp narrow windows without ever clipping
 * buttons or content outside the window bounds, with automatic E-Ink zero-shadow crisp framing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResponsiveModalDialog(
    title: String,
    onDismissRequest: () -> Unit,
    maxWidth: Dp = 540.dp,
    scrollableBody: Boolean = true,
    buttons: @Composable FlowRowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val eInk = LocalEInkMode.current
    TrackDesktopModalOpen()
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            val targetMaxW = minOf(maxWidth, (this.maxWidth - 4.dp).coerceAtLeast(220.dp))
            val targetMaxH = (this.maxHeight * 0.90f).coerceAtLeast(220.dp)
            val scrollState = rememberScrollState()

            Surface(
                shape = RoundedCornerShape(if (eInk) 6.dp else 16.dp),
                color = if (eInk) Color.White else MaterialTheme.colorScheme.surface,
                tonalElevation = if (eInk) 0.dp else 4.dp,
                shadowElevation = if (eInk) 0.dp else 14.dp,
                border = BorderStroke(
                    width = if (eInk) 1.5.dp else 1.dp,
                    color = if (eInk) Color.Black else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                ),
                modifier = Modifier
                    .widthIn(max = targetMaxW)
                    .fillMaxWidth()
                    .heightIn(max = targetMaxH)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(12.dp))

                    if (scrollableBody) {
                        Box(modifier = Modifier.weight(1f, fill = false).fillMaxWidth()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(scrollState)
                                    .padding(end = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                content = content
                            )
                            ReadifyVerticalScrollbar(
                                scrollState = scrollState,
                                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            content = content
                        )
                    }

                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(
                        thickness = if (eInk) 1.dp else 0.8.dp,
                        color = if (eInk) Color.Black else MaterialTheme.colorScheme.outlineVariant
                    )
                    Spacer(Modifier.height(10.dp))

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        content = buttons
                    )
                }
            }
        }
    }
}

/**
 * Labeled FlowRow group for layout / theme / animation chips that wraps cleanly at any window width.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingChipSection(
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable FlowRowScope.() -> Unit
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
            content = content
        )
    }
}

/**
 * Desktop icon button with hover hand cursor and native-feeling tooltip.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReadifyTooltipIconButton(
    tooltip: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    size: Dp = 36.dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val eInk = LocalEInkMode.current
    TooltipArea(
        tooltip = {
            Surface(
                color = if (eInk) Color.White else MaterialTheme.colorScheme.inverseSurface,
                contentColor = if (eInk) Color.Black else MaterialTheme.colorScheme.inverseOnSurface,
                shape = RoundedCornerShape(if (eInk) 4.dp else 6.dp),
                shadowElevation = if (eInk) 0.dp else 4.dp,
                border = if (eInk) BorderStroke(1.dp, Color.Black) else null
            ) {
                Text(
                    text = tooltip,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        },
        delayMillis = if (eInk) 150 else 420,
        modifier = modifier
    ) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier
                .size(size)
                .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier),
            content = content
        )
    }
}

@Composable
private fun rememberReadifyScrollbarStyle(): ScrollbarStyle {
    val eInk = LocalEInkMode.current
    val animationsEnabled = LocalAnimationsEnabled.current
    val base = LocalScrollbarStyle.current
    val onSurface = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    return remember(eInk, animationsEnabled, base, onSurface, primary) {
        if (eInk) {
            base.copy(
                thickness = 8.dp,
                hoverDurationMillis = 0,
                unhoverColor = Color.Black.copy(alpha = 0.45f),
                hoverColor = Color.Black
            )
        } else {
            base.copy(
                thickness = 7.dp,
                hoverDurationMillis = if (animationsEnabled) ReadifyMotionTokens.ScrollbarHoverMs else 0,
                unhoverColor = onSurface.copy(alpha = 0.28f),
                hoverColor = primary.copy(alpha = 0.72f)
            )
        }
    }
}

@Composable
fun ReadifyVerticalScrollbar(
    scrollState: ScrollState,
    modifier: Modifier = Modifier
) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(scrollState),
        style = rememberReadifyScrollbarStyle(),
        modifier = modifier
    )
}

@Composable
fun ReadifyVerticalScrollbar(
    lazyListState: LazyListState,
    modifier: Modifier = Modifier
) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(lazyListState),
        style = rememberReadifyScrollbarStyle(),
        modifier = modifier
    )
}

@Composable
fun ReadifyVerticalScrollbar(
    lazyGridState: LazyGridState,
    modifier: Modifier = Modifier
) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(lazyGridState),
        style = rememberReadifyScrollbarStyle(),
        modifier = modifier
    )
}

/**
 * E-Ink-safe loading indicator: renders a static crisp bordered frame in E-Ink mode to eliminate
 * 60fps ghosting, or a smooth CircularProgressIndicator in standard display modes.
 */
@Composable
fun ReadifyLoadingIndicator(
    label: String? = null,
    size: Dp = 22.dp,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkMode.current
    if (eInk) {
        Surface(
            color = Color.White,
            border = BorderStroke(1.25.dp, Color.Black),
            shape = RoundedCornerShape(4.dp),
            modifier = modifier
        ) {
            Text(
                text = label ?: "載入中…",
                color = Color.Black,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    } else {
        if (label == null) {
            CircularProgressIndicator(
                modifier = modifier.size(size),
                strokeWidth = 2.2.dp,
                color = MaterialTheme.colorScheme.primary
            )
        } else {
            Row(
                modifier = modifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(size),
                    strokeWidth = 2.2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

/**
 * Editorial literary book-jacket fallback ("松墨典藏書衣") with spine binding crease, inner border
 * plate, format stamp, and refined title/author typography. Scales down cleanly for 44x62 list
 * thumbnails via [compact] = true.
 */
@Composable
fun ReadifyBookCoverFallback(
    title: String,
    author: String? = null,
    badgeLabel: String? = null,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme

    // Deterministic subtle literary palette variation based on title hash (when not E-Ink)
    val paletteSeed = remember(title) { (title.hashCode() and 0x7FFFFFFF) % 4 }
    val bgBrush = when {
        eInk -> Brush.verticalGradient(listOf(Color.White, Color.White))
        cs.background.red < 0.2f -> {
            // Dark mode archival tones
            val pair = when (paletteSeed) {
                0 -> Color(0xFF173632) to Color(0xFF102220)
                1 -> Color(0xFF2E2720) to Color(0xFF1C1814)
                2 -> Color(0xFF1E2D36) to Color(0xFF131D24)
                else -> Color(0xFF24302B) to Color(0xFF151D1A)
            }
            Brush.linearGradient(listOf(pair.first, pair.second))
        }
        else -> {
            // Light / Sepia warm archival cloth & paper tones
            val pair = when (paletteSeed) {
                0 -> Color(0xFFE3EFEC) to Color(0xFFD0E3DF)
                1 -> Color(0xFFF3EAE0) to Color(0xFFE6D6C3)
                2 -> Color(0xFFE8ECEE) to Color(0xFFD7E0E4)
                else -> Color(0xFFECEAE2) to Color(0xFFDDD8CA)
            }
            Brush.verticalGradient(listOf(pair.first, pair.second))
        }
    }

    val fgColor = when {
        eInk -> Color.Black
        cs.background.red < 0.2f -> Color(0xFFE6ECEA)
        else -> Color(0xFF182A27)
    }
    val subColor = fgColor.copy(alpha = if (eInk) 0.85f else 0.68f)
    val ruleColor = fgColor.copy(alpha = if (eInk) 1f else 0.22f)

    Box(
        modifier = modifier
            .background(bgBrush)
            .then(
                if (eInk) Modifier.border(1.dp, Color.Black) else Modifier
            )
            .drawBehind {
                // Book spine binding lines on the left edge
                val spineX = if (compact) 4.dp.toPx() else 9.dp.toPx()
                drawLine(
                    color = ruleColor,
                    start = Offset(spineX, 0f),
                    end = Offset(spineX, size.height),
                    strokeWidth = if (eInk) 1.2f else 1f
                )
                if (!compact) {
                    drawLine(
                        color = Color.Black.copy(alpha = if (eInk) 0f else 0.06f),
                        start = Offset(0f, 0f),
                        end = Offset(0f, size.height),
                        strokeWidth = spineX * 2f
                    )
                }
            }
            .padding(
                start = if (compact) 7.dp else 15.dp,
                end = if (compact) 4.dp else 10.dp,
                top = if (compact) 4.dp else 10.dp,
                bottom = if (compact) 4.dp else 10.dp
            )
    ) {
        if (compact) {
            Text(
                text = badgeLabel ?: title.take(2),
                color = fgColor,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Center)
            )
        } else {
            // Inner literary title plate
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .border(
                        width = if (eInk) 1.dp else 0.8.dp,
                        color = ruleColor,
                        shape = RoundedCornerShape(4.dp)
                    )
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = (badgeLabel ?: "READIFY").uppercase(),
                    color = subColor,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    maxLines = 1
                )

                Text(
                    text = title,
                    color = fgColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(vertical = 4.dp)
                )

                Text(
                    text = author?.takeIf { it.isNotBlank() && it != "未知作者" } ?: "典藏書冊",
                    color = subColor,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Visual Theme Swatch selector for Reader & Comic Inspector panels.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReaderThemeSwatchSelector(
    settings: ReaderSettings,
    onUpdateSettings: (ReaderSettings) -> Unit,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkMode.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "閱讀主題與紙張色票",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            data class SwatchSpec(
                val theme: ReaderTheme,
                val shortLabel: String,
                val paperBg: Color,
                val inkFg: Color,
                val borderCol: Color
            )
            val specs = listOf(
                SwatchSpec(ReaderTheme.SYSTEM, "跟隨系統", Color(0xFFFAF8F5), Color(0xFF0D5C54), Color(0xFF878E8C)),
                SwatchSpec(ReaderTheme.DAY, "宣紙淺色", Color(0xFFFAF8F5), Color(0xFF1B1F1E), Color(0xFFD6D2C9)),
                SwatchSpec(ReaderTheme.SEPIA, "護眼米黃", Color(0xFFF5EFE0), Color(0xFF3B2F23), Color(0xFFB8A68E)),
                SwatchSpec(ReaderTheme.PAPER, "紙質米白", Color(ReaderTheme.PAPER.bgColor), Color(ReaderTheme.PAPER.textColor), Color(0xFFC8BFB0)),
                SwatchSpec(ReaderTheme.PAPER_SEPIA, "紙質米黃", Color(ReaderTheme.PAPER_SEPIA.bgColor), Color(ReaderTheme.PAPER_SEPIA.textColor), Color(0xFFB8A68E)),
                SwatchSpec(ReaderTheme.NIGHT, "玄墨深色", Color(0xFF14181A), Color(0xFFE3E6E5), Color(0xFF3A4447)),
                SwatchSpec(ReaderTheme.EINK, "電子紙", Color(0xFFFFFFFF), Color(0xFF000000), Color(0xFF000000))
            )

            specs.forEach { spec ->
                val selected = if (spec.theme == ReaderTheme.EINK) {
                    settings.eInkMode
                } else {
                    !settings.eInkMode && settings.theme == spec.theme
                }
                val ringColor = when {
                    eInk && selected -> Color.Black
                    selected -> MaterialTheme.colorScheme.primary
                    else -> spec.borderCol
                }
                val ringWidth = if (selected) 2.dp else if (eInk) 1.25.dp else 1.dp

                Surface(
                    shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp),
                    color = spec.paperBg,
                    border = BorderStroke(ringWidth, ringColor),
                    modifier = Modifier
                        .widthIn(min = 66.dp)
                        .clip(RoundedCornerShape(if (eInk) 6.dp else 10.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable {
                            if (spec.theme == ReaderTheme.EINK) {
                                onUpdateSettings(settings.copy(eInkMode = !settings.eInkMode))
                            } else {
                                onUpdateSettings(settings.copy(eInkMode = false, theme = spec.theme))
                            }
                        }
                ) {
                    Box {
                        if (spec.theme.isPaper) {
                            Box(modifier = Modifier.matchParentSize().readerThemeBackground(spec.theme))
                        }
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = "文Aa",
                                    color = spec.inkFg,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                if (selected) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        tint = spec.inkFg,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                            Text(
                                text = spec.shortLabel,
                                color = if (eInk) spec.inkFg else spec.inkFg.copy(alpha = 0.85f),
                                fontSize = 10.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Fine-grained desktop slider row with `-` / `+` steppers and tabular value readout.
 */
@Composable
fun SettingStepperSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    stepDelta: Float,
    steps: Int = 0,
    onValueChange: (Float) -> Unit,
    trailingHeader: (@Composable RowScope.() -> Unit)? = null
) {
    val eInk = LocalEInkMode.current
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold
                )
                Surface(
                    color = if (eInk) Color.White else MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = valueText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
            if (trailingHeader != null) {
                Row(verticalAlignment = Alignment.CenterVertically, content = trailingHeader)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val canDec = value > valueRange.start + 0.0001f
            val canInc = value < valueRange.endInclusive - 0.0001f
            OutlinedIconButton(
                onClick = {
                    onValueChange((value - stepDelta).coerceIn(valueRange.start, valueRange.endInclusive))
                },
                enabled = canDec,
                modifier = Modifier
                    .size(28.dp)
                    .then(if (canDec) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier),
                border = BorderStroke(if (eInk) 1.25.dp else 1.dp, if (eInk) Color.Black else MaterialTheme.colorScheme.outlineVariant)
            ) {
                Icon(Icons.Default.Remove, contentDescription = "減少$label", modifier = Modifier.size(14.dp))
            }
            Slider(
                value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                onValueChange = { onValueChange(it.coerceIn(valueRange.start, valueRange.endInclusive)) },
                valueRange = valueRange,
                steps = steps,
                modifier = Modifier.weight(1f).height(30.dp)
            )
            OutlinedIconButton(
                onClick = {
                    onValueChange((value + stepDelta).coerceIn(valueRange.start, valueRange.endInclusive))
                },
                enabled = canInc,
                modifier = Modifier
                    .size(28.dp)
                    .then(if (canInc) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier),
                border = BorderStroke(if (eInk) 1.25.dp else 1.dp, if (eInk) Color.Black else MaterialTheme.colorScheme.outlineVariant)
            ) {
                Icon(Icons.Default.Add, contentDescription = "增加$label", modifier = Modifier.size(14.dp))
            }
        }
    }
}

/**
 * E-Ink & Dark-safe 3x3 Tap Zone Grid Editor with directional icons (`←`, `☰`, `→`).
 */
@Composable
fun TapZoneGridEditor(
    tapZones: List<TapAction>,
    onUpdateZone: (index: Int, next: TapAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (r in 0 until 3) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                for (c in 0 until 3) {
                    val idx = r * 3 + c
                    val action = tapZones.getOrElse(idx) { TapAction.TOGGLE_MENU }
                    val icon: ImageVector = when (action) {
                        TapAction.PREV_PAGE -> Icons.AutoMirrored.Filled.KeyboardArrowLeft
                        TapAction.TOGGLE_MENU -> Icons.Default.Menu
                        TapAction.NEXT_PAGE -> Icons.AutoMirrored.Filled.KeyboardArrowRight
                    }
                    val cellBg = when {
                        eInk -> when (action) {
                            TapAction.TOGGLE_MENU -> Color(0xFFEDEDED)
                            else -> Color.White
                        }
                        action == TapAction.PREV_PAGE -> cs.secondaryContainer
                        action == TapAction.TOGGLE_MENU -> cs.tertiaryContainer
                        else -> cs.primaryContainer
                    }
                    val cellFg = when {
                        eInk -> Color.Black
                        action == TapAction.PREV_PAGE -> cs.onSecondaryContainer
                        action == TapAction.TOGGLE_MENU -> cs.onTertiaryContainer
                        else -> cs.onPrimaryContainer
                    }
                    val borderStroke = when {
                        eInk -> BorderStroke(if (action == TapAction.TOGGLE_MENU) 1.8.dp else 1.dp, Color.Black)
                        else -> BorderStroke(1.dp, cs.outlineVariant)
                    }

                    Surface(
                        shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp),
                        color = cellBg,
                        border = borderStroke,
                        modifier = Modifier
                            .weight(1f)
                            .height(60.dp)
                            .clip(RoundedCornerShape(if (eInk) 6.dp else 10.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable {
                                val nextAction = when (action) {
                                    TapAction.PREV_PAGE -> TapAction.TOGGLE_MENU
                                    TapAction.TOGGLE_MENU -> TapAction.NEXT_PAGE
                                    TapAction.NEXT_PAGE -> TapAction.PREV_PAGE
                                }
                                onUpdateZone(idx, nextAction)
                            }
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(icon, contentDescription = null, tint = cellFg, modifier = Modifier.size(18.dp))
                            Text(
                                text = action.label,
                                color = cellFg,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
