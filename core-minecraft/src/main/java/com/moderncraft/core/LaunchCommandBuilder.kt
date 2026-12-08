package com.moderncraft.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.TimeZone

object VersionScanner {
    private val json = Json { ignoreUnknownKeys = true }

    fun scanVersions(minecraftDir: File): List<InstalledVersion> {
        val versionsDir = File(minecraftDir, "versions")
        if (!versionsDir.isDirectory) return emptyList()

        return versionsDir.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { dir ->
                val jsonFile = File(dir, "${dir.name}.json")
                if (!jsonFile.isFile) return@mapNotNull null
                runCatching {
                    val obj = json.parseToJsonElement(jsonFile.readText()).jsonObject
                    HmclVersionJson.analyzeVersion(minecraftDir, dir, obj)
                }.getOrNull()
            }
            ?.sortedByDescending { it.id }
            ?: emptyList()
    }
}

object LaunchCommandBuilder {
    private val json = Json { ignoreUnknownKeys = true }
    private const val BOOTSTRAP_LAUNCHER_MAIN = "cpw.mods.bootstraplauncher.BootstrapLauncher"

    fun buildJvmArgs(request: LaunchRequest): List<String> {
        val mcDir = File(request.minecraftDir)
        val gameDir = File(request.gameDirPath).apply { mkdirs() }
        val merged = loadMergedVersionJson(mcDir, request.versionId)

        val mainClass = merged.mainClass.ifBlank {
            error("Version ${request.versionId} does not specify mainClass")
        }

        val jarId = merged.jarId ?: request.versionId
        val clientJar = File(mcDir, "versions/$jarId/$jarId.jar")
        val classpath = buildClasspath(mcDir, request, merged, clientJar)
        val assetsDir = File(mcDir, "assets")
        val assetIndex = merged.assetIndexId ?: merged.assets ?: request.versionId

        val placeholders = mapOf(
            "\${auth_player_name}" to request.account.username,
            "\${version_name}" to request.versionId,
            "\${game_directory}" to gameDir.absolutePath,
            "\${assets_root}" to assetsDir.absolutePath,
            "\${assets_index_name}" to assetIndex,
            "\${auth_uuid}" to request.account.uuidNoDash,
            "\${auth_access_token}" to request.account.accessToken.ifBlank { "0" },
            "\${clientid}" to "0",
            "\${auth_xuid}" to request.account.xuid.ifBlank { "0" },
            "\${user_type}" to request.account.userType,
            "\${version_type}" to (merged.type ?: "release"),
            "\${resolution_width}" to request.width.toString(),
            "\${resolution_height}" to request.height.toString(),
            "\${launcher_name}" to "ModernCraftLauncher",
            "\${launcher_version}" to "1.0.0",
            "\${classpath}" to classpath,
            "\${classpath_separator}" to ":",
            "\${file_separator}" to File.separator,
            "\${library_directory}" to File(mcDir, "libraries").absolutePath,
            "\${primary_jar}" to clientJar.absolutePath,
            "\${primary_jar_name}" to clientJar.name,
            "\${natives_directory}" to "\${natives_directory}"
        )

        val minMem = request.minMemoryMb.coerceIn(128, request.maxMemoryMb)

        val args = mutableListOf<String>()
        // Core Android/JVM flags for high-version MC on JRE 25 + SDL3 + Vulkan
        args += "-Xms${minMem}m"
        args += "-Xmx${request.maxMemoryMb}m"
        args += "-Dos.name=Linux"
        args += "-Djava.library.path=\${natives_directory}"
        args += "-Dorg.lwjgl.librarypath=${request.lwjglNativesDir}"
        args += "-Dorg.lwjgl.util.NoHashChecks=true"
        args += "-Dorg.lwjgl.openal.libname=${request.nativeLibDir}/libopenal.so"
        args += "-Dorg.lwjgl.freetype.libname=${request.lwjglNativesDir}/libfreetype.so"
        args += "-Dorg.lwjgl.opengl.libname=/system/lib64/libGLESv2.so"
        args += "-Dorg.lwjgl.egl.libname=/system/lib64/libEGL.so"
        args += "-Dorg.lwjgl.vulkan.libname=libvulkan.so"
        args += "-Dorg.lwjgl.spvc.libname=spirv-cross-c-shared"
        args += "-Dorg.lwjgl.system.allocator=system"
        args += "-Djna.boot.library.path=${request.jnaNativesDir}"
        args += "-Djdk.lang.Process.launchMechanism=FORK"
        args += "-Duser.home=${gameDir.absolutePath}"
        args += "-Duser.timezone=${TimeZone.getDefault().id}"
        args += "-Djava.io.tmpdir=${request.cacheDir}"
        args += "-Dorg.lwjgl.system.SharedLibraryExtractPath=${request.cacheDir}/lwjgl"
        args += "-Dminecraft.launcher.brand=ModernCraftLauncher"
        args += "-Dminecraft.launcher.version=1.0.0"
        args += request.extraJvmArgs

        // Version-declared JVM arguments (excluding duplicate -cp / -Djava.library.path)
        var skipNext = false
        for (raw in merged.jvmArgs) {
            if (skipNext) {
                skipNext = false
                continue
            }
            if (raw == "-cp" || raw == "-classpath") {
                skipNext = true
                continue
            }
            if (raw.startsWith("-Djava.library.path=")) continue
            if (raw.contains("-XstartOnFirstThread") || raw.contains("Dos.name=")) continue
            var resolved = replacePlaceholders(raw, placeholders)
            if (mainClass == BOOTSTRAP_LAUNCHER_MAIN &&
                resolved.startsWith("-DignoreList=") &&
                !resolved.contains(clientJar.name)
            ) {
                resolved = "$resolved,${clientJar.name}"
            }
            args += resolved
        }

        args += "-cp"
        args += classpath
        args += mainClass

        for (raw in merged.gameArgs) {
            args += replacePlaceholders(raw, placeholders)
        }

        if (request.extraGameArgs.isNotEmpty()) {
            args += request.extraGameArgs
        }

        val serverAddr = request.serverAddress.trim()
        if (serverAddr.isNotEmpty() && !args.contains("--quickPlayMultiplayer")) {
            args += "--quickPlayMultiplayer"
            args += serverAddr
        }

        if (request.account.isDemo && !args.contains("--demo")) {
            args += "--demo"
        }

        if (!args.contains("--width")) {
            args += "--width"
            args += request.width.toString()
            args += "--height"
            args += request.height.toString()
        }

        return args
    }

