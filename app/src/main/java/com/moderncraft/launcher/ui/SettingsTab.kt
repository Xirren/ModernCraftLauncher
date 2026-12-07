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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import com.moderncraft.runtime.VulkanCapabilities

@Composable
fun SettingsTab(
    modifier: Modifier,
    username: String,
    onUsernameChange: (String) -> Unit,
    mcDir: String,
    onMcDirChange: (String) -> Unit,
    storageGranted: Boolean,
    vkCaps: VulkanCapabilities?,
    onRequestStoragePermission: () -> Unit,
    onOpenControlEditor: () -> Unit,
    onSaveNow: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var showUsernameDialog by remember { mutableStateOf(false) }
    var showDirDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Section 1: Account & Directory
        SectionHeader("账号与存储")

        PreferenceRow(
            title = "离线用户名",
            subtitle = username.ifBlank { "Player" },
            index = 0,
            count = 3,
            onClick = { showUsernameDialog = true }
        )
        PreferenceRow(
            title = "游戏目录",
            subtitle = mcDir,
            index = 1,
            count = 3,
            onClick = { showDirDialog = true }
        )
        PreferenceRow(
            title = "全部文件访问权限",
            subtitle = if (storageGranted) "已授予" else "未授予，点击前往系统设置授权",
            index = 2,
            count = 3,
            onClick = if (!storageGranted) onRequestStoragePermission else null
        )

        // Section 2: Controls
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

        // Section 3: Environment
        SectionHeader("运行环境")

        val envRows = listOf(
            "图形后端" to (vkCaps?.let { "Vulkan ${it.versionString} · ${if (it.needsVkShim) "vkshim" else "原生直通"}" } ?: "探测中"),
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

    if (showUsernameDialog) {
        var draft by remember { mutableStateOf(username) }
        AlertDialog(
            onDismissRequest = { showUsernameDialog = false },
            title = { Text("离线用户名") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    label = { Text("用户名") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = draft.trim().ifBlank { "Player" }
                    onUsernameChange(trimmed)
                    onSaveNow()
                    showUsernameDialog = false
                }) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { showUsernameDialog = false }) {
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
                trailing()
            }
        }
    }
}
