package com.moderncraft.core

import kotlinx.serialization.Serializable
import java.nio.charset.StandardCharsets
import java.util.UUID

data class OfflineAccount(
    val username: String
) {
    val uuidNoDash: String
        get() = UUID.nameUUIDFromBytes("OfflinePlayer:$username".toByteArray(StandardCharsets.UTF_8))
            .toString()
            .replace("-", "")
}

data class InstalledVersion(
    val id: String,
    val versionDir: String,
    val jsonPath: String,
    val mainClass: String,
    val inheritsFrom: String? = null,
    val gameVersion: String? = null,
    val fabricVersion: String? = null,
    val neoForgeVersion: String? = null,
    val isHmclFormat: Boolean = false
) {
    val hasModLoader: Boolean
        get() = fabricVersion != null || neoForgeVersion != null

    val loaderDisplayName: String
        get() = when {
            fabricVersion != null -> "Fabric $fabricVersion"
            neoForgeVersion != null -> "NeoForge $neoForgeVersion"
            else -> "原版"
        }

    val summaryLabel: String
        get() = buildList {
            if (!gameVersion.isNullOrBlank()) {
                add(gameVersion)
            }
            when {
                fabricVersion != null -> add("Fabric $fabricVersion")
                neoForgeVersion != null -> add("NeoForge $neoForgeVersion")
                else -> add("原版")
            }
        }.joinToString(" · ")
}

@Serializable
data class InstanceSettings(
    val maxMemoryMb: Int = 2048,
    val minMemoryMb: Int = 256,
    val versionIsolation: Boolean = true,
    val extraJvmArgs: String = "",
    val extraGameArgs: String = "",
    val serverAddress: String = ""
)

data class LaunchRequest(
    val minecraftDir: String,
    val versionId: String,
    val account: OfflineAccount,
    val maxMemoryMb: Int = 2048,
    val minMemoryMb: Int = 256,
    val width: Int = 1280,
    val height: Int = 720,
    val versionIsolation: Boolean = true,
    val lwjglDir: String,
    val lwjglNativesDir: String,
    val jnaNativesDir: String,
    val nativeLibDir: String,
    val cacheDir: String,
    val extraJvmArgs: List<String> = emptyList(),
    val extraGameArgs: List<String> = emptyList(),
    val serverAddress: String = ""
) {
    val gameDirPath: String
        get() = if (versionIsolation) "$minecraftDir/versions/$versionId" else minecraftDir
}
