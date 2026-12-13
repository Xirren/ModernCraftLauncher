package com.moderncraft.launcher.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.moderncraft.core.AccountState
import com.moderncraft.core.AccountType
import com.moderncraft.core.LauncherAccount
import com.moderncraft.launcher.VulkanDriverManager
import com.moderncraft.launcher.VulkanDriverOption
import com.moderncraft.runtime.VulkanCapabilities

@Composable
fun SettingsTab(
    modifier: Modifier,
    accountState: AccountState,
    authInProgressMessage: String?,
    authErrorMessage: String?,
    onClearAuthError: () -> Unit,
    onStartMicrosoftLogin: () -> Unit,
    onCancelMicrosoftLogin: () -> Unit,
    onSelectAccount: (String) -> Unit,
    onAddOfflineAccount: (String) -> String?,
    onRemoveAccount: (String) -> Unit,
    mcDir: String,
    onMcDirChange: (String) -> Unit,
    storageGranted: Boolean,
    vkCaps: VulkanCapabilities?,
    vulkanDriver: VulkanDriverOption,
    onSelectVulkanDriver: (VulkanDriverOption) -> Unit,
    turnipSysmem: Boolean,
    onToggleTurnipSysmem: (Boolean) -> Unit,
    onRequestStoragePermission: () -> Unit,
    onOpenControlEditor: () -> Unit,
    onSaveNow: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var showAddOfflineDialog by remember { mutableStateOf(false) }
    var showDirDialog by remember { mutableStateOf(false) }
    var showDriverDialog by remember { mutableStateOf(false) }

    val activeAccount = accountState.activeAccount
    val isOfflineUnlocked = accountState.isOfflineUnlocked

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Section 1: Accounts
        SectionHeader("账户管理")

        val displayedAccounts = buildList {
            if (!isOfflineUnlocked || accountState.accounts.isEmpty()) {
                add(LauncherAccount.demoAccount())
            }
            addAll(accountState.accounts)
        }
        displayedAccounts.forEachIndexed { idx, acc ->
            val selected = activeAccount.id == acc.id
            val lockedOffline = acc.type == AccountType.OFFLINE && !isOfflineUnlocked
            val title = if (acc.isDemo) "Demo 试玩模式" else acc.username
            val subtitle = when {
                acc.isDemo -> "默认模式 · 以 --demo 试玩启动"
                acc.isMicrosoft -> "微软账户"
                lockedOffline -> "离线账户（需先登录微软账户后解锁）"
                else -> "离线账户"
            }
            PreferenceRow(
                title = title,
                subtitle = subtitle,
                index = idx,
                count = displayedAccounts.size,
                highlighted = selected,
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "当前账户",
                                tint = cs.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        if (!acc.isDemo) {
                            IconButton(
                                onClick = { onRemoveAccount(acc.id) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "删除账户",
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                },
                onClick = if (!lockedOffline) ({ onSelectAccount(acc.id) }) else null
            )
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onStartMicrosoftLogin,
                enabled = authInProgressMessage == null,
                modifier = Modifier.weight(1f)
            ) {
                Text("登录微软账户")
            }
            FilledTonalButton(
                onClick = { showAddOfflineDialog = true },
                enabled = isOfflineUnlocked && authInProgressMessage == null,
                modifier = Modifier.weight(1f)
            ) {
                Text("添加离线账户")
            }
        }
        if (!isOfflineUnlocked) {
            Text(
                text = "未登录微软账户时仅允许 Demo 试玩模式启动；登录一次微软账户后即永久解锁离线账户。",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }

        // Section 2: Storage
        SectionHeader("存储与权限")

        PreferenceRow(
            title = "游戏目录",
            subtitle = mcDir,
            index = 0,
            count = 2,
            onClick = { showDirDialog = true }
        )
        PreferenceRow(
            title = "全部文件访问权限",
            subtitle = if (storageGranted) "已授予" else "未授予，点击前往系统设置授权",
            index = 1,
            count = 2,
            onClick = if (!storageGranted) onRequestStoragePermission else null
        )

        // Section 3: Controls
        SectionHeader("触控布局")

        PreferenceRow(
            title = "可视化按键编辑器",
            subtitle = "/sdcard/MCL/control/default.json",
            index = 0,
            count = 1,
            trailing = {
                Icon(
                    imageVector = MclIcons.Tune,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            },
            onClick = onOpenControlEditor
        )

        val customDriverSupported = VulkanDriverManager.isCustomDriverSupported
        val effectiveVulkanDriver = if (customDriverSupported) vulkanDriver else VulkanDriverOption.SYSTEM

        // Section 4: Graphics Driver (arm64-v8a only; AdrenoTools / Turnip / PanVK do not exist on x86_64)
        if (customDriverSupported) {
            SectionHeader("图形驱动")

            val driverRowCount = if (effectiveVulkanDriver.isTurnip) 2 else 1
            PreferenceRow(
                title = "Vulkan 驱动",
                subtitle = "${effectiveVulkanDriver.displayName} · ${effectiveVulkanDriver.subtitle}",
                index = 0,
                count = driverRowCount,
                trailing = {
                    Icon(
                        imageVector = MclIcons.ChevronRight,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                },
                onClick = { showDriverDialog = true }
            )
            if (effectiveVulkanDriver.isTurnip) {
                PreferenceRow(
                    title = "Turnip sysmem 模式",
                    subtitle = "禁用 GMEM（TU_DEBUG=sysmem），Adreno 830 / 710 花屏时可开启",
                    index = 1,
                    count = driverRowCount,
                    trailing = {
                        Switch(
                            checked = turnipSysmem,
                            onCheckedChange = onToggleTurnipSysmem
                        )
                    },
                    onClick = { onToggleTurnipSysmem(!turnipSysmem) }
                )
            }
        }

        // Section 5: Environment
        SectionHeader("运行环境")

        val graphicsBackendSummary = if (effectiveVulkanDriver.isCustom) {
            buildString {
                append("Vulkan · ${effectiveVulkanDriver.displayName} (AdrenoTools)")
                if (effectiveVulkanDriver.isTurnip && turnipSysmem) append(" · sysmem")
            }
        } else {
            vkCaps?.let { "Vulkan ${it.versionString} · ${if (it.needsVkShim) "vkshim" else "原生直通"}" } ?: "探测中"
        }
        val envRows = listOf(
            "图形后端" to graphicsBackendSummary,
            "窗口与音频" to "SDL3 3.4.22 · OpenAL 1.24.3",
            "LWJGL" to "3.4.3",
            "Java 运行时" to "OpenJDK 25"
        )
        envRows.forEachIndexed { idx, (label, value) ->
            PreferenceRow(
                title = label,
                subtitle = value,
                index = idx,
                count = envRows.size,
                onClick = null
            )
        }
    }

    if (VulkanDriverManager.isCustomDriverSupported && showDriverDialog) {
        AlertDialog(
            onDismissRequest = { showDriverDialog = false },
            title = { Text("选择 Vulkan 驱动") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "内置 Turnip（高通 Adreno 6XX/7XX/8XX）与 PanVK（ARM Mali-G52 至 G720）开源 Vulkan 驱动，异常时可随时切回系统默认。",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    VulkanDriverOption.entries.forEach { option ->
                        val selected = option == vulkanDriver
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable {
                                    onSelectVulkanDriver(option)
                                    showDriverDialog = false
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    onSelectVulkanDriver(option)
                                    showDriverDialog = false
                                }
                            )
                            Spacer(Modifier.width(4.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = option.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurface
                                )
                                Text(
                                    text = option.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDriverDialog = false }) {
                    Text("关闭")
                }
            }
        )
    }

    if (authInProgressMessage != null) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("微软账户登录") },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                    Text(
                        text = authInProgressMessage,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = onCancelMicrosoftLogin) {
                    Text("取消")
                }
            }
        )
    }

    if (authErrorMessage != null) {
        AlertDialog(
            onDismissRequest = onClearAuthError,
            title = { Text("登录提示") },
            text = { Text(authErrorMessage, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(onClick = onClearAuthError) {
                    Text("确定")
                }
            }
        )
    }

    if (showAddOfflineDialog) {
        var draft by remember { mutableStateOf("") }
        var errorText by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showAddOfflineDialog = false },
            title = { Text("添加离线账户") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = {
                            draft = it
                            errorText = null
                        },
                        singleLine = true,
                        isError = errorText != null,
                        label = { Text("离线用户名 (3~16 位字母/数字/下划线)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (errorText != null) {
                        Text(
                            text = errorText!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val err = onAddOfflineAccount(draft)
                    if (err == null) {
                        showAddOfflineDialog = false
                    } else {
                        errorText = err
                    }
                }) {
                    Text("添加")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddOfflineDialog = false }) {
                    Text("取消")
                }
            }
        )
    }

    if (showDirDialog) {
        var draft by remember { mutableStateOf(mcDir) }
        AlertDialog(
            onDismissRequest = { showDirDialog = false },
            title = { Text("游戏目录") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    label = { Text(".minecraft 路径") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = draft.trim().ifBlank { "/sdcard/MCL/.minecraft" }
                    onMcDirChange(trimmed)
                    onSaveNow()
                    showDirDialog = false
                }) {
                    Text("保存")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { draft = "/sdcard/MCL/.minecraft" }) {
                        Text("默认")
                    }
                    TextButton(onClick = { showDirDialog = false }) {
                        Text("取消")
                    }
                }
            }
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Spacer(Modifier.height(14.dp))
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 12.dp, bottom = 6.dp)
    )
}

@Composable
private fun PreferenceRow(
    title: String,
    subtitle: String,
    index: Int,
    count: Int,
    highlighted: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)?
) {
    val cs = MaterialTheme.colorScheme
    val shape = segmentedItemShape(index, count)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .let { if (onClick != null) it.clickable { onClick() } else it },
        shape = shape,
        color = if (highlighted) cs.secondaryContainer else cs.surfaceContainerLow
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
                    color = if (highlighted) cs.onSecondaryContainer else cs.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (highlighted) cs.onSecondaryContainer.copy(alpha = 0.78f) else cs.onSurfaceVariant,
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
