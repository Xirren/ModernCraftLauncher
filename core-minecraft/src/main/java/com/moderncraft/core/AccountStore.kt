package com.moderncraft.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class AccountState(
    val accounts: List<LauncherAccount> = emptyList(),
    val selectedAccountId: String = LauncherAccount.DEMO_ACCOUNT_ID,
    val offlineUnlocked: Boolean = false
) {
    val hasMicrosoftAccount: Boolean
        get() = accounts.any { it.type == AccountType.MICROSOFT }

    val isOfflineUnlocked: Boolean
        get() = offlineUnlocked || hasMicrosoftAccount

    /**
     * Effective active account enforcing the launcher policy:
     * without having logged in with a Microsoft official account at least once, only Demo mode is permitted.
     */
    val activeAccount: LauncherAccount
        get() {
            if (!isOfflineUnlocked) return LauncherAccount.demoAccount()
            return accounts.firstOrNull { it.id == selectedAccountId }
                ?: accounts.firstOrNull { it.type == AccountType.MICROSOFT }
                ?: accounts.firstOrNull()
                ?: LauncherAccount.demoAccount()
        }
}

object AccountStore {
    private const val ACCOUNTS_FILE_NAME = "accounts.json"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun load(storageDir: File): AccountState {
        val file = File(storageDir, ACCOUNTS_FILE_NAME)
        if (!file.isFile) return AccountState()
        return runCatching {
            val loaded = json.decodeFromString<AccountState>(file.readText())
            normalize(loaded)
        }.getOrElse { AccountState() }
    }

    fun save(storageDir: File, state: AccountState): AccountState {
        val normalized = normalize(state)
        val file = File(storageDir, ACCOUNTS_FILE_NAME)
        val encoded = json.encodeToString(normalized)
        CoreFileUtils.writeFileAtomically(file) { tmp ->
            tmp.writeText(encoded)
        }
        return normalized
    }

    fun upsertMicrosoftAccount(state: AccountState, account: LauncherAccount): AccountState {
        require(account.type == AccountType.MICROSOFT) { "仅支持保存微软正版账号" }
        val updated = state.accounts.filterNot { it.id == account.id } + account
        return normalize(
            state.copy(
                accounts = updated,
                selectedAccountId = account.id,
                offlineUnlocked = true
            )
        )
    }

    fun addOfflineAccount(state: AccountState, username: String): AccountState {
        require(state.isOfflineUnlocked) { "请先登录微软正版账号后，再添加离线账号" }
        val clean = username.trim()
        require(clean.length in 3..16 && clean.all { it.isLetterOrDigit() || it == '_' }) {
            "离线用户名需为 3~16 位字母、数字或下划线"
        }
        val offline = LauncherAccount.offlineAccount(clean)
        val updated = state.accounts.filterNot { it.id == offline.id } + offline
        return normalize(
            state.copy(
                accounts = updated,
                selectedAccountId = offline.id
            )
        )
    }

    fun selectAccount(state: AccountState, accountId: String): AccountState {
        if (accountId == LauncherAccount.DEMO_ACCOUNT_ID) {
            return normalize(state.copy(selectedAccountId = LauncherAccount.DEMO_ACCOUNT_ID))
        }
        require(state.isOfflineUnlocked) { "未登录微软正版账号时仅允许使用 Demo 模式" }
        val target = state.accounts.firstOrNull { it.id == accountId }
            ?: return normalize(state)
        return normalize(state.copy(selectedAccountId = target.id))
    }

    fun removeAccount(state: AccountState, accountId: String): AccountState {
        val remaining = state.accounts.filterNot { it.id == accountId }
        return normalize(state.copy(accounts = remaining))
    }

    private fun normalize(state: AccountState): AccountState {
        val filtered = state.accounts
            .filter { it.type != AccountType.DEMO }
            .distinctBy { it.id }
        val hasMs = filtered.any { it.type == AccountType.MICROSOFT }
        val unlocked = state.offlineUnlocked || hasMs
        val selected = when {
            !unlocked || filtered.isEmpty() -> LauncherAccount.DEMO_ACCOUNT_ID
            filtered.any { it.id == state.selectedAccountId } -> state.selectedAccountId
            else -> filtered.firstOrNull { it.type == AccountType.MICROSOFT }?.id
                ?: filtered.first().id
        }
        return AccountState(
            accounts = filtered,
            selectedAccountId = selected,
            offlineUnlocked = unlocked
        )
    }
}