    private fun buildClasspath(
        mcDir: File,
        request: LaunchRequest,
        merged: MergedVersion,
        clientJar: File
    ): String {
        val entries = LinkedHashSet<String>()

        // 1. Inject our Android-patched LWJGL 3.4.3 jars first so org.lwjgl.sdl / vulkan overrides desktop jars
        val lwjglDir = File(request.lwjglDir)
        if (lwjglDir.isDirectory) {
            lwjglDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".jar") }
                ?.sortedBy { if (it.name.contains("merged-modules")) 0 else 1 }
                ?.forEach { entries += it.absolutePath }
        }

        // 2. Add deduplicated version libraries (skipping desktop org.lwjgl.* and native classifier jars)
        val librariesDir = File(mcDir, "libraries")
        for (lib in merged.libraries) {
            if (!isLibraryAllowedOnLinuxArm64(lib)) continue
            val name = lib.strOrNull("name") ?: continue
            if (name.startsWith("org.lwjgl:")) continue
            if (name.contains(":natives-")) continue

            val artifactPath = lib.objOrNull("downloads")
                ?.objOrNull("artifact")
                ?.strOrNull("path")
                ?: mavenCoordsToPath(name)

            if (artifactPath != null) {
                val file = runCatching { CoreFileUtils.resolveSafeChild(librariesDir, artifactPath) }.getOrNull()
                if (file != null && file.isFile) {
                    entries += file.absolutePath
                }
            }
        }

        // 3. Client jar (HMCL instance jar or inherited parent jar)
        if (clientJar.isFile) {
            entries += clientJar.absolutePath
        }

        return entries.joinToString(":")
    }

    private data class MergedVersion(
        val mainClass: String,
        val assets: String?,
        val assetIndexId: String?,
        val type: String?,
        val jarId: String?,
        val libraries: List<JsonObject>,
        val jvmArgs: List<String>,
        val gameArgs: List<String>
    )

    private fun loadMergedVersionJson(mcDir: File, versionId: String, depth: Int = 0): MergedVersion {
        require(depth < 8) { "Circular inheritsFrom detected for $versionId" }
        val versionsDir = File(mcDir, "versions")
        val versionDir = CoreFileUtils.resolveSafeChild(versionsDir, versionId)
        val file = File(versionDir, "$versionId.json")
        require(file.isFile) { "Version json not found: ${file.absolutePath}" }
        val obj = json.parseToJsonElement(file.readText()).jsonObject

        // HMCL patches mode: resolve directly from sorted `patches` array (no double-counting top-level copy)
        if (HmclVersionJson.isRootHmclJson(obj)) {
            val patches = obj.arrOrNull("patches")
                ?.mapNotNull { it as? JsonObject }
                ?.sortedBy { it.intOrNull("priority") ?: Int.MIN_VALUE }
                .orEmpty()

            var mainClass = ""
            var assets: String? = null
            var assetIndexId: String? = null
            var type: String? = null
            val jvmArgs = mutableListOf<String>()
            val modernGameArgs = mutableListOf<String>()
            var legacyMcArgs: String? = null

            for (patch in patches) {
                patch.strOrNull("mainClass")?.takeIf { it.isNotBlank() }?.let { mainClass = it }
                patch.strOrNull("assets")?.let { assets = it }
                patch.objOrNull("assetIndex")?.strOrNull("id")?.let { assetIndexId = it }
                patch.strOrNull("type")?.let { type = it }
                val arguments = patch.objOrNull("arguments")
                jvmArgs += parseArguments(arguments?.arrOrNull("jvm"))
                modernGameArgs += parseArguments(arguments?.arrOrNull("game"))
                patch.strOrNull("minecraftArguments")?.takeIf { it.isNotBlank() }?.let { legacyMcArgs = it }
            }
            val gameArgs = buildList {
                legacyMcArgs?.takeIf { it.isNotBlank() }?.let {
                    addAll(InstanceSettingsStore.splitShellArgs(it))
                }
                addAll(modernGameArgs)
            }

            // Higher-priority patch libraries first, then deduplicate keeping newer versions
            val rawLibs = mutableListOf<JsonObject>()
            for (patch in patches.asReversed()) {
                patch.arrOrNull("libraries")?.forEach { el ->
                    if (el is JsonObject) rawLibs += el
                }
            }
            val libs = HmclVersionJson.deduplicateLibraries(rawLibs)
            val jarId = obj.strOrNull("jar") ?: versionId

            return MergedVersion(
                mainClass = mainClass,
                assets = assets,
                assetIndexId = assetIndexId,
                type = type,
                jarId = jarId,
                libraries = libs,
                jvmArgs = jvmArgs,
                gameArgs = gameArgs
            )
        }

        // Legacy / standard official launcher format (supports inheritsFrom)
        val parentId = obj.strOrNull("inheritsFrom")
        val parent = parentId?.let { loadMergedVersionJson(mcDir, it, depth + 1) }

        val libs = obj.arrOrNull("libraries")?.mapNotNull { it as? JsonObject }.orEmpty()
        val arguments = obj.objOrNull("arguments")
        val jvmArgs = parseArguments(arguments?.arrOrNull("jvm"))
        val ownModernGameArgs = parseArguments(arguments?.arrOrNull("game"))
        val ownLegacyMcArgs = obj.strOrNull("minecraftArguments")?.takeIf { it.isNotBlank() }
        val mergedGameArgs = when {
            ownModernGameArgs.isNotEmpty() -> parent?.gameArgs.orEmpty() + ownModernGameArgs
            ownLegacyMcArgs != null -> InstanceSettingsStore.splitShellArgs(ownLegacyMcArgs)
            else -> parent?.gameArgs.orEmpty()
        }

        val ownJar = obj.strOrNull("jar")
            ?: versionId.takeIf { File(mcDir, "versions/$it/$it.jar").isFile }

        return MergedVersion(
            mainClass = obj.strOrNull("mainClass") ?: parent?.mainClass.orEmpty(),
            assets = obj.strOrNull("assets") ?: parent?.assets,
            assetIndexId = obj.objOrNull("assetIndex")?.strOrNull("id") ?: parent?.assetIndexId,
            type = obj.strOrNull("type") ?: parent?.type,
            jarId = ownJar ?: parent?.jarId,
            libraries = HmclVersionJson.deduplicateLibraries(libs + parent?.libraries.orEmpty()),
            jvmArgs = parent?.jvmArgs.orEmpty() + jvmArgs,
            gameArgs = mergedGameArgs
        )
    }

    private fun parseArguments(array: JsonArray?): List<String> {
        if (array == null) return emptyList()
        val result = mutableListOf<String>()
        for (item in array) {
            when (item) {
                is JsonPrimitive -> item.contentOrNull?.let { result += it }
                is JsonObject -> {
                    if (!rulesAllowLinuxArm64(item.arrOrNull("rules"))) continue
                    val value = item["value"] ?: continue
                    when (value) {
                        is JsonPrimitive -> value.contentOrNull?.let { result += it }
                        is JsonArray -> value.forEach { v -> (v as? JsonPrimitive)?.contentOrNull?.let { result += it } }
                        else -> Unit
                    }
                }
                else -> Unit
            }
        }
        return result
    }

    private fun isLibraryAllowedOnLinuxArm64(lib: JsonObject): Boolean {
        val rules = lib.arrOrNull("rules") ?: return true
        return rulesAllowLinuxArm64(rules)
    }

    private fun rulesAllowLinuxArm64(rules: JsonArray?): Boolean {
        if (rules == null || rules.isEmpty()) return true
        var allowed = false
        for (ruleElem in rules) {
            val rule = ruleElem as? JsonObject ?: continue
            val action = rule.strOrNull("action") ?: continue
            // Skip feature-gated args (demo user, quick play, custom resolution handled separately)
            if (rule["features"] != null) continue
            val os = rule.objOrNull("os")
            val osMatch = if (os == null) {
                true
            } else {
                val name = os.strOrNull("name")
                val arch = os.strOrNull("arch")
                (name == null || name == "linux") && (arch == null || arch == "arm64" || arch == "aarch64")
            }
            if (osMatch) {
                allowed = (action == "allow")
            }
        }
        return allowed
    }

    private fun mavenCoordsToPath(coords: String): String? {
        val extSplit = coords.split("@", limit = 2)
        val ext = extSplit.getOrNull(1)?.ifBlank { "jar" } ?: "jar"
        val parts = extSplit[0].split(":")
        if (parts.size < 3) return null
        val group = parts[0].replace('.', '/')
        val artifact = parts[1]
        val version = parts[2]
        val classifier = parts.getOrNull(3)?.takeIf { it.isNotBlank() }
        val fileName = if (classifier != null) "$artifact-$version-$classifier.$ext" else "$artifact-$version.$ext"
        return "$group/$artifact/$version/$fileName"
    }

    private fun replacePlaceholders(input: String, map: Map<String, String>): String {
        var out = input
        for ((k, v) in map) {
            if (out.contains(k)) out = out.replace(k, v)
        }
        return out
    }
}
