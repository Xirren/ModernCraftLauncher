package com.moderncraft.runtime

import android.content.Context
import android.os.Build
import android.system.Os
import com.oracle.dalvik.VMLauncher
import java.io.File
import java.util.TimeZone

data class JvmLaunchConfig(
    val javaHome: File,
    val workingDir: File,
    val lwjglNativesDir: File,
    val jnaNativesDir: File,
    val jvmArgs: List<String>,
    val customVulkanDriverDir: File? = null,
    val customVulkanDriverLib: String? = null,
    val extraEnv: Map<String, String> = emptyMap()
)

object JvmRunner {
    private val originalPath: String = Os.getenv("PATH").orEmpty()

    fun launch(
        context: Context,
        config: JvmLaunchConfig,
        bridge: RuntimeBridge,
        onLog: (String) -> Unit
    ): Int {
        bridge.nativeRedirectStdio()
        bridge.nativeSetupExitTrap()

        val vkCaps = VulkanProbe.probe()
        onLog("=== ModernCraftLauncher Pure SDL3 + Vulkan ===")
        onLog("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
        onLog("Vulkan: ${vkCaps.versionString}, needsVkShim=${vkCaps.needsVkShim}")

        val javaLibDir = File(config.javaHome, "lib")
        val jvmLibDir = if (File(javaLibDir, "server/libjvm.so").exists()) {
            File(javaLibDir, "server")
        } else {
            File(javaLibDir, "client")
        }
        val jliDir = if (File(javaLibDir, "jli/libjli.so").exists()) {
            File(javaLibDir, "jli")
        } else {
            javaLibDir
        }

        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        // OpenJDK libjli RequiresSetenv checks that LD_LIBRARY_PATH starts with
        // "<jvmLibDir>:<javaLibDir>" (e.g. .../lib/server:.../lib); otherwise it attempts
        // to execv(bin/java), which fails with EACCES under Android W^X SELinux policy.
        val ldLibraryPath = listOf(
            jvmLibDir.absolutePath,
            javaLibDir.absolutePath,
            jliDir.absolutePath,
            config.jnaNativesDir.absolutePath,
            config.lwjglNativesDir.absolutePath,
            nativeLibDir,
            "/system/lib64",
            "/vendor/lib64",
            "/vendor/lib64/hw",
            "/system_ext/lib64"
        ).distinct().joinToString(":")

        val hasCustomDriver = config.customVulkanDriverDir != null &&
            !config.customVulkanDriverLib.isNullOrBlank() &&
            File(config.customVulkanDriverDir, config.customVulkanDriverLib).isFile
        val useVkShim = vkCaps.needsVkShim || hasCustomDriver

        val env = linkedMapOf(
            "HOME" to config.workingDir.absolutePath,
            "JAVA_HOME" to config.javaHome.absolutePath,
            "TMPDIR" to context.cacheDir.absolutePath,
            "PATH" to "${config.javaHome.absolutePath}/bin:$originalPath",
            "LD_LIBRARY_PATH" to ldLibraryPath,
            "ALSOFT_DRIVERS" to "opensl",
            "SDL_VIDEODRIVER" to "android",
            "VKSHIM_ENABLE" to if (useVkShim) "1" else "0"
        )
        if (hasCustomDriver) {
            val tmpDir = File(context.cacheDir, "adrenotools_tmp").apply { mkdirs() }
            env["MCL_VK_DRIVER_DIR"] = config.customVulkanDriverDir!!.absolutePath
            env["MCL_VK_DRIVER_LIB"] = config.customVulkanDriverLib!!
            env["MCL_VK_HOOK_DIR"] = nativeLibDir
            env["MCL_VK_TMP_DIR"] = tmpDir.absolutePath
            onLog("Custom Vulkan driver: ${config.customVulkanDriverDir.name}/${config.customVulkanDriverLib}")
        }
        env.putAll(config.extraEnv)

        env.forEach { (k, v) ->
            RuntimeBridge.nativeSetEnv(k, v)
        }
        RuntimeBridge.nativeSetLdLibraryPath(ldLibraryPath)

        // Preload JRE 25 native libraries (freetype before fontmanager)
        val coreLibs = listOf(
            File(jliDir, "libjli.so"),
            File(jvmLibDir, "libjvm.so"),
            File(javaLibDir, "libfreetype.so"),
            File(javaLibDir, "libverify.so"),
            File(javaLibDir, "libjava.so"),
            File(javaLibDir, "libnet.so"),
            File(javaLibDir, "libnio.so"),
            File(javaLibDir, "libawt.so"),
            File(javaLibDir, "libawt_headless.so"),
            File(javaLibDir, "libfontmanager.so")
        )
        coreLibs.filter { it.exists() }.forEach { RuntimeBridge.nativeDlopen(it.absolutePath) }
        config.javaHome.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".so") }
            .forEach { RuntimeBridge.nativeDlopen(it.absolutePath) }

