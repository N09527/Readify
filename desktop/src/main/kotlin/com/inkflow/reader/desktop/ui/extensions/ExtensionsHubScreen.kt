package com.inkflow.reader.desktop.ui.extensions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.desktop.ExtensionRemoteImage
import com.inkflow.reader.desktop.FileDialogs
import com.inkflow.reader.desktop.LocalFileAsyncImage
import com.inkflow.reader.extensions.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtensionsHubScreen(
    extensionManager: ExtensionManager,
    onOpenSource: (DesktopCatalogueSource) -> Unit,
    onBack: () -> Unit
) {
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

    val availableLangs = remember(available) {
        listOf("all") + available.map { it.lang }.distinct().sorted()
    }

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

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("擴充來源中心（相容 Tachiyomi / Mihon 套件）", fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回書架")
                        }
                    },
                    actions = {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("搜尋來源或套件…", fontSize = 13.sp) },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            modifier = Modifier.width(220.dp).padding(end = 8.dp),
                            textStyle = LocalTextStyle.current.copy(fontSize = 13.sp)
                        )

                        OutlinedButton(
                            enabled = !isRefreshing,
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
                            }
                        ) {
                            Icon(Icons.Default.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("安裝 .apk")
                        }
                        Spacer(Modifier.width(6.dp))

                        OutlinedButton(onClick = {
                            repoUrlInput = ""
                            showAddRepoDialog = true
                        }) {
                            Icon(Icons.Default.AddLink, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("新增儲存庫")
                        }
                        Spacer(Modifier.width(6.dp))

                        Button(
                            enabled = !isRefreshing,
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
                            }
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("重新整理")
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                )

                TabRow(selectedTabIndex = selectedTab) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("已啟用來源 (${trustedSources.size})") }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text("套件管理（已裝 ${installed.size} / 可裝 ${filteredAvailable.size}）") }
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        text = { Text("儲存庫與網路設定 (${repos.size})") }
                    )
                }

                if (!statusMessage.isNullOrBlank()) {
                    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isRefreshing) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(10.dp))
                            }
                            Text(statusMessage.orEmpty(), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { statusMessage = null }) { Text("關閉") }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (selectedTab) {
                0 -> {
                    if (trustedSources.isEmpty()) {
                        Column(
                            modifier = Modifier.align(Alignment.Center).padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                            Text("尚無已啟用的擴充來源", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "請先點擊右上角「新增儲存庫」（或直接安裝 .apk 擴充套件），再到「套件管理」分頁安裝所需的漫畫來源。",
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(onClick = { showAddRepoDialog = true }) { Text("新增擴充儲存庫") }
                                OutlinedButton(onClick = { selectedTab = 1 }) { Text("前往套件管理") }
                            }
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(trustedSources, key = { "${it.first.pkgName}:${it.second.id}" }) { (ext, src) ->
                                val isPinned = src.id in pinnedIds
                                OutlinedCard(
                                    modifier = Modifier.fillMaxWidth().clickable { onOpenSource(src) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        LocalFileAsyncImage(
                                            filePath = ext.iconPath,
                                            contentDescription = src.name,
                                            modifier = Modifier.size(42.dp).clip(RoundedCornerShape(8.dp)),
                                            fallback = {
                                                Box(
                                                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primaryContainer),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(src.lang.uppercase().take(3), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text(src.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                                if (src.isNsfw) {
                                                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(4.dp)) {
                                                        Text("18+", fontSize = 10.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
                                                    }
                                                }
                                            }
                                            Text(
                                                "${src.lang.uppercase()} · ${ext.name} v${ext.versionName}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (src.isConfigurable) {
                                            IconButton(onClick = { activePrefSource = src }) {
                                                Icon(Icons.Default.Settings, contentDescription = "來源專屬設定")
                                            }
                                        }
                                        IconButton(onClick = { extensionManager.togglePinSource(src.id) }) {
                                            Icon(
                                                if (isPinned) Icons.Default.Star else Icons.Default.StarBorder,
                                                contentDescription = "釘選來源",
                                                tint = if (isPinned) Color(0xFFFFB300) else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Button(onClick = { onOpenSource(src) }) { Text("瀏覽") }
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("語言篩選：", style = MaterialTheme.typography.labelMedium)
                            listOf("all", "zh", "ja", "en").filter { it in availableLangs }.forEach { l ->
                                FilterChip(
                                    selected = langFilter == l,
                                    onClick = { langFilter = l },
                                    label = { Text(if (l == "all") "全部語言" else l.uppercase()) }
                                )
                            }
                            if (langFilter !in listOf("all", "zh", "ja", "en")) {
                                FilterChip(selected = true, onClick = { langFilter = "all" }, label = { Text(langFilter.uppercase()) })
                            }
                        }
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            if (installed.isNotEmpty()) {
                                item {
                                    Text("已安裝擴充套件 (${installed.size})", fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
                                }
                                items(installed, key = { "inst:${it.pkgName}" }) { ext ->
                                    val isBusy = ext.pkgName in busyPkgSet
                                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            LocalFileAsyncImage(
                                                filePath = ext.iconPath,
                                                contentDescription = ext.name,
                                                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)),
                                                fallback = {
                                                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                                                        Icon(Icons.Default.Extension, contentDescription = null)
                                                    }
                                                }
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(ext.name, fontWeight = FontWeight.SemiBold)
                                                Text(
                                                    "${ext.lang.uppercase()} · v${ext.versionName} · ${ext.pkgName}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (!ext.isTrusted) {
                                                Button(
                                                    onClick = {
                                                        scope.launch {
                                                            extensionManager.trustExtension(ext)
                                                            statusMessage = "已信任「${ext.name}」簽章"
                                                        }
                                                    }
                                                ) { Text("信任並啟用") }
                                            }
                                            if (ext.hasUpdate) {
                                                Button(
                                                    enabled = !isBusy,
                                                    onClick = {
                                                        scope.launch {
                                                            busyPkgSet = busyPkgSet + ext.pkgName
                                                            extensionManager.updateInstalledExtension(ext.pkgName)
                                                                .onSuccess { statusMessage = "已更新「${it.name}」" }
                                                                .onFailure { statusMessage = "更新失敗：${it.message}" }
                                                            busyPkgSet = busyPkgSet - ext.pkgName
                                                        }
                                                    }
                                                ) { Text(if (isBusy) "更新中…" else "更新") }
                                            }
                                            OutlinedButton(
                                                enabled = !isBusy,
                                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                                onClick = {
                                                    scope.launch {
                                                        busyPkgSet = busyPkgSet + ext.pkgName
                                                        extensionManager.uninstallExtension(ext.pkgName)
                                                        busyPkgSet = busyPkgSet - ext.pkgName
                                                    }
                                                }
                                            ) { Text("移除") }
                                        }
                                    }
                                }
                            }

                            item {
                                Text(
                                    "儲存庫可安裝套件 (${filteredAvailable.size})",
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                                )
                            }
                            items(filteredAvailable, key = { "avail:${it.repoUrl}:${it.pkgName}" }) { avail ->
                                val isBusy = avail.pkgName in busyPkgSet
                                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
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
                                                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                                                    Text(avail.lang.uppercase().take(2), fontSize = 11.sp)
                                                }
                                            }
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text(avail.name, fontWeight = FontWeight.SemiBold)
                                                if (avail.isNsfw) {
                                                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(4.dp)) {
                                                        Text("18+", fontSize = 10.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
                                                    }
                                                }
                                            }
                                            Text(
                                                "${avail.lang.uppercase()} · v${avail.versionName} · ${avail.pkgName}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Button(
                                            enabled = !isBusy,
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
                                            }
                                        ) {
                                            if (isBusy) {
                                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                                Spacer(Modifier.width(6.dp))
                                                Text("安裝中")
                                            } else {
                                                Text("安裝")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                2 -> {
                    LazyColumn(
                        contentPadding = PaddingValues(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        item {
                            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("瀏覽與網路偏好設定", fontWeight = FontWeight.Bold)
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                        Column {
                                            Text("顯示 18+ (NSFW) 來源與擴充套件")
                                            Text("關閉後將在來源列表與套件清單隱藏成人分級項目", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Switch(checked = showNsfw, onCheckedChange = { extensionManager.setShowNsfw(it) })
                                    }
                                    HorizontalDivider()
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("自訂 User-Agent 與網站 Cookie（Cloudflare 輔助）")
                                            Text(
                                                if (customUa.isBlank()) "目前使用系統預設桌面瀏覽器 User-Agent" else "目前 UA：$customUa",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        OutlinedButton(onClick = { showUaCookieDialog = true }) {
                                            Text("設定 UA / 匯入 Cookie")
                                        }
                                    }
                                }
                            }
                        }

                        item {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Text("已加入的擴充套件儲存庫 (${repos.size})", fontWeight = FontWeight.Bold)
                                Button(onClick = { showAddRepoDialog = true }) { Text("新增儲存庫") }
                            }
                        }

                        if (repos.isEmpty()) {
                            item {
                                Text(
                                    "尚未新增任何擴充儲存庫。點擊「新增儲存庫」貼上 index.min.json 網址即可載入擴充套件目錄。",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            items(repos, key = { it.baseUrl }) { repo ->
                                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(repo.name, fontWeight = FontWeight.SemiBold)
                                            Text(repo.baseUrl, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Switch(
                                            checked = repo.enabled,
                                            onCheckedChange = { en ->
                                                scope.launch { extensionManager.setRepositoryEnabled(repo, en) }
                                            }
                                        )
                                        IconButton(onClick = {
                                            scope.launch {
                                                extensionManager.removeRepository(repo)
                                                statusMessage = "已移除儲存庫「${repo.name}」"
                                            }
                                        }) {
                                            Icon(Icons.Default.Delete, contentDescription = "刪除儲存庫", tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddRepoDialog) {
        AlertDialog(
            onDismissRequest = { showAddRepoDialog = false },
            title = { Text("新增擴充套件儲存庫") },
            text = {
                Column(modifier = Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            },
            confirmButton = {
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
            },
            dismissButton = { TextButton(onClick = { showAddRepoDialog = false }) { Text("取消") } }
        )
    }

    if (showUaCookieDialog) {
        AlertDialog(
            onDismissRequest = { showUaCookieDialog = false },
            title = { Text("自訂 User-Agent 與網站 Cookie 匯入") },
            text = {
                Column(modifier = Modifier.width(480.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = uaInput,
                        onValueChange = { uaInput = it },
                        label = { Text("自訂 User-Agent（留空代表使用預設）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    HorizontalDivider()
                    Text("若特定網站需通過瀏覽器 Cloudflare 驗證，請確保上方填寫與瀏覽器一致的 User-Agent，並在下方貼上網站網址與 Cookie 字串：", style = MaterialTheme.typography.bodySmall)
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        extensionManager.setCustomUserAgent(uaInput)
                        statusMessage = "已儲存 User-Agent 設定"
                    }
                    showUaCookieDialog = false
                }) { Text("儲存 UA") }
            },
            dismissButton = { TextButton(onClick = { showUaCookieDialog = false }) { Text("關閉") } }
        )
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

    LaunchedEffect(source.id) {
        loading = true
        items = extensionManager.loadSourcePreferenceItems(source.id)
        loading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("來源設定：${source.name}") },
        text = {
            Box(modifier = Modifier.width(460.dp).heightIn(min = 120.dp, max = 420.dp)) {
                if (loading) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                } else if (items.isEmpty()) {
                    Text("此來源沒有提供可自訂的偏好設定。", modifier = Modifier.align(Alignment.Center))
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } }
    )

    editingTextPref?.let { ep ->
        AlertDialog(
            onDismissRequest = { editingTextPref = null },
            title = { Text(ep.dialogTitle) },
            text = {
                OutlinedTextField(
                    value = editTextBuf,
                    onValueChange = { editTextBuf = it },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    val target = ep
                    val v = editTextBuf
                    editingTextPref = null
                    scope.launch {
                        extensionManager.updateSourcePreference(source.id, target, v)
                        items = extensionManager.loadSourcePreferenceItems(source.id)
                    }
                }) { Text("儲存") }
            },
            dismissButton = { TextButton(onClick = { editingTextPref = null }) { Text("取消") } }
        )
    }
}
