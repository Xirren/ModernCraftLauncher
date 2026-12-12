package com.moderncraft.launcher

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.moderncraft.core.AccountState
import com.moderncraft.core.AccountStore
import com.moderncraft.core.DownloadMirror
import com.moderncraft.core.DownloadProgress
import com.moderncraft.core.FabricLoaderVersion
import com.moderncraft.core.InstalledVersion
import com.moderncraft.core.InstanceManager
import com.moderncraft.core.InstanceSettings
import com.moderncraft.core.InstanceSettingsStore
import com.moderncraft.core.LauncherAccount
import com.moderncraft.core.MicrosoftAuthClient
import com.moderncraft.core.ModLoaderInstaller
import com.moderncraft.core.NeoForgeVersion
import com.moderncraft.core.RemoteVersion
import com.moderncraft.core.VanillaDownloader
import com.moderncraft.core.VersionScanner
import com.moderncraft.launcher.ui.DownloadTab
import com.moderncraft.launcher.ui.HomeTab
import com.moderncraft.launcher.ui.InstallVersionBottomSheet
import com.moderncraft.launcher.ui.InstanceSettingsScreen
import com.moderncraft.launcher.ui.MclIcons
import com.moderncraft.launcher.ui.SettingsTab
import com.moderncraft.launcher.ui.theme.MclTheme
import com.moderncraft.runtime.VulkanCapabilities
import com.moderncraft.runtime.VulkanProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class DebugCommand(
    val action: String,
    val version: String?,
    val driver: VulkanDriverOption?,
    val sysmem: Boolean?,
    val id: Long = System.nanoTime()
)

class MainActivity : ComponentActivity() {
    private val resumeTick = mutableIntStateOf(0)
    private val pendingDebugCommand = mutableStateOf<DebugCommand?>(null)

