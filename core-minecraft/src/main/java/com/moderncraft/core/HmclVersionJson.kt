package com.moderncraft.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.math.BigInteger
import java.util.zip.ZipFile

/**
 * HMCL-compatible `patches` version JSON engine and instance lifecycle manager.
 *
 * Every instance installed in HMCL mode lives inside a single independent directory:
 * `versions/<instanceId>/<instanceId>.jar` + `versions/<instanceId>/<instanceId>.json`.
 * The JSON preserves structured `patches` (`game` priority 0, `fabric`/`neoforge` priority 30000)
 * AND pre-merged top-level fields (`root: true`) for full compatibility with HMCL, FCL, PCL2,
 * and standard Minecraft launchers.
 */
object HmclVersionJson {
    const val PATCH_ID_GAME = "game"
    const val PATCH_ID_FABRIC = "fabric"
    const val PATCH_ID_NEOFORGE = "neoforge"

    const val PRIORITY_GAME = 0
    const val PRIORITY_LOADER = 30000

    private const val BOOTSTRAP_LAUNCHER_MAIN = "cpw.mods.bootstraplauncher.BootstrapLauncher"

    private val prettyJson = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    private val compactJson = Json {
        ignoreUnknownKeys = true
    }

    private val gameStripKeys = setOf(
        "id", "jar", "inheritsFrom", "patches", "root", "hidden", "priority", "version"
    )

    private val loaderStripKeys = setOf(
        "id", "jar", "inheritsFrom", "patches", "root", "hidden", "priority", "version",
        "type", "time", "releaseTime"
    )

    fun createGamePatch(vanillaJson: JsonObject, mcVersion: String): JsonObject = buildJsonObject {
        put("id", PATCH_ID_GAME)
        put("version", mcVersion)
        put("priority", PRIORITY_GAME)
        for ((k, v) in vanillaJson) {
            if (k !in gameStripKeys) put(k, v)
        }
    }

    fun createLoaderPatch(
        patchId: String,
        loaderVersion: String,
        rawProfileJson: JsonObject,
        priority: Int = PRIORITY_LOADER
    ): JsonObject = buildJsonObject {
        put("id", patchId)
        put("version", loaderVersion)
        put("priority", priority)
        for ((k, v) in rawProfileJson) {
            if (k !in loaderStripKeys) put(k, v)
        }
    }

