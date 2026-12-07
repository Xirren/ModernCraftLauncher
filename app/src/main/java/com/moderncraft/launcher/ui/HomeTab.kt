package com.moderncraft.launcher.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.moderncraft.core.AccountType
import com.moderncraft.core.InstalledVersion
import com.moderncraft.core.InstanceSettings
import com.moderncraft.core.LauncherAccount
import com.moderncraft.runtime.VulkanCapabilities

/** Helper for Android 16 / Material 3 Expressive segmented grouped list item corners. */
fun segmentedItemShape(index: Int, count: Int): RoundedCornerShape {
    val outer = 20.dp
    val inner = 4.dp
    return when {
        count <= 1 -> RoundedCornerShape(outer)
        index == 0 -> RoundedCornerShape(topStart = outer, topEnd = outer, bottomStart = inner, bottomEnd = inner)
        index == count - 1 -> RoundedCornerShape(topStart = inner, topEnd = inner, bottomStart = outer, bottomEnd = outer)
        else -> RoundedCornerShape(inner)
    }
}

@Composable
fun HomeTab(
    modifier: Modifier,
    activeAccount: LauncherAccount,
    isLaunching: Boolean,
    vkCaps: VulkanCapabilities?,
    runtimeStatus: String,
    runtimeReady: Boolean,
    storageGranted: Boolean,
    versions: List<InstalledVersion>,
    selectedVersionId: String?,
    instanceSettingsMap: Map<String, InstanceSettings>,
    defaultMemoryMb: Int,
    onSelectVersion: (String) -> Unit,
    onOpenInstanceSettings: (String) -> Unit,
    onScan: () -> Unit,
    onRequestStoragePermission: () -> Unit,
    onGoToDownload: () -> Unit,
    onGoToSettings: () -> Unit,
    onLaunchClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val selectedVer = versions.firstOrNull { it.id == selectedVersionId }
    val selectedSettings = selectedVer?.let { instanceSettingsMap[it.id] }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Quiet summary pill card (account + runtime readiness)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onGoToSettings() },
            shape = RoundedCornerShape(24.dp),
            color = cs.surfaceContainerLow
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (activeAccount.isMicrosoft) cs.primaryContainer else cs.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = activeAccount.username.firstOrNull()?.uppercaseChar()?.toString() ?: "P",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (activeAccount.isMicrosoft) cs.onPrimaryContainer else cs.onSecondaryContainer
                    )
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val accountBadge = when (activeAccount.type) {
                        AccountType.DEMO -> "Demo 试玩"
                        AccountType.MICROSOFT -> "微软正版"
                        AccountType.OFFLINE -> "离线账号"
                    }
                    Text(
                        text = if (activeAccount.isDemo) "Demo 试玩模式" else activeAccount.username,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = if (!runtimeReady) {
                        runtimeStatus
                    } else if (activeAccount.isDemo) {
                        "未登录正版 · 点击前往登录微软账号"
                    } else {
                        val vk = vkCaps?.versionString ?: "..."
                        if (selectedSettings != null) {
                            "$accountBadge · Vulkan $vk · ${selectedSettings.maxMemoryMb} MB"
                        } else {
                            "$accountBadge · Vulkan $vk · OpenJDK 25"
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Storage permission banner (only shown when missing)
        if (!storageGranted) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = cs.errorContainer
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "需要文件权限以读写游戏目录",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    FilledTonalButton(
                        onClick = onRequestStoragePermission,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text("去授权")
                    }
                }
            }
        }

        // Section label
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "游戏实例",
                style = MaterialTheme.typography.labelLarge,
                color = cs.primary
            )
            IconButton(onClick = onScan, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "刷新",
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Installed instance list
        if (versions.isEmpty()) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = cs.surfaceContainerLow
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "暂无游戏实例",
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "在下方「下载」页新建原版、Fabric 或 NeoForge 实例",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                    Spacer(Modifier.height(18.dp))
                    FilledTonalButton(onClick = onGoToDownload) {
                        Icon(MclIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("下载游戏")
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(bottom = 8.dp)
            ) {
                itemsIndexed(versions, key = { _, v -> v.id }) { idx, ver ->
                    val selected = selectedVersionId == ver.id
                    val instSettings = instanceSettingsMap[ver.id]
                    val memMb = instSettings?.maxMemoryMb ?: defaultMemoryMb
                    val subtitle = buildString {
                        append(ver.summaryLabel)
                        append(" · ")
                        append("$memMb MB")
                        if (instSettings != null && !instSettings.versionIsolation) {
                            append(" · 共用目录")
                        }
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(segmentedItemShape(idx, versions.size))
                            .clickable { onSelectVersion(ver.id) },
                        shape = segmentedItemShape(idx, versions.size),
                        color = if (selected) cs.secondaryContainer else cs.surfaceContainerLow
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = ver.id,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) cs.onSecondaryContainer else cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (selected) cs.onSecondaryContainer.copy(alpha = 0.78f) else cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "已选中",
                                    tint = cs.onSecondaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = { onOpenInstanceSettings(ver.id) },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    imageVector = MclIcons.Tune,
                                    contentDescription = "实例设置",
                                    tint = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Bottom CTA row: Launch pill + quick Instance Settings button
        val canLaunch = runtimeReady && !isLaunching && selectedVer != null
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onLaunchClick,
                enabled = canLaunch,
                shape = CircleShape,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                val launchLabel = when {
                    isLaunching -> "正在校验正版令牌..."
                    selectedVer == null -> "请先选择实例"
                    activeAccount.isDemo -> "Demo 试玩 ${selectedVer.id}"
                    else -> "启动 ${selectedVer.id}"
                }
                Text(
                    text = launchLabel,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (selectedVer != null) {
                FilledTonalIconButton(
                    onClick = { onOpenInstanceSettings(selectedVer.id) },
                    modifier = Modifier.size(56.dp)
                ) {
                    Icon(
                        imageVector = MclIcons.Tune,
                        contentDescription = "当前实例设置",
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}
