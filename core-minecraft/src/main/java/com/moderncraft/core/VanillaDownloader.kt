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

enum class DownloadMirror(val label: String) {
    BMCLAPI("BMCLAPI 镜像"),
    OFFICIAL("Mojang 官方")
}

data class RemoteVersion(
    val id: String,
    val type: String, // "release", "snapshot", "old_beta", "old_alpha"
    val url: String,
    val releaseTime: String
)

data class DownloadProgress(
    val stage: String,
    val completedFiles: Int,
    val totalFiles: Int,
    val downloadedBytes: Long,
    val currentItem: String = ""
) {
    val fraction: Float
        get() = if (totalFiles > 0) (completedFiles.toFloat() / totalFiles).coerceIn(0f, 1f) else 0f
}

private data class DownloadTask(
    val url: String,
    val fallbackUrl: String?,
    val targetFile: File,
    val sha1: String?,
    val expectedSize: Long?,
    val label: String
)

object VanillaDownloader {
    private val json = Json { ignoreUnknownKeys = true }
    private const val OFFICIAL_MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
    private const val BMCLAPI_MANIFEST = "https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json"
    private const val USER_AGENT = "ModernCraftLauncher/1.0.0"
    private const val MAX_CONCURRENCY = 16

    suspend fun fetchVersionManifest(mirror: DownloadMirror): List<RemoteVersion> = withContext(Dispatchers.IO) {
        val primaryUrl = if (mirror == DownloadMirror.BMCLAPI) BMCLAPI_MANIFEST else OFFICIAL_MANIFEST
        val text = runCatchingCancellable { httpGetString(primaryUrl) }.getOrElse { err ->
            if (mirror == DownloadMirror.BMCLAPI) httpGetString(OFFICIAL_MANIFEST) else throw err
        }
        val root = json.parseToJsonElement(text) as? JsonObject ?: error("版本清单格式无效")
        val arr = root.arrOrNull("versions") ?: JsonArray(emptyList())
        arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.strOrNull("id") ?: return@mapNotNull null
            val type = obj.strOrNull("type") ?: "release"
            val url = obj.strOrNull("url") ?: return@mapNotNull null
            val time = obj.strOrNull("releaseTime") ?: ""
            RemoteVersion(id = id, type = type, url = url, releaseTime = time)
        }
    }

    suspend fun downloadVersion(
        version: RemoteVersion,
        minecraftDir: File,
        mirror: DownloadMirror,
        onProgress: (DownloadProgress) -> Unit
    ) {
        downloadGameForInstance(
            version = version,
            instanceId = version.id,
            minecraftDir = minecraftDir,
            mirror = mirror,
            onProgress = onProgress
        )
    }

    /**
     * Downloads Minecraft game files directly into `versions/<instanceId>/` in HMCL patches mode
     * (single independent directory, no separate vanilla dependency folder).
     *
     * Returns the raw Mojang vanilla version JSON object so callers can compose loader patches.
     */
    suspend fun downloadGameForInstance(
        version: RemoteVersion,
        instanceId: String,
        minecraftDir: File,
        mirror: DownloadMirror,
        onProgress: (DownloadProgress) -> Unit
    ): JsonObject = withContext(Dispatchers.IO) {
        require(InstanceManager.isValidInstanceName(instanceId)) { "实例名称不合法: $instanceId" }
        val versionDir = CoreFileUtils.resolveSafeChild(File(minecraftDir, "versions"), instanceId).apply { mkdirs() }
        val versionJsonFile = File(versionDir, "$instanceId.json")
        val versionJarFile = File(versionDir, "$instanceId.jar")
        val librariesDir = File(minecraftDir, "libraries").apply { mkdirs() }
        val assetsDir = File(minecraftDir, "assets").apply { mkdirs() }
        val indexesDir = File(assetsDir, "indexes").apply { mkdirs() }
        val objectsDir = File(assetsDir, "objects").apply { mkdirs() }

        // 1. Download version JSON & prepare HMCL game-patch JSON (written only after all downloads succeed)
        onProgress(DownloadProgress("正在获取版本描述 ${version.id}.json...", 0, 1, 0L, "${version.id}.json"))
        val versionJsonText = httpGetWithFallback(
            primary = rewriteUrl(version.url, mirror),
            fallback = if (mirror == DownloadMirror.BMCLAPI) version.url else null
        )
        val versionObj = json.parseToJsonElement(versionJsonText) as? JsonObject
            ?: error("版本 ${version.id} 描述文件格式无效")
        val gamePatch = HmclVersionJson.createGamePatch(versionObj, version.id)

        // 2. Download asset index JSON
        val assetIndexObj = versionObj.objOrNull("assetIndex")
            ?: error("版本 ${version.id} 缺少 assetIndex 字段")
        val assetIndexId = assetIndexObj.strOrNull("id")
            ?: error("版本 ${version.id} 缺少 assetIndex.id")
        val assetIndexUrl = assetIndexObj.strOrNull("url")
            ?: error("版本 ${version.id} 缺少 assetIndex.url")

        onProgress(DownloadProgress("正在获取资源索引 $assetIndexId.json...", 0, 1, 0L, "$assetIndexId.json"))
        val assetIndexFile = CoreFileUtils.resolveSafeChild(indexesDir, "$assetIndexId.json")
        val assetIndexText = httpGetWithFallback(
            primary = rewriteUrl(assetIndexUrl, mirror),
            fallback = if (mirror == DownloadMirror.BMCLAPI) assetIndexUrl else null
        )
        CoreFileUtils.writeFileAtomically(assetIndexFile) { tmp -> tmp.writeText(assetIndexText) }

        // 3. Collect all download tasks (client jar + libraries + asset objects)
        val tasks = mutableListOf<DownloadTask>()

        // 3a. Client JAR (reuse an existing identical local jar if SHA-1 matches to avoid redownload)
        val clientObj = versionObj.objOrNull("downloads")?.objOrNull("client")
            ?: error("版本 ${version.id} 缺少 downloads.client")
        val clientUrl = clientObj.strOrNull("url")
            ?: error("版本 ${version.id} 缺少 client.url")
        val clientSha1 = clientObj.strOrNull("sha1")
        val clientSize = clientObj.longOrNull("size")
        if (!isFileValid(versionJarFile, clientSha1, clientSize)) {
            val reusableJar = findReusableClientJar(minecraftDir, versionJarFile, clientSha1, clientSize)
            if (reusableJar != null) {
                CoreFileUtils.copyFileAtomically(reusableJar, versionJarFile)
            } else {
                tasks += DownloadTask(
                    url = rewriteUrl(clientUrl, mirror),
                    fallbackUrl = if (mirror == DownloadMirror.BMCLAPI) clientUrl else null,
                    targetFile = versionJarFile,
                    sha1 = clientSha1,
                    expectedSize = clientSize,
                    label = "$instanceId.jar"
                )
            }
        }

        // 3b. Libraries (filter by Linux OS rules; skip LWJGL desktop natives)
        val libs = versionObj["libraries"]?.jsonArray ?: JsonArray(emptyList())
        val seenPaths = HashSet<String>()
        for (libEl in libs) {
            val lib = libEl.jsonObject
            if (!isLibraryAllowed(lib["rules"]?.jsonArray)) continue
            val name = lib["name"]?.jsonPrimitive?.contentOrNull ?: ""
            // Skip platform-specific LWJGL natives (we supply self-built Android arm64 LWJGL 3.4.1)
            if (name.startsWith("org.lwjgl:") && name.contains(":natives-")) continue

            val artifact = lib["downloads"]?.jsonObject?.get("artifact")?.jsonObject ?: continue
            val path = artifact["path"]?.jsonPrimitive?.contentOrNull ?: continue
            val url = artifact["url"]?.jsonPrimitive?.contentOrNull ?: continue
            if (path.isBlank() || url.isBlank() || !seenPaths.add(path)) continue

            tasks += DownloadTask(
                url = rewriteUrl(url, mirror),
                fallbackUrl = if (mirror == DownloadMirror.BMCLAPI) url else null,
                targetFile = CoreFileUtils.resolveSafeChild(librariesDir, path),
                sha1 = artifact["sha1"]?.jsonPrimitive?.contentOrNull,
                expectedSize = artifact["size"]?.jsonPrimitive?.longOrNull,
                label = path.substringAfterLast('/')
            )
        }

        // 3c. Asset objects (deduplicated by hash)
        val assetRoot = json.parseToJsonElement(assetIndexText).jsonObject
        val objects = assetRoot["objects"]?.jsonObject ?: JsonObject(emptyMap())
        val seenHashes = HashSet<String>()
        for ((assetName, assetEl) in objects) {
            val obj = assetEl.jsonObject
            val hash = obj["hash"]?.jsonPrimitive?.contentOrNull ?: continue
            if (hash.length < 2 || !seenHashes.add(hash)) continue
            val prefix = hash.substring(0, 2)
            val officialAssetUrl = "https://resources.download.minecraft.net/$prefix/$hash"
            val primaryAssetUrl = if (mirror == DownloadMirror.BMCLAPI) {
                "https://bmclapi2.bangbang93.com/assets/$prefix/$hash"
            } else {
                officialAssetUrl
            }
            tasks += DownloadTask(
                url = primaryAssetUrl,
                fallbackUrl = if (mirror == DownloadMirror.BMCLAPI) officialAssetUrl else null,
                targetFile = CoreFileUtils.resolveSafeChild(objectsDir, "$prefix/$hash"),
                sha1 = hash,
                expectedSize = obj["size"]?.jsonPrimitive?.longOrNull,
                label = assetName.substringAfterLast('/')
            )
        }

        // 4. Execute downloads in parallel with retry & SHA-1 verification
        val total = tasks.size
        val completed = AtomicInteger(0)
        val totalBytes = AtomicLong(0L)
        val semaphore = Semaphore(MAX_CONCURRENCY)

        onProgress(DownloadProgress("正在下载客户端、依赖库与资源...", 0, total, 0L))

        coroutineScope {
            tasks.map { task ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        ensureActive()
                        if (!isFileValid(task.targetFile, task.sha1, task.expectedSize)) {
                            downloadFileWithRetry(task, totalBytes)
                        }
                        val done = completed.incrementAndGet()
                        if (done == total || done % 4 == 0 || done <= 5) {
                            onProgress(
                                DownloadProgress(
                                    stage = "正在下载客户端、依赖库与资源...",
                                    completedFiles = done,
                                    totalFiles = total,
                                    downloadedBytes = totalBytes.get(),
                                    currentItem = task.label
                                )
                            )
                        }
                    }
                }
            }.awaitAll()
        }

        // Persist version JSON only after all downloads succeed so failed installs never leave broken entries
        HmclVersionJson.writeVersionJson(
            versionJsonFile,
            HmclVersionJson.buildHmclVersionJson(instanceId, listOf(gamePatch))
        )
        onProgress(DownloadProgress("下载完成: $instanceId", total, total, totalBytes.get()))
        versionObj
    }

    private fun findReusableClientJar(
        minecraftDir: File,
        targetJar: File,
        expectedSha1: String?,
        expectedSize: Long?
    ): File? {
        if (expectedSha1.isNullOrBlank()) return null
        val versionsDir = File(minecraftDir, "versions")
        if (!versionsDir.isDirectory) return null
        val targetPath = targetJar.absolutePath
        versionsDir.listFiles()?.forEach { dir ->
            if (!dir.isDirectory) return@forEach
            val candidate = File(dir, "${dir.name}.jar")
            if (candidate.absolutePath == targetPath || !candidate.isFile) return@forEach
            if (expectedSize != null && candidate.length() != expectedSize) return@forEach
            if (sha1Hex(candidate).equals(expectedSha1, ignoreCase = true)) {
                return candidate
            }
        }
        return null
    }

    private fun rewriteUrl(url: String, mirror: DownloadMirror): String {
        if (mirror != DownloadMirror.BMCLAPI) return url
        return url
            .replace("https://piston-meta.mojang.com/", "https://bmclapi2.bangbang93.com/")
            .replace("https://piston-data.mojang.com/", "https://bmclapi2.bangbang93.com/")
            .replace("https://launchermeta.mojang.com/", "https://bmclapi2.bangbang93.com/")
            .replace("https://launcher.mojang.com/", "https://bmclapi2.bangbang93.com/")
            .replace("https://libraries.minecraft.net/", "https://bmclapi2.bangbang93.com/maven/")
            .replace("https://resources.download.minecraft.net/", "https://bmclapi2.bangbang93.com/assets/")
    }

    private fun isLibraryAllowed(rules: JsonArray?): Boolean {
        if (rules == null || rules.isEmpty()) return true
        var allowed = false
        for (ruleEl in rules) {
            val rule = ruleEl.jsonObject
            val action = rule["action"]?.jsonPrimitive?.contentOrNull ?: continue
            val osObj = rule["os"]?.jsonObject
            val osName = osObj?.get("name")?.jsonPrimitive?.contentOrNull
            val osArch = osObj?.get("arch")?.jsonPrimitive?.contentOrNull
            val matches = (osName == null || osName == "linux") &&
                (osArch == null || osArch == "arm64" || osArch == "aarch64")
            if (matches) {
                allowed = (action == "allow")
            }
        }
        return allowed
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

    private fun httpGetWithFallback(primary: String, fallback: String?): String {
        return runCatching { httpGetString(primary) }.getOrElse { err ->
            if (err is CancellationException) throw err
            if (fallback != null && fallback != primary) {
                httpGetString(fallback)
            } else {
                throw err
            }
        }
    }

    private fun httpGetString(urlStr: String): String {
        val conn = openConnection(urlStr)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code for $urlStr")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun downloadFileWithRetry(task: DownloadTask, bytesCounter: AtomicLong) {
        val urls = buildList {
            add(task.url)
            add(task.url)
            if (task.fallbackUrl != null && task.fallbackUrl != task.url) {
                add(task.fallbackUrl)
            } else {
                add(task.url)
            }
        }
        var lastError: Throwable? = null
        for (attemptUrl in urls) {
            currentCoroutineContext().ensureActive()
            try {
                downloadSingleFile(attemptUrl, task.targetFile, task.sha1, task.expectedSize, bytesCounter)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                lastError = t
            }
        }
        throw IllegalStateException("下载失败 ${task.label}: ${lastError?.message}", lastError)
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
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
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
