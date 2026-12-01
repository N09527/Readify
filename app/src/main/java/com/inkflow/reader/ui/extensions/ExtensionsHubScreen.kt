package com.inkflow.reader.ui.extensions

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkflow.reader.extensions.AvailableExtension
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.ExtensionRepoItem
import com.inkflow.reader.extensions.InstalledExtension
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.launch
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtensionsHubScreen(
    extensionManager: ExtensionManager,
    eInkMode: Boolean,
    initialRepoUrlToAdd: String? = null,
    onConsumeInitialRepoUrl: () -> Unit = {},
    onOpenSource: (CatalogueSource) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val repos by extensionManager.reposFlow.collectAsState()
    val installed by extensionManager.installedFlow.collectAsState()
    val available by extensionManager.availableFlow.collectAsState()
    val showNsfw by extensionManager.showNsfwFlow.collectAsState()
    val pinnedSourceIds by extensionManager.pinnedSourceIdsFlow.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var isRefreshing by remember { mutableStateOf(false) }
    var busyPkgNames by remember { mutableStateOf<Set<String>>(emptySet()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    var showAddRepoDialog by remember { mutableStateOf(false) }
    var addRepoDraft by remember { mutableStateOf("") }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showUserAgentDialog by remember { mutableStateOf(false) }
    var trustPromptTarget by remember { mutableStateOf<InstalledExtension?>(null) }
    var configuringSource by remember { mutableStateOf<ConfigurableSource?>(null) }
    var webViewSource by remember { mutableStateOf<Pair<String, String>?>(null) }

    BackHandler(onBack = onBack)

    LaunchedEffect(Unit) {
        isRefreshing = true
        extensionManager.reloadInstalledExtensions()
        if (repos.isNotEmpty()) {
            extensionManager.refreshAvailableExtensions()
        }
        isRefreshing = false
    }

    LaunchedEffect(initialRepoUrlToAdd) {
        if (!initialRepoUrlToAdd.isNullOrBlank()) {
            selectedTab = 2
            addRepoDraft = initialRepoUrlToAdd
            showAddRepoDialog = true
            onConsumeInitialRepoUrl()
        }
    }

    val importApkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isRefreshing = true
                val res = extensionManager.installFromLocalUri(uri)
                isRefreshing = false
                res.fold(
                    onSuccess = { ext ->
                        selectedTab = 1
                        if (!ext.isTrusted) {
                            trustPromptTarget = ext
                        } else {
                            statusMessage = "已安裝並載入「${ext.name}」"
                        }
                    },
                    onFailure = { statusMessage = "匯入擴充 APK 失敗：${it.message}" }
                )
            }
        }
    }

    val bgColor = if (eInkMode) Color.White else MaterialTheme.colorScheme.background
    val fgColor = if (eInkMode) Color.Black else MaterialTheme.colorScheme.onBackground

    val updateCount = remember(installed) { installed.count { it.hasUpdate } }

    Scaffold(
        containerColor = bgColor,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = bgColor,
                    titleContentColor = fgColor,
                    navigationIconContentColor = fgColor,
                    actionIconContentColor = fgColor,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回書架")
                    }
                },
                title = {
                    Column {
                        Text("擴充來源", fontWeight = FontWeight.Bold)
                        Text(
                            text = "${installed.count { it.isTrusted }} 個已啟用擴充 · ${repos.size} 個儲存庫",
                            style = MaterialTheme.typography.labelSmall,
                            color = fgColor.copy(alpha = 0.65f),
                        )
                    }
                },
                actions = {
                    IconButton(
                        enabled = !isRefreshing,
                        onClick = {
                            scope.launch {
                                isRefreshing = true
                                extensionManager.reloadInstalledExtensions()
                                extensionManager.refreshAvailableExtensions()
                                    .onFailure { statusMessage = "重新整理失敗：${it.message}" }
                                isRefreshing = false
                            }
                        }
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "重新整理")
                    }
                    IconButton(onClick = { showAddRepoDialog = true }) {
                        Icon(Icons.Default.AddLink, contentDescription = "新增擴充儲存庫")
                    }
                    Box {
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "更多設定")
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("從本機匯入擴充 APK…") },
                                leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    importApkLauncher.launch(
                                        arrayOf("application/vnd.android.package-archive", "*/*")
                                    )
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(if (showNsfw) "顯示成人來源 (18+)：開啟" else "顯示成人來源 (18+)：關閉") },
                                leadingIcon = {
                                    Icon(
                                        if (showNsfw) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    extensionManager.setShowNsfw(!showNsfw)
                                    showOverflowMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("自訂預設 User-Agent…") },
                                leadingIcon = { Icon(Icons.Default.Language, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showUserAgentDialog = true
                                }
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isRefreshing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            statusMessage?.let { msg ->
                Surface(
                    color = if (eInkMode) Color(0xFFEEEEEE) else MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            msg,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            color = fgColor,
                        )
                        IconButton(
                            onClick = { statusMessage = null },
                            modifier = Modifier.size(24.dp),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "關閉提示", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = bgColor,
                contentColor = fgColor,
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("來源瀏覽") }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = {
                        Text(
                            if (updateCount > 0) "擴充套件 ($updateCount)" else "擴充套件"
                        )
                    }
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { Text("儲存庫 (${repos.size})") }
                )
            }

            if (selectedTab != 2) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(if (selectedTab == 0) "搜尋來源名稱或語言（如 zh、ja、en）…" else "搜尋擴充套件名稱、套件 ID 或語言…")
                    },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Clear, contentDescription = "清除")
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }

            when (selectedTab) {
                0 -> SourcesListTab(
                    installed = installed,
                    showNsfw = showNsfw,
                    pinnedSourceIds = pinnedSourceIds,
                    query = searchQuery,
                    onTogglePinSource = { sourceId ->
                        extensionManager.togglePinSource(sourceId)
                    },
                    onOpenSource = onOpenSource,
                    onConfigureSource = { configuringSource = it },
                    onOpenWebView = { name, url -> webViewSource = name to url },
                    onSwitchToRepos = { selectedTab = 2 },
                    onSwitchToExtensions = { selectedTab = 1 },
                )

                1 -> ExtensionsManageTab(
                    extensionManager = extensionManager,
                    installed = installed,
                    available = available,
                    repos = repos,
                    showNsfw = showNsfw,
                    query = searchQuery,
                    busyPkgNames = busyPkgNames,
                    onInstallOrUpdate = { avail ->
                        if (avail.pkgName !in busyPkgNames) {
                            scope.launch {
                                busyPkgNames = busyPkgNames + avail.pkgName
                                val res = extensionManager.installFromAvailable(avail)
                                busyPkgNames = busyPkgNames - avail.pkgName
                                res.fold(
                                    onSuccess = { statusMessage = "已安裝「${it.name}」v${it.versionName}" },
                                    onFailure = { statusMessage = "安裝失敗：${it.message}" }
                                )
                            }
                        }
                    },
                    onPromptTrust = { trustPromptTarget = it },
                    onUninstall = { ext ->
                        scope.launch {
                            extensionManager.uninstallExtension(ext.pkgName)
                            statusMessage = "已移除「${ext.name}」"
                        }
                    },
                    onOpenAddRepo = { showAddRepoDialog = true },
                )

                2 -> RepositoriesManageTab(
                    repos = repos,
                    onAddRepoClick = { showAddRepoDialog = true },
                    onToggleRepoEnabled = { repo, enabled ->
                        scope.launch {
                            extensionManager.setRepositoryEnabled(repo.baseUrl, enabled)
                        }
                    },
                    onCopyRepoUrl = { repo ->
                        clipboard.setText(AnnotatedString("${repo.baseUrl}/index.min.json"))
                        statusMessage = "已複製儲存庫網址"
                    },
                    onDeleteRepo = { repo ->
                        scope.launch {
                            extensionManager.removeRepository(repo.baseUrl)
                            statusMessage = "已移除儲存庫「${repo.name}」"
                        }
                    }
                )
            }
        }
    }

    if (showAddRepoDialog) {
        var isAdding by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!isAdding) showAddRepoDialog = false },
            title = { Text("新增擴充儲存庫", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "請輸入相容於 Tachiyomi / Mihon 的擴充儲存庫網址（支援 repo.json、index.pb 或 index.min.json）：",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = addRepoDraft,
                        onValueChange = { addRepoDraft = it },
                        placeholder = { Text("https://.../index.min.json") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !isAdding && addRepoDraft.isNotBlank(),
                    onClick = {
                        scope.launch {
                            isAdding = true
                            val res = extensionManager.addRepository(addRepoDraft)
                            isAdding = false
                            res.fold(
                                onSuccess = { repo ->
                                    addRepoDraft = ""
                                    showAddRepoDialog = false
                                    selectedTab = 1
                                    statusMessage = "已新增儲存庫「${repo.name}」"
                                },
                                onFailure = { err ->
                                    statusMessage = err.message ?: "新增儲存庫失敗"
                                }
                            )
                        }
                    }
                ) {
                    Text(if (isAdding) "驗證中…" else "新增")
                }
            },
            dismissButton = {
                TextButton(enabled = !isAdding, onClick = { showAddRepoDialog = false }) {
                    Text("取消")
                }
            }
        )
    }

    trustPromptTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { trustPromptTarget = null },
            title = { Text("信任此擴充套件？", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("擴充套件會在應用程式內執行程式碼，請僅信任來自您認可來源的套件。")
                    Text("名稱：${target.name} (${target.versionName})", fontWeight = FontWeight.Medium)
                    Text("套件：${target.pkgName}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "SHA-256 簽章指紋：\n${target.signatureHash}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        extensionManager.trustExtensionSignature(target.signatureHash)
                        trustPromptTarget = null
                        statusMessage = "已信任並啟用「${target.name}」"
                    }
                }) {
                    Text("信任並啟用")
                }
            },
            dismissButton = {
                TextButton(onClick = { trustPromptTarget = null }) {
                    Text("取消")
                }
            }
        )
    }

    if (showUserAgentDialog) {
        val network: NetworkHelper = remember { Injekt.get() }
        var uaDraft by remember { mutableStateOf(network.customUserAgentOverride) }
        AlertDialog(
            onDismissRequest = { showUserAgentDialog = false },
            title = { Text("預設 User-Agent") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "留空並儲存即可恢復系統 WebView 預設 User-Agent。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = uaDraft,
                        onValueChange = { uaDraft = it },
                        placeholder = { Text(network.defaultUserAgent, maxLines = 2) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    network.setCustomUserAgent(uaDraft)
                    showUserAgentDialog = false
                    statusMessage = "已更新預設 User-Agent"
                }) { Text("儲存") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        network.setCustomUserAgent("")
                        showUserAgentDialog = false
                        statusMessage = "已重設為系統預設 User-Agent"
                    }) { Text("重設預設") }
                    TextButton(onClick = { showUserAgentDialog = false }) { Text("取消") }
                }
            }
        )
    }

    configuringSource?.let { src ->
        SourcePreferencesDialog(
            extensionManager = extensionManager,
            source = src,
            onDismiss = { configuringSource = null },
            onChanged = {},
        )
    }

    webViewSource?.let { (name, url) ->
        SourceWebViewDialog(
            initialUrl = url,
            title = name,
            onDismissAndReload = { webViewSource = null },
        )
    }
}