    /**
     * Merges sorted patches into a single HMCL-compatible root version JSON object
     * preserving `patches` and writing maintained top-level fields (no `inheritsFrom`).
     */
    fun buildHmclVersionJson(instanceId: String, patches: List<JsonObject>): JsonObject {
        val sortedPatches = patches.sortedBy {
            it["priority"]?.jsonPrimitive?.intOrNull ?: Int.MIN_VALUE
        }

        var mainClass: JsonElement? = null
        var type: JsonElement? = null
        var time: JsonElement? = null
        var releaseTime: JsonElement? = null
        var assets: JsonElement? = null
        var assetIndex: JsonElement? = null
        var downloads: JsonElement? = null
        var javaVersion: JsonElement? = null
        var logging: JsonElement? = null
        var complianceLevel: JsonElement? = null
        var minimumLauncherVersion: JsonElement? = null
        var minecraftArguments: JsonElement? = null

        val mergedJvmArgs = mutableListOf<JsonElement>()
        val mergedGameArgs = mutableListOf<JsonElement>()

        for (patch in sortedPatches) {
            patch["mainClass"]?.takeIf { it.jsonPrimitive.contentOrNull?.isNotBlank() == true }?.let { mainClass = it }
            patch["type"]?.let { type = it }
            patch["time"]?.let { time = it }
            patch["releaseTime"]?.let { releaseTime = it }
            patch["assets"]?.let { assets = it }
            patch["assetIndex"]?.let { assetIndex = it }
            patch["downloads"]?.let { downloads = it }
            patch["javaVersion"]?.let { javaVersion = it }
            patch["logging"]?.let { logging = it }
            patch["complianceLevel"]?.let { complianceLevel = it }
            patch["minimumLauncherVersion"]?.let { minimumLauncherVersion = it }
            patch["minecraftArguments"]?.let { minecraftArguments = it }

            val argsObj = patch["arguments"]?.jsonObject
            argsObj?.get("jvm")?.jsonArray?.let { mergedJvmArgs.addAll(it) }
            argsObj?.get("game")?.jsonArray?.let { mergedGameArgs.addAll(it) }
        }

        // Higher-priority patch libraries come first (HMCL Version.merge order), then deduplicate.
        val rawLibs = mutableListOf<JsonObject>()
        for (patch in sortedPatches.asReversed()) {
            patch["libraries"]?.jsonArray?.forEach { el ->
                if (el is JsonObject) rawLibs += el
            }
        }
        val uniqueLibs = deduplicateLibraries(rawLibs)

        // HMCL MaintainTask: ensure BootstrapLauncher ignores the custom instance jar name
        val mainClassStr = mainClass?.jsonPrimitive?.contentOrNull
        val maintainedJvmArgs = if (mainClassStr == BOOTSTRAP_LAUNCHER_MAIN) {
            mergedJvmArgs.map { argEl ->
                if (argEl is JsonPrimitive && argEl.isString) {
                    val s = argEl.content
                    if (s.startsWith("-DignoreList=") &&
                        !s.contains("\${primary_jar_name}") &&
                        !s.contains("\${primary_jar}") &&
                        !s.contains("\${version_name}.jar")
                    ) {
                        JsonPrimitive("$s,\${primary_jar_name}")
                    } else {
                        argEl
                    }
                } else {
                    argEl
                }
            }
        } else {
            mergedJvmArgs
        }

        return buildJsonObject {
            put("id", instanceId)
            put("root", true)
            type?.let { put("type", it) }
            time?.let { put("time", it) }
            releaseTime?.let { put("releaseTime", it) }
            mainClass?.let { put("mainClass", it) }
            assets?.let { put("assets", it) }
            assetIndex?.let { put("assetIndex", it) }
            downloads?.let { put("downloads", it) }
            javaVersion?.let { put("javaVersion", it) }
            logging?.let { put("logging", it) }
            complianceLevel?.let { put("complianceLevel", it) }
            minimumLauncherVersion?.let { put("minimumLauncherVersion", it) }
            minecraftArguments?.let { put("minecraftArguments", it) }

            if (maintainedJvmArgs.isNotEmpty() || mergedGameArgs.isNotEmpty()) {
                put("arguments", buildJsonObject {
                    put("game", JsonArray(mergedGameArgs))
                    put("jvm", JsonArray(maintainedJvmArgs))
                })
            }

            put("libraries", JsonArray(uniqueLibs))
            put("patches", JsonArray(sortedPatches))
        }
    }

    fun writeVersionJson(file: File, versionObj: JsonObject) {
        val encoded = prettyJson.encodeToString(JsonObject.serializer(), versionObj)
        CoreFileUtils.writeFileAtomically(file) { tmp ->
            tmp.writeText(encoded)
        }
    }

    /**
     * Resolves an existing instance JSON into a clean mutable list of HMCL patches.
     * - Already HMCL (`patches` present): returns existing patches.
     * - Standalone vanilla JSON: wraps as a single `game` patch.
     * - Legacy `inheritsFrom` JSON: resolves parent into `game` patch (and ensures `<id>.jar` exists).
     */
    fun resolveExistingToPatches(mcDir: File, versionId: String, depth: Int = 0): List<JsonObject> {
        require(depth < 8) { "检测到循环 inheritsFrom 继承链: $versionId" }
        val versionsDir = File(mcDir, "versions")
        val versionDir = CoreFileUtils.resolveSafeChild(versionsDir, versionId)
        val jsonFile = File(versionDir, "$versionId.json")
        require(jsonFile.isFile) { "未找到版本配置文件: ${jsonFile.absolutePath}" }
        val obj = compactJson.parseToJsonElement(jsonFile.readText()).jsonObject

        val existingPatches = obj.arrOrNull("patches")?.mapNotNull { it as? JsonObject }.orEmpty()
        if (existingPatches.isNotEmpty()) {
            return existingPatches
        }

        val inheritsFrom = obj.strOrNull("inheritsFrom")
        if (inheritsFrom.isNullOrBlank()) {
            val detectedMc = detectGameVersionFromJar(File(versionDir, "$versionId.jar"))
                ?: obj.strOrNull("id")
                ?: versionId
            return listOf(createGamePatch(obj, detectedMc))
        }

        // Recursively resolve multi-level inheritsFrom chains
        val parentPatches = resolveExistingToPatches(mcDir, inheritsFrom, depth + 1)

        // Materialize parent jar into root instance dir if needed
        if (depth == 0) {
            val targetJar = File(versionDir, "$versionId.jar")
            if (!targetJar.isFile) {
                val parentDir = CoreFileUtils.resolveSafeChild(versionsDir, inheritsFrom)
                val parentJar = File(parentDir, "$inheritsFrom.jar")
                if (parentJar.isFile) {
                    CoreFileUtils.copyFileAtomically(parentJar, targetJar)
                }
            }
        }

        // Preserve child as a loader patch (Fabric, NeoForge, or generic custom child)
        val analysis = analyzeVersion(mcDir, versionDir, obj)
        val childPatch = when {
            analysis.fabricVersion != null -> createLoaderPatch(PATCH_ID_FABRIC, analysis.fabricVersion, obj)
            analysis.neoForgeVersion != null -> createLoaderPatch(PATCH_ID_NEOFORGE, analysis.neoForgeVersion, obj)
            else -> createLoaderPatch(
                patchId = obj.strOrNull("id")?.takeIf { it.isNotBlank() } ?: versionId,
                loaderVersion = obj.strOrNull("id") ?: versionId,
                rawProfileJson = obj
            )
        }

        return parentPatches + childPatch
    }

