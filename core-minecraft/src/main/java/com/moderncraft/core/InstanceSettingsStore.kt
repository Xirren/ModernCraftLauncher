package com.moderncraft.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

object InstanceSettingsStore {
    private const val SETTINGS_FILE_NAME = "mcl_instance.json"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun settingsFile(minecraftDir: File, versionId: String): File =
        File(CoreFileUtils.resolveSafeChild(File(minecraftDir, "versions"), versionId), SETTINGS_FILE_NAME)

    fun load(
        minecraftDir: File,
        versionId: String,
        defaultMaxMemoryMb: Int = 2048
    ): InstanceSettings {
        val file = settingsFile(minecraftDir, versionId)
        if (!file.isFile) {
            return InstanceSettings(maxMemoryMb = defaultMaxMemoryMb.coerceIn(512, 8192))
        }
        return runCatching {
            val loaded = json.decodeFromString<InstanceSettings>(file.readText())
            sanitize(loaded)
        }.getOrElse {
            InstanceSettings(maxMemoryMb = defaultMaxMemoryMb.coerceIn(512, 8192))
        }
    }

    fun save(minecraftDir: File, versionId: String, settings: InstanceSettings) {
        val sanitized = sanitize(settings)
        val file = settingsFile(minecraftDir, versionId)
        val encoded = json.encodeToString(sanitized)
        CoreFileUtils.writeFileAtomically(file) { tmp ->
            tmp.writeText(encoded)
        }
    }

    fun sanitize(settings: InstanceSettings): InstanceSettings {
        val maxMem = settings.maxMemoryMb.coerceIn(512, 8192)
        val minMem = settings.minMemoryMb.coerceIn(128, maxMem)
        return settings.copy(
            maxMemoryMb = maxMem,
            minMemoryMb = minMem,
            extraJvmArgs = settings.extraJvmArgs.trim(),
            extraGameArgs = settings.extraGameArgs.trim(),
            serverAddress = settings.serverAddress.trim()
        )
    }

    /**
     * Splits a command-line argument string into tokens, respecting single quotes,
     * double quotes, and backslash escapes.
     */
    fun splitShellArgs(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inSingle = false
        var inDouble = false
        var escaping = false
        var hasToken = false

        for (ch in raw) {
            when {
                escaping -> {
                    current.append(ch)
                    escaping = false
                    hasToken = true
                }
                ch == '\\' && !inSingle -> {
                    escaping = true
                    hasToken = true
                }
                ch == '\'' && !inDouble -> {
                    inSingle = !inSingle
                    hasToken = true
                }
                ch == '"' && !inSingle -> {
                    inDouble = !inDouble
                    hasToken = true
                }
                ch.isWhitespace() && !inSingle && !inDouble -> {
                    if (hasToken) {
                        result += current.toString()
                        current.setLength(0)
                        hasToken = false
                    }
                }
                else -> {
                    current.append(ch)
                    hasToken = true
                }
            }
        }
        if (escaping) current.append('\\')
        if (hasToken) {
            result += current.toString()
        }
        return result
    }
}
