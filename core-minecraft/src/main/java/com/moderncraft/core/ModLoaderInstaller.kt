package com.moderncraft.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.jar.JarFile
import java.util.zip.ZipFile

data class FabricLoaderVersion(
    val version: String,
    val stable: Boolean
)

data class NeoForgeVersion(
    val version: String,
    val mcVersion: String,
    val installerUrl: String
)

object ModLoaderInstaller {
    private val json = Json { ignoreUnknownKeys = true }
    private const val FABRIC_META_OFFICIAL = "https://meta.fabricmc.net"
    private const val FABRIC_META_BMCL = "https://bmclapi2.bangbang93.com/fabric-meta"
    private const val FABRIC_MAVEN_OFFICIAL = "https://maven.fabricmc.net/"
    private const val BMCL_MAVEN = "https://bmclapi2.bangbang93.com/maven/"
    private const val MAVEN_CENTRAL = "https://repo1.maven.org/maven2/"
    private const val NEOFORGE_VERSIONS_OFFICIAL =
        "https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge"
    private const val NEOFORGE_MAVEN_OFFICIAL = "https://maven.neoforged.net/releases/"
    private const val USER_AGENT = "ModernCraftLauncher/1.0.0"
    private const val MAX_CONCURRENCY = 16
    private val TOKEN_REGEX = Regex("\\{([A-Za-z0-9_]+)\\}")

    // ==================== HMCL Unified Instance Installation ====================

    /**
     * Installs a new self-contained HMCL-format instance into `versions/<instanceId>/`
     * with optional Fabric or NeoForge patch (never creates a separate vanilla folder or `inheritsFrom`).
     * Automatically rolls back the new instance directory if installation fails or is cancelled.
     */
    suspend fun installInstance(
        instanceId: String,
        mcVersion: RemoteVersion,
        fabricLoader: FabricLoaderVersion? = null,
        neoForge: NeoForgeVersion? = null,
        minecraftDir: File,
        cacheDir: File,
        mirror: DownloadMirror,
        runJvm: suspend (workingDir: File, jvmArgs: List<String>, onLog: (String) -> Unit) -> Int,
        onProgress: (DownloadProgress) -> Unit
    ): String = withContext(Dispatchers.IO) {
        require(InstanceManager.isValidInstanceName(instanceId)) { "实例名称不合法：$instanceId" }
        require(fabricLoader == null || neoForge == null) { "Fabric 与 NeoForge 不能同时安装" }

        val versionDir = File(minecraftDir, "versions/$instanceId")
        val existedBefore = versionDir.exists()

        try {
            // 1. Download Minecraft client jar, libraries & assets directly into versions/<instanceId>/
            val vanillaObj = VanillaDownloader.downloadGameForInstance(
                version = mcVersion,
                instanceId = instanceId,
                minecraftDir = minecraftDir,
                mirror = mirror,
                onProgress = onProgress
            )
            val patches = mutableListOf(
                HmclVersionJson.createGamePatch(vanillaObj, mcVersion.id)
            )

            // 2. Optionally install Fabric or NeoForge patch into the same instance
            if (fabricLoader != null) {
                patches += prepareFabricPatch(
                    mcVersionId = mcVersion.id,
                    loaderVersion = fabricLoader.version,
                    minecraftDir = minecraftDir,
                    mirror = mirror,
                    onProgress = onProgress
                )
            } else if (neoForge != null) {
                patches += prepareNeoForgePatch(
                    mcVersionId = mcVersion.id,
                    nfVersion = neoForge,
                    instanceId = instanceId,
                    gamePatchObj = vanillaObj,
                    minecraftDir = minecraftDir,
                    cacheDir = cacheDir,
                    mirror = mirror,
                    runJvm = runJvm,
                    onProgress = onProgress
                )
            }

            // 3. Write unified HMCL patches + merged root version JSON
            val mergedObj = HmclVersionJson.buildHmclVersionJson(instanceId, patches)
            HmclVersionJson.writeVersionJson(File(versionDir, "$instanceId.json"), mergedObj)

            // 4. Create isolated mods/ folder when a mod loader is present
            if (fabricLoader != null || neoForge != null) {
                File(versionDir, "mods").mkdirs()
            }

            onProgress(DownloadProgress("实例安装完成: $instanceId", 1, 1, 0L))
            instanceId
        } catch (t: Throwable) {
            if (!existedBefore) {
                runCatching { versionDir.deleteRecursively() }
            }
            throw t
        }
    }

