package com.inkflow.reader.ui.extensions

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.SourcePreferenceItem
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import kotlinx.coroutines.launch
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
fun ExtensionRemoteCoverImage(
    extensionManager: ExtensionManager,
    sourceId: String?,
    imageUrl: String?,
    titleFallback: String,
    eInkMode: Boolean,
    modifier: Modifier = Modifier,
) {
    var bitmap by remember(sourceId, imageUrl) { mutableStateOf<Bitmap?>(null) }
    var isLoading by remember(sourceId, imageUrl) { mutableStateOf(!imageUrl.isNullOrBlank()) }

    LaunchedEffect(sourceId, imageUrl) {
        if (imageUrl.isNullOrBlank()) {
            bitmap = null
            isLoading = false
        } else {
            isLoading = true
            bitmap = extensionManager.fetchCoverBitmap(sourceId, imageUrl)
            isLoading = false
        }
    }

    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (eInkMode) Color(0xFFF3F3F3) else MaterialTheme.colorScheme.surfaceVariant)
            .then(
                if (eInkMode) Modifier.border(1.dp, Color.Black, shape) else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = titleFallback,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.dp,
            )
        } else {
            Column(
                modifier = Modifier.padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = Icons.Default.MenuBook,
                    contentDescription = null,
                    tint = if (eInkMode) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(26.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = titleFallback,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = if (eInkMode) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun DrawableIconView(
    drawable: Drawable?,
    fallbackUrl: String? = null,
    extensionManager: ExtensionManager? = null,
    modifier: Modifier = Modifier.size(40.dp),
) {
    val localBmp = remember(drawable) {
        runCatching { drawable?.toBitmap(96, 96) }.getOrNull()
    }
    var remoteBmp by remember(fallbackUrl) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(localBmp, fallbackUrl) {
        if (localBmp == null && !fallbackUrl.isNullOrBlank() && extensionManager != null) {
            remoteBmp = extensionManager.fetchCoverBitmap(null, fallbackUrl, maxDimensionPx = 160)
        }
    }

    val bmp = localBmp ?: remoteBmp
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            modifier = modifier.clip(RoundedCornerShape(8.dp)),
            contentScale = ContentScale.Fit,
        )
    } else {
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Default.Extension,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SourceWebViewDialog(
    initialUrl: String,
    title: String,
    userAgentOverride: String? = null,
    onDismissAndReload: () -> Unit,
) {
    val network: NetworkHelper = remember { Injekt.get() }
    var currentTitle by remember { mutableStateOf(title) }
    var currentUrl by remember { mutableStateOf(initialUrl) }
    var progress by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    Dialog(
        onDismissRequest = {
            runCatching { CookieManager.getInstance().flush() }
            webViewRef?.destroy()
            onDismissAndReload()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(currentTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                currentUrl,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            runCatching { CookieManager.getInstance().flush() }
                            webViewRef?.destroy()
                            onDismissAndReload()
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "完成並返回")
                        }
                    },
                    actions = {
                        IconButton(onClick = { webViewRef?.reload() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "重新整理")
                        }
                        TextButton(onClick = {
                            runCatching { CookieManager.getInstance().flush() }
                            webViewRef?.destroy()
                            onDismissAndReload()
                        }) {
                            Text("完成", fontWeight = FontWeight.Bold)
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
                if (progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = true
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                builtInZoomControls = true
                                displayZoomControls = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                userAgentString = network.resolveUserAgentForUrl(initialUrl, userAgentOverride)
                            }
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    if (!url.isNullOrBlank()) currentUrl = url
                                    runCatching { CookieManager.getInstance().flush() }
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }

                                override fun onReceivedTitle(view: WebView?, t: String?) {
                                    if (!t.isNullOrBlank()) currentTitle = t
                                }
                            }
                            webViewRef = this
                            loadUrl(initialUrl)
                        }
                    },
                )
            }
        }
    }
}

