package com.moderncraft.launcher

import android.content.Context
import android.content.res.AssetManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream

data class RuntimePaths(
    val javaHome: File,
    val lwjglDir: File,
    val lwjglNativesDir: File,
    val jnaNativesDir: File
)

object RuntimeInstaller {
    private val installMutex = Mutex()

    private fun currentAbi(context: Context): String {
        val libDirName = File(context.applicationInfo.nativeLibraryDir).name
        when (libDirName) {
            "x86_64" -> return "x86_64"
            "arm64" -> return "arm64-v8a"
        }
        val jreAssets = runCatching { context.assets.list("runtime/java/jre25").orEmpty() }.getOrDefault(emptyArray())
        if ("bin-arm64.tar.xz" in jreAssets && "bin-x86_64.tar.xz" !in jreAssets) return "arm64-v8a"
        if ("bin-x86_64.tar.xz" in jreAssets && "bin-arm64.tar.xz" !in jreAssets) return "x86_64"
        val supported = Build.SUPPORTED_ABIS.orEmpty()
        return supported.firstOrNull { it == "arm64-v8a" || it == "x86_64" } ?: "arm64-v8a"
    }

    private fun jreBinArch(abi: String): String = when (abi) {
        "x86_64" -> "x86_64"
        else -> "arm64"
    }

    fun getPaths(context: Context): RuntimePaths {
        val abi = currentAbi(context)
        val root = context.getDir("runtime", Context.MODE_PRIVATE)
        return RuntimePaths(
            javaHome = File(root, "java/jre25"),
            lwjglDir = File(root, "lwjgl/3.4.3"),
            lwjglNativesDir = File(context.applicationInfo.nativeLibraryDir),
            jnaNativesDir = File(root, "jna/5.19.1/natives/$abi")
        )
    }

    suspend fun ensureInstalled(
        context: Context,
        onStatus: (String) -> Unit
    ): RuntimePaths = installMutex.withLock {
        withContext(Dispatchers.IO) {
        val abi = currentAbi(context)
        val binArch = jreBinArch(abi)
        val paths = getPaths(context)
        val assets = context.assets

        // 1. JRE 25 (universal + bin-<arch>)
        val expectedJreVer = readAssetText(assets, "runtime/java/jre25/version")
        val installedJreVer = File(paths.javaHome, "version").takeIf { it.isFile }?.readText()?.trim()
        if (expectedJreVer != null && expectedJreVer != installedJreVer) {
            onStatus("正在解压 JRE 25 (universal)...")
            paths.javaHome.deleteRecursively()
            paths.javaHome.mkdirs()
            extractTarXzAsset(assets, "runtime/java/jre25/universal.tar.xz", paths.javaHome)
            onStatus("正在解压 JRE 25 ($binArch)...")
            extractTarXzAsset(assets, "runtime/java/jre25/bin-$binArch.tar.xz", paths.javaHome)
            File(paths.javaHome, "version").writeText(expectedJreVer)
        }

        // 2. LWJGL 3.4.3 jars (clean official Maven Central build)
        val expectedLwjglVer = readAssetText(assets, "runtime/lwjgl/3.4.3/version")
        val installedLwjglVer = File(paths.lwjglDir, "version").takeIf { it.isFile }?.readText()?.trim()
        if (expectedLwjglVer != null && expectedLwjglVer != installedLwjglVer) {
            onStatus("正在解压 LWJGL 3.4.3 (官方纯净版)...")
            paths.lwjglDir.deleteRecursively()
            paths.lwjglDir.mkdirs()
            extractTarXzAsset(assets, "runtime/lwjgl/3.4.3/lwjgl.tar.xz", paths.lwjglDir)
            File(paths.lwjglDir, "version").writeText(expectedLwjglVer)
        }

        // 3. JNA 5.19.1 native
        if (!File(paths.jnaNativesDir, "libjnidispatch.so").isFile) {
            onStatus("正在释放 JNA 5.19.1 ($abi)...")
            paths.jnaNativesDir.mkdirs()
            copyAssetDir(assets, "runtime/jna/5.19.1/natives/$abi", paths.jnaNativesDir)
        }

        onStatus("运行时就绪 (JRE 25 + LWJGL 3.4.3 + SDL3)")
        paths
        }
    }

    private fun readAssetText(assets: AssetManager, path: String): String? =
        runCatching { assets.open(path).bufferedReader().use { it.readText().trim() } }.getOrNull()

    private fun extractTarXzAsset(assets: AssetManager, assetPath: String, destDir: File) {
        val baseCanonical = destDir.canonicalFile
        val basePrefix = baseCanonical.path.let {
            if (it.endsWith(File.separator)) it else it + File.separator
        }
        assets.open(assetPath).use { raw ->
            XZInputStream(BufferedInputStream(raw)).use { xz ->
                TarArchiveInputStream(xz).use { tar ->
                    var entry = tar.nextEntry
                    while (entry != null) {
                        val outFile = File(baseCanonical, entry.name).canonicalFile
                        require(outFile.path == baseCanonical.path || outFile.path.startsWith(basePrefix)) {
                            "检测到非法压缩包路径: ${entry.name}"
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else if (entry.isSymbolicLink) {
                            val linkTarget = entry.linkName
                            require(!linkTarget.isNullOrBlank() && !File(linkTarget).isAbsolute) {
                                "检测到非法符号链接目标: ${entry.name} -> $linkTarget"
                            }
                            val resolvedTarget = File(outFile.parentFile ?: baseCanonical, linkTarget).canonicalFile
                            require(resolvedTarget.path == baseCanonical.path || resolvedTarget.path.startsWith(basePrefix)) {
                                "检测到越界符号链接目标: ${entry.name} -> $linkTarget"
                            }
                            outFile.parentFile?.mkdirs()
                            if (outFile.exists() || runCatching { android.system.Os.lstat(outFile.absolutePath) }.isSuccess) {
                                outFile.delete()
                            }
                            android.system.Os.symlink(linkTarget, outFile.absolutePath)
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { out ->
                                tar.copyTo(out)
                            }
                            if ((entry.mode and 0b001001001) != 0 || outFile.name.endsWith(".so")) {
                                outFile.setExecutable(true, false)
                            }
                        }
                        entry = tar.nextEntry
                    }
                }
            }
        }
    }

    private fun copyAssetDir(assets: AssetManager, assetDir: String, destDir: File) {
        val entries = assets.list(assetDir) ?: return
        destDir.mkdirs()
        for (name in entries) {
            val childAsset = "$assetDir/$name"
            val subEntries = assets.list(childAsset)
            val target = File(destDir, name)
            if (!subEntries.isNullOrEmpty()) {
                copyAssetDir(assets, childAsset, target)
            } else {
                val tmp = File.createTempFile(".${name}.", ".tmp", destDir)
                try {
                    assets.open(childAsset).use { input ->
                        FileOutputStream(tmp).use { output ->
                            input.copyTo(output)
                        }
                    }
                    if (name.endsWith(".so")) {
                        tmp.setExecutable(true, false)
                    }
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                } catch (t: Throwable) {
                    tmp.delete()
                    throw t
                }
            }
        }
    }
}