    /**
     * Installs or upgrades Fabric on an existing instance (HMCL mode), preserving saves/mods/settings
     * and upgrading legacy JSONs to HMCL `patches` format automatically.
     */
    suspend fun installFabricToInstance(
        instanceId: String,
        mcVersionId: String,
        loaderVersion: String,
        minecraftDir: File,
        mirror: DownloadMirror,
        onProgress: (DownloadProgress) -> Unit
    ) = withContext(Dispatchers.IO) {
        require(InstanceManager.isValidInstanceName(instanceId)) { "实例名称不合法: $instanceId" }
        val existingPatches = HmclVersionJson.resolveExistingToPatches(minecraftDir, instanceId)
        val retained = existingPatches.filter {
            val pid = it["id"]?.jsonPrimitive?.contentOrNull
            pid != HmclVersionJson.PATCH_ID_FABRIC && pid != HmclVersionJson.PATCH_ID_NEOFORGE
        }
        val fabricPatch = prepareFabricPatch(
            mcVersionId = mcVersionId,
            loaderVersion = loaderVersion,
            minecraftDir = minecraftDir,
            mirror = mirror,
            onProgress = onProgress
        )
        val mergedObj = HmclVersionJson.buildHmclVersionJson(instanceId, retained + fabricPatch)
        val versionDir = CoreFileUtils.resolveSafeChild(File(minecraftDir, "versions"), instanceId)
        HmclVersionJson.writeVersionJson(File(versionDir, "$instanceId.json"), mergedObj)
        File(versionDir, "mods").mkdirs()
        onProgress(DownloadProgress("Fabric $loaderVersion 安装完成", 1, 1, 0L))
    }

    /**
     * Installs or upgrades NeoForge on an existing instance (HMCL mode), running processors against
     * `versions/<instanceId>/<instanceId>.jar` and rewriting the unified HMCL JSON.
     */
    suspend fun installNeoForgeToInstance(
        instanceId: String,
        mcVersionId: String,
        nfVersion: NeoForgeVersion,
        minecraftDir: File,
        cacheDir: File,
        mirror: DownloadMirror,
        runJvm: suspend (workingDir: File, jvmArgs: List<String>, onLog: (String) -> Unit) -> Int,
        onProgress: (DownloadProgress) -> Unit
    ) = withContext(Dispatchers.IO) {
        require(InstanceManager.isValidInstanceName(instanceId)) { "实例名称不合法: $instanceId" }
        val existingPatches = HmclVersionJson.resolveExistingToPatches(minecraftDir, instanceId)
        val gamePatch = existingPatches.firstOrNull {
            it["id"]?.jsonPrimitive?.contentOrNull == HmclVersionJson.PATCH_ID_GAME
        }
        val retained = existingPatches.filter {
            val pid = it["id"]?.jsonPrimitive?.contentOrNull
            pid != HmclVersionJson.PATCH_ID_FABRIC && pid != HmclVersionJson.PATCH_ID_NEOFORGE
        }
        val neoForgePatch = prepareNeoForgePatch(
            mcVersionId = mcVersionId,
            nfVersion = nfVersion,
            instanceId = instanceId,
            gamePatchObj = gamePatch,
            minecraftDir = minecraftDir,
            cacheDir = cacheDir,
            mirror = mirror,
            runJvm = runJvm,
            onProgress = onProgress
        )
        val mergedObj = HmclVersionJson.buildHmclVersionJson(instanceId, retained + neoForgePatch)
        val versionDir = CoreFileUtils.resolveSafeChild(File(minecraftDir, "versions"), instanceId)
        HmclVersionJson.writeVersionJson(File(versionDir, "$instanceId.json"), mergedObj)
        File(versionDir, "mods").mkdirs()
        onProgress(DownloadProgress("NeoForge ${nfVersion.version} 安装完成", 1, 1, 0L))
    }

    fun removeLoaderFromInstance(
        instanceId: String,
        patchId: String,
        minecraftDir: File
    ) {
        HmclVersionJson.removeLoaderPatch(minecraftDir, instanceId, patchId)
    }

    // ==================== Fabric ====================

