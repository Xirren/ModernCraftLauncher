package com.moderncraft.launcher

import android.app.AlertDialog
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.view.KeyEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.moderncraft.core.AccountType
import com.moderncraft.core.InstanceSettingsStore
import com.moderncraft.core.LaunchCommandBuilder
import com.moderncraft.core.LaunchRequest
import com.moderncraft.core.LauncherAccount
import com.moderncraft.launcher.touch.FclControllerLayout
import com.moderncraft.launcher.touch.FclLayoutLoader
import com.moderncraft.launcher.touch.TouchOverlayView
import com.moderncraft.runtime.JvmLaunchConfig
import com.moderncraft.runtime.JvmRunner
import com.moderncraft.runtime.RuntimeBridge
import com.moderncraft.runtime.sdl.SdlBridge
import java.io.File
import java.io.FileWriter
import java.util.concurrent.atomic.AtomicBoolean

class GameActivity : ComponentActivity(), TextureView.SurfaceTextureListener {
    companion object {
        const val EXTRA_USERNAME = "username"
        const val EXTRA_ACCOUNT_TYPE = "account_type"
        const val EXTRA_ACCOUNT_UUID = "account_uuid"
        const val EXTRA_ACCOUNT_ACCESS_TOKEN = "account_access_token"
        const val EXTRA_ACCOUNT_XUID = "account_xuid"
        const val EXTRA_MC_DIR = "mc_dir"
        const val EXTRA_VERSION_ID = "version_id"
        const val EXTRA_MEMORY_MB = "memory_mb"
        const val EXTRA_MIN_MEMORY_MB = "min_memory_mb"
        const val EXTRA_VERSION_ISOLATION = "version_isolation"
        const val EXTRA_EXTRA_JVM_ARGS = "extra_jvm_args"
        const val EXTRA_EXTRA_GAME_ARGS = "extra_game_args"
        const val EXTRA_SERVER_ADDRESS = "server_address"
        const val EXTRA_VULKAN_DRIVER = "vulkan_driver"
        const val EXTRA_TURNIP_SYSMEM = "turnip_sysmem"
        const val ACTIVE_PID_FILE = "game_active.pid"

        @Volatile
        var isRunning: Boolean = false
    }

    private lateinit var rootLayout: FrameLayout
    private lateinit var textureView: TextureView
    private lateinit var controllerLayout: FclControllerLayout
    private lateinit var touchOverlay: TouchOverlayView
    private lateinit var logScrollView: ScrollView
    private lateinit var logTextView: TextView

    private var activeSurface: Surface? = null
    private val launched = AtomicBoolean(false)
    private val exitHandled = AtomicBoolean(false)
    private val logLock = Any()
    private var logWriter: FileWriter? = null
    private val logRingBuffer = StringBuilder(32 * 1024)
    private val uiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val logFlushScheduled = AtomicBoolean(false)
    private val logFlushRunnable = Runnable {
        logFlushScheduled.set(false)
        if (isFinishing || isDestroyed) return@Runnable
        if (logScrollView.visibility != View.VISIBLE) return@Runnable
        val snapshot = synchronized(logLock) { logRingBuffer.toString() }
        logTextView.text = snapshot
        logScrollView.post { logScrollView.fullScroll(View.FOCUS_DOWN) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isRunning = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        rootLayout = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(0xFF000000.toInt())
        }
        // Always keep both game surface and touch overlay clear of camera cutout (works on Android 15/16 edge-to-edge)
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, insets ->
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            v.setPadding(cutout.left, cutout.top, cutout.right, cutout.bottom)
            insets
        }