    /**
     * Removes a loader patch (`fabric` or `neoforge`) from an instance and rewrites its HMCL JSON.
     */
    fun removeLoaderPatch(mcDir: File, versionId: String, patchId: String) {
        val patches = resolveExistingToPatches(mcDir, versionId)
        val remaining = patches.filter { it["id"]?.jsonPrimitive?.contentOrNull != patchId }
        require(remaining.any { it["id"]?.jsonPrimitive?.contentOrNull == PATCH_ID_GAME }) {
            "实例缺少基础游戏补丁，无法移除加载器"
        }
        val rebuilt = buildHmclVersionJson(versionId, remaining)
        val jsonFile = File(mcDir, "versions/$versionId/$versionId.json")
        writeVersionJson(jsonFile, rebuilt)
    }

    /**
     * Analyzes any version JSON (HMCL `patches`, legacy `inheritsFrom`, or plain vanilla)
     * to extract Minecraft game version, Fabric version, NeoForge version, and mainClass.
     */
    fun analyzeVersion(mcDir: File, versionDir: File, obj: JsonObject): InstalledVersion {
        val id = versionDir.name
        val jsonFile = File(versionDir, "$id.json")
        val inheritsFrom = obj["inheritsFrom"]?.jsonPrimitive?.contentOrNull
        val patches = obj["patches"]?.jsonArray?.mapNotNull { it as? JsonObject }.orEmpty()
        val isHmcl = patches.isNotEmpty()

        var mainClass = obj["mainClass"]?.jsonPrimitive?.contentOrNull ?: ""
        var gameVersion: String? = null
        var fabricVersion: String? = null
        var neoForgeVersion: String? = null

        if (isHmcl) {
            val sorted = patches.sortedBy { it["priority"]?.jsonPrimitive?.intOrNull ?: Int.MIN_VALUE }
            for (p in sorted) {
                val pid = p["id"]?.jsonPrimitive?.contentOrNull
                val pver = p["version"]?.jsonPrimitive?.contentOrNull
                p["mainClass"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                    mainClass = it
                }
                when (pid) {
                    PATCH_ID_GAME -> if (!pver.isNullOrBlank()) gameVersion = pver
                    PATCH_ID_FABRIC -> if (!pver.isNullOrBlank()) fabricVersion = pver
                    PATCH_ID_NEOFORGE -> if (!pver.isNullOrBlank()) neoForgeVersion = pver
                }
            }
        }

        // Fallback scanning for libraries / arguments (handles legacy & external launcher JSONs)
        val allLibraries = buildList {
            obj["libraries"]?.jsonArray?.forEach { if (it is JsonObject) add(it) }
            patches.forEach { p ->
                p["libraries"]?.jsonArray?.forEach { if (it is JsonObject) add(it) }
            }
        }

        if (fabricVersion == null) {
            for (lib in allLibraries) {
                val name = lib["name"]?.jsonPrimitive?.contentOrNull ?: continue
                val parts = name.split(":")
                if (parts.size >= 3 && parts[0] == "net.fabricmc" && parts[1] == "fabric-loader") {
                    fabricVersion = parts[2]
                    break
                }
            }
        }

        if (neoForgeVersion == null) {
            neoForgeVersion = scanNeoForgeVersionFromArgs(obj)
                ?: patches.firstNotNullOfOrNull { scanNeoForgeVersionFromArgs(it) }
        }
        if (neoForgeVersion == null) {
            for (lib in allLibraries) {
                val name = lib["name"]?.jsonPrimitive?.contentOrNull ?: continue
                val parts = name.split(":")
                if (parts.size >= 3 &&
                    ((parts[0] == "net.neoforged" && parts[1] == "neoforge") ||
                        (parts[0] == "net.neoforged.fancymodloader" && (parts[1] == "loader" || parts[1] == "core")))
                ) {
                    neoForgeVersion = parts[2]
                    break
                }
            }
        }

        if (gameVersion == null) {
            gameVersion = inheritsFrom
                ?: detectGameVersionFromJar(File(versionDir, "$id.jar"))
                ?: obj["id"]?.jsonPrimitive?.contentOrNull
                ?: id
        }

        // Follow parent inheritsFrom for mainClass if empty
        if (mainClass.isBlank() && !inheritsFrom.isNullOrBlank()) {
            val parentJson = File(mcDir, "versions/$inheritsFrom/$inheritsFrom.json")
            if (parentJson.isFile) {
                runCatching {
                    val parentObj = compactJson.parseToJsonElement(parentJson.readText()).jsonObject
                    mainClass = parentObj["mainClass"]?.jsonPrimitive?.contentOrNull ?: ""
                }
            }
        }

        return InstalledVersion(
            id = id,
            versionDir = versionDir.absolutePath,
            jsonPath = jsonFile.absolutePath,
            mainClass = mainClass,
            inheritsFrom = inheritsFrom,
            gameVersion = gameVersion,
            fabricVersion = fabricVersion,
            neoForgeVersion = neoForgeVersion,
            isHmclFormat = isHmcl
        )
    }

