package com.inkflow.reader.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkflow.reader.BuildConfig
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.FontManager
import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.ChineseConvertMode
import com.inkflow.reader.model.DualPageMode
import com.inkflow.reader.model.LocalFontItem
import com.inkflow.reader.model.PageTurnAnimation
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ShelfCoverSize
import com.inkflow.reader.model.WritingMode
import java.util.Locale
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun StudyReadingPreferencesSubpage(
    settings: ReaderSettings,
    eInkMode: Boolean,
    syncStatusStrip: (@Composable () -> Unit)?,
    onSettingsChange: (ReaderSettings) -> Unit,
    onBack: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val bgColor = if (eInkMode) Color.White else scheme.background
    val textColor = if (eInkMode) Color.Black else scheme.onBackground
    val subTextColor = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant
    val cardBorder = BorderStroke(
        if (eInkMode) 1.5.dp else 1.dp,
        if (eInkMode) Color.Black else scheme.outlineVariant,
    )
    val cardColors = CardDefaults.outlinedCardColors(
        containerColor = if (eInkMode) Color.White else scheme.surface,
    )

    Scaffold(
        containerColor = bgColor,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = bgColor,
                    titleContentColor = textColor,
                    navigationIconContentColor = textColor,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回書房")
                    }
                },
                title = {
                    Column {
                        Text("閱讀偏好", fontWeight = FontWeight.Bold)
                        Text(
                            text = "與閱讀器共用同一份設定，變更即時生效",
                            style = MaterialTheme.typography.labelSmall,
                            color = subTextColor,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            syncStatusStrip?.invoke()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 760.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Page turning & layout
                    OutlinedCard(
                        colors = cardColors,
                        border = cardBorder,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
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
                                        border = studyChipBorder(selected, eInkMode),
                                        colors = studyChipColors(eInkMode),
                                    )
                                }
                            }

                            if (settings.writingMode == WritingMode.VERTICAL) {
                                StudySwitchRow(
                                    title = "直排依實體書右翻左滑動（向右滑＝下一頁）",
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
                                        border = studyChipBorder(selected, eInkMode),
                                        colors = studyChipColors(eInkMode),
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
                                        border = studyChipBorder(selected, eInkMode),
                                        colors = studyChipColors(eInkMode),
                                    )
                                }
                            }

                            StudySwitchRow(
                                title = "雙頁中間仿真書脊陰影",
                                checked = settings.showSpineShadow,
                                onCheckedChange = { onSettingsChange(settings.copy(showSpineShadow = it)) },
                            )

                            StudySwitchRow(
                                title = "實體音量鍵翻頁",
                                checked = settings.volumeKeyPageTurn,
                                onCheckedChange = { onSettingsChange(settings.copy(volumeKeyPageTurn = it)) },
                            )

                            HorizontalDivider(color = if (eInkMode) Color.Black else scheme.outlineVariant)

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
                                        border = studyChipBorder(selected, eInkMode),
                                        colors = studyChipColors(eInkMode),
                                    )
                                }
                            }
                        }
                    }

                    // Typography & spacing
                    OutlinedCard(
                        colors = cardColors,
                        border = cardBorder,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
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

                            StudySwitchRow(
                                title = "字體加粗（粗體渲染，適用所有內建與自訂字體）",
                                checked = settings.fontBold,
                                onCheckedChange = { onSettingsChange(settings.copy(fontBold = it)) },
                            )

                            HorizontalDivider(color = if (eInkMode) Color.Black else scheme.outlineVariant)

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
                                        border = studyChipBorder(selected, eInkMode),
                                        colors = studyChipColors(eInkMode),
                                    )
                                }
                            }

                            HorizontalDivider(color = if (eInkMode) Color.Black else scheme.outlineVariant)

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

                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun StudyAppearanceAndFontSubpage(
    repository: AppRepository,
    settings: ReaderSettings,
    fontScanVersion: Int,
    eInkMode: Boolean,
    syncStatusStrip: (@Composable () -> Unit)?,
    onSettingsChange: (ReaderSettings) -> Unit,
    onAppThemeChange: (AppThemeMode, Boolean) -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onPickFontsFolder: () -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val bgColor = if (eInkMode) Color.White else scheme.background
    val textColor = if (eInkMode) Color.Black else scheme.onBackground
    val subTextColor = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant
    val cardBorder = BorderStroke(
        if (eInkMode) 1.5.dp else 1.dp,
        if (eInkMode) Color.Black else scheme.outlineVariant,
    )
    val cardColors = CardDefaults.outlinedCardColors(
        containerColor = if (eInkMode) Color.White else scheme.surface,
    )

    var hasAllFilesPermission by remember { mutableStateOf(FontManager.hasAllFilesAccess()) }
    var isScanningFonts by remember { mutableStateOf(false) }
    var availableFonts by remember { mutableStateOf<List<LocalFontItem>>(emptyList()) }

    LaunchedEffect(fontScanVersion, settings.customFontFolderUri) {
        hasAllFilesPermission = FontManager.hasAllFilesAccess()
        isScanningFonts = true
        availableFonts = repository.scanLocalFonts(settings.customFontFolderUri)
        isScanningFonts = false
    }

    Scaffold(
        containerColor = bgColor,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = bgColor,
                    titleContentColor = textColor,
                    navigationIconContentColor = textColor,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回書房")
                    }
                },
                title = {
                    Column {
                        Text("外觀與字體", fontWeight = FontWeight.Bold)
                        Text(
                            text = "App 主題、E-ink 模式、書封大小與預設字型",
                            style = MaterialTheme.typography.labelSmall,
                            color = subTextColor,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            syncStatusStrip?.invoke()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 760.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Theme & E-ink
                    OutlinedCard(
                        colors = cardColors,
                        border = cardBorder,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text("介面主題與電子紙模式", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = textColor)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                AppThemeMode.entries.forEach { mode ->
                                    val selected = !eInkMode && settings.appThemeMode == mode
                                    val modeIcon = when (mode) {
                                        AppThemeMode.SYSTEM -> Icons.Default.BrightnessAuto
                                        AppThemeMode.LIGHT -> Icons.Default.LightMode
                                        AppThemeMode.DARK -> Icons.Default.DarkMode
                                    }
                                    FilterChip(
                                        selected = selected,
                                        onClick = { onAppThemeChange(mode, false) },
                                        leadingIcon = {
                                            Icon(modeIcon, contentDescription = null, modifier = Modifier.size(15.dp))
                                        },
                                        label = { Text(mode.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        border = studyChipBorder(selected, eInkMode),
                                        colors = studyChipColors(eInkMode),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }

                            OutlinedCard(
                                colors = CardDefaults.outlinedCardColors(
                                    containerColor = if (eInkMode) Color(0xFFF2F2F2) else scheme.surfaceContainerLow,
                                ),
                                border = BorderStroke(
                                    if (eInkMode) 1.5.dp else 1.dp,
                                    if (eInkMode) Color.Black else scheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onAppThemeChange(settings.appThemeMode, !eInkMode) },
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
                                            tint = if (eInkMode) Color.Black else scheme.primary,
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
                                        checked = eInkMode,
                                        onCheckedChange = { onAppThemeChange(settings.appThemeMode, it) },
                                    )
                                }
                            }
                        }
                    }

                    // Cover size
                    OutlinedCard(
                        colors = cardColors,
                        border = cardBorder,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("書封大小", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = textColor)
                            Text(
                                text = "同步套用至書架網格與線上瀏覽書封。",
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
                                        border = studyChipBorder(selected, eInkMode),
                                        colors = studyChipColors(eInkMode),
                                    )
                                }
                            }
                        }
                    }

                    // Default font
                    OutlinedCard(
                        colors = cardColors,
                        border = cardBorder,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    val activeFontLabel = settings.customFontName ?: "系統預設明體（Serif）"
                                    Text("預設閱讀字型（支援本機 /Fonts）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = textColor)
                                    Text(
                                        text = "目前：$activeFontLabel",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (eInkMode) Color.Black else scheme.primary,
                                    )
                                }
                                IconButton(onClick = {
                                    scope.launch {
                                        hasAllFilesPermission = FontManager.hasAllFilesAccess()
                                        isScanningFonts = true
                                        availableFonts = repository.scanLocalFonts(settings.customFontFolderUri)
                                        isScanningFonts = false
                                    }
                                }) {
                                    Icon(Icons.Default.Refresh, contentDescription = "重新掃描字體")
                                }
                            }

                            if (!hasAllFilesPermission) {
                                Surface(
                                    color = if (eInkMode) Color(0xFFF2F2F2) else scheme.secondaryContainer,
                                    shape = RoundedCornerShape(10.dp),
                                    border = if (eInkMode) BorderStroke(1.dp, Color.Black) else null,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = "授權「所有檔案存取權」即可自動掃描本機 /Fonts 資料夾，或直接指定字體資料夾。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (eInkMode) Color.Black else scheme.onSecondaryContainer,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(
                                                onClick = onRequestAllFilesAccess,
                                                colors = if (eInkMode) {
                                                    ButtonDefaults.buttonColors(
                                                        containerColor = Color.Black,
                                                        contentColor = Color.White,
                                                    )
                                                } else {
                                                    ButtonDefaults.buttonColors()
                                                },
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            ) { Text("授權讀取 Fonts", style = MaterialTheme.typography.labelMedium) }
                                            OutlinedButton(
                                                onClick = onPickFontsFolder,
                                                border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            ) { Text("指定資料夾", style = MaterialTheme.typography.labelMedium) }
                                        }
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = if (isScanningFonts) "正在掃描字體…" else "已掃描本機字體（共 ${availableFonts.size} 套）",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = subTextColor,
                                    )
                                    TextButton(onClick = onPickFontsFolder) { Text("指定資料夾") }
                                }
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val defaultSelected = settings.customFontPath == null
                                FilterChip(
                                    selected = defaultSelected,
                                    onClick = { onSettingsChange(settings.copy(customFontPath = null, customFontName = null)) },
                                    label = { Text("系統預設明體") },
                                    border = studyChipBorder(defaultSelected, eInkMode),
                                    colors = studyChipColors(eInkMode),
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
                                                )
                                            )
                                        },
                                        label = { Text(font.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        border = studyChipBorder(selected, eInkMode),
                                        colors = studyChipColors(eInkMode),
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
internal fun StudyAboutDialog(
    eInkMode: Boolean,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = if (eInkMode) Color.White else scheme.surface,
        tonalElevation = 0.dp,
        title = {
            Text("關於 Readify", fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("版本：v${BuildConfig.VERSION_NAME}（build ${BuildConfig.VERSION_CODE}）", style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = "支援格式：TXT · EPUB · PDF · CBZ · CBR · ZIP · MOBI · AZW3 · 線上來源",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("關閉")
            }
        },
    )
}

@Composable
private fun StudySwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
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
        )
    }
}

@Composable
private fun studyChipBorder(selected: Boolean, eInkMode: Boolean): BorderStroke {
    val scheme = MaterialTheme.colorScheme
    return BorderStroke(
        width = if (eInkMode && selected) 1.5.dp else if (eInkMode) 1.25.dp else 1.dp,
        color = when {
            eInkMode -> Color.Black
            selected -> scheme.primary
            else -> scheme.outlineVariant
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