    suspend fun fetchFabricLoaders(mcVersion: String): List<FabricLoaderVersion> = withContext(Dispatchers.IO) {
        val path = "/v2/versions/loader/$mcVersion"
        val text = runCatchingCancellable { httpGetString(FABRIC_META_OFFICIAL + path) }
            .getOrElse { httpGetString(FABRIC_META_BMCL + path) }
        val arr = json.parseToJsonElement(text) as? JsonArray ?: return@withContext emptyList()
        arr.mapNotNull { el ->
            val loader = (el as? JsonObject)?.objOrNull("loader") ?: return@mapNotNull null
            val ver = loader.strOrNull("version") ?: return@mapNotNull null
            val stable = loader.boolOrNull("stable") ?: true
            FabricLoaderVersion(version = ver, stable = stable)
        }
    }

    private suspend fun prepareFabricPatch(
        mcVersionId: String,
        loaderVersion: String,
        minecraftDir: File,
        mirror: DownloadMirror,
        onProgress: (DownloadProgress) -> Unit
    ): JsonObject {
        onProgress(DownloadProgress("正在获取 Fabric $loaderVersion 配置...", 0, 1, 0L))
        val profilePath = "/v2/versions/loader/$mcVersionId/$loaderVersion/profile/json"
        val primaryMeta = if (mirror == DownloadMirror.BMCLAPI) FABRIC_META_BMCL else FABRIC_META_OFFICIAL
        val fallbackMeta = if (mirror == DownloadMirror.BMCLAPI) FABRIC_META_OFFICIAL else FABRIC_META_BMCL
        val profileText = runCatchingCancellable { httpGetString(primaryMeta + profilePath) }
            .getOrElse { httpGetString(fallbackMeta + profilePath) }
        val profileObj = json.parseToJsonElement(profileText) as? JsonObject
            ?: error("Fabric 配置文件格式无效")

        val libsDir = File(minecraftDir, "libraries").apply { mkdirs() }
        val libs = profileObj.arrOrNull("libraries") ?: JsonArray(emptyList())
        val tasks = mutableListOf<MavenDownloadItem>()
        val seen = HashSet<String>()

        for (libEl in libs) {
            val lib = libEl as? JsonObject ?: continue
            val name = lib.strOrNull("name") ?: continue
            val relPath = mavenCoordsToPath(name) ?: continue
            if (!seen.add(relPath)) continue
            val baseUrl = (lib.strOrNull("url") ?: FABRIC_MAVEN_OFFICIAL).let {
                if (it.endsWith("/")) it else "$it/"
            }
            val sha1 = lib["sha1"]?.jsonPrimitive?.contentOrNull
            val size = lib["size"]?.jsonPrimitive?.longOrNull
            val urls = buildList {
                if (mirror == DownloadMirror.BMCLAPI) add(BMCL_MAVEN + relPath)
                add(baseUrl + relPath)
                add(FABRIC_MAVEN_OFFICIAL + relPath)
                add(MAVEN_CENTRAL + relPath)
                if (mirror != DownloadMirror.BMCLAPI) add(BMCL_MAVEN + relPath)
            }.distinct()
            tasks += MavenDownloadItem(
                urls = urls,
                target = CoreFileUtils.resolveSafeChild(libsDir, relPath),
                sha1 = sha1,
                expectedSize = size,
                label = relPath.substringAfterLast('/')
            )
        }

        downloadMavenItems("正在下载 Fabric 依赖库...", tasks, onProgress)
        return HmclVersionJson.createLoaderPatch(
            patchId = HmclVersionJson.PATCH_ID_FABRIC,
            loaderVersion = loaderVersion,
            rawProfileJson = profileObj
        )
    }

    // ==================== NeoForge ====================

    suspend fun fetchNeoForgeVersions(mcVersion: String): List<NeoForgeVersion> = withContext(Dispatchers.IO) {
        val text = httpGetString(NEOFORGE_VERSIONS_OFFICIAL)
        val root = json.parseToJsonElement(text).jsonObject
        val arr = root["versions"]?.jsonArray ?: JsonArray(emptyList())
        val matched = mutableListOf<NeoForgeVersion>()
        for (el in arr) {
            val nfVer = el.jsonPrimitive.contentOrNull ?: continue
            val parsedMc = crackNeoForgeMcVersion(nfVer) ?: continue
            if (parsedMc == mcVersion) {
                matched += NeoForgeVersion(
                    version = nfVer,
                    mcVersion = mcVersion,
                    installerUrl = "${NEOFORGE_MAVEN_OFFICIAL}net/neoforged/neoforge/$nfVer/neoforge-$nfVer-installer.jar"
                )
            }
        }
        matched.reversed()
    }

