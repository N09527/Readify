package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.data.DesktopPaths
import com.inkflow.reader.data.FontManager
import com.inkflow.reader.desktop.FileDialogs
import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.ChineseConvertMode
import com.inkflow.reader.model.DualPageMode
import com.inkflow.reader.model.PageTurnAnimation
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ShelfCoverSize
import com.inkflow.reader.model.WritingMode
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StudyReadingPreferencesSubpage(
    settings: ReaderSettings,
    onSettingsChange: (ReaderSettings) -> Unit,
    onBack: () -> Unit,
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val scrollState = rememberScrollState()

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(cs.background)) {
        val isNarrow = maxWidth < 620.dp
        val isUltraNarrow = maxWidth < 400.dp
        val outerPadH = when {
            isUltraNarrow -> 10.dp
            isNarrow -> 14.dp
            else -> 24.dp
        }
        val cardPad = if (isUltraNarrow) 12.dp else 18.dp
        val cardBorder = BorderStroke(
            width = if (eInk) 1.25.dp else 1.dp,
            color = if (eInk) Color.Black else cs.outlineVariant,
        )
        val cardShape = RoundedCornerShape(if (eInk) 6.dp else 14.dp)
        val textColor = if (eInk) Color.Black else cs.onSurface

        Scaffold(
            containerColor = cs.background,
            topBar = {
                StudySubpageTopBar(
                    title = "閱讀偏好",
                    subtitle = if (isNarrow) null else "與閱讀器共用同一份設定，變更即時生效",
                    outerPadH = outerPadH,
                    isUltraNarrow = isUltraNarrow,
                    eInkMode = eInk,
                    onBack = onBack,
                )
            },
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(horizontal = outerPadH, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Column(
                        modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        // Page turning & layout
                        Surface(
                            shape = cardShape,
                            color = if (eInk) Color.White else cs.surface,
                            border = cardBorder,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(cardPad),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text("排版與翻頁", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = textColor)

                                Text("排版方向", style = MaterialTheme.typography.labelLarge, color = textColor)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    WritingMode.entries.forEach { wm ->
                                        val selected = settings.writingMode == wm
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onSettingsChange(settings.copy(writingMode = wm)) },
                                            label = { Text("${wm.label}閱讀") },
                                            border = studyChipBorder(selected, eInk),
                                            colors = studyChipColors(eInk),
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        )
                                    }
                                }

                                if (settings.writingMode == WritingMode.VERTICAL) {
                                    StudyToggleRow(
                                        label = "直排依實體書右翻左滑動（向右滑＝下一頁）",
                                        checked = settings.verticalNaturalSwipe,
                                        onCheckedChange = { onSettingsChange(settings.copy(verticalNaturalSwipe = it)) },
                                    )
                                }

                                Text(
                                    text = if (settings.eInkMode) "翻頁動畫（電子紙模式已自動停用）" else "翻頁動畫模式",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = textColor,
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    PageTurnAnimation.entries.forEach { anim ->
                                        val selected = settings.pageTurnAnimation == anim
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onSettingsChange(settings.copy(pageTurnAnimation = anim)) },
                                            label = { Text(anim.label) },
                                            border = studyChipBorder(selected, eInk),
                                            colors = studyChipColors(eInk),
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        )
                                    }
                                }

                                Text("雙頁跨頁顯示", style = MaterialTheme.typography.labelLarge, color = textColor)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    DualPageMode.entries.forEach { mode ->
                                        val selected = settings.dualPageMode == mode
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onSettingsChange(settings.copy(dualPageMode = mode)) },
                                            label = { Text(mode.label) },
                                            border = studyChipBorder(selected, eInk),
                                            colors = studyChipColors(eInk),
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        )
                                    }
                                }

                                StudyToggleRow(
                                    label = "雙頁中間仿真書脊陰影",
                                    checked = settings.showSpineShadow,
                                    onCheckedChange = { onSettingsChange(settings.copy(showSpineShadow = it)) },
                                )

                                StudyToggleRow(
                                    label = "實體音量鍵翻頁（供行動裝置同步共用）",
                                    checked = settings.volumeKeyPageTurn,
                                    onCheckedChange = { onSettingsChange(settings.copy(volumeKeyPageTurn = it)) },
                                )

                                HorizontalDivider(color = if (eInk) Color.Black else cs.outlineVariant)

                                Text("繁簡文字轉換", style = MaterialTheme.typography.labelLarge, color = textColor)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ChineseConvertMode.entries.forEach { cm ->
                                        val selected = settings.chineseConvertMode == cm
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onSettingsChange(settings.copy(chineseConvertMode = cm)) },
                                            label = { Text(cm.label) },
                                            border = studyChipBorder(selected, eInk),
                                            colors = studyChipColors(eInk),
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        )
                                    }
                                }
                            }
                        }

                        // Typography & spacing
                        Surface(
                            shape = cardShape,
                            color = if (eInk) Color.White else cs.surface,
                            border = cardBorder,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(cardPad),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("字級、間距與邊距", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = textColor)

                                StudySliderRow(
                                    label = "字體大小",
                                    unit = "sp",
                                    value = settings.fontSizeSp,
                                    valueRange = 12f..48f,
                                    decimals = 0,
                                    textColor = textColor,
                                    onValueChange = { onSettingsChange(settings.copy(fontSizeSp = it)) },
                                )

                                StudyToggleRow(
                                    label = "字體加粗（粗體渲染，適用所有內建與自訂字體）",
                                    checked = settings.fontBold,
                                    onCheckedChange = { onSettingsChange(settings.copy(fontBold = it)) },
                                )

                                HorizontalDivider(color = if (eInk) Color.Black else cs.outlineVariant)

                                StudySliderRow(
                                    label = "字距",
                                    unit = "em",
                                    value = settings.letterSpacingEm,
                                    valueRange = 0f..0.50f,
                                    decimals = 2,
                                    textColor = textColor,
                                    onValueChange = { onSettingsChange(settings.copy(letterSpacingEm = it)) },
                                )

                                StudySliderRow(
                                    label = "行距倍率",
                                    unit = "x",
                                    value = settings.lineSpacingMultiplier,
                                    valueRange = 1.10f..3.00f,
                                    decimals = 2,
                                    textColor = textColor,
                                    onValueChange = { onSettingsChange(settings.copy(lineSpacingMultiplier = it)) },
                                )

                                StudySliderRow(
                                    label = "段落間距",
                                    unit = "倍行高",
                                    value = settings.paragraphSpacingEm,
                                    valueRange = 0f..3.00f,
                                    decimals = 2,
                                    textColor = textColor,
                                    onValueChange = { onSettingsChange(settings.copy(paragraphSpacingEm = it)) },
                                )

                                Text("段首縮排（每段開頭空幾字）", style = MaterialTheme.typography.labelLarge, color = textColor)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    listOf(0, 1, 2, 3, 4).forEach { chars ->
                                        val selected = settings.paragraphIndentChars == chars
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onSettingsChange(settings.copy(paragraphIndentChars = chars)) },
                                            label = { Text(if (chars == 0) "不縮排" else "${chars}字") },
                                            border = studyChipBorder(selected, eInk),
                                            colors = studyChipColors(eInk),
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        )
                                    }
                                }

                                HorizontalDivider(color = if (eInk) Color.Black else cs.outlineVariant)

                                StudySliderRow(
                                    label = "每頁左右邊界",
                                    unit = "dp",
                                    value = settings.marginHorizontalDp,
                                    valueRange = 0f..80f,
                                    decimals = 0,
                                    textColor = textColor,
                                    onValueChange = { onSettingsChange(settings.copy(marginHorizontalDp = it)) },
                                )

                                StudySliderRow(
                                    label = "每頁上下邊界",
                                    unit = "dp",
                                    value = settings.marginVerticalDp,
                                    valueRange = 0f..96f,
                                    decimals = 0,
                                    textColor = textColor,
                                    onValueChange = { onSettingsChange(settings.copy(marginVerticalDp = it)) },
                                )
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                    }
                }

                ReadifyVerticalScrollbar(
                    scrollState = scrollState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StudyAppearanceAndFontSubpage(
    settings: ReaderSettings,
    onSettingsChange: (ReaderSettings) -> Unit,
    onAppThemeChange: (AppThemeMode, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    var availableFonts by remember(settings.customFontFolderUri) {
        mutableStateOf(FontManager.scanAvailableFonts(settings.customFontFolderUri))
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(cs.background)) {
        val isNarrow = maxWidth < 620.dp
        val isUltraNarrow = maxWidth < 400.dp
        val outerPadH = when {
            isUltraNarrow -> 10.dp
            isNarrow -> 14.dp
            else -> 24.dp
        }
        val cardPad = if (isUltraNarrow) 12.dp else 18.dp
        val cardBorder = BorderStroke(
            width = if (eInk) 1.25.dp else 1.dp,
            color = if (eInk) Color.Black else cs.outlineVariant,
        )
        val cardShape = RoundedCornerShape(if (eInk) 6.dp else 14.dp)
        val textColor = if (eInk) Color.Black else cs.onSurface
        val subTextColor = if (eInk) Color(0xFF222222) else cs.onSurfaceVariant

        Scaffold(
            containerColor = cs.background,
            topBar = {
                StudySubpageTopBar(
                    title = "外觀與字體",
                    subtitle = if (isNarrow) null else "App 主題、E-ink / 高對比模式、書封大小與預設字型",
                    outerPadH = outerPadH,
                    isUltraNarrow = isUltraNarrow,
                    eInkMode = eInk,
                    onBack = onBack,
                )
            },
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(horizontal = outerPadH, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Column(
                        modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        // App theme & E-ink / high contrast
                        Surface(
                            shape = cardShape,
                            color = if (eInk) Color.White else cs.surface,
                            border = cardBorder,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(cardPad),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text("介面主題與高對比模式", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = textColor)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    AppThemeMode.entries.forEach { mode ->
                                        val selected = !eInk && settings.appThemeMode == mode
                                        val modeIcon = when (mode) {
                                            AppThemeMode.SYSTEM -> Icons.Default.BrightnessAuto
                                            AppThemeMode.LIGHT -> Icons.Default.LightMode
                                            AppThemeMode.DARK -> Icons.Default.DarkMode
                                        }
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onAppThemeChange(mode, false) },
                                            leadingIcon = {
                                                Icon(modeIcon, contentDescription = null, modifier = Modifier.size(16.dp))
                                            },
                                            label = { Text(mode.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            border = studyChipBorder(selected, eInk),
                                            colors = studyChipColors(eInk),
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        )
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp),
                                    color = if (eInk) Color(0xFFEDEDED) else cs.surfaceContainerLow,
                                    border = BorderStroke(if (eInk) 1.5.dp else 1.dp, if (eInk) Color.Black else cs.outlineVariant),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable { onAppThemeChange(settings.appThemeMode, !eInk) },
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Icon(
                                                Icons.Default.Contrast,
                                                contentDescription = null,
                                                tint = if (eInk) Color.Black else cs.primary,
                                                modifier = Modifier.size(22.dp),
                                            )
                                            Spacer(Modifier.width(10.dp))
                                            Column {
                                                Text(
                                                    text = "電子紙模式（E-Ink 高對比）",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = textColor,
                                                )
                                                Text(
                                                    text = "純黑白實框、零陰影、停用翻頁與載入旋轉動畫",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = subTextColor,
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Switch(
                                            checked = eInk,
                                            onCheckedChange = { onAppThemeChange(settings.appThemeMode, it) },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        )
                                    }
                                }
                            }
                        }

                        // Cover size
                        Surface(
                            shape = cardShape,
                            color = if (eInk) Color.White else cs.surface,
                            border = cardBorder,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(cardPad),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("書封大小", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = textColor)
                                Text(
                                    text = "同步套用至書架網格與外觀設定。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = subTextColor,
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ShelfCoverSize.entries.forEach { sizeOption ->
                                        val selected = settings.shelfCoverSize == sizeOption
                                        FilterChip(
                                            selected = selected,
                                            onClick = {
                                                if (settings.shelfCoverSize != sizeOption) {
                                                    onSettingsChange(settings.copy(shelfCoverSize = sizeOption))
                                                }
                                            },
                                            label = { Text(sizeOption.label) },
                                            border = studyChipBorder(selected, eInk),
                                            colors = studyChipColors(eInk),
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        )
                                    }
                                }
                            }
                        }

                        // Default font (desktop FontManager & FileDialogs)
                        Surface(
                            shape = cardShape,
                            color = if (eInk) Color.White else cs.surface,
                            border = cardBorder,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(cardPad),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        val activeFontLabel = settings.customFontName ?: "系統預設字型"
                                        Text("預設閱讀字型", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = textColor)
                                        Text(
                                            text = "目前：$activeFontLabel（已掃描 ${availableFonts.size} 套）",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (eInk) Color.Black else cs.primary,
                                        )
                                    }
                                    ReadifyTooltipIconButton(
                                        tooltip = "重新掃描字體",
                                        onClick = { availableFonts = FontManager.scanAvailableFonts(settings.customFontFolderUri) },
                                        size = 36.dp,
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = "重新掃描字體")
                                    }
                                }

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Button(
                                        onClick = {
                                            scope.launch {
                                                val f = FileDialogs.pickFontFile() ?: return@launch
                                                runCatching { FontManager.importFontFile(f) }.onSuccess { item ->
                                                    availableFonts = FontManager.scanAvailableFonts(settings.customFontFolderUri)
                                                    onSettingsChange(
                                                        settings.copy(
                                                            customFontPath = item.pathOrUri,
                                                            customFontName = item.displayName,
                                                        ),
                                                    )
                                                }
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        colors = if (eInk) {
                                            ButtonDefaults.buttonColors(containerColor = Color.Black, contentColor = Color.White)
                                        } else {
                                            ButtonDefaults.buttonColors()
                                        },
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                    ) { Text("匯入字型檔", fontSize = 12.sp) }

                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                val dir = FileDialogs.pickDirectory(title = "選擇自訂字型掃描資料夾") ?: return@launch
                                                onSettingsChange(settings.copy(customFontFolderUri = dir.absolutePath))
                                                availableFonts = FontManager.scanAvailableFonts(dir.absolutePath)
                                            }
                                        },
                                        border = BorderStroke(if (eInk) 1.25.dp else 1.dp, if (eInk) Color.Black else cs.outline),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                    ) { Text("指定字型資料夾", fontSize = 12.sp) }
                                }

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    val defaultSelected = settings.customFontPath == null
                                    FilterChip(
                                        selected = defaultSelected,
                                        onClick = { onSettingsChange(settings.copy(customFontPath = null, customFontName = null)) },
                                        label = { Text("系統預設字型") },
                                        border = studyChipBorder(defaultSelected, eInk),
                                        colors = studyChipColors(eInk),
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                    )
                                    availableFonts.forEach { font ->
                                        val selected = settings.customFontPath == font.pathOrUri
                                        FilterChip(
                                            selected = selected,
                                            onClick = {
                                                onSettingsChange(
                                                    settings.copy(
                                                        customFontPath = font.pathOrUri,
                                                        customFontName = font.displayName,
                                                    ),
                                                )
                                            },
                                            label = { Text(font.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            border = studyChipBorder(selected, eInk),
                                            colors = studyChipColors(eInk),
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                    }
                }

                ReadifyVerticalScrollbar(
                    scrollState = scrollState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
                )
            }
        }
    }
}

