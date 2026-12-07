package com.moderncraft.core

import kotlinx.serialization.Serializable
import java.nio.charset.StandardCharsets
import java.util.UUID

@Serializable
enum class AccountType {
    DEMO,
    MICROSOFT,
    OFFLINE
}

@Serializable
data class LauncherAccount(
    val id: String,
    val type: AccountType,
    val username: String,
    val uuidNoDash: String,
    val accessToken: String = "0",
    val refreshToken: String = "",
    val xuid: String = "0",
    val expiresAtEpochSec: Long = 0L
) {
    val isDemo: Boolean
        get() = type == AccountType.DEMO

    val isMicrosoft: Boolean
        get() = type == AccountType.MICROSOFT

    val userType: String
        get() = if (type == AccountType.MICROSOFT) "msa" else "legacy"

    fun needsRefresh(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        type == AccountType.MICROSOFT && refreshToken.isNotBlank() && nowEpochSec + 300L >= expiresAtEpochSec

    companion object {
        const val DEMO_ACCOUNT_ID = "demo"

        fun demoAccount(): LauncherAccount = LauncherAccount(
            id = DEMO_ACCOUNT_ID,
            type = AccountType.DEMO,
            username = "Player",
            uuidNoDash = offlineUuidNoDash("Player")
        )

        fun offlineAccount(username: String): LauncherAccount {
            val clean = username.trim()
            val uuid = offlineUuidNoDash(clean)
            return LauncherAccount(
                id = "offline:$uuid",
                type = AccountType.OFFLINE,
                username = clean,
                uuidNoDash = uuid
            )
        }

        fun offlineUuidNoDash(username: String): String =
            UUID.nameUUIDFromBytes("OfflinePlayer:$username".toByteArray(StandardCharsets.UTF_8))
                .toString()
                .replace("-", "")
    }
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
    val account: LauncherAccount,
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