    private fun crackNeoForgeMcVersion(version: String): String? {
        val si1 = version.indexOf('.')
        val si2 = if (si1 >= 0) version.indexOf('.', si1 + 1) else -1
        if (si1 < 0 || si2 < 0) return null
        val major = version.substring(0, si1).toIntOrNull() ?: return null
        return if (major == 0) {
            version.substring(si1 + 1, si2)
        } else if (major >= 26) {
            val si3 = version.indexOf('.', si2 + 1)
            if (si3 < 0) return null
            val patch = version.substring(si2 + 1, si3).toIntOrNull() ?: return null
            val base = if (patch == 0) version.substring(0, si2) else version.substring(0, si3)
            val plus = version.indexOf('+')
            if (plus < 0) base else "$base-${version.substring(plus + 1)}"
        } else {
            val minor = version.substring(si1 + 1, si2).toIntOrNull() ?: return null
            val base = if (minor == 0) version.substring(0, si1) else version.substring(0, si2)
            "1.$base"
        }
    }

    private suspend fun prepareNeoForgePatch(
        mcVersionId: String,
        nfVersion: NeoForgeVersion,
        instanceId: String,
        gamePatchObj: JsonObject?,
        minecraftDir: File,
        cacheDir: File,
        mirror: DownloadMirror,
        runJvm: suspend (workingDir: File, jvmArgs: List<String>, onLog: (String) -> Unit) -> Int,
        onProgress: (DownloadProgress) -> Unit
    ): JsonObject {
        require(InstanceManager.isValidInstanceName(instanceId)) { "实例名称不合法: $instanceId" }
        val versionDir = CoreFileUtils.resolveSafeChild(File(minecraftDir, "versions"), instanceId)
        val mcJar = File(versionDir, "$instanceId.jar")
        require(mcJar.isFile) { "缺少实例客户端 JAR: ${mcJar.absolutePath}" }

        val safeVer = nfVersion.version.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val uniqueSuffix = java.util.UUID.randomUUID().toString().take(8)
        val workDir = CoreFileUtils.resolveSafeChild(cacheDir, "neoforge-install-$safeVer-$uniqueSuffix").apply {
            deleteRecursively()
            mkdirs()
        }
        val installerFile = File(workDir, "neoforge-$safeVer-installer.jar")

        try {
            // 1. Download NeoForge installer JAR (with mirror fallback)
            onProgress(DownloadProgress("正在下载 NeoForge ${nfVersion.version} 安装器...", 0, 1, 0L))
            val installerRel = "net/neoforged/neoforge/${nfVersion.version}/neoforge-${nfVersion.version}-installer.jar"
            val installerUrls = buildList {
                if (mirror == DownloadMirror.BMCLAPI) add(BMCL_MAVEN + installerRel)
                add(nfVersion.installerUrl)
                if (mirror != DownloadMirror.BMCLAPI) add(BMCL_MAVEN + installerRel)
            }.distinct()
            downloadFirstAvailable(installerUrls, installerFile)

            // 2. Read install_profile.json & version.json from installer JAR and unpack bundled maven/*
            val libsDir = File(minecraftDir, "libraries").apply { mkdirs() }
            val profileText: String
            val versionText: String

            ZipFile(installerFile).use { zip ->
                val profileEntry = zip.getEntry("install_profile.json")
                    ?: error("NeoForge 安装包缺少 install_profile.json")
                profileText = zip.getInputStream(profileEntry).bufferedReader().use { it.readText() }
                val profileJsonName = json.parseToJsonElement(profileText).jsonObject["json"]
                    ?.jsonPrimitive?.contentOrNull?.removePrefix("/") ?: "version.json"
                val versionEntry = zip.getEntry(profileJsonName) ?: zip.getEntry("version.json")
                    ?: error("NeoForge 安装包缺少 $profileJsonName")
                versionText = zip.getInputStream(versionEntry).bufferedReader().use { it.readText() }

                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (!entry.isDirectory && entry.name.startsWith("maven/")) {
                        val rel = entry.name.removePrefix("maven/")
                        val out = resolveSafeChild(libsDir, rel)
                        CoreFileUtils.writeFileAtomically(out) { tmp ->
                            zip.getInputStream(entry).use { inp ->
                                FileOutputStream(tmp).use { os -> inp.copyTo(os) }
                            }
                        }
                    }
                }
            }

            val profileObj = json.parseToJsonElement(profileText).jsonObject
            val versionObj = json.parseToJsonElement(versionText).jsonObject

            // 3. Download all libraries from both install_profile.json and version.json
            val libTasks = mutableListOf<MavenDownloadItem>()
            val seenPaths = HashSet<String>()
            fun collectLibraries(arr: JsonArray?) {
                if (arr == null) return
                for (el in arr) {
                    val lib = el.jsonObject
                    val name = lib["name"]?.jsonPrimitive?.contentOrNull ?: continue
                    val artifact = lib["downloads"]?.jsonObject?.get("artifact")?.jsonObject
                    val relPath = artifact?.get("path")?.jsonPrimitive?.contentOrNull
                        ?: mavenCoordsToPath(name)
                        ?: continue
                    if (!seenPaths.add(relPath)) continue
                    val target = CoreFileUtils.resolveSafeChild(libsDir, relPath)
                    val url = artifact?.get("url")?.jsonPrimitive?.contentOrNull
                    val sha1 = artifact?.get("sha1")?.jsonPrimitive?.contentOrNull
                    val size = artifact?.get("size")?.jsonPrimitive?.longOrNull
                    val hasExplicitBlankUrl = artifact != null && url != null && url.isBlank()
                    if (hasExplicitBlankUrl) {
                        // NeoForge uses explicit empty `url: ""` for bundled maven/* jars (already unpacked)
                        // or processor-generated jars (produced in step 5). Never queue a remote download;
                        // delete any stale/corrupted existing file so processors regenerate it cleanly.
                        if (target.isFile && !isFileValid(target, sha1, size)) {
                            target.delete()
                        }
                    } else if (url.isNullOrBlank()) {
                        val urls = buildList {
                            if (mirror == DownloadMirror.BMCLAPI) add(BMCL_MAVEN + relPath)
                            add(NEOFORGE_MAVEN_OFFICIAL + relPath)
                            add(MAVEN_CENTRAL + relPath)
                            if (mirror != DownloadMirror.BMCLAPI) add(BMCL_MAVEN + relPath)
                        }.distinct()
                        libTasks += MavenDownloadItem(
                            urls = urls,
                            target = target,
                            sha1 = sha1,
                            expectedSize = size,
                            label = relPath.substringAfterLast('/')
                        )
                    } else {
                        val urls = buildList {
                            if (mirror == DownloadMirror.BMCLAPI) add(BMCL_MAVEN + relPath)
                            add(url)
                            add(NEOFORGE_MAVEN_OFFICIAL + relPath)
                            add(MAVEN_CENTRAL + relPath)
                            if (mirror != DownloadMirror.BMCLAPI) add(BMCL_MAVEN + relPath)
                        }.distinct()
                        libTasks += MavenDownloadItem(
                            urls = urls,
                            target = target,
                            sha1 = sha1,
                            expectedSize = size,
                            label = relPath.substringAfterLast('/')
                        )
                    }
                }
            }
            collectLibraries(profileObj["libraries"]?.jsonArray)
            collectLibraries(versionObj["libraries"]?.jsonArray)

            downloadMavenItems("正在下载 NeoForge 依赖库...", libTasks, onProgress)

            // 4. Prepare processor variables & extract /data/* files from installer JAR
            val vars = mutableMapOf(
                "SIDE" to "client",
                "MINECRAFT_JAR" to mcJar.absolutePath,
                "MINECRAFT_VERSION" to mcVersionId,
                "ROOT" to minecraftDir.absolutePath,
                "INSTALLER" to installerFile.absolutePath,
                "LIBRARY_DIR" to libsDir.absolutePath
            )

            val dataObj = profileObj["data"]?.jsonObject ?: JsonObject(emptyMap())
            ZipFile(installerFile).use { zip ->
                for ((key, el) in dataObj) {
                    val clientVal = el.jsonObject["client"]?.jsonPrimitive?.contentOrNull ?: continue
                    vars[key] = when {
                        clientVal.startsWith("[") && clientVal.endsWith("]") && clientVal.length >= 2 -> {
                            val coord = clientVal.substring(1, clientVal.length - 1)
                            val rel = mavenCoordsToPath(coord)
                                ?: error("无法解析 Maven 坐标: $coord")
                            CoreFileUtils.resolveSafeChild(libsDir, rel).absolutePath
                        }
                        clientVal.startsWith("'") && clientVal.endsWith("'") && clientVal.length >= 2 -> {
                            clientVal.substring(1, clientVal.length - 1)
                        }
                        clientVal.startsWith("/") -> {
                            val entryName = clientVal.removePrefix("/")
                            val entry = zip.getEntry(entryName)
                                ?: error("安装包缺少数据文件: $entryName")
                            val out = resolveSafeChild(workDir, entryName)
                            CoreFileUtils.writeFileAtomically(out) { tmp ->
                                zip.getInputStream(entry).use { inp ->
                                    FileOutputStream(tmp).use { os -> inp.copyTo(os) }
                                }
                            }
                            out.absolutePath
                        }
                        else -> clientVal
                    }
                }
            }

            // 5. Execute NeoForge client processors via isolated :installer JVM process
            val allProcessors = profileObj["processors"]?.jsonArray?.map { it.jsonObject }.orEmpty()
            val clientProcessors = allProcessors.filter { proc ->
                val sides = proc["sides"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
                sides.isEmpty() || "client" in sides
            }

            clientProcessors.forEachIndexed { idx, proc ->
                currentCoroutineContext().ensureActive()
                val step = idx + 1
                val jarCoord = proc["jar"]?.jsonPrimitive?.contentOrNull
                    ?: error("Processor 缺少 jar 字段")
                val jarRel = mavenCoordsToPath(jarCoord) ?: error("无效的 processor jar: $jarCoord")
                val jarFile = CoreFileUtils.resolveSafeChild(libsDir, jarRel)
                require(jarFile.isFile) { "缺少 processor jar: ${jarFile.absolutePath}" }

                val outputsObj = proc["outputs"]?.jsonObject ?: JsonObject(emptyMap())
                val resolvedOutputs = outputsObj.mapNotNull { (k, v) ->
                    val outPath = resolveToken(k, vars, libsDir)
                    val expectedSha1 = resolveToken(v.jsonPrimitive.contentOrNull ?: "", vars, libsDir)
                    outPath to expectedSha1
                }
                if (resolvedOutputs.isNotEmpty() && resolvedOutputs.all { (p, sha) ->
                        isFileValid(File(p), sha, null)
                    }) {
                    onProgress(
                        DownloadProgress(
                            stage = "跳过已完成处理器 ($step/${clientProcessors.size})",
                            completedFiles = step,
                            totalFiles = clientProcessors.size,
                            downloadedBytes = 0L
                        )
                    )
                    return@forEachIndexed
                }

                val procArgs = proc["args"]?.jsonArray?.mapNotNull { argEl ->
                    val raw = argEl.jsonPrimitive.contentOrNull ?: return@mapNotNull null
                    resolveToken(raw, vars, libsDir)
                }.orEmpty()

                // HMCL optimization: handle DOWNLOAD_MOJMAPS natively when client_mappings is known
                val handledMojmaps = tryDownloadMojmapsNatively(
                    procArgs = procArgs,
                    gamePatchObj = gamePatchObj,
                    mirror = mirror,
                    step = step,
                    totalSteps = clientProcessors.size,
                    onProgress = onProgress
                )

                if (!handledMojmaps) {
                    val mainClass = JarFile(jarFile).use { jf ->
                        jf.manifest?.mainAttributes?.getValue("Main-Class")
                    } ?: error("Processor ${jarFile.name} 缺少 Main-Class")

                    val cpList = mutableListOf<String>()
                    proc["classpath"]?.jsonArray?.forEach { cpEl ->
                        val c = cpEl.jsonPrimitive.contentOrNull ?: return@forEach
                        val p = mavenCoordsToPath(c) ?: return@forEach
                        cpList += File(libsDir, p).absolutePath
                    }
                    cpList += jarFile.absolutePath

                    val jvmArgs = buildList {
                        add("-Xmx1024m")
                        add("-cp")
                        add(cpList.joinToString(":"))
                        add(mainClass)
                        addAll(procArgs)
                    }

                    onProgress(
                        DownloadProgress(
                            stage = "正在执行 NeoForge 处理器 ($step/${clientProcessors.size}): ${jarFile.name}",
                            completedFiles = idx,
                            totalFiles = clientProcessors.size,
                            downloadedBytes = 0L,
                            currentItem = jarFile.name
                        )
                    )

                    val recentLogs = ArrayDeque<String>(32)
                    val exitCode = runJvm(minecraftDir, jvmArgs) { line ->
                        val trimmed = line.trim()
                        if (trimmed.isNotEmpty()) {
                            synchronized(recentLogs) {
                                if (recentLogs.size >= 30) recentLogs.removeFirst()
                                recentLogs.addLast(trimmed)
                            }
                        }
                    }
                    if (exitCode != 0) {
                        val tail = synchronized(recentLogs) { recentLogs.takeLast(8).joinToString(" | ") }
                        val detail = if (tail.isNotEmpty()) " ($tail)" else ""
                        error("NeoForge 处理器 ${jarFile.name} 退出码异常: $exitCode$detail")
                    }
                }

                for ((outPath, expectedSha1) in resolvedOutputs) {
                    val outFile = File(outPath)
                    if (!isFileValid(outFile, expectedSha1, null)) {
                        outFile.delete()
                        error("处理器输出校验失败: ${outFile.name}")
                    }
                }
            }

            return HmclVersionJson.createLoaderPatch(
                patchId = HmclVersionJson.PATCH_ID_NEOFORGE,
                loaderVersion = nfVersion.version,
                rawProfileJson = versionObj
            )
        } finally {
            workDir.deleteRecursively()
        }
    }