@Composable
private fun SourcesListTab(
    installed: List<InstalledExtension>,
    showNsfw: Boolean,
    pinnedSourceIds: Set<String>,
    query: String,
    onTogglePinSource: (String) -> Unit,
    onOpenSource: (CatalogueSource) -> Unit,
    onConfigureSource: (ConfigurableSource) -> Unit,
    onOpenWebView: (String, String) -> Unit,
    onSwitchToRepos: () -> Unit,
    onSwitchToExtensions: () -> Unit,
) {
    val q = query.trim()
    val allEntries = remember(installed, showNsfw, q) {
        installed
            .filter { it.isTrusted && (showNsfw || !it.isNsfw) }
            .flatMap { ext -> ext.catalogueSources.map { src -> ext to src } }
            .filter { (ext, src) ->
                q.isEmpty() ||
                    src.name.contains(q, ignoreCase = true) ||
                    src.lang.contains(q, ignoreCase = true) ||
                    ext.name.contains(q, ignoreCase = true)
            }
    }

    val pinnedEntries = remember(allEntries, pinnedSourceIds) {
        allEntries.filter { (_, src) -> src.id.toString() in pinnedSourceIds }
    }

    val grouped = remember(allEntries) {
        allEntries
            .groupBy { (_, src) -> src.lang.lowercase().ifBlank { "all" } }
            .toSortedMap(compareBy { lang ->
                when {
                    lang.startsWith("zh") -> "0_$lang"
                    lang == "all" -> "1_all"
                    else -> "2_$lang"
                }
            })
    }

    if (grouped.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(24.dp),
            ) {
                Icon(
                    Icons.Default.Explore,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("尚無已啟用的擴充來源", fontWeight = FontWeight.Bold)
                Text(
                    "請先在「儲存庫」新增擴充套件來源網址，再於「擴充套件」安裝所需的來源套件。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onSwitchToRepos) { Text("管理儲存庫") }
                    Button(onClick = onSwitchToExtensions) { Text("前往擴充套件") }
                }
            }
        }
        return
    }

    @Composable
    fun SourceRowItem(ext: InstalledExtension, src: CatalogueSource, isPinned: Boolean) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onOpenSource(src) }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DrawableIconView(drawable = ext.icon)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(src.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (ext.isNsfw) {
                        Spacer(Modifier.width(6.dp))
                        Text("18+", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
                Text(
                    text = "${src.lang.uppercase()} · ${ext.name}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { onTogglePinSource(src.id.toString()) }) {
                Icon(
                    imageVector = if (isPinned) Icons.Default.Star else Icons.Default.StarBorder,
                    contentDescription = if (isPinned) "取消釘選" else "釘選來源",
                    tint = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (src is HttpSource && src.getHomeUrl().startsWith("http")) {
                IconButton(onClick = { onOpenWebView(src.name, src.getHomeUrl()) }) {
                    Icon(Icons.Default.Public, contentDescription = "開啟來源網站")
                }
            }
            if (src is ConfigurableSource) {
                IconButton(onClick = { onConfigureSource(src) }) {
                    Icon(Icons.Default.Settings, contentDescription = "來源偏好設定")
                }
            }
        }
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        if (pinnedEntries.isNotEmpty()) {
            item(key = "header_pinned") {
                Text(
                    text = "★ 已釘選來源 (${pinnedEntries.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            items(pinnedEntries, key = { (_, src) -> "pin_${src.id}" }) { (ext, src) ->
                SourceRowItem(ext = ext, src = src, isPinned = true)
            }
        }

        grouped.forEach { (lang, entries) ->
            item(key = "header_$lang") {
                Text(
                    text = ExtensionManager.languageDisplayName(lang),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            items(entries, key = { (_, src) -> "src_${src.id}" }) { (ext, src) ->
                SourceRowItem(
                    ext = ext,
                    src = src,
                    isPinned = src.id.toString() in pinnedSourceIds,
                )
            }
        }
    }
}

@Composable
private fun ExtensionsManageTab(
    extensionManager: ExtensionManager,
    installed: List<InstalledExtension>,
    available: List<AvailableExtension>,
    repos: List<ExtensionRepoItem>,
    showNsfw: Boolean,
    query: String,
    busyPkgNames: Set<String>,
    onInstallOrUpdate: (AvailableExtension) -> Unit,
    onPromptTrust: (InstalledExtension) -> Unit,
    onUninstall: (InstalledExtension) -> Unit,
    onOpenAddRepo: () -> Unit,
) {
    val q = query.trim()
    val installedByPkg = remember(installed) { installed.associateBy { it.pkgName } }
    val availByPkg = remember(available) { available.associateBy { it.pkgName } }

    val filteredInstalled = remember(installed, showNsfw, q) {
        installed.filter { ext ->
            (showNsfw || !ext.isNsfw) && (
                q.isEmpty() ||
                    ext.name.contains(q, ignoreCase = true) ||
                    ext.pkgName.contains(q, ignoreCase = true) ||
                    ext.lang.contains(q, ignoreCase = true)
                )
        }
    }

    val filteredAvailable = remember(available, installedByPkg, showNsfw, q) {
        available.filter { ext ->
            ext.pkgName !in installedByPkg &&
                (showNsfw || !ext.isNsfw) && (
                q.isEmpty() ||
                    ext.name.contains(q, ignoreCase = true) ||
                    ext.pkgName.contains(q, ignoreCase = true) ||
                    ext.lang.contains(q, ignoreCase = true) ||
                    ext.sources.any { s -> s.name.contains(q, ignoreCase = true) }
                )
        }
    }

    if (filteredInstalled.isEmpty() && filteredAvailable.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(24.dp),
            ) {
                Icon(Icons.Default.Extension, contentDescription = null, modifier = Modifier.size(48.dp))
                Text(
                    if (repos.isEmpty()) "尚未設定擴充儲存庫" else "找不到符合條件的擴充套件",
                    fontWeight = FontWeight.Bold,
                )
                if (repos.isEmpty()) {
                    Button(onClick = onOpenAddRepo) {
                        Text("新增擴充儲存庫")
                    }
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        if (filteredInstalled.isNotEmpty()) {
            item(key = "sec_installed") {
                Text(
                    text = "已安裝 (${filteredInstalled.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            items(filteredInstalled, key = { "inst_${it.pkgName}" }) { ext ->
                val isBusy = ext.pkgName in busyPkgNames
                val updateTarget = availByPkg[ext.pkgName]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DrawableIconView(drawable = ext.icon)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(ext.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (ext.isNsfw) {
                                Spacer(Modifier.width(6.dp))
                                Text("18+", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        val statusTag = when {
                            !ext.isTrusted -> " · 未信任"
                            ext.isSharedSystemApk -> " · 系統安裝"
                            else -> ""
                        }
                        Text(
                            text = "${ext.lang.uppercase()} · v${ext.versionName}$statusTag",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (!ext.isTrusted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!ext.isTrusted) {
                        Button(onClick = { onPromptTrust(ext) }) {
                            Text("信任")
                        }
                    } else if (ext.hasUpdate && updateTarget != null) {
                        Button(
                            enabled = !isBusy,
                            onClick = { onInstallOrUpdate(updateTarget) },
                        ) {
                            Text(if (isBusy) "更新中…" else "更新")
                        }
                    }
                    if (!ext.isSharedSystemApk) {
                        IconButton(onClick = { onUninstall(ext) }) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "移除擴充套件")
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
        }

        if (filteredAvailable.isNotEmpty()) {
            item(key = "sec_available") {
                Text(
                    text = "可安裝 (${filteredAvailable.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            items(filteredAvailable, key = { "avail_${it.pkgName}" }) { ext ->
                val isBusy = ext.pkgName in busyPkgNames
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DrawableIconView(
                        drawable = null,
                        fallbackUrl = ext.iconUrl,
                        extensionManager = extensionManager,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(ext.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (ext.isNsfw) {
                                Spacer(Modifier.width(6.dp))
                                Text("18+", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        Text(
                            text = "${ext.lang.uppercase()} · v${ext.versionName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        enabled = !isBusy,
                        onClick = { onInstallOrUpdate(ext) },
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text("安裝")
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

@Composable
private fun RepositoriesManageTab(
    repos: List<ExtensionRepoItem>,
    onAddRepoClick: () -> Unit,
    onToggleRepoEnabled: (ExtensionRepoItem, Boolean) -> Unit,
    onCopyRepoUrl: (ExtensionRepoItem) -> Unit,
    onDeleteRepo: (ExtensionRepoItem) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "已設定的擴充儲存庫",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Button(onClick = onAddRepoClick) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("新增儲存庫")
            }
        }

        if (repos.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "尚未加入任何儲存庫。\n點擊右上角「新增儲存庫」輸入 index.min.json 或 index.pb 網址即可開始使用。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                items(repos, key = { it.baseUrl }) { repo ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(repo.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                repo.baseUrl,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Switch(
                            checked = repo.enabled,
                            onCheckedChange = { enabled -> onToggleRepoEnabled(repo, enabled) },
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                        IconButton(onClick = { onCopyRepoUrl(repo) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "複製網址")
                        }
                        IconButton(onClick = { onDeleteRepo(repo) }) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "刪除儲存庫")
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
        }
    }
}
