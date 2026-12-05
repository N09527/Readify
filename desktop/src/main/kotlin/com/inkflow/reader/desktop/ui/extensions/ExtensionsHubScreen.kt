package com.inkflow.reader.desktop.ui.extensions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.desktop.ExtensionRemoteImage
import com.inkflow.reader.desktop.FileDialogs
import com.inkflow.reader.desktop.LocalFileAsyncImage
import com.inkflow.reader.desktop.ui.*
import com.inkflow.reader.extensions.*
import kotlinx.coroutines.launch

private fun formatLangDisplay(code: String): String = when (code.lowercase()) {
    "all" -> "全部語系"
    "zh" -> "中文 (ZH)"
    "zh-hant" -> "繁體 (ZH-HANT)"
    "zh-hans" -> "簡體 (ZH-HANS)"
    "ja" -> "日文 (JA)"
    "en" -> "英文 (EN)"
    "ko" -> "韓文 (KO)"
    else -> code.uppercase()
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExtensionsHubScreen(
    extensionManager: ExtensionManager,
    onOpenSource: (DesktopCatalogueSource) -> Unit,
    onBack: () -> Unit
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    val repos by extensionManager.reposFlow.collectAsState()
    val available by extensionManager.availableFlow.collectAsState()
    val installed by extensionManager.installedFlow.collectAsState()
    val showNsfw by extensionManager.showNsfwFlow.collectAsState()
    val pinnedIds by extensionManager.pinnedSourcesFlow.collectAsState()
    val customUa by extensionManager.customUserAgentFlow.collectAsState()
    val hostToast by extensionManager.toastFlow.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var langFilter by remember { mutableStateOf("all") }
    var isRefreshing by remember { mutableStateOf(false) }
    var busyPkgSet by remember { mutableStateOf<Set<String>>(emptySet()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    var showAddRepoDialog by remember { mutableStateOf(false) }
    var repoUrlInput by remember { mutableStateOf("") }

    var showUaCookieDialog by remember { mutableStateOf(false) }
    var uaInput by remember(customUa) { mutableStateOf(customUa) }
    var cookieSiteUrl by remember { mutableStateOf("") }
    var cookieRawHeader by remember { mutableStateOf("") }

    var activePrefSource by remember { mutableStateOf<DesktopCatalogueSource?>(null) }

    LaunchedEffect(Unit) {
        isRefreshing = true
        extensionManager.reloadAllState().onFailure {
            statusMessage = "擴充主機初始化提示：${it.message}"
        }
        isRefreshing = false
    }

    LaunchedEffect(hostToast) {
        if (!hostToast.isNullOrBlank()) {
            statusMessage = hostToast
            extensionManager.consumeToast()
        }
    }

    val trustedSources = remember(installed, showNsfw, pinnedIds, searchQuery) {
        val q = searchQuery.trim().lowercase()
        extensionManager.getAllTrustedCatalogueSources().filter { (ext, src) ->
            q.isEmpty() || src.name.lowercase().contains(q) || ext.name.lowercase().contains(q) || src.lang.lowercase().contains(q)
        }
    }

    // Prioritize common reading languages first while exposing ALL available languages!
    val availableLangs = remember(available) {
        val priorityOrder = listOf("all", "zh", "zh-hant", "zh-hans", "ja", "en", "ko")
        val rawSet = available.map { it.lang.lowercase() }.distinct()
        val prioritized = priorityOrder.filter { it == "all" || it in rawSet }
        val rest = rawSet.filter { it !in priorityOrder }.sorted()
        (prioritized + rest).distinct()
    }

    LaunchedEffect(availableLangs) {
        if (langFilter.lowercase() !in availableLangs) {
            langFilter = "all"
        }
    }

    val updatableInstalled = remember(installed) { installed.filter { it.hasUpdate } }
    val untrustedInstalled = remember(installed) { installed.filter { !it.isTrusted } }
    val regularInstalled = remember(installed) { installed.filter { !it.hasUpdate } }

    val filteredAvailable = remember(available, showNsfw, searchQuery, langFilter, installed) {
        val q = searchQuery.trim().lowercase()
        val installedPkgs = installed.map { it.pkgName }.toSet()
        available.filter { ext ->
            ext.pkgName !in installedPkgs &&
                (showNsfw || !ext.isNsfw) &&
                (langFilter == "all" || ext.lang.equals(langFilter, ignoreCase = true)) &&
                (q.isEmpty() || ext.name.lowercase().contains(q) || ext.pkgName.lowercase().contains(q) ||
                    ext.sources.any { it.name.lowercase().contains(q) })
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(cs.background)) {
        val isCompact = maxWidth < 820.dp
        val isNarrow = maxWidth < 480.dp
        val isUltraNarrow = maxWidth < 360.dp
        val sidePad = if (isUltraNarrow) 10.dp else 18.dp
        val cardBorder = BorderStroke(
            width = if (eInk) 1.25.dp else 1.dp,
            color = if (eInk) Color.Black else cs.outlineVariant
        )
        val cardShape = RoundedCornerShape(if (eInk) 6.dp else 12.dp)

        Scaffold(
            containerColor = cs.background,
            topBar = {
                Surface(
                    color = if (eInk) Color.White else cs.surface,
                    tonalElevation = if (eInk) 0.dp else 2.dp
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = sidePad, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ReadifyTooltipIconButton(
                                tooltip = "返回書架 (Esc)",
                                onClick = onBack,
                                size = 36.dp
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回書架")
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isNarrow) "擴充來源中心" else "擴充來源中心（相容 Tachiyomi / Mihon 套件）",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = if (isUltraNarrow) 16.sp else 18.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!isCompact) {
                                    Text(
                                        text = "支援安裝 .apk 擴充套件、管理儲存庫索引、釘選常用來源與設定 Cookie",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (!isCompact) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text("搜尋來源或套件…", fontSize = 12.sp) },
                                    singleLine = true,
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(17.dp)) },
                                    trailingIcon = if (searchQuery.isNotEmpty()) {
                                        {
                                            IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(26.dp)) {
                                                Icon(Icons.Default.Clear, contentDescription = "清除", modifier = Modifier.size(15.dp))
                                            }
                                        }
                                    } else null,
                                    modifier = Modifier.width(220.dp),
                                    textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
                                    shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp)
                                )
                            }
                        }

                        if (isCompact) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("搜尋來源或套件…", fontSize = 13.sp) },
                                singleLine = true,
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                trailingIcon = if (searchQuery.isNotEmpty()) {
                                    {
                                        IconButton(onClick = { searchQuery = "" }) {
                                            Icon(Icons.Default.Clear, contentDescription = "清除", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                } else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = sidePad, vertical = 2.dp),
                                textStyle = LocalTextStyle.current.copy(fontSize = 13.sp)
                            )
                        }

                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = sidePad, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                enabled = !isRefreshing,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                border = cardBorder,
                                onClick = {
                                    scope.launch {
                                        val apk = FileDialogs.pickApkFile() ?: return@launch
                                        isRefreshing = true
                                        statusMessage = "正在安裝本機擴充套件：${apk.name}…"
                                        val res = extensionManager.installLocalApkFile(apk)
                                        statusMessage = res.fold(
                                            onSuccess = { "已安裝並啟用「${it.name}」" },
                                            onFailure = { "安裝失敗：${it.message}" }
                                        )
                                        isRefreshing = false
                                    }
                                },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                            ) {
                                Icon(Icons.Default.InstallMobile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("安裝 .apk", fontSize = 12.sp)
                            }

                            OutlinedButton(
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                border = cardBorder,
                                onClick = {
                                    repoUrlInput = ""
                                    showAddRepoDialog = true
                                },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                            ) {
                                Icon(Icons.Default.AddLink, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("新增儲存庫", fontSize = 12.sp)
                            }

                            Button(
                                enabled = !isRefreshing,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                onClick = {
                                    scope.launch {
                                        isRefreshing = true
                                        statusMessage = "正在同步所有擴充儲存庫索引…"
                                        val res = extensionManager.refreshAvailableExtensions()
                                        statusMessage = res.fold(
                                            onSuccess = { "重新整理完成，共載入 $it 個可用擴充套件" },
                                            onFailure = { "重新整理失敗：${it.message}" }
                                        )
                                        isRefreshing = false
                                    }
                                },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("重新整理", fontSize = 12.sp)
                            }
                        }

                        TabRow(
                            selectedTabIndex = selectedTab,
                            containerColor = if (eInk) Color.White else cs.surface
                        ) {
                            Tab(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                text = {
                                    Text(
                                        if (isNarrow) "來源 (${trustedSources.size})" else "已啟用來源 (${trustedSources.size})",
                                        fontSize = if (isUltraNarrow) 12.sp else 13.sp,
                                        fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                            Tab(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                text = {
                                    val updSuffix = if (updatableInstalled.isNotEmpty()) " · 可更新 ${updatableInstalled.size}" else ""
                                    Text(
                                        if (isNarrow) "套件 (${installed.size}/${filteredAvailable.size})$updSuffix"
                                        else "套件管理（已裝 ${installed.size} / 可裝 ${filteredAvailable.size}$updSuffix）",
                                        fontSize = if (isUltraNarrow) 12.sp else 13.sp,
                                        fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                            Tab(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                text = {
                                    Text(
                                        if (isNarrow) "設定 (${repos.size})" else "儲存庫與網路設定 (${repos.size})",
                                        fontSize = if (isUltraNarrow) 12.sp else 13.sp,
                                        fontWeight = if (selectedTab == 2) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }

                        if (!statusMessage.isNullOrBlank()) {
                            Surface(
                                color = if (eInk) Color(0xFFEDEDED) else cs.secondaryContainer,
                                border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = sidePad, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (isRefreshing) {
                                        ReadifyLoadingIndicator(size = 16.dp)
                                    }
                                    Text(
                                        statusMessage.orEmpty(),
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSecondaryContainer
                                    )
                                    TextButton(onClick = { statusMessage = null }) { Text("關閉", fontSize = 12.sp) }
                                }
                            }
                        }

                        HorizontalDivider(
                            thickness = if (eInk) 1.25.dp else 1.dp,
                            color = if (eInk) Color.Black else cs.outlineVariant
                        )
                    }
                }
            }
        ) { padding ->
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.TopCenter
            ) {
                when (selectedTab) {
                    // ---------------- Tab 0: Trusted Enabled Sources ----------------
                    0 -> {
                        val tab0ListState = rememberLazyListState()
                        if (trustedSources.isEmpty() && untrustedInstalled.isEmpty()) {
                            Column(
                                modifier = Modifier.align(Alignment.Center).widthIn(max = 520.dp).padding(sidePad * 2),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(52.dp), tint = cs.primary)
                                Text("尚無已啟用的擴充來源", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                                Text(
                                    "請先點擊上方「新增儲存庫」（或直接安裝 .apk 擴充套件），再到「套件管理」分頁安裝所需的漫畫來源。",
                                    color = cs.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { showAddRepoDialog = true },
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) { Text("新增擴充儲存庫") }
                                    OutlinedButton(
                                        onClick = { selectedTab = 1 },
                                        border = cardBorder,
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) { Text("前往套件管理") }
                                }
                            }
                        } else {
                            Box(modifier = Modifier.fillMaxSize()) {
                                LazyColumn(
                                    state = tab0ListState,
                                    contentPadding = PaddingValues(start = sidePad, end = sidePad + 10.dp, top = 14.dp, bottom = 20.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    if (untrustedInstalled.isNotEmpty()) {
                                        item(key = "untrusted_notice") {
                                            Surface(
                                                shape = cardShape,
                                                color = if (eInk) Color(0xFFEDEDED) else cs.tertiaryContainer,
                                                border = BorderStroke(1.25.dp, if (eInk) Color.Black else cs.tertiary),
                                                modifier = Modifier.widthIn(max = 1040.dp).fillMaxWidth()
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(12.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                ) {
                                                    Icon(Icons.Default.Warning, contentDescription = null, tint = cs.onTertiaryContainer)
                                                    Text(
                                                        "有 ${untrustedInstalled.size} 個已安裝擴充套件尚未信任簽章，信任後才會顯示於來源列表。",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = cs.onTertiaryContainer,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    Button(
                                                        onClick = { selectedTab = 1 },
                                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                                    ) { Text("前往信任", fontSize = 12.sp) }
                                                }
                                            }
                                        }
                                    }

                                    items(trustedSources, key = { "${it.first.pkgName}:${it.second.id}" }) { (ext, src) ->
                                        val isPinned = src.id in pinnedIds
                                        Surface(
                                            shape = cardShape,
                                            color = if (eInk) Color.White else cs.surface,
                                            border = cardBorder,
                                            modifier = Modifier
                                                .widthIn(max = 1040.dp)
                                                .fillMaxWidth()
                                                .clip(cardShape)
                                                .pointerHoverIcon(PointerIcon.Hand)
                                                .clickable { onOpenSource(src) }
                                        ) {
                                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                ) {
                                                    LocalFileAsyncImage(
                                                        filePath = ext.iconPath,
                                                        contentDescription = src.name,
                                                        modifier = Modifier.size(42.dp).clip(RoundedCornerShape(8.dp)),
                                                        fallback = {
                                                            Box(
                                                                modifier = Modifier.fillMaxSize().background(if (eInk) Color(0xFFEDEDED) else cs.primaryContainer),
                                                                contentAlignment = Alignment.Center
                                                            ) {
                                                                Text(src.lang.uppercase().take(3), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                            }
                                                        }
                                                    )
                                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            Text(src.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                            if (src.isNsfw) {
                                                                NsfwBadgePill()
                                                            }
                                                            if (isPinned) {
                                                                Surface(
                                                                    color = if (eInk) Color(0xFFEDEDED) else cs.tertiaryContainer,
                                                                    border = if (eInk) BorderStroke(0.8.dp, Color.Black) else null,
                                                                    shape = RoundedCornerShape(4.dp)
                                                                ) {
                                                                    Text(
                                                                        "釘選",
                                                                        fontSize = 10.sp,
                                                                        color = cs.onTertiaryContainer,
                                                                        fontWeight = FontWeight.SemiBold,
                                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                                    )
                                                                }
                                                            }
                                                        }
                                                        Text(
                                                            "${formatLangDisplay(src.lang)} · ${ext.name} v${ext.versionName}",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = cs.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    if (!isNarrow) {
                                                        if (src.isConfigurable) {
                                                            ReadifyTooltipIconButton(
                                                                tooltip = "來源專屬偏好設定",
                                                                onClick = { activePrefSource = src },
                                                                size = 36.dp
                                                            ) {
                                                                Icon(Icons.Default.Settings, contentDescription = "來源專屬設定")
                                                            }
                                                        }
                                                        ReadifyTooltipIconButton(
                                                            tooltip = if (isPinned) "取消釘選來源" else "釘選至頂端",
                                                            onClick = { extensionManager.togglePinSource(src.id) },
                                                            size = 36.dp
                                                        ) {
                                                            Icon(
                                                                if (isPinned) Icons.Default.Star else Icons.Default.StarBorder,
                                                                contentDescription = "釘選來源",
                                                                tint = if (isPinned) (if (eInk) Color.Black else cs.tertiary) else cs.onSurfaceVariant
                                                            )
                                                        }
                                                        Button(
                                                            onClick = { onOpenSource(src) },
                                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                                        ) { Text("瀏覽作品") }
                                                    }
                                                }
                                                if (isNarrow) {
                                                    FlowRow(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        if (src.isConfigurable) {
                                                            IconButton(onClick = { activePrefSource = src }, modifier = Modifier.size(34.dp)) {
                                                                Icon(Icons.Default.Settings, contentDescription = "來源專屬設定")
                                                            }
                                                        }
                                                        IconButton(onClick = { extensionManager.togglePinSource(src.id) }, modifier = Modifier.size(34.dp)) {
                                                            Icon(
                                                                if (isPinned) Icons.Default.Star else Icons.Default.StarBorder,
                                                                contentDescription = "釘選來源",
                                                                tint = if (isPinned) (if (eInk) Color.Black else cs.tertiary) else cs.onSurfaceVariant
                                                            )
                                                        }
                                                        Button(
                                                            onClick = { onOpenSource(src) },
                                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                                        ) { Text("瀏覽", fontSize = 12.sp) }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                ReadifyVerticalScrollbar(
                                    lazyListState = tab0ListState,
                                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp)
                                )
                            }
                        }
                    }

                    // ---------------- Tab 1: Installed & Available Extensions ----------------
                    1 -> {
                        val tab1ListState = rememberLazyListState()
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            // Full Language Filter Strip (Fixed: displays ALL availableLangs cleanly!)
                            Surface(
                                color = if (eInk) Color.White else cs.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column {
                                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        LazyRow(
                                            modifier = Modifier
                                                .widthIn(max = 1040.dp + sidePad * 2)
                                                .fillMaxWidth()
                                                .padding(horizontal = sidePad, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            item {
                                                Text(
                                                    "語系篩選：",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = cs.onSurfaceVariant,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                            items(availableLangs, key = { "lang:$it" }) { l ->
                                                FilterChip(
                                                    selected = langFilter.equals(l, ignoreCase = true),
                                                    onClick = { langFilter = l },
                                                    label = { Text(formatLangDisplay(l), fontSize = 12.sp) },
                                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                                )
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = if (eInk) Color.Black else cs.outlineVariant)
                                }
                            }

                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                LazyColumn(
                                    state = tab1ListState,
                                    contentPadding = PaddingValues(start = sidePad, end = sidePad + 10.dp, top = 12.dp, bottom = 24.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    // Priority Group: Updatable Extensions ("可更新 (N)")
                                    if (updatableInstalled.isNotEmpty()) {
                                        item(key = "hdr_updates") {
                                            Row(
                                                modifier = Modifier.widthIn(max = 1040.dp).fillMaxWidth().padding(vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Surface(
                                                        color = if (eInk) Color.Black else cs.primary,
                                                        shape = RoundedCornerShape(6.dp)
                                                    ) {
                                                        Text(
                                                            "可更新 (${updatableInstalled.size})",
                                                            color = cs.onPrimary,
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                        )
                                                    }
                                                    Text("發現新版擴充套件", fontWeight = FontWeight.Bold)
                                                }
                                                OutlinedButton(
                                                    enabled = busyPkgSet.isEmpty(),
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                    border = cardBorder,
                                                    onClick = {
                                                        scope.launch {
                                                            for (ext in updatableInstalled) {
                                                                busyPkgSet = busyPkgSet + ext.pkgName
                                                                extensionManager.updateInstalledExtension(ext.pkgName)
                                                                busyPkgSet = busyPkgSet - ext.pkgName
                                                            }
                                                            statusMessage = "已完成全部擴充套件更新！"
                                                        }
                                                    },
                                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                                ) {
                                                    Text("全部更新", fontSize = 12.sp)
                                                }
                                            }
                                        }
                                        items(updatableInstalled, key = { "upd:${it.pkgName}" }) { ext ->
                                            InstalledExtensionCard(
                                                ext = ext,
                                                isBusy = ext.pkgName in busyPkgSet,
                                                cardShape = cardShape,
                                                cardBorder = BorderStroke(
                                                    width = if (eInk) 1.5.dp else 1.5.dp,
                                                    color = if (eInk) Color.Black else cs.primary
                                                ),
                                                onTrust = {
                                                    scope.launch {
                                                        extensionManager.trustExtension(ext)
                                                        statusMessage = "已信任「${ext.name}」簽章"
                                                    }
                                                },
                                                onUpdate = {
                                                    scope.launch {
                                                        busyPkgSet = busyPkgSet + ext.pkgName
                                                        extensionManager.updateInstalledExtension(ext.pkgName)
                                                            .onSuccess { statusMessage = "已更新「${it.name}」" }
                                                            .onFailure { statusMessage = "更新失敗：${it.message}" }
                                                        busyPkgSet = busyPkgSet - ext.pkgName
                                                    }
                                                },
                                                onUninstall = {
                                                    scope.launch {
                                                        busyPkgSet = busyPkgSet + ext.pkgName
                                                        extensionManager.uninstallExtension(ext.pkgName)
                                                        busyPkgSet = busyPkgSet - ext.pkgName
                                                    }
                                                },
                                                modifier = Modifier.widthIn(max = 1040.dp).fillMaxWidth()
                                            )
                                        }
                                    }

                                    // Regular Installed Extensions
                                    if (regularInstalled.isNotEmpty()) {
                                        item(key = "hdr_installed") {
                                            Text(
                                                "已安裝擴充套件 (${regularInstalled.size})",
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.widthIn(max = 1040.dp).fillMaxWidth().padding(top = 4.dp, bottom = 2.dp)
                                            )
                                        }
                                        items(regularInstalled, key = { "inst:${it.pkgName}" }) { ext ->
                                            InstalledExtensionCard(
                                                ext = ext,
                                                isBusy = ext.pkgName in busyPkgSet,
                                                cardShape = cardShape,
                                                cardBorder = cardBorder,
                                                onTrust = {
                                                    scope.launch {
                                                        extensionManager.trustExtension(ext)
                                                        statusMessage = "已信任「${ext.name}」簽章"
                                                    }
                                                },
                                                onUpdate = {},
                                                onUninstall = {
                                                    scope.launch {
                                                        busyPkgSet = busyPkgSet + ext.pkgName
                                                        extensionManager.uninstallExtension(ext.pkgName)
                                                        busyPkgSet = busyPkgSet - ext.pkgName
                                                    }
                                                },
                                                modifier = Modifier.widthIn(max = 1040.dp).fillMaxWidth()
                                            )
                                        }
                                    }

                                    // Available Repo Extensions
                                    item(key = "hdr_available") {
                                        Text(
                                            "儲存庫可安裝套件 (${filteredAvailable.size})",
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.widthIn(max = 1040.dp).fillMaxWidth().padding(top = 8.dp, bottom = 2.dp)
                                        )
                                    }
                                    if (filteredAvailable.isEmpty()) {
                                        item(key = "empty_available") {
                                            Surface(
                                                shape = cardShape,
                                                color = if (eInk) Color.White else cs.surface,
                                                border = cardBorder,
                                                modifier = Modifier.widthIn(max = 1040.dp).fillMaxWidth()
                                            ) {
                                                Text(
                                                    text = if (repos.isEmpty()) {
                                                        "尚未加入任何儲存庫。請點擊上方「新增儲存庫」載入擴充套件清單。"
                                                    } else {
                                                        "目前語系或關鍵字篩選下沒有可安裝的套件。"
                                                    },
                                                    color = cs.onSurfaceVariant,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    modifier = Modifier.padding(16.dp)
                                                )
                                            }
                                        }
                                    } else {
                                        items(filteredAvailable, key = { "avail:${it.repoUrl}:${it.pkgName}" }) { avail ->
                                            val isBusy = avail.pkgName in busyPkgSet
                                            Surface(
                                                shape = cardShape,
                                                color = if (eInk) Color.White else cs.surface,
                                                border = cardBorder,
                                                modifier = Modifier.widthIn(max = 1040.dp).fillMaxWidth()
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(12.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                ) {
                                                    ExtensionRemoteImage(
                                                        sourceId = "0",
                                                        imageUrl = avail.iconUrl,
                                                        contentDescription = avail.name,
                                                        modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)),
                                                        fallback = {
                                                            Box(
                                                                Modifier.fillMaxSize().background(if (eInk) Color(0xFFEDEDED) else cs.surfaceVariant),
                                                                contentAlignment = Alignment.Center
                                                            ) {
                                                                Text(avail.lang.uppercase().take(2), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                            }
                                                        }
                                                    )
                                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            Text(avail.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                            if (avail.isNsfw) {
                                                                NsfwBadgePill()
                                                            }
                                                        }
                                                        Text(
                                                            "${formatLangDisplay(avail.lang)} · v${avail.versionName}",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = cs.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    Button(
                                                        enabled = !isBusy,
                                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                                        onClick = {
                                                            scope.launch {
                                                                busyPkgSet = busyPkgSet + avail.pkgName
                                                                statusMessage = "正在下載並轉換「${avail.name}」…"
                                                                val res = extensionManager.installFromAvailable(avail)
                                                                statusMessage = res.fold(
                                                                    onSuccess = { "已安裝「${it.name}」！" },
                                                                    onFailure = { "安裝「${avail.name}」失敗：${it.message}" }
                                                                )
                                                                busyPkgSet = busyPkgSet - avail.pkgName
                                                            }
                                                        },
                                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                                    ) {
                                                        Text(if (isBusy) "安裝中…" else "安裝", fontSize = 12.sp)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                ReadifyVerticalScrollbar(
                                    lazyListState = tab1ListState,
                                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp)
                                )
                            }
                        }
                    }

                    // ---------------- Tab 2: Repos & Network Settings ----------------
                    2 -> {
                        val tab2ListState = rememberLazyListState()
                        Box(modifier = Modifier.fillMaxSize()) {
                            LazyColumn(
                                state = tab2ListState,
                                contentPadding = PaddingValues(start = sidePad, end = sidePad + 10.dp, top = 14.dp, bottom = 24.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.fillMaxSize()
                            ) {
                                item(key = "net_prefs") {
                                    Surface(
                                        shape = cardShape,
                                        color = if (eInk) Color.White else cs.surface,
                                        border = cardBorder,
                                        modifier = Modifier.widthIn(max = 1040.dp).fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Text("瀏覽分級與網路連線設定", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                    Text("顯示 18+ (NSFW) 來源與擴充套件", fontWeight = FontWeight.Medium)
                                                    Text(
                                                        "關閉後將在來源列表與套件清單隱藏成人分級項目",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = cs.onSurfaceVariant
                                                    )
                                                }
                                                Switch(checked = showNsfw, onCheckedChange = { extensionManager.setShowNsfw(it) })
                                            }
                                            HorizontalDivider(color = if (eInk) Color.Black else cs.outlineVariant)
                                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text("自訂 User-Agent 與網站 Cookie（Cloudflare 驗證輔助）", fontWeight = FontWeight.Medium)
                                                Text(
                                                    if (customUa.isBlank()) "目前使用系統預設桌面瀏覽器 User-Agent" else "目前 UA：$customUa",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = cs.onSurfaceVariant,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                OutlinedButton(
                                                    onClick = { showUaCookieDialog = true },
                                                    border = cardBorder,
                                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                                ) {
                                                    Text("設定 UA / 匯入網站 Cookie")
                                                }
                                            }
                                        }
                                    }
                                }

                                item(key = "repo_header") {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.widthIn(max = 1040.dp).fillMaxWidth()
                                    ) {
                                        Text(
                                            "已加入的擴充套件儲存庫 (${repos.size})",
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.align(Alignment.CenterVertically)
                                        )
                                        Button(
                                            onClick = { showAddRepoDialog = true },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        ) { Text("新增儲存庫") }
                                    }
                                }

                                if (repos.isEmpty()) {
                                    item(key = "repo_empty") {
                                        Text(
                                            "尚未新增任何擴充儲存庫。點擊「新增儲存庫」貼上 index.min.json 網址即可載入擴充套件目錄。",
                                            color = cs.onSurfaceVariant,
                                            modifier = Modifier.widthIn(max = 1040.dp).fillMaxWidth()
                                        )
                                    }
                                } else {
                                    items(repos, key = { it.baseUrl }) { repo ->
                                        Surface(
                                            shape = cardShape,
                                            color = if (eInk) Color.White else cs.surface,
                                            border = cardBorder,
                                            modifier = Modifier.widthIn(max = 1040.dp).fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(repo.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(
                                                        repo.baseUrl,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = cs.onSurfaceVariant,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Switch(
                                                    checked = repo.enabled,
                                                    onCheckedChange = { en ->
                                                        scope.launch { extensionManager.setRepositoryEnabled(repo, en) }
                                                    }
                                                )
                                                IconButton(
                                                    onClick = {
                                                        scope.launch {
                                                            extensionManager.removeRepository(repo)
                                                            statusMessage = "已移除儲存庫「${repo.name}」"
                                                        }
                                                    },
                                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                                ) {
                                                    Icon(Icons.Default.Delete, contentDescription = "刪除儲存庫", tint = cs.error)
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            ReadifyVerticalScrollbar(
                                lazyListState = tab2ListState,
                                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddRepoDialog) {
        ResponsiveModalDialog(
            title = "新增擴充套件儲存庫",
            onDismissRequest = { showAddRepoDialog = false },
            buttons = {
                TextButton(onClick = { showAddRepoDialog = false }) { Text("取消") }
                Button(
                    enabled = repoUrlInput.isNotBlank() && !isRefreshing,
                    onClick = {
                        val url = repoUrlInput.trim()
                        showAddRepoDialog = false
                        scope.launch {
                            isRefreshing = true
                            statusMessage = "正在驗證並載入儲存庫…"
                            val res = extensionManager.addRepository(url)
                            statusMessage = res.fold(
                                onSuccess = {
                                    selectedTab = 1
                                    "成功新增儲存庫「${it.name}」！"
                                },
                                onFailure = { "新增儲存庫失敗：${it.message}" }
                            )
                            isRefreshing = false
                        }
                    }
                ) { Text("新增並同步") }
            }
        ) {
            Text(
                "請輸入相容 Tachiyomi / Mihon / Keiyoushi 的儲存庫網址（支援 .../index.min.json、.../index.pb 或 tachiyomi://add-repo?url=...）：",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = repoUrlInput,
                onValueChange = { repoUrlInput = it },
                placeholder = { Text("https://.../index.min.json") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (showUaCookieDialog) {
        ResponsiveModalDialog(
            title = "自訂 User-Agent 與網站 Cookie 匯入",
            onDismissRequest = { showUaCookieDialog = false },
            buttons = {
                TextButton(onClick = { showUaCookieDialog = false }) { Text("關閉") }
                Button(onClick = {
                    scope.launch {
                        extensionManager.setCustomUserAgent(uaInput)
                        statusMessage = "已儲存 User-Agent 設定"
                    }
                    showUaCookieDialog = false
                }) { Text("儲存 UA") }
            }
        ) {
            OutlinedTextField(
                value = uaInput,
                onValueChange = { uaInput = it },
                label = { Text("自訂 User-Agent（留空代表使用預設）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            HorizontalDivider()
            Text(
                "若特定網站需通過瀏覽器 Cloudflare 驗證，請確保上方填寫與瀏覽器一致的 User-Agent，並在下方貼上網站網址與 Cookie 字串：",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = cookieSiteUrl,
                onValueChange = { cookieSiteUrl = it },
                label = { Text("目標網站網址（例：https://example.com）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = cookieRawHeader,
                onValueChange = { cookieRawHeader = it },
                label = { Text("Cookie 內容（例：cf_clearance=xxx; session=yyy）") },
                modifier = Modifier.fillMaxWidth()
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    enabled = cookieSiteUrl.isNotBlank() && cookieRawHeader.isNotBlank(),
                    onClick = {
                        scope.launch {
                            val res = extensionManager.importWebsiteCookies(cookieSiteUrl, cookieRawHeader)
                            statusMessage = res.fold(
                                onSuccess = { "已成功匯入 $it 筆 Cookie！" },
                                onFailure = { "匯入 Cookie 失敗：${it.message}" }
                            )
                        }
                    }
                ) { Text("匯入 Cookie") }
                TextButton(onClick = {
                    scope.launch {
                        extensionManager.clearAllCookies()
                        statusMessage = "已清除擴充主機所有 Cookie"
                    }
                }) { Text("清除全部 Cookie") }
            }
        }
    }

    activePrefSource?.let { src ->
        SourcePreferencesDialog(
            source = src,
            extensionManager = extensionManager,
            onDismiss = { activePrefSource = null }
        )
    }
}

@Composable
private fun NsfwBadgePill() {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    Surface(
        color = if (eInk) Color.White else cs.errorContainer,
        border = BorderStroke(if (eInk) 1.dp else 0.6.dp, if (eInk) Color.Black else cs.error.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(4.dp)
    ) {
        Text(
            text = "18+",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = if (eInk) Color.Black else cs.onErrorContainer,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstalledExtensionCard(
    ext: InstalledExtension,
    isBusy: Boolean,
    cardShape: RoundedCornerShape,
    cardBorder: BorderStroke,
    onTrust: () -> Unit,
    onUpdate: () -> Unit,
    onUninstall: () -> Unit,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme

    Surface(
        shape = cardShape,
        color = if (eInk) Color.White else cs.surface,
        border = cardBorder,
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                LocalFileAsyncImage(
                    filePath = ext.iconPath,
                    contentDescription = ext.name,
                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)),
                    fallback = {
                        Box(
                            Modifier.fillMaxSize().background(if (eInk) Color(0xFFEDEDED) else cs.secondaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Extension, contentDescription = null)
                        }
                    }
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(ext.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (ext.isNsfw) {
                            NsfwBadgePill()
                        }
                        if (!ext.isTrusted) {
                            Surface(
                                color = if (eInk) Color(0xFFEDEDED) else cs.tertiaryContainer,
                                border = BorderStroke(1.dp, if (eInk) Color.Black else cs.tertiary),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(Icons.Default.Warning, contentDescription = null, tint = cs.onTertiaryContainer, modifier = Modifier.size(11.dp))
                                    Text(
                                        "未信任簽章",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = cs.onTertiaryContainer
                                    )
                                }
                            }
                        }
                        if (ext.hasUpdate) {
                            Surface(
                                color = if (eInk) Color.Black else cs.primaryContainer,
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    "有可用更新",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (eInk) Color.White else cs.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    Text(
                        "${formatLangDisplay(ext.lang)} · v${ext.versionName} · ${ext.pkgName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!ext.isTrusted) {
                    Button(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        onClick = onTrust,
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                    ) { Text("信任並啟用", fontSize = 12.sp) }
                }
                if (ext.hasUpdate) {
                    Button(
                        enabled = !isBusy,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        onClick = onUpdate,
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                    ) { Text(if (isBusy) "更新中…" else "更新套件", fontSize = 12.sp) }
                }
                OutlinedButton(
                    enabled = !isBusy,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                    border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                    onClick = onUninstall,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) { Text("移除", fontSize = 12.sp) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SourcePreferencesDialog(
    source: DesktopCatalogueSource,
    extensionManager: ExtensionManager,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var items by remember(source.id) { mutableStateOf<List<SourcePreferenceItem>>(emptyList()) }
    var loading by remember(source.id) { mutableStateOf(true) }
    var editingTextPref by remember { mutableStateOf<SourcePreferenceItem.EditTextPref?>(null) }
    var editTextBuf by remember { mutableStateOf("") }
    val prefListState = rememberLazyListState()

    LaunchedEffect(source.id) {
        loading = true
        items = extensionManager.loadSourcePreferenceItems(source.id)
        loading = false
    }

    ResponsiveModalDialog(
        title = "來源設定：${source.name}",
        onDismissRequest = onDismiss,
        scrollableBody = false,
        buttons = {
            Button(onClick = onDismiss) { Text("完成") }
        }
    ) {
        Box(modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 380.dp)) {
            if (loading) {
                ReadifyLoadingIndicator(label = "正在讀取偏好設定…", modifier = Modifier.align(Alignment.Center))
            } else if (items.isEmpty()) {
                Text("此來源沒有提供可自訂的偏好設定。", modifier = Modifier.align(Alignment.Center))
            } else {
                LazyColumn(
                    state = prefListState,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(end = 10.dp)
                ) {
                    items(items, key = { "${it.index}:${it.key}" }) { pref ->
                        when (pref) {
                            is SourcePreferenceItem.SwitchPref -> {
                                ListItem(
                                    headlineContent = { Text(pref.title) },
                                    supportingContent = if (pref.summary.isNotBlank()) ({ Text(pref.summary) }) else null,
                                    trailingContent = {
                                        Switch(
                                            checked = pref.checked,
                                            onCheckedChange = { next ->
                                                scope.launch {
                                                    extensionManager.updateSourcePreference(source.id, pref, next)
                                                    items = extensionManager.loadSourcePreferenceItems(source.id)
                                                }
                                            }
                                        )
                                    }
                                )
                            }
                            is SourcePreferenceItem.ListPref -> {
                                var menuOpen by remember { mutableStateOf(false) }
                                val curIdx = pref.entryValues.indexOf(pref.currentValue)
                                val curLabel = pref.entries.getOrNull(curIdx) ?: pref.currentValue
                                ListItem(
                                    headlineContent = { Text(pref.title) },
                                    supportingContent = { Text(curLabel.ifBlank { pref.summary }) },
                                    trailingContent = {
                                        Box {
                                            OutlinedButton(onClick = { menuOpen = true }) { Text("選擇") }
                                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                                pref.entries.forEachIndexed { idx, label ->
                                                    val v = pref.entryValues.getOrElse(idx) { label }
                                                    DropdownMenuItem(
                                                        text = { Text(if (v == pref.currentValue) "✓ $label" else label) },
                                                        onClick = {
                                                            menuOpen = false
                                                            scope.launch {
                                                                extensionManager.updateSourcePreference(source.id, pref, v)
                                                                items = extensionManager.loadSourcePreferenceItems(source.id)
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                )
                            }
                            is SourcePreferenceItem.MultiSelectPref -> {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                                    Text(pref.title, fontWeight = FontWeight.SemiBold)
                                    pref.entries.forEachIndexed { idx, label ->
                                        val v = pref.entryValues.getOrElse(idx) { label }
                                        val checked = v in pref.selectedValues
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(
                                                checked = checked,
                                                onCheckedChange = { en ->
                                                    val nextSet = if (en) pref.selectedValues + v else pref.selectedValues - v
                                                    scope.launch {
                                                        extensionManager.updateSourcePreference(source.id, pref, nextSet)
                                                        items = extensionManager.loadSourcePreferenceItems(source.id)
                                                    }
                                                }
                                            )
                                            Text(label, fontSize = 13.sp)
                                        }
                                    }
                                }
                            }
                            is SourcePreferenceItem.EditTextPref -> {
                                ListItem(
                                    headlineContent = { Text(pref.title) },
                                    supportingContent = { Text(pref.currentText.ifBlank { pref.summary }) },
                                    trailingContent = {
                                        OutlinedButton(onClick = {
                                            editTextBuf = pref.currentText
                                            editingTextPref = pref
                                        }) { Text("編輯") }
                                    }
                                )
                            }
                        }
                    }
                }
                ReadifyVerticalScrollbar(
                    lazyListState = prefListState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                )
            }
        }
    }

    editingTextPref?.let { ep ->
        ResponsiveModalDialog(
            title = ep.dialogTitle,
            onDismissRequest = { editingTextPref = null },
            buttons = {
                TextButton(onClick = { editingTextPref = null }) { Text("取消") }
                Button(onClick = {
                    val target = ep
                    val v = editTextBuf
                    editingTextPref = null
                    scope.launch {
                        extensionManager.updateSourcePreference(source.id, target, v)
                        items = extensionManager.loadSourcePreferenceItems(source.id)
                    }
                }) { Text("儲存") }
            }
        ) {
            OutlinedTextField(
                value = editTextBuf,
                onValueChange = { editTextBuf = it },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