    private suspend fun tryDownloadMojmapsNatively(
        procArgs: List<String>,
        gamePatchObj: JsonObject?,
        mirror: DownloadMirror,
        step: Int,
        totalSteps: Int,
        onProgress: (DownloadProgress) -> Unit
    ): Boolean {
        if (gamePatchObj == null) return false
        val options = parseCliOptions(procArgs)
        if (options["task"] != "DOWNLOAD_MOJMAPS" || options["side"] != "client") return false
        val outputPath = options["output"] ?: return false
        val mappingsObj = gamePatchObj.objOrNull("downloads")?.objOrNull("client_mappings")
            ?: return false
        val url = mappingsObj.strOrNull("url") ?: return false
        val sha1 = mappingsObj.strOrNull("sha1")
        val size = mappingsObj.longOrNull("size")

        val outFile = File(outputPath)
        if (isFileValid(outFile, sha1, size)) return true

        onProgress(
            DownloadProgress(
                stage = "正在下载客户端映射表 ($step/$totalSteps)...",
                completedFiles = step - 1,
                totalFiles = totalSteps,
                downloadedBytes = 0L,
                currentItem = outFile.name
            )
        )

        val bmclUrl = url
            .replace("https://piston-data.mojang.com/", "https://bmclapi2.bangbang93.com/")
            .replace("https://launcher.mojang.com/", "https://bmclapi2.bangbang93.com/")
        val candidates = if (mirror == DownloadMirror.BMCLAPI) {
            listOf(bmclUrl, url).distinct()
        } else {
            listOf(url, bmclUrl).distinct()
        }

        val counter = AtomicLong(0L)
        for (u in candidates) {
            try {
                downloadSingleFile(u, outFile, sha1, size, counter)
                return true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }
        return false
    }

    private fun parseCliOptions(args: List<String>): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        var key: String? = null
        for (arg in args) {
            if (arg.startsWith("--")) {
                if (key != null) result[key] = ""
                key = arg.removePrefix("--")
            } else if (key != null) {
                result[key] = arg
                key = null
            }
        }
        if (key != null) result[key] = ""
        return result
    }

