package com.moderncraft.launcher

import android.content.Context
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONObject
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream

enum class VulkanDriverOption(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val assetPath: String?,
    val versionMarker: String?
) {
    SYSTEM(
        id = "system",
        displayName = "系统默认驱动",
        subtitle = "使用设备自带 Vulkan 驱动",
        assetPath = null,
        versionMarker = null
    ),
    TURNIP_STABLE_V2(
        id = "turnip_stable_v2",
        displayName = "Turnip Stable v2",
        subtitle = "whitebelyash · Mesa 26.2.3 · 支持 Adreno 6XX/7XX/8XX",
        assetPath = "drivers/turnip-stable-v2.tar.xz",
        versionMarker = "stu_v2-xz"
    ),
    TURNIP_MAINLINE_V32(
        id = "turnip_mainline_v32",
        displayName = "Turnip Mainline v32",
        subtitle = "whitebelyash · Mesa 26.3-devel · 支持 Adreno 6XX/7XX/8XX（实验性）",
        assetPath = "drivers/turnip-mainline-v32.tar.xz",
        versionMarker = "tu_v32-xz"
    ),
    PANVK_FAUX123_V2_0_0(
        id = "panvk_faux123_v2_0_0",
        displayName = "PanVK Universal v2.0.0 (Mali)",
        subtitle = "faux123 · Mesa PanVK · 支持 Mali-G52 至 G720",
        assetPath = "drivers/panvk-faux123-v2.0.0.tar.xz",
        versionMarker = "panvk-faux123-v2.0.0-xz"
    );

    val isCustom: Boolean
        get() = this != SYSTEM

    val isTurnip: Boolean
        get() = this == TURNIP_STABLE_V2 || this == TURNIP_MAINLINE_V32

    companion object {
        fun fromId(id: String?): VulkanDriverOption {
            if (!VulkanDriverManager.isCustomDriverSupported) return SYSTEM
            return entries.firstOrNull { it.id == id } ?: SYSTEM
        }
    }
}

data class PreparedVulkanDriver(
    val option: VulkanDriverOption,
    val driverDir: File,
    val libraryName: String
)

object VulkanDriverManager {
    const val PREF_KEY_VULKAN_DRIVER = "vulkan_driver_id"
    const val PREF_KEY_TURNIP_SYSMEM = "turnip_debug_sysmem"

    val isCustomDriverSupported: Boolean
        get() = BuildConfig.CUSTOM_VULKAN_DRIVERS_SUPPORTED

    fun prepareDriver(context: Context, option: VulkanDriverOption): PreparedVulkanDriver? {
        if (!isCustomDriverSupported) return null
        val assetPath = option.assetPath ?: return null
        val fallbackMarker = option.versionMarker ?: return null

        val versionAssetPath = assetPath.removeSuffix(".tar.xz") + ".version"
        val expectedMarker = runCatching {
            context.assets.open(versionAssetPath).bufferedReader().use { it.readText().trim() }
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: fallbackMarker

        val driversRoot = File(context.getDir("runtime", Context.MODE_PRIVATE), "drivers")
        cleanupStaleDriverDirs(driversRoot)

        val targetDir = File(driversRoot, option.id)
        val markerFile = File(targetDir, ".version")

        if (!markerFile.isFile || markerFile.readText().trim() != expectedMarker) {
            targetDir.deleteRecursively()
            targetDir.mkdirs()
            val baseCanonical = targetDir.canonicalFile
            val basePrefix = baseCanonical.path.let {
                if (it.endsWith(File.separator)) it else it + File.separator
            }
            context.assets.open(assetPath).use { raw ->
                XZInputStream(BufferedInputStream(raw)).use { xz ->
                    TarArchiveInputStream(xz).use { tar ->
                        var entry = tar.nextEntry
                        while (entry != null) {
                            if (!entry.isDirectory) {
                                val outFile = File(baseCanonical, entry.name).canonicalFile
                                require(outFile.path.startsWith(basePrefix)) {
                                    "非法驱动包路径: ${entry.name}"
                                }
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { out ->
                                    tar.copyTo(out)
                                }
                                if (outFile.name.endsWith(".so")) {
                                    outFile.setExecutable(true, false)
                                }
                            }
                            entry = tar.nextEntry
                        }
                    }
                }
            }
            markerFile.writeText(expectedMarker)
        }

        val libName = resolveLibraryName(targetDir)
            ?: error("驱动包 ${option.displayName} 中未找到 Vulkan .so 文件")
        val libFile = File(targetDir, libName)
        require(libFile.isFile) { "驱动文件缺失: ${libFile.absolutePath}" }
        libFile.setExecutable(true, false)

        return PreparedVulkanDriver(
            option = option,
            driverDir = targetDir,
            libraryName = libName
        )
    }

    private fun cleanupStaleDriverDirs(driversRoot: File) {
        if (!driversRoot.isDirectory) return
        val validIds = VulkanDriverOption.entries.mapNotNull { if (it.isCustom) it.id else null }.toSet()
        driversRoot.listFiles()?.forEach { child ->
            if (child.name !in validIds) {
                runCatching { child.deleteRecursively() }
            }
        }
    }

    private fun resolveLibraryName(driverDir: File): String? {
        val metaFile = File(driverDir, "meta.json")
        if (metaFile.isFile) {
            runCatching {
                val obj = JSONObject(metaFile.readText())
                val name = obj.optString("libraryName").trim()
                if (name.isNotEmpty() && File(driverDir, name).isFile) {
                    return name
                }
            }
        }
        return driverDir.listFiles()?.firstOrNull { it.isFile && it.name.endsWith(".so") }?.name
    }
}