    private fun scanNeoForgeVersionFromArgs(obj: JsonObject): String? {
        val gameArgs = obj["arguments"]?.jsonObject?.get("game")?.jsonArray ?: return null
        for (i in 0 until gameArgs.size - 1) {
            val cur = (gameArgs[i] as? JsonPrimitive)?.contentOrNull
            if (cur == "--fml.neoForgeVersion") {
                return (gameArgs[i + 1] as? JsonPrimitive)?.contentOrNull
            }
        }
        return null
    }

    fun detectGameVersionFromJar(jarFile: File): String? {
        if (!jarFile.isFile) return null
        return runCatching {
            ZipFile(jarFile).use { zip ->
                val entry = zip.getEntry("version.json") ?: return@use null
                val text = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                val root = compactJson.parseToJsonElement(text).jsonObject
                root["id"]?.jsonPrimitive?.contentOrNull
            }
        }.getOrNull()
    }

    /**
     * Deduplicates libraries keeping the newer version when `group:artifact:classifier` and rules match,
     * mirroring HMCL's `MaintainTask.unique`.
     */
    fun deduplicateLibraries(libraries: List<JsonObject>): List<JsonObject> {
        data class ParsedLib(
            val key: String,
            val version: String,
            val rulesKey: String,
            val nativesKey: String,
            val rawLength: Int,
            val obj: JsonObject
        )

        val kept = mutableListOf<ParsedLib>()
        val indexByKey = HashMap<String, MutableList<Int>>()

        for (lib in libraries) {
            val name = lib["name"]?.jsonPrimitive?.contentOrNull
            if (name == null) {
                kept += ParsedLib("", "", "", "", lib.toString().length, lib)
                continue
            }
            val parsed = parseMavenCoords(name)
            if (parsed == null) {
                kept += ParsedLib(name, "", "", "", lib.toString().length, lib)
                continue
            }
            val key = "${parsed.group}:${parsed.artifact}:${parsed.classifier}:${parsed.ext}"
            val rulesKey = lib["rules"]?.toString() ?: ""
            val nativesKey = lib["natives"]?.toString() ?: ""
            val rawLen = lib.toString().length
            val entry = ParsedLib(key, parsed.version, rulesKey, nativesKey, rawLen, lib)

            val existingIndices = indexByKey[key]
            if (existingIndices == null) {
                indexByKey[key] = mutableListOf(kept.size)
                kept += entry
            } else {
                var merged = false
                for (idx in existingIndices) {
                    val other = kept[idx]
                    if (other.rulesKey == rulesKey && other.nativesKey == nativesKey) {
                        val cmp = compareVersions(entry.version, other.version)
                        if (cmp > 0) {
                            kept[idx] = entry
                        } else if (cmp == 0 && entry.rawLength > other.rawLength) {
                            kept[idx] = entry
                        }
                        merged = true
                        break
                    }
                }
                if (!merged) {
                    existingIndices += kept.size
                    kept += entry
                }
            }
        }

        return kept.map { it.obj }
    }

