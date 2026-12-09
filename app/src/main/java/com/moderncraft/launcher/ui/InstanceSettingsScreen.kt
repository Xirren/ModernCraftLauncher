package com.moderncraft.launcher.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.moderncraft.core.DownloadProgress
import com.moderncraft.core.FabricLoaderVersion
import com.moderncraft.core.HmclVersionJson
import com.moderncraft.core.InstalledVersion
import com.moderncraft.core.InstanceManager
import com.moderncraft.core.InstanceSettings
import com.moderncraft.core.ModLoaderInstaller
import com.moderncraft.core.NeoForgeVersion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

private enum class LoaderPickerTarget {
    FABRIC,
    NEOFORGE
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstanceSettingsScreen(
    version: InstalledVersion,
    mcDir: File,
    settings: InstanceSettings,
    onSettingsChange: (InstanceSettings) -> Unit,
    isBusy: Boolean,
    busyTarget: String?,
    downloadProgress: DownloadProgress?,
    statusMessage: String?,
    onCancelTask: () -> Unit,
    onInstallFabric: (FabricLoaderVersion) -> Unit,
    onInstallNeoForge: (NeoForgeVersion) -> Unit,
    onRemoveLoader: (patchId: String) -> Unit,
    onRenameInstance: suspend (newId: String) -> Result<Unit>,
    onDeleteInstance: suspend () -> Result<Unit>,
    onBack: () -> Unit
) {
    BackHandler(enabled = true) { onBack() }

    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var showJvmArgsDialog by remember { mutableStateOf(false) }
    var showGameArgsDialog by remember { mutableStateOf(false) }
    var showServerDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var pendingRemovePatch by remember { mutableStateOf<Pair<String, String>?>(null) } // (patchId, label)
    var loaderPickerTarget by remember { mutableStateOf<LoaderPickerTarget?>(null) }
    var localError by remember { mutableStateOf<String?>(null) }
    var mutatingInstance by remember { mutableStateOf(false) }

    var modCount by remember(version.id, settings.versionIsolation) { mutableIntStateOf(0) }
    LaunchedEffect(version.id, settings.versionIsolation) {
        modCount = withContext(Dispatchers.IO) {
            InstanceManager.countMods(mcDir, version.id, settings.versionIsolation)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(MclIcons.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(
                        text = "实例设置",
                        style = MaterialTheme.typography.headlineSmall
                    )
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            // Instance hero summary card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = cs.secondaryContainer
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = version.id,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append(version.summaryLabel)
                            if (modCount > 0) append(" · $modCount 个模组")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSecondaryContainer.copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Active loader install progress banner
            if (isBusy && downloadProgress != null) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = cs.surfaceContainerHigh
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "正在处理 ${busyTarget.orEmpty()}",
                                style = MaterialTheme.typography.titleSmall,
                                color = cs.onSurface,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${(downloadProgress.fraction * 100).toInt()}%",
                                style = MaterialTheme.typography.labelLarge,
                                color = cs.primary
                            )
                            IconButton(onClick = onCancelTask, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "取消", tint = cs.onSurfaceVariant)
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
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            } else if (statusMessage != null || localError != null) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = if (localError != null) cs.errorContainer else cs.surfaceContainerHigh
                ) {
                    Text(
                        text = localError ?: statusMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (localError != null) cs.onErrorContainer else cs.onSurface,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
            }

            // ==================== Section 1: Game & Mod Loaders ====================
            InstanceSectionHeader("游戏与加载器")

            val hasGameVersion = !version.gameVersion.isNullOrBlank()
            InstanceRow(
                title = "Minecraft",
                subtitle = version.gameVersion ?: "未能识别游戏版本",
                index = 0,
                count = 3,
                onClick = null
            )

            val fabricBlocked = version.neoForgeVersion != null
            val canEditFabric = hasGameVersion && !isBusy && !fabricBlocked
            InstanceRow(
                title = "Fabric",
                subtitle = when {
                    version.fabricVersion != null -> "已安装 ${version.fabricVersion} · 点击更换版本"
                    fabricBlocked -> "与 NeoForge 互斥，请先卸载 NeoForge"
                    !hasGameVersion -> "缺少游戏版本信息"
                    else -> "未安装 · 点击安装"
                },
                index = 1,
                count = 3,
                enabled = canEditFabric || version.fabricVersion != null,
                trailing = {
                    if (version.fabricVersion != null) {
                        IconButton(
                            onClick = { pendingRemovePatch = HmclVersionJson.PATCH_ID_FABRIC to "Fabric ${version.fabricVersion}" },
                            enabled = !isBusy,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "卸载 Fabric",
                                tint = cs.error,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else if (canEditFabric) {
                        Icon(
                            imageVector = MclIcons.ChevronRight,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                },
                onClick = if (canEditFabric) {
                    {
                        localError = null
                        loaderPickerTarget = LoaderPickerTarget.FABRIC
                    }
                } else null
            )

            val neoForgeBlocked = version.fabricVersion != null
            val canEditNeoForge = hasGameVersion && !isBusy && !neoForgeBlocked
            InstanceRow(
                title = "NeoForge",
                subtitle = when {
                    version.neoForgeVersion != null -> "已安装 ${version.neoForgeVersion} · 点击更换版本"
                    neoForgeBlocked -> "与 Fabric 互斥，请先卸载 Fabric"
                    !hasGameVersion -> "缺少游戏版本信息"
                    else -> "未安装 · 点击安装"
                },
                index = 2,
                count = 3,
                enabled = canEditNeoForge || version.neoForgeVersion != null,
                trailing = {
                    if (version.neoForgeVersion != null) {
                        IconButton(
                            onClick = { pendingRemovePatch = HmclVersionJson.PATCH_ID_NEOFORGE to "NeoForge ${version.neoForgeVersion}" },
                            enabled = !isBusy,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "卸载 NeoForge",
                                tint = cs.error,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else if (canEditNeoForge) {
                        Icon(
                            imageVector = MclIcons.ChevronRight,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                },
                onClick = if (canEditNeoForge) {
                    {
                        localError = null
                        loaderPickerTarget = LoaderPickerTarget.NEOFORGE
                    }
                } else null
            )

            // ==================== Section 2: Memory Allocation (Moved here!) ====================
            InstanceSectionHeader("内存分配")

            // Max memory (-Xmx)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = segmentedItemShape(0, 2),
                color = cs.surfaceContainerLow
            ) {
                var draftMaxMem by remember(settings.maxMemoryMb) {
                    mutableIntStateOf(settings.maxMemoryMb.coerceIn(512, 8192))
                }
                Column(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("最大堆内存 (-Xmx)", style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
                        Text(
                            text = "$draftMaxMem MB",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = cs.primary
                        )
                    }
                    Slider(
                        value = draftMaxMem.toFloat().coerceIn(512f, 8192f),
                        onValueChange = { raw ->
                            draftMaxMem = ((raw / 256f).roundToInt() * 256).coerceIn(512, 8192)
                        },
                        onValueChangeFinished = {
                            val clampedMin = settings.minMemoryMb.coerceAtMost(draftMaxMem)
                            onSettingsChange(settings.copy(maxMemoryMb = draftMaxMem, minMemoryMb = clampedMin))
                        },
                        valueRange = 512f..8192f
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(1024, 2048, 3072, 4096, 6144).forEach { preset ->
                            FilterChip(
                                selected = draftMaxMem == preset,
                                onClick = {
                                    draftMaxMem = preset
                                    val clampedMin = settings.minMemoryMb.coerceAtMost(preset)
                                    onSettingsChange(settings.copy(maxMemoryMb = preset, minMemoryMb = clampedMin))
                                },
                                label = { Text("${preset / 1024} GB") }
                            )
                        }
                    }
                }
            }

            // Min memory (-Xms)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = segmentedItemShape(1, 2),
                color = cs.surfaceContainerLow
            ) {
                val maxAllowedMin = settings.maxMemoryMb.coerceAtMost(2048).coerceAtLeast(256)
                var draftMinMem by remember(settings.minMemoryMb, maxAllowedMin) {
                    mutableIntStateOf(settings.minMemoryMb.coerceIn(128, maxAllowedMin))
                }
                Column(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("初始堆内存 (-Xms)", style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
                        Text(
                            text = "$draftMinMem MB",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = cs.primary
                        )
                    }
                    Slider(
                        value = draftMinMem.toFloat().coerceIn(128f, maxAllowedMin.toFloat()),
                        onValueChange = { raw ->
                            draftMinMem = ((raw / 128f).roundToInt() * 128).coerceIn(128, maxAllowedMin)
                        },
                        onValueChangeFinished = {
                            onSettingsChange(settings.copy(minMemoryMb = draftMinMem))
                        },
                        valueRange = 128f..maxAllowedMin.toFloat()
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(256, 512, 1024).filter { it <= settings.maxMemoryMb }.forEach { preset ->
                            FilterChip(
                                selected = draftMinMem == preset,
                                onClick = {
                                    draftMinMem = preset
                                    onSettingsChange(settings.copy(minMemoryMb = preset))
                                },
                                label = {
                                    Text(if (preset >= 1024) "${preset / 1024} GB" else "$preset MB")
                                }
                            )
                        }
                    }
                }
            }

            // ==================== Section 3: Launch Options ====================
            InstanceSectionHeader("游戏与启动选项")

            InstanceRow(
                title = "版本隔离",
                subtitle = if (settings.versionIsolation) {
                    "独立目录：versions/${version.id}/"
                } else {
                    "共用根目录：.minecraft/"
                },
                index = 0,
                count = 4,
                trailing = {
                    Switch(
                        checked = settings.versionIsolation,
                        onCheckedChange = { checked ->
                            onSettingsChange(settings.copy(versionIsolation = checked))
                        }
                    )
                },
                onClick = {
                    onSettingsChange(settings.copy(versionIsolation = !settings.versionIsolation))
                }
            )

            InstanceRow(
                title = "自定义 JVM 参数",
                subtitle = settings.extraJvmArgs.ifBlank { "未设置" },
                index = 1,
                count = 4,
                trailing = {
                    Icon(
                        imageVector = MclIcons.ChevronRight,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                },
                onClick = { showJvmArgsDialog = true }
            )

            InstanceRow(
                title = "自定义游戏参数",
                subtitle = settings.extraGameArgs.ifBlank { "未设置" },
                index = 2,
                count = 4,
                trailing = {
                    Icon(
                        imageVector = MclIcons.ChevronRight,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                },
                onClick = { showGameArgsDialog = true }
            )

            InstanceRow(
                title = "自动进入服务器",
                subtitle = settings.serverAddress.ifBlank { "未设置" },
                index = 3,
                count = 4,
                trailing = {
                    Icon(
                        imageVector = MclIcons.ChevronRight,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                },
                onClick = { showServerDialog = true }
            )

            // ==================== Section 4: Instance Management ====================
            InstanceSectionHeader("实例管理")

            InstanceRow(
                title = "重命名实例",
                subtitle = version.id,
                index = 0,
                count = 3,
                enabled = !isBusy,
                trailing = {
                    Icon(
                        imageVector = MclIcons.ChevronRight,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                },
                onClick = if (!isBusy) {
                    { showRenameDialog = true }
                } else null
            )

            InstanceRow(
                title = "实例目录",
                subtitle = version.versionDir,
                index = 1,
                count = 3,
                onClick = null
            )

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (!isBusy) 1f else 0.5f)
                    .clip(segmentedItemShape(2, 3))
                    .let { if (!isBusy) it.clickable { showDeleteConfirm = true } else it },
                shape = segmentedItemShape(2, 3),
                color = cs.surfaceContainerLow
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "删除实例",
                            style = MaterialTheme.typography.bodyLarge,
                            color = cs.error,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "永久删除该实例配置及其独立目录下的存档与模组",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Icon(
                        imageVector = MclIcons.Delete,
                        contentDescription = null,
                        tint = cs.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }

    // ==================== Dialogs & Loader Picker Sheet ====================

    if (showJvmArgsDialog) {
        TextEditDialog(
            title = "自定义 JVM 参数",
            label = "以空格分隔，如 -XX:+UseZGC",
            initialValue = settings.extraJvmArgs,
            singleLine = false,
            onDismiss = { showJvmArgsDialog = false },
            onSave = {
                onSettingsChange(settings.copy(extraJvmArgs = it.trim()))
                showJvmArgsDialog = false
            }
        )
    }

    if (showGameArgsDialog) {
        TextEditDialog(
            title = "自定义游戏参数",
            label = "附加至 Minecraft 启动参数末尾",
            initialValue = settings.extraGameArgs,
            singleLine = false,
            onDismiss = { showGameArgsDialog = false },
            onSave = {
                onSettingsChange(settings.copy(extraGameArgs = it.trim()))
                showGameArgsDialog = false
            }
        )
    }

    if (showServerDialog) {
        TextEditDialog(
            title = "自动进入服务器",
            label = "服务器地址（ip 或 ip:端口）",
            initialValue = settings.serverAddress,
            singleLine = true,
            onDismiss = { showServerDialog = false },
            onSave = {
                onSettingsChange(settings.copy(serverAddress = it.trim()))
                showServerDialog = false
            }
        )
    }

    if (showRenameDialog) {
        var draft by remember(version.id) { mutableStateOf(version.id) }
        val trimmed = draft.trim()
        val errorText = when {
            trimmed.isEmpty() -> "名称不能为空"
            trimmed.equals(version.id, ignoreCase = true) -> null
            !InstanceManager.isValidInstanceName(trimmed) -> "包含非法路径字符"
            InstanceManager.instanceExists(mcDir, trimmed) -> "已存在同名实例"
            else -> null
        }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("重命名实例") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    label = { Text("实例名称") },
                    isError = errorText != null,
                    supportingText = if (errorText != null) {
                        { Text(errorText) }
                    } else null,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !mutatingInstance && errorText == null && !trimmed.equals(version.id, ignoreCase = true),
                    onClick = {
                        mutatingInstance = true
                        scope.launch {
                            onRenameInstance(trimmed)
                                .onSuccess {
                                    localError = null
                                    showRenameDialog = false
                                }
                                .onFailure { err ->
                                    localError = "重命名失败：${err.message}"
                                    showRenameDialog = false
                                }
                            mutatingInstance = false
                        }
                    }
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("取消")
                }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除实例 ${version.id}？") },
            text = {
                Text("此操作将永久删除 ${version.versionDir} 目录（包含该实例下的存档、模组与配置文件），且无法撤销。")
            },
            confirmButton = {
                TextButton(
                    enabled = !mutatingInstance,
                    onClick = {
                        showDeleteConfirm = false
                        mutatingInstance = true
                        scope.launch {
                            onDeleteInstance().onFailure { err ->
                                localError = "删除失败：${err.message}"
                            }
                            mutatingInstance = false
                        }
                    }
                ) {
                    Text("确认删除", color = cs.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }

    pendingRemovePatch?.let { (patchId, label) ->
        AlertDialog(
            onDismissRequest = { pendingRemovePatch = null },
            title = { Text("卸载 $label？") },
            text = { Text("将从当前实例移除 $label 补丁并恢复为纯原版配置，存档与模组文件不会被删除。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingRemovePatch = null
                    onRemoveLoader(patchId)
                }) {
                    Text("卸载", color = cs.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemovePatch = null }) {
                    Text("取消")
                }
            }
        )
    }

    loaderPickerTarget?.let { target ->
        val mcVer = version.gameVersion.orEmpty()
        InstanceLoaderPickerSheet(
            target = target,
            mcVersionId = mcVer,
            currentVersion = if (target == LoaderPickerTarget.FABRIC) version.fabricVersion else version.neoForgeVersion,
            onDismiss = { loaderPickerTarget = null },
            onSelectFabric = { picked ->
                loaderPickerTarget = null
                onInstallFabric(picked)
            },
            onSelectNeoForge = { picked ->
                loaderPickerTarget = null
                onInstallNeoForge(picked)
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InstanceLoaderPickerSheet(
    target: LoaderPickerTarget,
    mcVersionId: String,
    currentVersion: String?,
    onDismiss: () -> Unit,
    onSelectFabric: (FabricLoaderVersion) -> Unit,
    onSelectNeoForge: (NeoForgeVersion) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var refreshTick by remember { mutableIntStateOf(0) }

    var fabricList by remember(mcVersionId) { mutableStateOf<List<FabricLoaderVersion>?>(null) }
    var fabricError by remember(mcVersionId) { mutableStateOf<String?>(null) }

    var neoForgeList by remember(mcVersionId) { mutableStateOf<List<NeoForgeVersion>?>(null) }
    var neoForgeError by remember(mcVersionId) { mutableStateOf<String?>(null) }

    LaunchedEffect(target, mcVersionId, refreshTick) {
        when (target) {
            LoaderPickerTarget.FABRIC -> {
                fabricList = null
                fabricError = null
                try {
                    fabricList = ModLoaderInstaller.fetchFabricLoaders(mcVersionId)
                } catch (e: CancellationException) {
                    throw e
                } catch (err: Throwable) {
                    fabricError = "获取 Fabric 列表失败: ${err.message}"
                }
            }
            LoaderPickerTarget.NEOFORGE -> {
                neoForgeList = null
                neoForgeError = null
                try {
                    neoForgeList = ModLoaderInstaller.fetchNeoForgeVersions(mcVersionId)
                } catch (e: CancellationException) {
                    throw e
                } catch (err: Throwable) {
                    neoForgeError = "获取 NeoForge 列表失败: ${err.message}"
                }
            }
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (target == LoaderPickerTarget.FABRIC) {
                        "安装 Fabric ($mcVersionId)"
                    } else {
                        "安装 NeoForge ($mcVersionId)"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { refreshTick++ }) {
                    Icon(Icons.Default.Refresh, contentDescription = "刷新")
                }
            }

            when (target) {
                LoaderPickerTarget.FABRIC -> LoaderPickerContainer(
                    items = fabricList,
                    error = fabricError,
                    emptyText = "该版本暂无可用 Fabric Loader"
                ) { items ->
                    LazyColumn(modifier = Modifier.height(280.dp)) {
                        itemsIndexed(items, key = { _, it -> it.version }) { _, item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectFabric(item) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = currentVersion == item.version,
                                    onClick = { onSelectFabric(item) }
                                )
                                Text(
                                    text = item.version + if (item.stable) " · 稳定版" else " · 测试版",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }
                LoaderPickerTarget.NEOFORGE -> LoaderPickerContainer(
                    items = neoForgeList,
                    error = neoForgeError,
                    emptyText = "该版本暂无可用 NeoForge"
                ) { items ->
                    LazyColumn(modifier = Modifier.height(280.dp)) {
                        itemsIndexed(items, key = { _, it -> it.version }) { _, item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectNeoForge(item) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = currentVersion == item.version,
                                    onClick = { onSelectNeoForge(item) }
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

@Composable
private fun TextEditDialog(
    title: String,
    label: String,
    initialValue: String,
    singleLine: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var draft by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = singleLine,
                maxLines = if (singleLine) 1 else 5,
                label = { Text(label) },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(draft) }) {
                Text("保存")
            }
        },
        dismissButton = {
            Row {
                if (draft.isNotEmpty()) {
                    TextButton(onClick = { draft = "" }) {
                        Text("清空")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("取消")
                }
            }
        }
    )
}

@Composable
private fun InstanceSectionHeader(title: String) {
    Spacer(Modifier.height(14.dp))
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 12.dp, bottom = 6.dp)
    )
}

@Composable
private fun InstanceRow(
    title: String,
    subtitle: String,
    index: Int,
    count: Int,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)?
) {
    val cs = MaterialTheme.colorScheme
    val shape = segmentedItemShape(index, count)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.55f)
            .clip(shape)
            .let { if (enabled && onClick != null) it.clickable { onClick() } else it },
        shape = shape,
        color = cs.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = cs.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                trailing()
            }
        }
    }
}