    private val legacyPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        resumeTick.intValue++
    }

    private fun parseDebugCommand(intent: Intent?): DebugCommand? {
        if (!BuildConfig.DEBUG || intent == null) return null
        val action = intent.getStringExtra("debug_action")?.trim()?.lowercase()
        if (action.isNullOrEmpty()) return null
        val version = intent.getStringExtra("version")?.trim()?.takeIf { it.isNotEmpty() }
        val driver = intent.getStringExtra("driver")?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { VulkanDriverOption.fromId(it) }
        val sysmem = if (intent.hasExtra("sysmem")) intent.getBooleanExtra("sysmem", false) else null
        return DebugCommand(action = action, version = version, driver = driver, sysmem = sysmem)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingDebugCommand.value = parseDebugCommand(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        )
        val prefs = getSharedPreferences("mcl_prefs", Context.MODE_PRIVATE)
        val defaultMcDir = "/sdcard/MCL/.minecraft"

        setContent {
            MclTheme {
                LauncherShell(
                    initialMcDir = prefs.getString("mc_dir", defaultMcDir) ?: defaultMcDir,
                    initialSelectedVersion = prefs.getString("selected_version", null),
                    initialVulkanDriver = VulkanDriverOption.fromId(
                        prefs.getString(VulkanDriverManager.PREF_KEY_VULKAN_DRIVER, null)
                    ),
                    initialTurnipSysmem = prefs.getBoolean(VulkanDriverManager.PREF_KEY_TURNIP_SYSMEM, false),
                    legacyDefaultMemoryMb = prefs.getInt("memory_mb", 2048),
                    resumeTick = resumeTick.intValue,
                    debugCommand = pendingDebugCommand.value,
                    onConsumeDebugCommand = { pendingDebugCommand.value = null },
                    hasStoragePermission = { checkStoragePermission() },
                    onRequestStoragePermission = { requestStoragePermission() },
                    onSavePrefs = { dir, selectedVer ->
                        prefs.edit()
                            .putString("mc_dir", dir)
                            .putString("selected_version", selectedVer)
                            .apply()
                    },
                    onSaveDriverPrefs = { driver, sysmem ->
                        prefs.edit()
                            .putString(VulkanDriverManager.PREF_KEY_VULKAN_DRIVER, driver.id)
                            .putBoolean(VulkanDriverManager.PREF_KEY_TURNIP_SYSMEM, sysmem)
                            .apply()
                    },
                    onOpenControlEditor = {
                        startActivity(Intent(this, ControlEditorActivity::class.java))
                    },
                    onLaunch = { account, dir, versionId, settings, vulkanDriver, turnipSysmem ->
                        val intent = Intent(this, GameActivity::class.java).apply {
                            putExtra(GameActivity.EXTRA_USERNAME, account.username)
                            putExtra(GameActivity.EXTRA_ACCOUNT_TYPE, account.type.name)
                            putExtra(GameActivity.EXTRA_ACCOUNT_UUID, account.uuidNoDash)
                            putExtra(GameActivity.EXTRA_ACCOUNT_ACCESS_TOKEN, account.accessToken)
                            putExtra(GameActivity.EXTRA_ACCOUNT_XUID, account.xuid)
                            putExtra(GameActivity.EXTRA_MC_DIR, dir)
                            putExtra(GameActivity.EXTRA_VERSION_ID, versionId)
                            putExtra(GameActivity.EXTRA_MEMORY_MB, settings.maxMemoryMb)
                            putExtra(GameActivity.EXTRA_MIN_MEMORY_MB, settings.minMemoryMb)
                            putExtra(GameActivity.EXTRA_VERSION_ISOLATION, settings.versionIsolation)
                            putExtra(GameActivity.EXTRA_EXTRA_JVM_ARGS, settings.extraJvmArgs)
                            putExtra(GameActivity.EXTRA_EXTRA_GAME_ARGS, settings.extraGameArgs)
                            putExtra(GameActivity.EXTRA_SERVER_ADDRESS, settings.serverAddress)
                            putExtra(GameActivity.EXTRA_VULKAN_DRIVER, vulkanDriver.id)
                            putExtra(GameActivity.EXTRA_TURNIP_SYSMEM, turnipSysmem)
                        }
                        startActivity(intent)
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseDebugCommand(intent)?.let { pendingDebugCommand.value = it }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
        if (isGameProcessRunning()) {
            bringGameToFront()
        }
    }

    private fun isGameProcessRunning(): Boolean {
        val pidFile = File(cacheDir, GameActivity.ACTIVE_PID_FILE)
        val activePid = runCatching { pidFile.takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull() }
            .getOrNull() ?: return false
        if (activePid <= 0) return false
        val am = getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return false
        val gameProcess = "$packageName:game"
        return am.runningAppProcesses?.any { it.processName == gameProcess && it.pid == activePid } == true
    }

    private fun bringGameToFront() {
        startActivity(
            Intent(this, GameActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            }
        )
    }

    private fun checkStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } else {
            legacyPermLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                )
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LauncherShell(
    initialMcDir: String,
    initialSelectedVersion: String?,
    initialVulkanDriver: VulkanDriverOption,
    initialTurnipSysmem: Boolean,
    legacyDefaultMemoryMb: Int,
    resumeTick: Int,
    debugCommand: DebugCommand?,
    onConsumeDebugCommand: () -> Unit,
    hasStoragePermission: () -> Boolean,
    onRequestStoragePermission: () -> Unit,
    onSavePrefs: (String, String?) -> Unit,
    onSaveDriverPrefs: (VulkanDriverOption, Boolean) -> Unit,
    onOpenControlEditor: () -> Unit,
    onLaunch: (LauncherAccount, String, String, InstanceSettings, VulkanDriverOption, Boolean) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()

    var activeTab by remember { mutableIntStateOf(0) } // 0=主页, 1=下载, 2=设置
    var accountState by remember { mutableStateOf(AccountStore.load(context.filesDir)) }
    var authJob by remember { mutableStateOf<Job?>(null) }
    var authInProgressMessage by remember { mutableStateOf<String?>(null) }
    var authErrorMessage by remember { mutableStateOf<String?>(null) }
    var isLaunching by remember { mutableStateOf(false) }
    var mcDir by remember { mutableStateOf(initialMcDir) }
    var versions by remember { mutableStateOf<List<InstalledVersion>>(emptyList()) }
    var selectedVersionId by remember { mutableStateOf(initialSelectedVersion) }
    var vulkanDriver by remember { mutableStateOf(initialVulkanDriver) }
    var turnipSysmem by remember { mutableStateOf(initialTurnipSysmem) }
    var instanceSettingsMap by remember { mutableStateOf<Map<String, InstanceSettings>>(emptyMap()) }
    var editingInstanceId by remember { mutableStateOf<String?>(null) }

    var runtimeStatus by remember { mutableStateOf("正在准备运行时...") }
    var runtimeReady by remember { mutableStateOf(false) }
    var vkCaps by remember { mutableStateOf<VulkanCapabilities?>(null) }
    var storageGranted by remember { mutableStateOf(hasStoragePermission()) }

    val mirror = DownloadMirror.OFFICIAL
    var showReleases by remember { mutableStateOf(true) }
    var showSnapshots by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var remoteVersions by remember { mutableStateOf<List<RemoteVersion>>(emptyList()) }
    var loadingManifest by remember { mutableStateOf(false) }
    var manifestError by remember { mutableStateOf<String?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var downloadingVersionId by remember { mutableStateOf<String?>(null) }
    var downloadProgress by remember { mutableStateOf<DownloadProgress?>(null) }
    var downloadResultMessage by remember { mutableStateOf<String?>(null) }
    var instanceStatusMessage by remember { mutableStateOf<String?>(null) }
    var pendingInstallVersion by remember { mutableStateOf<RemoteVersion?>(null) }

    var scanJob by remember { mutableStateOf<Job?>(null) }

    fun scan() {
        val granted = hasStoragePermission()
        storageGranted = granted
        val rootPath = mcDir.trim()
        scanJob?.cancel()
        scanJob = scope.launch {
            val (found, settingsLoaded) = withContext(Dispatchers.IO) {
                val rootDir = File(rootPath)
                val scanned = VersionScanner.scanVersions(rootDir)
                val map = HashMap<String, InstanceSettings>(scanned.size)
                for (v in scanned) {
                    map[v.id] = InstanceSettingsStore.load(rootDir, v.id, legacyDefaultMemoryMb)
                }
                scanned to map
            }
            versions = found
            instanceSettingsMap = settingsLoaded
            if (selectedVersionId == null || found.none { it.id == selectedVersionId }) {
                selectedVersionId = found.firstOrNull()?.id
            }
            if (editingInstanceId != null && found.none { it.id == editingInstanceId }) {
                editingInstanceId = null
            }
        }
    }

    fun updateInstanceSettings(versionId: String, updated: InstanceSettings) {
        val sanitized = InstanceSettingsStore.sanitize(updated)
        instanceSettingsMap = instanceSettingsMap + (versionId to sanitized)
        val rootPath = mcDir.trim()
        scope.launch(Dispatchers.IO) {
            runCatching {
                InstanceSettingsStore.save(File(rootPath), versionId, sanitized)
            }
        }
    }

    fun loadManifest() {
        scope.launch {
            loadingManifest = true
            manifestError = null
            runCatching {
                VanillaDownloader.fetchVersionManifest(mirror)
            }.onSuccess { list ->
                remoteVersions = list
            }.onFailure { err ->
                manifestError = "获取版本列表失败: ${err.message}"
            }
            loadingManifest = false
        }
    }

    fun startInstallNewInstance(
        instanceName: String,
        ver: RemoteVersion,
        fabricLoader: FabricLoaderVersion? = null,
        neoForge: NeoForgeVersion? = null
    ) {
        if (downloadJob?.isActive == true) return
        if (!hasStoragePermission()) {
            storageGranted = false
            downloadResultMessage = "请先授予存储权限后再下载"
            return
        }
        onSavePrefs(mcDir.trim(), selectedVersionId)
        val displayTarget = buildString {
            append(instanceName)
            when {
                fabricLoader != null -> append(" (Fabric ${fabricLoader.version})")
                neoForge != null -> append(" (NeoForge ${neoForge.version})")
            }
        }
        downloadingVersionId = displayTarget
        downloadResultMessage = null
        downloadProgress = DownloadProgress("准备安装 $displayTarget...", 0, 1, 0L)
        downloadJob = scope.launch {
            try {
                val targetDir = File(mcDir.trim())
                val installedId = ModLoaderInstaller.installInstance(
                    instanceId = instanceName,
                    mcVersion = ver,
                    fabricLoader = fabricLoader,
                    neoForge = neoForge,
                    minecraftDir = targetDir,
                    cacheDir = context.cacheDir,
                    mirror = mirror,
                    runJvm = { workDir, jvmArgs, onLog ->
                        val runtimePaths = RuntimeInstaller.ensureInstalled(context) {}
                        InstallerProcessService.runJvmTask(
                            context = context,
                            javaHome = runtimePaths.javaHome,
                            workingDir = workDir,
                            jvmArgs = jvmArgs,
                            onLog = onLog
                        )
                    },
                    onProgress = { p -> downloadProgress = p }
                )
                // Persist default per-instance settings file so the instance owns its config immediately
                val initialSettings = InstanceSettings(maxMemoryMb = legacyDefaultMemoryMb.coerceIn(512, 8192))
                runCatching { InstanceSettingsStore.save(targetDir, installedId, initialSettings) }
                scan()
                selectedVersionId = installedId
                onSavePrefs(mcDir.trim(), installedId)
                downloadResultMessage = "安装完成：$installedId"
            } catch (_: CancellationException) {
                downloadResultMessage = "已取消安装 $displayTarget"
            } catch (t: Throwable) {
                downloadResultMessage = "安装失败 ($displayTarget): ${t.message}"
            } finally {
                downloadingVersionId = null
            }
        }
    }

    fun startInstallLoaderToExisting(
        version: InstalledVersion,
        fabricLoader: FabricLoaderVersion? = null,
        neoForge: NeoForgeVersion? = null
    ) {
        if (downloadJob?.isActive == true) return
        val mcVerId = version.gameVersion ?: return
        if (!hasStoragePermission()) {
            storageGranted = false
            instanceStatusMessage = "请先授予存储权限后再安装加载器"
            return
        }
        val displayTarget = when {
            fabricLoader != null -> "${version.id} · Fabric ${fabricLoader.version}"
            neoForge != null -> "${version.id} · NeoForge ${neoForge.version}"
            else -> return
        }
        downloadingVersionId = displayTarget
        instanceStatusMessage = null
        downloadProgress = DownloadProgress("准备安装加载器...", 0, 1, 0L)
        downloadJob = scope.launch {
            try {
                val targetDir = File(mcDir.trim())
                when {
                    fabricLoader != null -> ModLoaderInstaller.installFabricToInstance(
                        instanceId = version.id,
                        mcVersionId = mcVerId,
                        loaderVersion = fabricLoader.version,
                        minecraftDir = targetDir,
                        mirror = mirror,
                        onProgress = { p -> downloadProgress = p }
                    )
                    neoForge != null -> ModLoaderInstaller.installNeoForgeToInstance(
                        instanceId = version.id,
                        mcVersionId = mcVerId,
                        nfVersion = neoForge,
                        minecraftDir = targetDir,
                        cacheDir = context.cacheDir,
                        mirror = mirror,
                        runJvm = { workDir, jvmArgs, onLog ->
                            val runtimePaths = RuntimeInstaller.ensureInstalled(context) {}
                            InstallerProcessService.runJvmTask(
                                context = context,
                                javaHome = runtimePaths.javaHome,
                                workingDir = workDir,
                                jvmArgs = jvmArgs,
                                onLog = onLog
                            )
                        },
                        onProgress = { p -> downloadProgress = p }
                    )
                }
                scan()
                instanceStatusMessage = "加载器安装完成：$displayTarget"
            } catch (_: CancellationException) {
                instanceStatusMessage = "已取消安装加载器"
            } catch (t: Throwable) {
                instanceStatusMessage = "安装加载器失败：${t.message}"
            } finally {
                downloadingVersionId = null
            }
        }
    }

    LaunchedEffect(resumeTick) {
        val granted = hasStoragePermission()
        val transitioned = granted != storageGranted
        storageGranted = granted
        if (transitioned && granted) {
            scan()
        }
    }

    fun triggerLaunch(
        targetVersionId: String,
        targetDriver: VulkanDriverOption = vulkanDriver,
        targetSysmem: Boolean = turnipSysmem
    ) {
        if (isLaunching) return
        val dir = mcDir.trim()
        val settings = instanceSettingsMap[targetVersionId]
            ?: InstanceSettingsStore.load(File(dir), targetVersionId, legacyDefaultMemoryMb)
        onSavePrefs(dir, targetVersionId)

        val currentAcc = accountState.activeAccount
        if (currentAcc.needsRefresh()) {
            if (BuildConfig.MSA_CLIENT_ID.isBlank()) {
                authErrorMessage = "正版令牌已过期，且尚未配置 mcl.msa.clientId，无法刷新令牌"
                activeTab = 2
                return
            }
            isLaunching = true
            scope.launch {
                try {
                    val refreshed = MicrosoftAuthClient.refreshMicrosoftAccount(
                        clientId = BuildConfig.MSA_CLIENT_ID,
                        account = currentAcc
                    )
                    val saved = withContext(Dispatchers.IO) {
                        AccountStore.save(
                            context.filesDir,
                            AccountStore.upsertMicrosoftAccount(accountState, refreshed)
                        )
                    }
                    accountState = saved
                    onLaunch(refreshed, dir, targetVersionId, settings, targetDriver, targetSysmem)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    authErrorMessage = "刷新微软账户令牌失败：${t.message}，请重新登录"
                    activeTab = 2
                } finally {
                    isLaunching = false
                }
            }
        } else {
            onLaunch(currentAcc, dir, targetVersionId, settings, targetDriver, targetSysmem)
        }
    }

    LaunchedEffect(debugCommand?.id, runtimeReady, versions, selectedVersionId) {
        val cmd = debugCommand ?: return@LaunchedEffect
        val nextDriver = cmd.driver ?: vulkanDriver
        val nextSysmem = cmd.sysmem ?: turnipSysmem
        if (cmd.driver != null || cmd.sysmem != null) {
            vulkanDriver = nextDriver
            turnipSysmem = nextSysmem
            onSaveDriverPrefs(nextDriver, nextSysmem)
        }
        when (cmd.action) {
            "set_driver" -> {
                onConsumeDebugCommand()
            }
            "launch" -> {
                if (!runtimeReady) return@LaunchedEffect
                val targetVer = cmd.version ?: selectedVersionId ?: versions.firstOrNull()?.id
                if (targetVer == null) return@LaunchedEffect
                selectedVersionId = targetVer
                onConsumeDebugCommand()
                triggerLaunch(targetVer, nextDriver, nextSysmem)
            }
            else -> {
                onConsumeDebugCommand()
            }
        }
    }

    LaunchedEffect(Unit) {
        vkCaps = VulkanProbe.probe()
        scan()
        runCatching {
            RuntimeInstaller.ensureInstalled(context) { status ->
                runtimeStatus = status
            }
            runtimeReady = true
        }.onFailure { err ->
            runtimeStatus = "运行时解压失败: ${err.message}"
        }
    }

    LaunchedEffect(activeTab) {
        if (activeTab == 0) {
            scan()
        } else if (activeTab == 1 && remoteVersions.isEmpty() && !loadingManifest) {
            loadManifest()
        }
    }

    // Full-screen Instance Settings when an instance is opened
    val editingVersion = editingInstanceId?.let { id -> versions.firstOrNull { it.id == id } }
    if (editingVersion != null) {
        val currentSettings = instanceSettingsMap[editingVersion.id]
            ?: InstanceSettings(maxMemoryMb = legacyDefaultMemoryMb.coerceIn(512, 8192))
        InstanceSettingsScreen(
            version = editingVersion,
            mcDir = File(mcDir.trim()),
            settings = currentSettings,
            onSettingsChange = { updated -> updateInstanceSettings(editingVersion.id, updated) },
            isBusy = downloadingVersionId != null,
            busyTarget = downloadingVersionId,
            downloadProgress = downloadProgress,
            statusMessage = instanceStatusMessage,
            onCancelTask = { downloadJob?.cancel() },
            onInstallFabric = { fabric ->
                startInstallLoaderToExisting(editingVersion, fabricLoader = fabric)
            },
            onInstallNeoForge = { nf ->
                startInstallLoaderToExisting(editingVersion, neoForge = nf)
            },
            onRemoveLoader = { patchId ->
                val targetDir = File(mcDir.trim())
                val targetId = editingVersion.id
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            ModLoaderInstaller.removeLoaderFromInstance(
                                instanceId = targetId,
                                patchId = patchId,
                                minecraftDir = targetDir
                            )
                        }
                    }.onSuccess {
                        scan()
                        instanceStatusMessage = "已卸载加载器并恢复原版配置"
                    }.onFailure { err ->
                        instanceStatusMessage = "卸载加载器失败：${err.message}"
                    }
                }
            },
            onRenameInstance = { newId ->
                val targetDir = File(mcDir.trim())
                val oldId = editingVersion.id
                val result = withContext(Dispatchers.IO) {
                    InstanceManager.renameInstance(targetDir, oldId, newId)
                }
                if (result.isSuccess) {
                    if (selectedVersionId == oldId) {
                        selectedVersionId = newId
                        onSavePrefs(mcDir.trim(), newId)
                    }
                    editingInstanceId = newId
                    scan()
                    instanceStatusMessage = "已重命名为 $newId"
                }
                result
            },
            onDeleteInstance = {
                val targetDir = File(mcDir.trim())
                val targetId = editingVersion.id
                val result = withContext(Dispatchers.IO) {
                    InstanceManager.deleteInstance(targetDir, targetId)
                }
                if (result.isSuccess) {
                    editingInstanceId = null
                    instanceStatusMessage = null
                    scan()
                    onSavePrefs(mcDir.trim(), selectedVersionId)
                }
                result
            },
            onBack = {
                editingInstanceId = null
                instanceStatusMessage = null
                scan()
            }
        )
        return
    }

    val topTitle = when (activeTab) {
        0 -> "ModernCraftLauncher"
        1 -> "下载"
        else -> "设置"
    }

    val installedGameCounts = remember(versions) {
        versions.mapNotNull { it.gameVersion }.groupingBy { it }.eachCount()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = topTitle,
                        style = MaterialTheme.typography.headlineSmall
                    )
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    icon = { Icon(Icons.Default.Home, contentDescription = "主页") },
                    label = { Text("主页") }
                )
                NavigationBarItem(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    icon = { Icon(MclIcons.Download, contentDescription = "下载") },
                    label = { Text("下载") }
                )
                NavigationBarItem(
                    selected = activeTab == 2,
                    onClick = { activeTab = 2 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "设置") },
                    label = { Text("设置") }
                )
            }
        }
    ) { padding ->
        val contentMod = Modifier
            .fillMaxSize()
            .padding(padding)

        when (activeTab) {
            0 -> HomeTab(
                modifier = contentMod,
                activeAccount = accountState.activeAccount,
                isLaunching = isLaunching,
                vkCaps = vkCaps,
                runtimeStatus = runtimeStatus,
                runtimeReady = runtimeReady,
                storageGranted = storageGranted,
                versions = versions,
                selectedVersionId = selectedVersionId,
                instanceSettingsMap = instanceSettingsMap,
                defaultMemoryMb = legacyDefaultMemoryMb,
                onSelectVersion = { id ->
                    selectedVersionId = id
                    onSavePrefs(mcDir.trim(), id)
                },
                onOpenInstanceSettings = { id ->
                    instanceStatusMessage = null
                    editingInstanceId = id
                },
                onScan = { scan() },
                onRequestStoragePermission = {
                    onRequestStoragePermission()
                    scan()
                },
                onGoToDownload = { activeTab = 1 },
                onGoToSettings = { activeTab = 2 },
                onLaunchClick = {
                    val ver = selectedVersionId ?: return@HomeTab
                    triggerLaunch(ver)
                }
            )
            1 -> DownloadTab(
                modifier = contentMod,
                showReleases = showReleases,
                onToggleReleases = { showReleases = it },
                showSnapshots = showSnapshots,
                onToggleSnapshots = { showSnapshots = it },
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                loadingManifest = loadingManifest,
                manifestError = manifestError,
                remoteVersions = remoteVersions,
                installedGameCounts = installedGameCounts,
                downloadingVersionId = downloadingVersionId,
                downloadProgress = downloadProgress,
                downloadResultMessage = downloadResultMessage,
                onRefresh = { loadManifest() },
                onSelectVersionToInstall = { pendingInstallVersion = it },
                onCancelDownload = { downloadJob?.cancel() },
                onGoToLaunch = { activeTab = 0 }
            )
            else -> SettingsTab(
                modifier = contentMod,
                accountState = accountState,
                authInProgressMessage = authInProgressMessage,
                authErrorMessage = authErrorMessage,
                onClearAuthError = { authErrorMessage = null },
                onStartMicrosoftLogin = {
                    if (authJob?.isActive == true) return@SettingsTab
                    if (BuildConfig.MSA_CLIENT_ID.isBlank()) {
                        authErrorMessage = "尚未配置微软 Azure Client ID。\n\n请在 local.properties 或 gradle.properties 中添加：\nmcl.msa.clientId=你的应用ID\n后重新编译安装。"
                        return@SettingsTab
                    }
                    authErrorMessage = null
                    authInProgressMessage = "正在启动本地回调服务..."
                    authJob = scope.launch {
                        try {
                            val msAccount = MicrosoftOAuthLoopback.signIn(
                                context = context,
                                clientId = BuildConfig.MSA_CLIENT_ID,
                                onStage = { stage -> authInProgressMessage = stage }
                            )
                            val updated = withContext(Dispatchers.IO) {
                                AccountStore.save(
                                    context.filesDir,
                                    AccountStore.upsertMicrosoftAccount(accountState, msAccount)
                                )
                            }
                            accountState = updated
                        } catch (_: CancellationException) {
                            // User cancelled sign-in
                        } catch (t: Throwable) {
                            authErrorMessage = t.message ?: "微软账户登录失败"
                        } finally {
                            authInProgressMessage = null
                            authJob = null
                        }
                    }
                },
                onCancelMicrosoftLogin = {
                    authJob?.cancel()
                    authInProgressMessage = null
                },
                onSelectAccount = { id ->
                    runCatching {
                        val updated = AccountStore.save(
                            context.filesDir,
                            AccountStore.selectAccount(accountState, id)
                        )
                        accountState = updated
                    }.onFailure { e ->
                        authErrorMessage = e.message
                    }
                },
                onAddOfflineAccount = { draftName ->
                    runCatching {
                        val updated = AccountStore.save(
                            context.filesDir,
                            AccountStore.addOfflineAccount(accountState, draftName)
                        )
                        accountState = updated
                        null
                    }.getOrElse { e ->
                        e.message ?: "添加离线账户失败"
                    }
                },
                onRemoveAccount = { id ->
                    val updated = AccountStore.save(
                        context.filesDir,
                        AccountStore.removeAccount(accountState, id)
                    )
                    accountState = updated
                },
                mcDir = mcDir,
                onMcDirChange = { mcDir = it },
                storageGranted = storageGranted,
                vkCaps = vkCaps,
                vulkanDriver = vulkanDriver,
                onSelectVulkanDriver = { driver ->
                    vulkanDriver = driver
                    onSaveDriverPrefs(driver, turnipSysmem)
                },
                turnipSysmem = turnipSysmem,
                onToggleTurnipSysmem = { enabled ->
                    turnipSysmem = enabled
                    onSaveDriverPrefs(vulkanDriver, enabled)
                },
                onRequestStoragePermission = {
                    onRequestStoragePermission()
                    scan()
                },
                onOpenControlEditor = onOpenControlEditor,
                onSaveNow = {
                    onSavePrefs(mcDir.trim(), selectedVersionId)
                    scan()
                }
            )
        }
    }

    pendingInstallVersion?.let { ver ->
        InstallVersionBottomSheet(
            mcVersion = ver,
            mcDir = File(mcDir.trim()),
            onDismiss = { pendingInstallVersion = null },
            onConfirm = { instanceName, fabric, neoForge ->
                pendingInstallVersion = null
                startInstallNewInstance(
                    instanceName = instanceName,
                    ver = ver,
                    fabricLoader = fabric,
                    neoForge = neoForge
                )
            }
        )
    }
}