    private data class MavenCoords(
        val group: String,
        val artifact: String,
        val version: String,
        val classifier: String,
        val ext: String
    )

    private fun parseMavenCoords(coords: String): MavenCoords? {
        val extSplit = coords.split("@", limit = 2)
        val ext = extSplit.getOrNull(1)?.ifBlank { "jar" } ?: "jar"
        val parts = extSplit[0].split(":")
        if (parts.size < 3) return null
        return MavenCoords(
            group = parts[0],
            artifact = parts[1],
            version = parts[2],
            classifier = parts.getOrNull(3).orEmpty(),
            ext = ext
        )
    }

    /** Numeric-aware version comparator (e.g., 9.10 > 9.9, 1.0 > 1.0-beta.1). */
    fun compareVersions(a: String, b: String): Int {
        if (a == b) return 0
        val (aMain, aPre) = splitPreRelease(a)
        val (bMain, bPre) = splitPreRelease(b)
        val mainCmp = compareVersionSegments(aMain, bMain)
        if (mainCmp != 0) return mainCmp
        return when {
            aPre == null && bPre == null -> 0
            aPre == null -> 1   // release > pre-release
            bPre == null -> -1
            else -> compareVersionSegments(aPre, bPre)
        }
    }

    private fun splitPreRelease(v: String): Pair<String, String?> {
        val dash = v.indexOf('-')
        return if (dash < 0) v to null else v.substring(0, dash) to v.substring(dash + 1)
    }