@Composable
internal fun StudyAboutDialog(
    eInkMode: Boolean,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    TrackDesktopModalOpen()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = if (eInkMode) Color.White else cs.surface,
        tonalElevation = 0.dp,
        title = { Text("關於 Readify", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("版本：v${resolveDesktopAppVersion()}（Desktop）", style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = "支援格式：TXT · EPUB · PDF · CBZ · CBR · ZIP · MOBI · AZW3 · 線上來源",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (eInkMode) Color(0xFF222222) else cs.onSurfaceVariant,
                )
                TextButton(
                    onClick = { FileDialogs.openSystemFolder(DesktopPaths.appDataDir) },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) { Text("開啟本機資料目錄") }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) { Text("關閉") }
        },
    )
}

@Composable
private fun StudySliderRow(
    label: String,
    unit: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    decimals: Int,
    textColor: Color,
    onValueChange: (Float) -> Unit,
) {
    val formatted = if (decimals <= 0) {
        "${value.toInt()} $unit"
    } else {
        "${String.format(Locale.ROOT, "%.${decimals}f", value)} $unit"
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = textColor)
            Text(formatted, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = textColor)
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        )
    }
}

@Composable
private fun studyChipBorder(selected: Boolean, eInkMode: Boolean): BorderStroke {
    val cs = MaterialTheme.colorScheme
    return BorderStroke(
        width = if (eInkMode && selected) 1.5.dp else if (eInkMode) 1.25.dp else 1.dp,
        color = when {
            eInkMode -> Color.Black
            selected -> cs.primary
            else -> cs.outlineVariant
        },
    )
}

@Composable
private fun studyChipColors(eInkMode: Boolean) = if (eInkMode) {
    FilterChipDefaults.filterChipColors(
        containerColor = Color.White,
        labelColor = Color.Black,
        selectedContainerColor = Color.Black,
        selectedLabelColor = Color.White,
        selectedLeadingIconColor = Color.White,
        iconColor = Color.Black,
    )
} else {
    FilterChipDefaults.filterChipColors()
}
