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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.DisabledByDefault
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import com.inkflow.reader.ui.theme.LocalEInkMode
import com.inkflow.reader.ui.theme.ReadifyBookCoverFallback
import com.inkflow.reader.ui.theme.ReadifyLinearProgress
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
    val scheme = MaterialTheme.colorScheme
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

    val bmp = bitmap
    val showCoverSkeleton = com.inkflow.reader.ui.theme.rememberDelayedLoading(isLoading && bmp == null)
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (eInkMode) Color.White else scheme.surfaceContainerHigh)
            .border(
                width = if (eInkMode) 1.25.dp else 0.75.dp,
                color = if (eInkMode) Color.Black else scheme.outlineVariant,
                shape = shape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = titleFallback,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (showCoverSkeleton) {
            // Static calm skeleton placeholder shown only after 200ms (zero shimmer / zero spinner)
            Column(
                modifier = Modifier.padding(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.MenuBook,
                    contentDescription = null,
                    tint = if (eInkMode) Color.Black else scheme.onSurfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.size(24.dp),
                )
                Spacer(Modifier.height(6.dp))
                Surface(
                    color = if (eInkMode) Color(0xFFEDEDED) else scheme.surfaceVariant,
                    border = if (eInkMode) BorderStroke(1.dp, Color.Black) else null,
                    shape = RoundedCornerShape(4.dp),
                ) {
                    Text(
                        text = "載入書封",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (eInkMode) Color.Black else scheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        } else {
            ReadifyBookCoverFallback(
                title = titleFallback,
                eInkMode = eInkMode,
                compact = false,
                modifier = Modifier.fillMaxSize(),
            )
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
    val eInk = LocalEInkMode.current
    val scheme = MaterialTheme.colorScheme
    val localBmp = remember(drawable) {
        runCatching { drawable?.toBitmap(96, 96) }.getOrNull()
    }
    var remoteBmp by remember(fallbackUrl) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(localBmp, fallbackUrl) {
        if (localBmp == null && !fallbackUrl.isNullOrBlank() && extensionManager != null) {
            remoteBmp = extensionManager.fetchCoverBitmap(null, fallbackUrl, maxDimensionPx = 160)
        }
    }

    val shape = RoundedCornerShape(8.dp)
    val bmp = localBmp ?: remoteBmp
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            modifier = modifier
                .clip(shape)
                .then(if (eInk) Modifier.border(1.dp, Color.Black, shape) else Modifier),
            contentScale = ContentScale.Fit,
        )
    } else {
        Surface(
            modifier = modifier,
            shape = shape,
            color = if (eInk) Color(0xFFEDEDED) else scheme.secondaryContainer,
            border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Default.Extension,
                    contentDescription = null,
                    tint = if (eInk) Color.Black else scheme.onSecondaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
internal fun ExtensionPillBadge(
    text: String,
    isWarning: Boolean = false,
    eInkMode: Boolean = LocalEInkMode.current,
) {
    val scheme = MaterialTheme.colorScheme
    val bg = when {
        eInkMode && isWarning -> Color.Black
        eInkMode -> Color(0xFFEDEDED)
        isWarning -> scheme.errorContainer
        else -> scheme.secondaryContainer
    }
    val fg = when {
        eInkMode && isWarning -> Color.White
        eInkMode -> Color.Black
        isWarning -> scheme.onErrorContainer
        else -> scheme.onSecondaryContainer
    }
    Surface(
        color = bg,
        border = if (eInkMode) BorderStroke(1.dp, Color.Black) else null,
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
        )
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
    val eInk = LocalEInkMode.current
    val scheme = MaterialTheme.colorScheme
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
            containerColor = if (eInk) Color.White else scheme.background,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = if (eInk) Color.White else scheme.surface,
                        titleContentColor = if (eInk) Color.Black else scheme.onSurface,
                    ),
                    title = {
                        Column {
                            Text(currentTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                currentUrl,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (eInk) Color(0xFF222222) else scheme.onSurfaceVariant,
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
                    },
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (progress in 1..99) {
                    ReadifyLinearProgress(
                        progress = progress / 100f,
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
    val eInk = LocalEInkMode.current
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var items by remember(source) { mutableStateOf(extensionManager.loadSourcePreferenceItems(source)) }
    var editingListPref by remember { mutableStateOf<SourcePreferenceItem.ListPref?>(null) }
    var editingMultiPref by remember { mutableStateOf<SourcePreferenceItem.MultiSelectPref?>(null) }
    var editingTextPref by remember { mutableStateOf<SourcePreferenceItem.EditTextPref?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = if (eInk) Color.White else scheme.surface,
        tonalElevation = if (eInk) 0.dp else 4.dp,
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
                                                color = scheme.onSurfaceVariant,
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
                                        color = scheme.primary,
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
                                        color = scheme.primary,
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
                                        color = scheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = if (eInk) Color.Black else scheme.outlineVariant)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("關閉")
            }
        },
    )

    editingListPref?.let { lp ->
        AlertDialog(
            onDismissRequest = { editingListPref = null },
            containerColor = if (eInk) Color.White else scheme.surface,
            tonalElevation = if (eInk) 0.dp else 4.dp,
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
            },
        )
    }

    editingMultiPref?.let { mp ->
        var selected by remember(mp) { mutableStateOf(mp.selectedValues) }
        AlertDialog(
            onDismissRequest = { editingMultiPref = null },
            containerColor = if (eInk) Color.White else scheme.surface,
            tonalElevation = if (eInk) 0.dp else 4.dp,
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
            },
        )
    }

    editingTextPref?.let { tp ->
        var draft by remember(tp) { mutableStateOf(tp.currentText) }
        AlertDialog(
            onDismissRequest = { editingTextPref = null },
            containerColor = if (eInk) Color.White else scheme.surface,
            tonalElevation = if (eInk) 0.dp else 4.dp,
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
            },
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
    val eInk = LocalEInkMode.current
    val scheme = MaterialTheme.colorScheme
    var mutationTick by remember { mutableIntStateOf(0) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (eInk) Color.White else scheme.surfaceContainerLow,
        contentColor = scheme.onSurface,
        tonalElevation = 0.dp,
        scrimColor = if (eInk) Color.Black.copy(alpha = 0.28f) else BottomSheetDefaults.ScrimColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            Text(
                text = "搜尋篩選條件",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )

            Spacer(Modifier.height(6.dp))

            key(mutationTick) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(filters.size) { index ->
                        FilterRowEditor(
                            filter = filters[index],
                            eInkMode = eInk,
                            onMutated = { mutationTick++ },
                        )
                    }
                }
            }

            HorizontalDivider(
                color = if (eInk) Color.Black else scheme.outlineVariant,
                modifier = Modifier.padding(top = 10.dp),
            )

            // Sticky bottom action row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = {
                        onReset()
                        mutationTick++
                    },
                    border = BorderStroke(1.dp, if (eInk) Color.Black else scheme.outline),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("重設條件")
                }
                Button(
                    onClick = onApply,
                    modifier = Modifier.weight(1.4f),
                ) {
                    Text("套用篩選搜尋")
                }
            }
        }
    }
}