        // Preload OpenAL, spirv-cross & prepare unified Vulkan loader handle (for SDL3 + LWJGL consistency)
        RuntimeBridge.nativeDlopen("libopenal.so")
        RuntimeBridge.nativeDlopen("libspirv-cross-c-shared.so")
        val vkReady = RuntimeBridge.nativePrepareVulkanLoader()
        onLog("Vulkan loader ready: $vkReady")

        RuntimeBridge.nativeInitializeHooks()
        RuntimeBridge.nativeChdir(config.workingDir.absolutePath)

        val vkLibName = if (useVkShim) "libvkshim.so" else "libvulkan.so"
        val finalArgs = buildList {
            add(File(config.javaHome, "bin/java").absolutePath)
            config.jvmArgs.forEach { arg ->
                val resolved = arg.replace("\${natives_directory}", ldLibraryPath)
                if (resolved.startsWith("-Dorg.lwjgl.vulkan.libname=")) {
                    add("-Dorg.lwjgl.vulkan.libname=$vkLibName")
                } else {
                    add(resolved)
                }
            }
        }

        onLog("Launching JVM with ${finalArgs.size} args...")
        return VMLauncher.launchJVM(finalArgs.toTypedArray())
    }

    /**
     * Headless JVM launcher for mod-loader installer processors (e.g. NeoForge BinaryPatcher).
     * Runs inside an isolated :installer process without SDL3/Vulkan/OpenAL initialization.
     */
    fun launchHeadless(
        context: Context,
        javaHome: File,
        workingDir: File,
        jvmArgs: List<String>,
        bridge: RuntimeBridge,
        onLog: (String) -> Unit
    ): Int {
        bridge.nativeRedirectStdio()
        bridge.nativeSetupExitTrap()
        RuntimeBridge.nativeInitializeHooks()

        val javaLibDir = File(javaHome, "lib")
        val jvmLibDir = if (File(javaLibDir, "server/libjvm.so").exists()) {
            File(javaLibDir, "server")
        } else {
            File(javaLibDir, "client")
        }
        val jliDir = if (File(javaLibDir, "jli/libjli.so").exists()) {
            File(javaLibDir, "jli")
        } else {
            javaLibDir
        }

        val ldLibraryPath = listOf(
            jvmLibDir.absolutePath,
            javaLibDir.absolutePath,
            jliDir.absolutePath,
            context.applicationInfo.nativeLibraryDir,
            "/system/lib64",
            "/vendor/lib64"
        ).distinct().joinToString(":")

        val env = linkedMapOf(
            "HOME" to workingDir.absolutePath,
            "JAVA_HOME" to javaHome.absolutePath,
            "TMPDIR" to context.cacheDir.absolutePath,
            "PATH" to "${javaHome.absolutePath}/bin:$originalPath",
            "LD_LIBRARY_PATH" to ldLibraryPath
        )
        env.forEach { (k, v) -> RuntimeBridge.nativeSetEnv(k, v) }
        RuntimeBridge.nativeSetLdLibraryPath(ldLibraryPath)

        listOf(
            File(jliDir, "libjli.so"),
            File(jvmLibDir, "libjvm.so"),
            File(javaLibDir, "libverify.so"),
            File(javaLibDir, "libjava.so"),
            File(javaLibDir, "libnet.so"),
            File(javaLibDir, "libnio.so"),
            File(javaLibDir, "libzip.so"),
            File(javaLibDir, "libjimage.so")
        ).filter { it.exists() }.forEach { RuntimeBridge.nativeDlopen(it.absolutePath) }

        RuntimeBridge.nativeChdir(workingDir.absolutePath)

        val finalArgs = buildList {
            add(File(javaHome, "bin/java").absolutePath)
            add("-Djava.io.tmpdir=${context.cacheDir.absolutePath}")
            add("-Duser.home=${workingDir.absolutePath}")
            add("-Duser.timezone=${TimeZone.getDefault().id}")
            addAll(jvmArgs)
        }
        onLog("[Installer] Launching headless JVM (${finalArgs.size} args)...")
        return VMLauncher.launchJVM(finalArgs.toTypedArray())
    }
}