@Composable
fun SourcePreferencesDialog(
    extensionManager: ExtensionManager,
    source: ConfigurableSource,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var items by remember(source) { mutableStateOf(extensionManager.loadSourcePreferenceItems(source)) }
    var editingListPref by remember { mutableStateOf<SourcePreferenceItem.ListPref?>(null) }
    var editingMultiPref by remember { mutableStateOf<SourcePreferenceItem.MultiSelectPref?>(null) }
    var editingTextPref by remember { mutableStateOf<SourcePreferenceItem.EditTextPref?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${source.name} 來源設定", fontWeight = FontWeight.Bold) },
        text = {
            if (items.isEmpty()) {
                Text("此來源沒有可調整的偏好設定。")
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(items, key = { it.key }) { pref ->
                        when (pref) {
                            is SourcePreferenceItem.SwitchPref -> {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            val next = !pref.checked
                                            scope.launch {
                                                extensionManager.updateSourcePreference(source, pref.key, next)
                                                items = extensionManager.loadSourcePreferenceItems(source)
                                                onChanged()
                                            }
                                        }
                                        .padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(pref.title, fontWeight = FontWeight.Medium)
                                        if (pref.summary.isNotBlank()) {
                                            Text(
                                                pref.summary,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    if (pref.isCheckBox) {
                                        Checkbox(checked = pref.checked, onCheckedChange = null)
                                    } else {
                                        Switch(checked = pref.checked, onCheckedChange = null)
                                    }
                                }
                            }
                            is SourcePreferenceItem.ListPref -> {
                                val currentLabel = pref.entries.getOrNull(
                                    pref.entryValues.indexOf(pref.currentValue)
                                ) ?: pref.currentValue
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { editingListPref = pref }
                                        .padding(vertical = 8.dp)
                                ) {
                                    Text(pref.title, fontWeight = FontWeight.Medium)
                                    Text(
                                        currentLabel.ifBlank { pref.summary },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            is SourcePreferenceItem.MultiSelectPref -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { editingMultiPref = pref }
                                        .padding(vertical = 8.dp)
                                ) {
                                    Text(pref.title, fontWeight = FontWeight.Medium)
                                    Text(
                                        "已選取 ${pref.selectedValues.size} 項",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            is SourcePreferenceItem.EditTextPref -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { editingTextPref = pref }
                                        .padding(vertical = 8.dp)
                                ) {
                                    Text(pref.title, fontWeight = FontWeight.Medium)
                                    Text(
                                        pref.currentText.ifBlank { pref.summary.ifBlank { "點擊輸入…" } },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("關閉")
            }
        }
    )

    editingListPref?.let { lp ->
        AlertDialog(
            onDismissRequest = { editingListPref = null },
            title = { Text(lp.title) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(lp.entries.indices.toList()) { idx ->
                        val label = lp.entries[idx]
                        val value = lp.entryValues.getOrElse(idx) { label }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    scope.launch {
                                        extensionManager.updateSourcePreference(source, lp.key, value)
                                        items = extensionManager.loadSourcePreferenceItems(source)
                                        editingListPref = null
                                        onChanged()
                                    }
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = value == lp.currentValue, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { editingListPref = null }) { Text("取消") }
            }
        )
    }

    editingMultiPref?.let { mp ->
        var selected by remember(mp) { mutableStateOf(mp.selectedValues) }
        AlertDialog(
            onDismissRequest = { editingMultiPref = null },
            title = { Text(mp.title) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(mp.entries.indices.toList()) { idx ->
                        val label = mp.entries[idx]
                        val value = mp.entryValues.getOrElse(idx) { label }
                        val checked = value in selected
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selected = if (checked) selected - value else selected + value
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Spacer(Modifier.width(8.dp))
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        extensionManager.updateSourcePreference(source, mp.key, selected)
                        items = extensionManager.loadSourcePreferenceItems(source)
                        editingMultiPref = null
                        onChanged()
                    }
                }) { Text("儲存") }
            },
            dismissButton = {
                TextButton(onClick = { editingMultiPref = null }) { Text("取消") }
            }
        )
    }

    editingTextPref?.let { tp ->
        var draft by remember(tp) { mutableStateOf(tp.currentText) }
        AlertDialog(
            onDismissRequest = { editingTextPref = null },
            title = { Text(tp.dialogTitle) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = false,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        extensionManager.updateSourcePreference(source, tp.key, draft)
                        items = extensionManager.loadSourcePreferenceItems(source)
                        editingTextPref = null
                        onChanged()
                    }
                }) { Text("儲存") }
            },
            dismissButton = {
                TextButton(onClick = { editingTextPref = null }) { Text("取消") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceFilterBottomSheet(
    filters: FilterList,
    onReset: () -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    var mutationTick by remember { mutableIntStateOf(0) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("搜尋篩選條件", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        onReset()
                        mutationTick++
                    }) {
                        Text("重設")
                    }
                    Button(onClick = onApply) {
                        Text("套用搜尋")
                    }
                }
            }
            Spacer(Modifier.height(10.dp))

            key(mutationTick) {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 460.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(filters.size) { index ->
                        FilterRowEditor(
                            filter = filters[index],
                            onMutated = { mutationTick++ },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterRowEditor(
    filter: Filter<*>,
    onMutated: () -> Unit,
) {
    when (filter) {
        is Filter.Header -> {
            if (filter.name.isNotBlank()) {
                Text(
                    text = filter.name,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                )
            }
        }
        is Filter.Separator -> {
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        }
        is Filter.Text -> {
            OutlinedTextField(
                value = filter.state,
                onValueChange = {
                    filter.state = it
                    onMutated()
                },
                label = { Text(filter.name) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is Filter.CheckBox -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        filter.state = !filter.state
                        onMutated()
                    }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = filter.state, onCheckedChange = null)
                Spacer(Modifier.width(8.dp))
                Text(filter.name)
            }
        }
        is Filter.TriState -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        filter.state = (filter.state + 1) % 3
                        onMutated()
                    }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val icon = when (filter.state) {
                    Filter.TriState.STATE_INCLUDE -> Icons.Default.CheckBox
                    Filter.TriState.STATE_EXCLUDE -> Icons.Default.DisabledByDefault
                    else -> Icons.Default.CheckBoxOutlineBlank
                }
                val tint = when (filter.state) {
                    Filter.TriState.STATE_INCLUDE -> MaterialTheme.colorScheme.primary
                    Filter.TriState.STATE_EXCLUDE -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Icon(icon, contentDescription = null, tint = tint)
                Spacer(Modifier.width(8.dp))
                Text(filter.name)
            }
        }
        is Filter.Select<*> -> {
            var expanded by remember { mutableStateOf(false) }
            val currentLabel = filter.values.getOrNull(filter.state)?.toString().orEmpty()
            Box(modifier = Modifier.fillMaxWidth()) {
                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = true },
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(filter.name, fontWeight = FontWeight.Medium)
                        Text(currentLabel, color = MaterialTheme.colorScheme.primary)
                    }
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    filter.values.forEachIndexed { idx, option ->
                        DropdownMenuItem(
                            text = { Text(option.toString()) },
                            onClick = {
                                filter.state = idx
                                expanded = false
                                onMutated()
                            }
                        )
                    }
                }
            }
        }
        is Filter.Sort -> {
            var expanded by remember { mutableStateOf(false) }
            val sel = filter.state
            val summary = if (sel != null) {
                val label = filter.values.getOrElse(sel.index) { "" }
                "$label ${if (sel.ascending) "↑" else "↓"}"
            } else "預設"
            Box(modifier = Modifier.fillMaxWidth()) {
                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = true },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(filter.name, fontWeight = FontWeight.Medium)
                        Text(summary, color = MaterialTheme.colorScheme.primary)
                    }
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    filter.values.forEachIndexed { idx, label ->
                        DropdownMenuItem(
                            text = { Text("$label（切換升/降序）") },
                            onClick = {
                                val nextAsc = if (sel?.index == idx) !sel.ascending else false
                                filter.state = Filter.Sort.Selection(idx, nextAsc)
                                expanded = false
                                onMutated()
                            }
                        )
                    }
                }
            }
        }
        is Filter.Group<*> -> {
            var expanded by remember { mutableStateOf(false) }
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(filter.name, fontWeight = FontWeight.SemiBold)
                    Icon(
                        if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                    )
                }
                if (expanded) {
                    Column(modifier = Modifier.padding(start = 12.dp)) {
                        filter.state.filterIsInstance<Filter<*>>().forEach { child ->
                            FilterRowEditor(filter = child, onMutated = onMutated)
                        }
                    }
                }
            }
        }
    }
}
