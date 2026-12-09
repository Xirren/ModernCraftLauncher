package com.moderncraft.launcher.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.moderncraft.core.DownloadProgress
import com.moderncraft.core.FabricLoaderVersion
import com.moderncraft.core.InstanceManager
import com.moderncraft.core.ModLoaderInstaller
import com.moderncraft.core.NeoForgeVersion
import com.moderncraft.core.RemoteVersion
import kotlinx.coroutines.CancellationException
import java.io.File
import java.util.Locale

@Composable
fun DownloadTab(
    modifier: Modifier,
    showReleases: Boolean,
    onToggleReleases: (Boolean) -> Unit,
    showSnapshots: Boolean,
    onToggleSnapshots: (Boolean) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    loadingManifest: Boolean,
    manifestError: String?,
    remoteVersions: List<RemoteVersion>,
    installedGameCounts: Map<String, Int>,
    downloadingVersionId: String?,
    downloadProgress: DownloadProgress?,
    downloadResultMessage: String?,
    onRefresh: () -> Unit,
    onSelectVersionToInstall: (RemoteVersion) -> Unit,
    onCancelDownload: () -> Unit,
    onGoToLaunch: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val filtered = remember(remoteVersions, showReleases, showSnapshots, searchQuery) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        remoteVersions.filter { v ->
            val typeOk = (showReleases && v.type == "release") || (showSnapshots && v.type == "snapshot")
            val queryOk = q.isEmpty() || v.id.lowercase(Locale.ROOT).contains(q)
            typeOk && queryOk
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(showReleases, showSnapshots, searchQuery) {
        listState.scrollToItem(0)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Material 3 pill SearchBar (no harsh square borders)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            shape = CircleShape,
            color = cs.surfaceContainerHigh
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "搜索版本号",
                            style = MaterialTheme.typography.bodyLarge,
                            color = cs.onSurfaceVariant
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                        cursorBrush = SolidColor(cs.primary),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChange("") }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "清除", tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Clean filter row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = showReleases,
                onClick = { onToggleReleases(!showReleases) },
                leadingIcon = if (showReleases) {
                    { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                } else null,
                label = { Text("正式版") }
            )
            FilterChip(
                selected = showSnapshots,
                onClick = { onToggleSnapshots(!showSnapshots) },
                leadingIcon = if (showSnapshots) {
                    { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                } else null,
                label = { Text("快照版") }
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onRefresh, enabled = !loadingManifest) {
                Icon(Icons.Default.Refresh, contentDescription = "刷新", tint = cs.onSurfaceVariant)
            }
        }

        // Active download card
        if (downloadingVersionId != null && downloadProgress != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = cs.secondaryContainer
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "正在安装 $downloadingVersionId",
                            style = MaterialTheme.typography.titleSmall,
                            color = cs.onSecondaryContainer,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${(downloadProgress.fraction * 100).toInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.onSecondaryContainer
                        )
                        IconButton(onClick = onCancelDownload, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "取消", tint = cs.onSecondaryContainer)
                        }
                    }
                    LinearProgressIndicator(
                        progress = { downloadProgress.fraction },
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                    )
                    val mb = downloadProgress.downloadedBytes / (1024.0 * 1024.0)
                    Text(
                        text = "${downloadProgress.stage} · ${downloadProgress.completedFiles}/${downloadProgress.totalFiles} (${String.format(Locale.US, "%.1f", mb)} MB)",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSecondaryContainer.copy(alpha = 0.8f)
                    )
                }
            }
        } else if (downloadResultMessage != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = cs.surfaceContainerHigh
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = downloadResultMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    if (downloadResultMessage.startsWith("安装完成") || downloadResultMessage.startsWith("下载完成")) {
                        TextButton(onClick = onGoToLaunch) {
                            Text("去启动")
                        }
                    }
                }
            }
        }

        if (manifestError != null) {
            Text(manifestError, color = cs.error, style = MaterialTheme.typography.bodySmall)
        }

        if (loadingManifest) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(strokeWidth = 3.dp)
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(bottom = 14.dp)
            ) {
                itemsIndexed(filtered, key = { _, v -> v.id }) { idx, ver ->
                    val existingCount = installedGameCounts[ver.id] ?: 0
                    val isBusy = downloadingVersionId != null
                    val typeLabel = if (ver.type == "release") "正式版" else "快照版"
                    val shape = segmentedItemShape(idx, filtered.size)

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .clickable(enabled = !isBusy) { onSelectVersionToInstall(ver) },
                        shape = shape,
                        color = cs.surfaceContainerLow
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = ver.id,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = cs.onSurface
                                )
                                Text(
                                    text = buildString {
                                        append(typeLabel)
                                        append(" · ")
                                        append(ver.releaseTime.take(10))
                                        if (existingCount == 1) append(" · 已有 1 个实例")
                                        else if (existingCount > 1) append(" · 已有 $existingCount 个实例")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            FilledTonalButton(
                                onClick = { onSelectVersionToInstall(ver) },
                                enabled = !isBusy,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                            ) {
                                Text(if (existingCount > 0) "新建" else "安装")
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class SheetPickerMode {
    SUMMARY,
    FABRIC,
    NEOFORGE
}

/**
 * HMCL-style instance creation sheet:
 * - Editable custom instance name (auto-generated when loader changes until user edits)
 * - Modular component rows (Minecraft / Fabric / NeoForge with mutual exclusion & clear button)
 * - Produces a single self-contained HMCL `patches` instance folder (no duplicate vanilla folder)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstallVersionBottomSheet(
    mcVersion: RemoteVersion,
    mcDir: File,
    onDismiss: () -> Unit,
    onConfirm: (instanceName: String, fabric: FabricLoaderVersion?, neoForge: NeoForgeVersion?) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var pickerMode by remember { mutableStateOf(SheetPickerMode.SUMMARY) }
    var selectedFabric by remember { mutableStateOf<FabricLoaderVersion?>(null) }
    var selectedNeoForge by remember { mutableStateOf<NeoForgeVersion?>(null) }

    var nameManuallyEdited by remember { mutableStateOf(false) }
    var instanceName by remember(mcVersion.id) {
        mutableStateOf(InstanceManager.suggestInstanceName(mcDir, mcVersion.id, null))
    }

    var fabricList by remember(mcVersion.id) { mutableStateOf<List<FabricLoaderVersion>?>(null) }
    var fabricError by remember(mcVersion.id) { mutableStateOf<String?>(null) }
    var fabricRefreshTick by remember(mcVersion.id) { mutableStateOf(0) }

    var neoForgeList by remember(mcVersion.id) { mutableStateOf<List<NeoForgeVersion>?>(null) }
    var neoForgeError by remember(mcVersion.id) { mutableStateOf<String?>(null) }
    var neoForgeRefreshTick by remember(mcVersion.id) { mutableStateOf(0) }

    fun autoUpdateName(fabric: FabricLoaderVersion?, neoForge: NeoForgeVersion?) {
        if (nameManuallyEdited) return
        val loaderTag = when {
            fabric != null -> "Fabric"
            neoForge != null -> "NeoForge"
            else -> null
        }
        instanceName = InstanceManager.suggestInstanceName(mcDir, mcVersion.id, loaderTag)
    }

    LaunchedEffect(pickerMode, fabricRefreshTick) {
        if (pickerMode == SheetPickerMode.FABRIC && fabricList == null && fabricError == null) {
            try {
                fabricList = ModLoaderInstaller.fetchFabricLoaders(mcVersion.id)
            } catch (e: CancellationException) {
                throw e
            } catch (err: Throwable) {
                fabricError = "获取 Fabric 列表失败: ${err.message}"
            }
        }
    }

    LaunchedEffect(pickerMode, neoForgeRefreshTick) {
        if (pickerMode == SheetPickerMode.NEOFORGE && neoForgeList == null && neoForgeError == null) {
            try {
                neoForgeList = ModLoaderInstaller.fetchNeoForgeVersions(mcVersion.id)
            } catch (e: CancellationException) {
                throw e
            } catch (err: Throwable) {
                neoForgeError = "获取 NeoForge 列表失败: ${err.message}"
            }
        }
    }

    val trimmedName = instanceName.trim()
    val nameError = remember(trimmedName) {
        when {
            trimmedName.isEmpty() -> "实例名称不能为空"
            !InstanceManager.isValidInstanceName(trimmedName) -> "名称不能包含特殊路径字符"
            InstanceManager.instanceExists(mcDir, trimmedName) -> "已存在同名实例，请更换名称"
            else -> null
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when (pickerMode) {
                SheetPickerMode.SUMMARY -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "新建游戏实例",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "自定义实例名称与加载器，安装后可随时在实例设置中调整",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }

                    OutlinedTextField(
                        value = instanceName,
                        onValueChange = {
                            instanceName = it
                            nameManuallyEdited = true
                        },
                        singleLine = true,
                        label = { Text("实例名称") },
                        isError = nameError != null,
                        supportingText = if (nameError != null) {
                            { Text(nameError) }
                        } else null,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // HMCL component stack
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        // Row 0: Minecraft (fixed)
                        ComponentPickerRow(
                            title = "Minecraft",
                            subtitle = mcVersion.id,
                            index = 0,
                            count = 3,
                            enabled = true,
                            selected = true,
                            removable = false,
                            onClick = null,
                            onRemove = null
                        )
                        // Row 1: Fabric
                        val fabricDisabled = selectedNeoForge != null
                        ComponentPickerRow(
                            title = "Fabric",
                            subtitle = when {
                                selectedFabric != null -> selectedFabric!!.version + if (selectedFabric!!.stable) " · 稳定版" else " · 测试版"
                                fabricDisabled -> "与 NeoForge 互斥"
                                else -> "未选择 · 点击选择版本"
                            },
                            index = 1,
                            count = 3,
                            enabled = !fabricDisabled,
                            selected = selectedFabric != null,
                            removable = selectedFabric != null,
                            onClick = { pickerMode = SheetPickerMode.FABRIC },
                            onRemove = {
                                selectedFabric = null
                                autoUpdateName(null, selectedNeoForge)
                            }
                        )
                        // Row 2: NeoForge
                        val neoForgeDisabled = selectedFabric != null
                        ComponentPickerRow(
                            title = "NeoForge",
                            subtitle = when {
                                selectedNeoForge != null -> selectedNeoForge!!.version
                                neoForgeDisabled -> "与 Fabric 互斥"
                                else -> "未选择 · 点击选择版本"
                            },
                            index = 2,
                            count = 3,
                            enabled = !neoForgeDisabled,
                            selected = selectedNeoForge != null,
                            removable = selectedNeoForge != null,
                            onClick = { pickerMode = SheetPickerMode.NEOFORGE },
                            onRemove = {
                                selectedNeoForge = null
                                autoUpdateName(selectedFabric, null)
                            }
                        )
                    }

                    Button(
                        enabled = nameError == null,
                        onClick = { onConfirm(trimmedName, selectedFabric, selectedNeoForge) },
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                    ) {
                        Text("安装实例", style = MaterialTheme.typography.titleSmall)
                    }
                }

                SheetPickerMode.FABRIC -> {
                    SheetSubHeader(
                        title = "选择 Fabric Loader (${mcVersion.id})",
                        onBack = { pickerMode = SheetPickerMode.SUMMARY },
                        onRefresh = {
                            fabricList = null
                            fabricError = null
                            fabricRefreshTick++
                        }
                    )
                    LoaderPickerContainer(
                        items = fabricList,
                        error = fabricError,
                        emptyText = "该版本暂无可用 Fabric Loader"
                    ) { items ->
                        LazyColumn(modifier = Modifier.height(260.dp)) {
                            itemsIndexed(items, key = { _, it -> it.version }) { _, item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedFabric = item
                                            selectedNeoForge = null
                                            autoUpdateName(item, null)
                                            pickerMode = SheetPickerMode.SUMMARY
                                        }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = selectedFabric?.version == item.version,
                                        onClick = {
                                            selectedFabric = item
                                            selectedNeoForge = null
                                            autoUpdateName(item, null)
                                            pickerMode = SheetPickerMode.SUMMARY
                                        }
                                    )
                                    Text(
                                        text = item.version + if (item.stable) " · 稳定版" else " · 测试版",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                    }
                }

                SheetPickerMode.NEOFORGE -> {
                    SheetSubHeader(
                        title = "选择 NeoForge (${mcVersion.id})",
                        onBack = { pickerMode = SheetPickerMode.SUMMARY },
                        onRefresh = {
                            neoForgeList = null
                            neoForgeError = null
                            neoForgeRefreshTick++
                        }
                    )
                    LoaderPickerContainer(
                        items = neoForgeList,
                        error = neoForgeError,
                        emptyText = "该版本暂无可用 NeoForge"
                    ) { items ->
                        LazyColumn(modifier = Modifier.height(260.dp)) {
                            itemsIndexed(items, key = { _, it -> it.version }) { _, item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedNeoForge = item
                                            selectedFabric = null
                                            autoUpdateName(null, item)
                                            pickerMode = SheetPickerMode.SUMMARY
                                        }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = selectedNeoForge?.version == item.version,
                                        onClick = {
                                            selectedNeoForge = item
                                            selectedFabric = null
                                            autoUpdateName(null, item)
                                            pickerMode = SheetPickerMode.SUMMARY
                                        }
                                    )
                                    Text(text = item.version, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetSubHeader(
    title: String,
    onBack: () -> Unit,
    onRefresh: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        IconButton(onClick = onBack) {
            Icon(MclIcons.ArrowBack, contentDescription = "返回")
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        IconButton(onClick = onRefresh) {
            Icon(Icons.Default.Refresh, contentDescription = "刷新")
        }
    }
}

@Composable
private fun ComponentPickerRow(
    title: String,
    subtitle: String,
    index: Int,
    count: Int,
    enabled: Boolean,
    selected: Boolean,
    removable: Boolean,
    onClick: (() -> Unit)?,
    onRemove: (() -> Unit)?
) {
    val cs = MaterialTheme.colorScheme
    val shape = segmentedItemShape(index, count)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f)
            .clip(shape)
            .let { if (enabled && onClick != null) it.clickable { onClick() } else it },
        shape = shape,
        color = if (selected && onClick != null) cs.secondaryContainer else cs.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = if (selected && onClick != null) cs.onSecondaryContainer else cs.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected && onClick != null) {
                        cs.onSecondaryContainer.copy(alpha = 0.8f)
                    } else {
                        cs.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (removable && onRemove != null) {
                IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "清除",
                        tint = cs.onSecondaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else if (enabled && onClick != null) {
                Icon(
                    imageVector = MclIcons.ChevronRight,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
internal fun <T> LoaderPickerContainer(
    items: List<T>?,
    error: String?,
    emptyText: String,
    content: @Composable (List<T>) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = cs.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.padding(14.dp)) {
            when {
                error != null -> Text(error, color = cs.error, style = MaterialTheme.typography.bodySmall)
                items == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("正在获取列表...", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                items.isEmpty() -> Text(emptyText, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                else -> content(items)
            }
        }
    }
}