@Composable
private fun FilterRowEditor(
    filter: Filter<*>,
    eInkMode: Boolean,
    onMutated: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    when (filter) {
        is Filter.Header -> {
            if (filter.name.isNotBlank()) {
                Text(
                    text = filter.name,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = scheme.primary,
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                )
            }
        }
        is Filter.Separator -> {
            HorizontalDivider(
                color = if (eInkMode) Color.Black else scheme.outlineVariant,
                modifier = Modifier.padding(vertical = 4.dp),
            )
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
                val tint = when {
                    eInkMode -> Color.Black
                    filter.state == Filter.TriState.STATE_INCLUDE -> scheme.primary
                    filter.state == Filter.TriState.STATE_EXCLUDE -> scheme.error
                    else -> scheme.onSurfaceVariant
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
                    colors = CardDefaults.outlinedCardColors(
                        containerColor = if (eInkMode) Color.White else scheme.surface
                    ),
                    border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(filter.name, fontWeight = FontWeight.Medium)
                        Text(currentLabel, color = scheme.primary)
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
                            },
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
                    colors = CardDefaults.outlinedCardColors(
                        containerColor = if (eInkMode) Color.White else scheme.surface
                    ),
                    border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(filter.name, fontWeight = FontWeight.Medium)
                        Text(summary, color = scheme.primary)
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
                            },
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
                            FilterRowEditor(filter = child, eInkMode = eInkMode, onMutated = onMutated)
                        }
                    }
                }
            }
        }
    }
}