        textureView = TextureView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isOpaque = true
            surfaceTextureListener = this@GameActivity
        }
        rootLayout.addView(textureView)

        controllerLayout = FclLayoutLoader.loadDefault(this)
        touchOverlay = TouchOverlayView(
            context = this,
            layout = controllerLayout,
            onOpenMenu = { showGameMenuDialog() }
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            onEditButtonTap = { btn ->
                ButtonPropertyEditor.show(this@GameActivity, controllerLayout, btn) {
                    invalidate()
                }
            }
        }
        rootLayout.addView(touchOverlay)

        logTextView = TextView(this).apply {
            textSize = 11f
            setTextColor(0xFFEEEEEE.toInt())
            setPadding(16, 16, 16, 16)
        }
        logScrollView = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(0xCC111111.toInt())
            visibility = View.GONE
            addView(logTextView)
            setOnClickListener { visibility = View.GONE }
        }
        rootLayout.addView(logScrollView)

        setContentView(rootLayout)

        lifecycleScope.launch {
            SdlBridge.relativeMouseMode.collect {
                touchOverlay.invalidate()
            }
        }
    }

    private fun showGameMenuDialog() {
        val editLabel = if (touchOverlay.editMode) "保存并退出控件编辑" else "控件编辑（拖动/单击改键）"
        val logLabel = if (logScrollView.visibility == View.VISIBLE) "隐藏日志" else "查看实时日志"
        val items = if (touchOverlay.editMode) {
            arrayOf(editLabel, "新增按钮", logLabel, "强制退出游戏")
        } else {
            arrayOf(editLabel, logLabel, "强制退出游戏")
        }

        AlertDialog.Builder(this)
            .setTitle("${controllerLayout.name} 菜单")
            .setItems(items) { _, which ->
                if (touchOverlay.editMode) {
                    when (which) {
                        0 -> {
                            touchOverlay.editMode = false
                            val saved = controllerLayout.saveAll()
                            val msg = if (saved) {
                                "布局已保存到 /sdcard/MCL/control/default.json"
                            } else {
                                "保存失败"
                            }
                            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                        }
                        1 -> {
                            val created = controllerLayout.addNewButton("新键", 57)
                            touchOverlay.invalidate()
                            ButtonPropertyEditor.show(this, controllerLayout, created) {
                                touchOverlay.invalidate()
                            }
                        }
                        2 -> {
                            toggleLogOverlay()
                        }
                        3 -> {
                            finishAndExitProcess()
                        }
                    }
                } else {
                    when (which) {
                        0 -> {
                            touchOverlay.editMode = true
                            Toast.makeText(this, "拖动移动位置，单击按钮可改文字/键位/大小/删除", Toast.LENGTH_SHORT).show()
                        }
                        1 -> {
                            toggleLogOverlay()
                        }
                        2 -> {
                            finishAndExitProcess()
                        }
                    }
                }
            }
            .show()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (logScrollView.visibility == View.VISIBLE) {
                if (event.action == KeyEvent.ACTION_UP) logScrollView.visibility = View.GONE
                return true
            }
            if (event.action == KeyEvent.ACTION_DOWN) {
                SdlBridge.sendKey(KeyEvent.KEYCODE_ESCAPE, true)
            } else if (event.action == KeyEvent.ACTION_UP) {
                SdlBridge.sendKey(KeyEvent.KEYCODE_ESCAPE, false)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        st.setDefaultBufferSize(width, height)
        val surface = Surface(st)
        activeSurface = surface
        SdlBridge.prepareSurface(this, rootLayout, surface, width, height)

        if (launched.compareAndSet(false, true)) {
            startGameJvm(width, height)
        }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        st.setDefaultBufferSize(width, height)
        SdlBridge.updateSurfaceSize(width, height)
        touchOverlay.invalidate()
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        SdlBridge.onSurfaceDestroyed()
        activeSurface?.release()
        activeSurface = null
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit

    private fun startGameJvm(width: Int, height: Int) {
        val username = intent.getStringExtra(EXTRA_USERNAME) ?: "Player"
        val accountType = runCatching {
            AccountType.valueOf(intent.getStringExtra(EXTRA_ACCOUNT_TYPE) ?: AccountType.DEMO.name)
        }.getOrDefault(AccountType.DEMO)
        val accountUuid = intent.getStringExtra(EXTRA_ACCOUNT_UUID)
            ?.takeIf { it.isNotBlank() }
            ?: LauncherAccount.offlineUuidNoDash(username)
        val account = LauncherAccount(
            id = if (accountType == AccountType.DEMO) {
                LauncherAccount.DEMO_ACCOUNT_ID
            } else {
                "${accountType.name.lowercase()}:$accountUuid"
            },
            type = accountType,
            username = username,
            uuidNoDash = accountUuid,
            accessToken = intent.getStringExtra(EXTRA_ACCOUNT_ACCESS_TOKEN) ?: "0",
            xuid = intent.getStringExtra(EXTRA_ACCOUNT_XUID) ?: "0"
        )
        val mcDir = intent.getStringExtra(EXTRA_MC_DIR)
        val versionId = intent.getStringExtra(EXTRA_VERSION_ID)
        if (mcDir.isNullOrBlank() || versionId.isNullOrBlank()) {
            clearActivePidMarker()
            finish()
            return
        }
        writeActivePidMarker()
        val memoryMb = intent.getIntExtra(EXTRA_MEMORY_MB, 2048)
        val minMemoryMb = intent.getIntExtra(EXTRA_MIN_MEMORY_MB, 256)
        val versionIsolation = intent.getBooleanExtra(EXTRA_VERSION_ISOLATION, true)
        val extraJvmArgsRaw = intent.getStringExtra(EXTRA_EXTRA_JVM_ARGS).orEmpty()
        val extraGameArgsRaw = intent.getStringExtra(EXTRA_EXTRA_GAME_ARGS).orEmpty()
        val serverAddress = intent.getStringExtra(EXTRA_SERVER_ADDRESS).orEmpty()
        val vulkanDriverOption = VulkanDriverOption.fromId(intent.getStringExtra(EXTRA_VULKAN_DRIVER))
        val turnipSysmem = intent.getBooleanExtra(EXTRA_TURNIP_SYSMEM, false)

        val extLogDir = File("/sdcard/MCL/log")
        val logFile = runCatching {
            extLogDir.mkdirs()
            if (extLogDir.isDirectory && extLogDir.canWrite()) {
                File(extLogDir, "latest_game.log")
            } else {
                File(getExternalFilesDir(null) ?: filesDir, "latest_game.log")
            }
        }.getOrElse { File(getExternalFilesDir(null) ?: filesDir, "latest_game.log") }
        synchronized(logLock) {
            logWriter = runCatching { FileWriter(logFile, false) }.getOrNull()
        }

        val paths = RuntimeInstaller.getPaths(this)
        val bridge = RuntimeBridge(
            onLogLine = { line -> appendLog(line) },
            onExitCallback = { code ->
                appendLog("\n=== JVM exited with code $code ===\n")
                handleJvmFinished(code)
            }
        )

        val launchThread = Thread({
            try {
                val launchReq = LaunchRequest(
                    minecraftDir = mcDir,
                    versionId = versionId,
                    account = account,
                    maxMemoryMb = memoryMb,
                    minMemoryMb = minMemoryMb,
                    width = width,
                    height = height,
                    versionIsolation = versionIsolation,
                    lwjglDir = paths.lwjglDir.absolutePath,
                    lwjglNativesDir = paths.lwjglNativesDir.absolutePath,
                    jnaNativesDir = paths.jnaNativesDir.absolutePath,
                    nativeLibDir = applicationInfo.nativeLibraryDir,
                    cacheDir = cacheDir.absolutePath,
                    extraJvmArgs = InstanceSettingsStore.splitShellArgs(extraJvmArgsRaw),
                    extraGameArgs = InstanceSettingsStore.splitShellArgs(extraGameArgsRaw),
                    serverAddress = serverAddress
                )
                val preparedDriver = if (vulkanDriverOption.isCustom) {
                    runCatching {
                        VulkanDriverManager.prepareDriver(applicationContext, vulkanDriverOption)
                    }.onFailure { err ->
                        appendLog("Failed to prepare ${vulkanDriverOption.displayName}, falling back to system driver: ${err.message}\n")
                    }.getOrNull()
                } else {
                    null
                }
                val extraEnv = buildMap {
                    if (preparedDriver != null && vulkanDriverOption.isTurnip && turnipSysmem) {
                        put("TU_DEBUG", "sysmem")
                    }
                }
                val args = LaunchCommandBuilder.buildJvmArgs(launchReq)
                val code = JvmRunner.launch(
                    context = applicationContext,
                    config = JvmLaunchConfig(
                        javaHome = paths.javaHome,
                        workingDir = File(launchReq.gameDirPath),
                        lwjglNativesDir = paths.lwjglNativesDir,
                        jnaNativesDir = paths.jnaNativesDir,
                        jvmArgs = args,
                        customVulkanDriverDir = preparedDriver?.driverDir,
                        customVulkanDriverLib = preparedDriver?.libraryName,
                        extraEnv = extraEnv
                    ),
                    bridge = bridge,
                    onLog = { msg -> appendLog("$msg\n") }
                )
                appendLog("\n=== JvmRunner returned $code ===\n")
                handleJvmFinished(code)
            } catch (t: Throwable) {
                appendLog("\n=== Launch failed: ${t.stackTraceToString()} ===\n")
                handleJvmFinished(-1)
            }
        }, "MCL-JVM-Launcher").apply {
            priority = Thread.MAX_PRIORITY
        }
        launchThread.start()
    }

    private fun closeLogWriter() {
        synchronized(logLock) {
            runCatching {
                logWriter?.flush()
                logWriter?.close()
            }
            logWriter = null
        }
    }

    private fun writeActivePidMarker() {
        runCatching {
            File(cacheDir, ACTIVE_PID_FILE).writeText(android.os.Process.myPid().toString())
        }
    }

    private fun clearActivePidMarker() {
        runCatching {
            File(cacheDir, ACTIVE_PID_FILE).delete()
        }
    }

    private fun finishAndExitProcess() {
        isRunning = false
        clearActivePidMarker()
        closeLogWriter()
        finish()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    private fun handleJvmFinished(code: Int) {
        if (!exitHandled.compareAndSet(false, true)) return
        isRunning = false
        runOnUiThread {
            if (isFinishing || isDestroyed) {
                closeLogWriter()
                android.os.Process.killProcess(android.os.Process.myPid())
                return@runOnUiThread
            }
            if (code == 0) {
                finishAndExitProcess()
            } else {
                showLogOverlay()
                AlertDialog.Builder(this)
                    .setTitle("游戏已退出 (code=$code)")
                    .setMessage("日志已保存至 /sdcard/MCL/log/latest_game.log，可查看日志或直接退出。")
                    .setPositiveButton("退出") { _, _ ->
                        finishAndExitProcess()
                    }
                    .setNegativeButton("查看日志", null)
                    .show()
            }
        }
    }

    private fun showLogOverlay() {
        logScrollView.visibility = View.VISIBLE
        val snapshot = synchronized(logLock) { logRingBuffer.toString() }
        logTextView.text = snapshot
        logScrollView.post { logScrollView.fullScroll(View.FOCUS_DOWN) }
    }

    private fun toggleLogOverlay() {
        if (logScrollView.visibility == View.VISIBLE) {
            logScrollView.visibility = View.GONE
        } else {
            showLogOverlay()
        }
    }

    private fun appendLog(text: String) {
        synchronized(logLock) {
            runCatching {
                logWriter?.apply {
                    write(text)
                    flush()
                }
            }
            logRingBuffer.append(text)
            if (logRingBuffer.length > 64 * 1024) {
                logRingBuffer.delete(0, logRingBuffer.length - 32 * 1024)
            }
        }
        if (logFlushScheduled.compareAndSet(false, true)) {
            uiHandler.postDelayed(logFlushRunnable, 150L)
        }
    }

    override fun onPause() {
        super.onPause()
        touchOverlay.releaseAllInputs()
        SdlBridge.onHostPause()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        SdlBridge.onHostResume()
    }

    override fun onDestroy() {
        isRunning = false
        clearActivePidMarker()
        uiHandler.removeCallbacks(logFlushRunnable)
        super.onDestroy()
        SdlBridge.teardown()
        closeLogWriter()
    }
}