    // ==================== Shared Helpers ====================

    private data class MavenDownloadItem(
        val urls: List<String>,
        val target: File,
        val sha1: String?,
        val expectedSize: Long?,
        val label: String
    )

    private suspend fun downloadFirstAvailable(urls: List<String>, target: File) {
        var lastErr: Throwable? = null
        val counter = AtomicLong(0L)
        for (u in urls) {
            currentCoroutineContext().ensureActive()
            try {
                downloadSingleFile(u, target, null, null, counter)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                lastErr = t
            }
        }
        throw IllegalStateException("下载失败 ${target.name}: ${lastErr?.message}", lastErr)
    }

    private suspend fun downloadMavenItems(
        stage: String,
        items: List<MavenDownloadItem>,
        onProgress: (DownloadProgress) -> Unit
    ) {
        if (items.isEmpty()) return
        val total = items.size
        val completed = AtomicInteger(0)
        val totalBytes = AtomicLong(0L)
        val semaphore = Semaphore(MAX_CONCURRENCY)
        onProgress(DownloadProgress(stage, 0, total, 0L))

        coroutineScope {
            items.map { item ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        ensureActive()
                        if (!isFileValid(item.target, item.sha1, item.expectedSize)) {
                            var lastErr: Throwable? = null
                            var ok = false
                            for (u in item.urls) {
                                try {
                                    downloadSingleFile(u, item.target, item.sha1, item.expectedSize, totalBytes)
                                    ok = true
                                    break
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (t: Throwable) {
                                    lastErr = t
                                }
                            }
                            if (!ok) {
                                throw IllegalStateException("下载依赖失败 ${item.label}: ${lastErr?.message}", lastErr)
                            }
                        }
                        val done = completed.incrementAndGet()
                        onProgress(DownloadProgress(stage, done, total, totalBytes.get(), item.label))
                    }
                }
            }.awaitAll()
        }
    }

    private fun resolveToken(raw: String, vars: Map<String, String>, libsDir: File): String {
        val expanded = TOKEN_REGEX.replace(raw) { m ->
            vars[m.groupValues[1]] ?: m.value
        }
        if (expanded.startsWith("[") && expanded.endsWith("]") && expanded.length >= 2) {
            val coord = expanded.substring(1, expanded.length - 1)
            val rel = mavenCoordsToPath(coord) ?: return expanded
            return CoreFileUtils.resolveSafeChild(libsDir, rel).absolutePath
        }
        if (expanded.startsWith("'") && expanded.endsWith("'") && expanded.length >= 2) {
            return expanded.substring(1, expanded.length - 1)
        }
        return expanded
    }

    private fun resolveSafeChild(baseDir: File, relativePath: String): File =
        CoreFileUtils.resolveSafeChild(baseDir, relativePath)

    private fun mavenCoordsToPath(coords: String): String? {
        val extSplit = coords.split("@", limit = 2)
        val ext = extSplit.getOrNull(1)?.ifBlank { "jar" } ?: "jar"
        val parts = extSplit[0].split(":")
        if (parts.size < 3) return null
        val groupPath = parts[0].replace('.', '/')
        val artifact = parts[1]
        val version = parts[2]
        val classifier = parts.getOrNull(3)?.takeIf { it.isNotBlank() }
        val fileName = if (classifier != null) "$artifact-$version-$classifier.$ext" else "$artifact-$version.$ext"
        return "$groupPath/$artifact/$version/$fileName"
    }

    private fun isFileValid(file: File, expectedSha1: String?, expectedSize: Long?): Boolean {
        if (!file.isFile) return false
        if (expectedSize != null && file.length() != expectedSize) return false
        if (expectedSha1.isNullOrBlank()) return file.length() > 0
        return sha1Hex(file).equals(expectedSha1, ignoreCase = true)
    }

    private fun sha1Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-1")
        val buf = ByteArray(16 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun httpGetString(urlStr: String): String {
        val conn = openConnection(urlStr)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code for $urlStr")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun downloadSingleFile(
        urlStr: String,
        target: File,
        expectedSha1: String?,
        expectedSize: Long?,
        bytesCounter: AtomicLong
    ) {
        val conn = openConnection(urlStr)
        try {
            currentCoroutineContext().ensureActive()
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val contentLength = conn.contentLengthLong
            CoreFileUtils.writeFileAtomically(target) { tmpFile ->
                val md = if (!expectedSha1.isNullOrBlank()) MessageDigest.getInstance("SHA-1") else null
                val buf = ByteArray(32 * 1024)
                var written = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(tmpFile).use { out ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            if (n == 0) continue
                            out.write(buf, 0, n)
                            md?.update(buf, 0, n)
                            written += n
                            bytesCounter.addAndGet(n.toLong())
                        }
                    }
                }
                if (expectedSize != null && written != expectedSize) {
                    throw IllegalStateException("大小不匹配 ($written != $expectedSize)")
                }
                if (expectedSize == null && contentLength > 0L && written != contentLength) {
                    throw IllegalStateException("下载不完整 ($written != $contentLength)")
                }
                if (written == 0L && (expectedSize == null || expectedSize > 0L)) {
                    throw IllegalStateException("下载内容为空")
                }
                if (md != null) {
                    val actual = md.digest().joinToString("") { "%02x".format(it) }
                    if (!actual.equals(expectedSha1, ignoreCase = true)) {
                        throw IllegalStateException("SHA-1 校验失败")
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnection(urlStr: String): HttpURLConnection {
        var current = urlStr
        repeat(5) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", USER_AGENT)
            }
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("Empty redirect for $current")
                current = URL(URL(current), loc).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects for $urlStr")
    }
}
