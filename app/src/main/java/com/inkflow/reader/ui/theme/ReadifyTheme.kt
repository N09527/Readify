package com.inkflow.reader.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.ReaderTheme
import com.inkflow.reader.model.TapAction
import kotlin.math.abs

val LocalEInkMode = compositionLocalOf { false }

val ReadifyLightColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF0D5C54),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD4EBE8),
    onPrimaryContainer = Color(0xFF062E2A),
    inversePrimary = Color(0xFF5EC4B8),
    secondary = Color(0xFF4A635F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE6E4),
    onSecondaryContainer = Color(0xFF142825),
    tertiary = Color(0xFF9A5B25),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF7E5D0),
    onTertiaryContainer = Color(0xFF341A02),
    background = Color(0xFFFAF8F5),
    onBackground = Color(0xFF1B1F1E),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1B1F1E),
    surfaceVariant = Color(0xFFE5E0D8),
    onSurfaceVariant = Color(0xFF575E5C),
    surfaceTint = Color(0xFF0D5C54),
    inverseSurface = Color(0xFF2E3332),
    inverseOnSurface = Color(0xFFF2EFEA),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    outline = Color(0xFF878E8C),
    outlineVariant = Color(0xFFD6D2C9),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE2DDD4),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F1EC),
    surfaceContainer = Color(0xFFEDE9E2),
    surfaceContainerHigh = Color(0xFFE6E1D9),
    surfaceContainerHighest = Color(0xFFDFDAD0),
)

val ReadifyDarkColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFF5EC4B8),
    onPrimary = Color(0xFF042E29),
    primaryContainer = Color(0xFF124B45),
    onPrimaryContainer = Color(0xFFC6F0EA),
    inversePrimary = Color(0xFF0D5C54),
    secondary = Color(0xFFA8C4BF),
    onSecondary = Color(0xFF18312E),
    secondaryContainer = Color(0xFF2B3E3B),
    onSecondaryContainer = Color(0xFFD5E6E3),
    tertiary = Color(0xFFE5B583),
    onTertiary = Color(0xFF452707),
    tertiaryContainer = Color(0xFF5E3C17),
    onTertiaryContainer = Color(0xFFFCDDBD),
    background = Color(0xFF111415),
    onBackground = Color(0xFFE3E6E5),
    surface = Color(0xFF181C1E),
    onSurface = Color(0xFFE3E6E5),
    surfaceVariant = Color(0xFF283032),
    onSurfaceVariant = Color(0xFF9AA3A1),
    surfaceTint = Color(0xFF5EC4B8),
    inverseSurface = Color(0xFFE3E6E5),
    inverseOnSurface = Color(0xFF181C1E),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    outline = Color(0xFF6B7573),
    outlineVariant = Color(0xFF2E3638),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF333A3E),
    surfaceDim = Color(0xFF111415),
    surfaceContainerLowest = Color(0xFF0C0F10),
    surfaceContainerLow = Color(0xFF161A1C),
    surfaceContainer = Color(0xFF1D2225),
    surfaceContainerHigh = Color(0xFF252B2E),
    surfaceContainerHighest = Color(0xFF2E3539),
)

val ReadifySepiaColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF7D4E24),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEADBC4),
    onPrimaryContainer = Color(0xFF2E1A08),
    inversePrimary = Color(0xFFE5B583),
    secondary = Color(0xFF6B5844),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE5D6BE),
    onSecondaryContainer = Color(0xFF281D11),
    tertiary = Color(0xFF8C4F19),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF2DEC3),
    onTertiaryContainer = Color(0xFF311804),
    background = Color(0xFFF5EFE0),
    onBackground = Color(0xFF3B2F23),
    surface = Color(0xFFEFE6D2),
    onSurface = Color(0xFF3B2F23),
    surfaceVariant = Color(0xFFE5D8BF),
    onSurfaceVariant = Color(0xFF756452),
    surfaceTint = Color.Transparent,
    inverseSurface = Color(0xFF3B2F23),
    inverseOnSurface = Color(0xFFF5EFE0),
    error = Color(0xFFA6261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF5D8D4),
    onErrorContainer = Color(0xFF3D0C08),
    outline = Color(0xFFB8A68E),
    outlineVariant = Color(0xFFD3C3A8),
    scrim = Color(0xFF1F160E),
    surfaceBright = Color(0xFFF8F3E6),
    surfaceDim = Color(0xFFE2D5BC),
    surfaceContainerLowest = Color(0xFFF8F3E6),
    surfaceContainerLow = Color(0xFFF3EBDA),
    surfaceContainer = Color(0xFFEAE0CA),
    surfaceContainerHigh = Color(0xFFE2D5BC),
    surfaceContainerHighest = Color(0xFFD9CAAF),
)

val ReadifyPaperColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF5E4632),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE4D9C7),
    onPrimaryContainer = Color(0xFF23180E),
    inversePrimary = Color(0xFFE5B583),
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
    surfaceTint = Color.Transparent,
    inverseSurface = Color(0xFF26211B),
    inverseOnSurface = Color(0xFFF1EDE3),
    error = Color(0xFFA61B1B),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF5D8D4),
    onErrorContainer = Color(0xFF3D0C08),
    outline = Color(0xFFB3A996),
    outlineVariant = Color(0xFFCFC7B6),
    scrim = Color(0xFF1F160E),
    surfaceBright = Color(0xFFF6F3EB),
    surfaceDim = Color(0xFFDDD6C8),
    surfaceContainerLowest = Color(0xFFF6F3EB),
    surfaceContainerLow = Color(0xFFEEE9DE),
    surfaceContainer = Color(0xFFE5DFD2),
    surfaceContainerHigh = Color(0xFFDDD6C8),
    surfaceContainerHighest = Color(0xFFD4CCBC),
)

val ReadifyPaperSepiaColorScheme: ColorScheme = ReadifySepiaColorScheme.copy(
    onSurfaceVariant = Color(0xFF6A5948),
)

val ReadifyEInkColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF000000),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEDEDED),
    onPrimaryContainer = Color(0xFF000000),
    inversePrimary = Color(0xFFFFFFFF),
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
    surfaceVariant = Color(0xFFF7F7F7),
    onSurfaceVariant = Color(0xFF222222),
    surfaceTint = Color.Transparent,
    inverseSurface = Color(0xFF000000),
    inverseOnSurface = Color(0xFFFFFFFF),
    error = Color(0xFF000000),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFEDEDED),
    onErrorContainer = Color(0xFF000000),
    outline = Color(0xFF000000),
    outlineVariant = Color(0xFF444444),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFF2F2F2),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF7F7F7),
    surfaceContainerHigh = Color(0xFFF2F2F2),
    surfaceContainerHighest = Color(0xFFEDEDED),
)

val ReadifyShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(22.dp),
)

val ReadifyTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.1).sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.sp,
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.05.sp,
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum",
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum",
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontFeatureSettings = "tnum",
    ),
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReadifyTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    eInkMode: Boolean = false,
    content: @Composable () -> Unit,
) {
    val reducedMotion = rememberSystemReducedMotion()
    val animationsEnabled = ReadifyMotionTokens.isMotionAllowed(eInkMode, reducedMotion)
    val colorScheme = when {
        eInkMode -> ReadifyEInkColorScheme
        darkTheme -> ReadifyDarkColorScheme
        else -> ReadifyLightColorScheme
    }
    CompositionLocalProvider(
        LocalEInkMode provides eInkMode,
        LocalReducedMotion provides reducedMotion,
        LocalAnimationsEnabled provides animationsEnabled,
        LocalOverscrollFactory provides null,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = ReadifyShapes,
            typography = ReadifyTypography,
            content = content,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReadifyReaderTheme(
    readerTheme: ReaderTheme,
    eInkMode: Boolean,
    systemDark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val effectiveEInk = eInkMode || readerTheme == ReaderTheme.EINK
    val reducedMotion = rememberSystemReducedMotion()
    val animationsEnabled = ReadifyMotionTokens.isMotionAllowed(effectiveEInk, reducedMotion)
    val resolved = when {
        effectiveEInk -> ReaderTheme.EINK
        readerTheme == ReaderTheme.SYSTEM -> if (systemDark) ReaderTheme.NIGHT else ReaderTheme.DAY
        else -> readerTheme
    }
    val colorScheme = when (resolved) {
        ReaderTheme.DAY, ReaderTheme.SYSTEM -> ReadifyLightColorScheme
        ReaderTheme.NIGHT -> ReadifyDarkColorScheme
        ReaderTheme.SEPIA -> ReadifySepiaColorScheme
        ReaderTheme.PAPER -> ReadifyPaperColorScheme
        ReaderTheme.PAPER_SEPIA -> ReadifyPaperSepiaColorScheme
        ReaderTheme.EINK -> ReadifyEInkColorScheme
    }
    CompositionLocalProvider(
        LocalEInkMode provides effectiveEInk,
        LocalReducedMotion provides reducedMotion,
        LocalAnimationsEnabled provides animationsEnabled,
        LocalOverscrollFactory provides null,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = ReadifyShapes,
            typography = ReadifyTypography,
            content = content,
        )
    }
}

/**
 * E-Ink-safe progress indicator: renders a crisp static framed badge in E-Ink mode
 * instead of a 60fps spinning indicator that causes E-Ink ghosting/flashing.
 */
@Composable
fun ReadifyProgressIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    strokeWidth: Dp = 2.5.dp,
    eInkLabel: String = "載入中",
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val eInk = LocalEInkMode.current
    if (eInk) {
        Surface(
            color = Color.White,
            border = BorderStroke(1.25.dp, Color.Black),
            shape = RoundedCornerShape(4.dp),
            modifier = modifier,
        ) {
            Text(
                text = eInkLabel,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = Color.Black,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    } else {
        CircularProgressIndicator(
            modifier = modifier.size(size),
            strokeWidth = strokeWidth,
            color = color,
        )
    }
}

/**
 * E-Ink-safe linear progress indicator: avoids infinite indeterminate sweeps on E-Ink panels.
 */
@Composable
fun ReadifyLinearProgress(
    modifier: Modifier = Modifier,
    progress: Float? = null,
) {
    val eInk = LocalEInkMode.current
    if (eInk) {
        val clamped = progress?.coerceIn(0f, 1f)
        Box(
            modifier = modifier
                .height(6.dp)
                .border(1.dp, Color.Black, RoundedCornerShape(2.dp))
                .padding(1.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(clamped ?: 0.38f)
                    .background(Color.Black)
            )
        }
    } else {
        if (progress != null) {
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = modifier,
            )
        } else {
            LinearProgressIndicator(modifier = modifier)
        }
    }
}

private data class BookclothPalette(
    val clothTop: Color,
    val clothBottom: Color,
    val plateBg: Color,
    val inkColor: Color,
    val accentRule: Color,
)

private val ArchivalCoverPalettes = listOf(
    // Pine Ink
    BookclothPalette(
        clothTop = Color(0xFF134E48),
        clothBottom = Color(0xFF0A332F),
        plateBg = Color(0xFFF6F2EA),
        inkColor = Color(0xFF142826),
        accentRule = Color(0xFF0D5C54),
    ),
    // Warm Ochre / Chestnut
    BookclothPalette(
        clothTop = Color(0xFF6B4226),
        clothBottom = Color(0xFF472A16),
        plateBg = Color(0xFFF8F1E5),
        inkColor = Color(0xFF331E0E),
        accentRule = Color(0xFF9A5B25),
    ),
    // Slate Indigo
    BookclothPalette(
        clothTop = Color(0xFF273A54),
        clothBottom = Color(0xFF192638),
        plateBg = Color(0xFFF3F5F8),
        inkColor = Color(0xFF1A2536),
        accentRule = Color(0xFF3B5980),
    ),
    // Cedar Moss
    BookclothPalette(
        clothTop = Color(0xFF354F3E),
        clothBottom = Color(0xFF213327),
        plateBg = Color(0xFFF4F3EC),
        inkColor = Color(0xFF1E2E23),
        accentRule = Color(0xFF4A6B55),
    ),
    // Burgundy / Plum Ink
    BookclothPalette(
        clothTop = Color(0xFF5A2B35),
        clothBottom = Color(0xFF3B1A22),
        plateBg = Color(0xFFF7F0F1),
        inkColor = Color(0xFF33161D),
        accentRule = Color(0xFF7A3B48),
    ),
)

/**
 * Editorial archival bookcloth & bookplate cover fallback for books without cover art.
 */
@Composable
fun ReadifyBookCoverFallback(
    title: String,
    author: String = "",
    format: BookFormat? = null,
    eInkMode: Boolean = LocalEInkMode.current,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (eInkMode) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.White)
                .padding(if (compact) 4.dp else 8.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .border(1.dp, Color.Black, RoundedCornerShape(2.dp))
                    .padding(if (compact) 3.dp else 8.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (!compact && format != null) {
                        Text(
                            text = format.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.Black,
                            maxLines = 1,
                        )
                    } else {
                        Spacer(Modifier.height(1.dp))
                    }
                    Text(
                        text = title.ifBlank { "無標題書籍" },
                        style = if (compact) {
                            MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Serif)
                        } else {
                            MaterialTheme.typography.labelMedium.copy(
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 16.sp,
                            )
                        },
                        color = Color.Black,
                        maxLines = if (compact) 2 else 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!compact && author.isNotBlank() && author != "未知作者") {
                        Text(
                            text = author,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF222222),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Spacer(Modifier.height(1.dp))
                    }
                }
            }
        }
        return
    }

    val palette = ArchivalCoverPalettes[abs(title.hashCode()) % ArchivalCoverPalettes.size]
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(palette.clothTop, palette.clothBottom)))
    ) {
        // Subtle left book-spine binding groove & highlight
        Row(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(if (compact) 3.dp else 6.dp)
                    .background(Color.Black.copy(alpha = 0.22f))
            )
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(1.dp)
                    .background(Color.White.copy(alpha = 0.24f))
            )
        }

        if (compact) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = title.ifBlank { "無標題" },
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = palette.plateBg,
                    maxLines = 2,
                    textAlign = TextAlign.Center,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 12.dp, end = 9.dp, top = 12.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Archival paper bookplate inset
                Surface(
                    color = palette.plateBg,
                    shape = RoundedCornerShape(3.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(22.dp)
                                .height(1.5.dp)
                                .background(palette.accentRule)
                        )
                        Text(
                            text = title.ifBlank { "無標題書籍" },
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 16.sp,
                            ),
                            color = palette.inkColor,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (author.isNotBlank() && author != "未知作者") {
                    Text(
                        text = author,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.plateBg.copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Shared 3×3 tap-zone grid editor with directional glyphs and Light/Dark/Sepia/E-Ink-safe tokens.
 */
@Composable
fun TapZoneGridEditor(
    tapZones: List<TapAction>,
    onUpdateZone: (index: Int, next: TapAction) -> Unit,
    leftPresetLabel: String = "套用橫書預設",
    rightPresetLabel: String = "套用直書預設",
    onApplyHorizontalPreset: () -> Unit,
    onApplyVerticalPreset: () -> Unit,
    eInkMode: Boolean = LocalEInkMode.current,
) {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "點一下任意格子即可輪流切換：← 上一頁 · → 下一頁 · ☰ 選單",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
        )
        for (row in 0 until 3) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (col in 0 until 3) {
                    val index = row * 3 + col
                    val action = tapZones.getOrElse(index) { TapAction.TOGGLE_MENU }
                    val glyph = when (action) {
                        TapAction.PREV_PAGE -> "←"
                        TapAction.TOGGLE_MENU -> "☰"
                        TapAction.NEXT_PAGE -> "→"
                    }
                    val (cellBg, cellFg, borderStroke) = if (eInkMode) {
                        when (action) {
                            TapAction.TOGGLE_MENU -> Triple(
                                Color.Black,
                                Color.White,
                                BorderStroke(1.5.dp, Color.Black),
                            )
                            TapAction.NEXT_PAGE -> Triple(
                                Color(0xFFEDEDED),
                                Color.Black,
                                BorderStroke(1.25.dp, Color.Black),
                            )
                            TapAction.PREV_PAGE -> Triple(
                                Color.White,
                                Color.Black,
                                BorderStroke(1.25.dp, Color.Black),
                            )
                        }
                    } else {
                        when (action) {
                            TapAction.PREV_PAGE -> Triple(
                                scheme.secondaryContainer,
                                scheme.onSecondaryContainer,
                                BorderStroke(1.dp, scheme.outlineVariant),
                            )
                            TapAction.TOGGLE_MENU -> Triple(
                                scheme.tertiaryContainer,
                                scheme.onTertiaryContainer,
                                BorderStroke(1.dp, scheme.tertiary.copy(alpha = 0.55f)),
                            )
                            TapAction.NEXT_PAGE -> Triple(
                                scheme.primaryContainer,
                                scheme.onPrimaryContainer,
                                BorderStroke(1.dp, scheme.primary.copy(alpha = 0.55f)),
                            )
                        }
                    }

                    Surface(
                        color = cellBg,
                        shape = RoundedCornerShape(10.dp),
                        border = borderStroke,
                        modifier = Modifier
                            .weight(1f)
                            .height(64.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                val nextAction = when (action) {
                                    TapAction.PREV_PAGE -> TapAction.NEXT_PAGE
                                    TapAction.NEXT_PAGE -> TapAction.TOGGLE_MENU
                                    TapAction.TOGGLE_MENU -> TapAction.PREV_PAGE
                                }
                                onUpdateZone(index, nextAction)
                            },
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = glyph,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = cellFg,
                            )
                            Text(
                                text = action.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = cellFg,
                            )
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                onClick = onApplyHorizontalPreset,
            ) {
                Text(leftPresetLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                onClick = onApplyVerticalPreset,
            ) {
                Text(rightPresetLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