    private fun compareVersionSegments(a: String, b: String): Int {
        val sa = a.split('.', '_', '-', '+')
        val sb = b.split('.', '_', '-', '+')
        val max = maxOf(sa.size, sb.size)
        for (i in 0 until max) {
            val pa = sa.getOrNull(i) ?: "0"
            val pb = sb.getOrNull(i) ?: "0"
            if (pa == pb) continue
            val na = pa.toBigIntegerOrNull()
            val nb = pb.toBigIntegerOrNull()
            val cmp = when {
                na != null && nb != null -> na.compareTo(nb)
                na != null -> 1
                nb != null -> -1
                else -> pa.compareTo(pb, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    fun isRootHmclJson(obj: JsonObject): Boolean {
        val patches = obj["patches"]?.jsonArray
        return !patches.isNullOrEmpty() && (obj["root"]?.jsonPrimitive?.booleanOrNull == true || obj["inheritsFrom"] == null)
    }
}

object InstanceManager {
    private val INVALID_NAME_CHARS = charArrayOf('/', '\\', ':', '*', '?', '"', '<', '>', '|', '\u0000')
    private val compactJson = Json { ignoreUnknownKeys = true }
    private val prettyJson = Json { ignoreUnknownKeys = true; prettyPrint = true }

    fun isValidInstanceName(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.length > 128) return false
        if (trimmed == "." || trimmed == "..") return false
        if (trimmed.startsWith(".") || trimmed.endsWith(".")) return false
        if (trimmed != name) return false
        return trimmed.none { it in INVALID_NAME_CHARS || it.code < 32 }
    }

    fun instanceExists(mcDir: File, name: String): Boolean {
        val versionsDir = File(mcDir, "versions")
        if (!versionsDir.isDirectory) return false
        return versionsDir.listFiles()?.any { it.name.equals(name, ignoreCase = true) } == true
    }

    fun suggestInstanceName(mcDir: File, mcVersion: String, loaderLabel: String? = null): String {
        val base = if (loaderLabel.isNullOrBlank()) mcVersion else "$mcVersion-$loaderLabel"
        if (!instanceExists(mcDir, base)) return base
        var idx = 2
        while (instanceExists(mcDir, "$base-$idx")) {
            idx++
        }
        return "$base-$idx"
    }

    fun renameInstance(mcDir: File, oldId: String, newId: String): Result<Unit> = runCatching {
        require(isValidInstanceName(oldId)) { "原实例名称不合法" }
        require(isValidInstanceName(newId)) { "实例名称不合法" }
        require(!oldId.equals(newId, ignoreCase = true)) { "新名称与当前名称相同" }
        require(!instanceExists(mcDir, newId)) { "已存在同名实例：$newId" }

        val versionsDir = File(mcDir, "versions")
        val oldDir = CoreFileUtils.resolveSafeChild(versionsDir, oldId)
        val newDir = CoreFileUtils.resolveSafeChild(versionsDir, newId)
        require(oldDir.isDirectory) { "实例目录不存在：$oldId" }

        if (!oldDir.renameTo(newDir)) {
            error("重命名目录失败，请检查文件权限或是否被占用")
        }

        val oldJson = File(newDir, "$oldId.json")
        val newJson = File(newDir, "$newId.json")
        val oldJar = File(newDir, "$oldId.jar")
        val newJar = File(newDir, "$newId.jar")

        try {
            if (oldJson.isFile && !oldJson.renameTo(newJson)) {
                error("重命名版本配置文件失败")
            }
            if (oldJar.isFile && !oldJar.renameTo(newJar)) {
                error("重命名客户端 JAR 失败")
            }
        } catch (t: Throwable) {
            // Rollback
            if (newJar.isFile && !oldJar.exists()) newJar.renameTo(oldJar)
            if (newJson.isFile && !oldJson.exists()) newJson.renameTo(oldJson)
            newDir.renameTo(oldDir)
            throw t
        }

        if (newJson.isFile) {
            val obj = compactJson.parseToJsonElement(newJson.readText()).jsonObject
            val updated = buildJsonObject {
                for ((k, v) in obj) {
                    when {
                        k == "id" -> put("id", newId)
                        k == "jar" && v.jsonPrimitive.contentOrNull == oldId -> Unit
                        else -> put(k, v)
                    }
                }
            }
            HmclVersionJson.writeVersionJson(newJson, updated)
        }

        // Update any legacy child versions that inherited from oldId
        versionsDir.listFiles()?.filter { it.isDirectory && it.name != newId }?.forEach { dir ->
            val childJson = File(dir, "${dir.name}.json")
            if (!childJson.isFile) return@forEach
            runCatching {
                val childObj = compactJson.parseToJsonElement(childJson.readText()).jsonObject
                if (childObj["inheritsFrom"]?.jsonPrimitive?.contentOrNull == oldId) {
                    val patched = buildJsonObject {
                        for ((k, v) in childObj) {
                            if (k == "inheritsFrom") put("inheritsFrom", newId) else put(k, v)
                        }
                    }
                    HmclVersionJson.writeVersionJson(childJson, patched)
                }
            }
        }
    }

    fun deleteInstance(mcDir: File, versionId: String): Result<Unit> = runCatching {
        require(isValidInstanceName(versionId)) { "非法的版本名称：$versionId" }
        val versionsDir = File(mcDir, "versions").canonicalFile
        val dir = File(versionsDir, versionId).canonicalFile
        val prefix = versionsDir.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
        require(dir.path.startsWith(prefix)) { "非法的实例路径：$versionId" }
        if (!dir.exists()) return@runCatching
        // Remove JSON first so scanner immediately stops seeing it even if deletion is interrupted
        File(dir, "$versionId.json").delete()
        if (!dir.deleteRecursively()) {
            error("无法完全删除目录：${dir.absolutePath}")
        }
    }

    fun countMods(mcDir: File, versionId: String, versionIsolation: Boolean): Int {
        val runDir = if (versionIsolation) File(mcDir, "versions/$versionId") else mcDir
        val modsDir = File(runDir, "mods")
        if (!modsDir.isDirectory) return 0
        return modsDir.listFiles()?.count { it.isFile && it.name.endsWith(".jar", ignoreCase = true) } ?: 0
    }
}
