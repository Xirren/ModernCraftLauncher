package com.moderncraft.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

object MicrosoftAuthClient {
    private const val AUTHORIZE_ENDPOINT = "https://login.microsoftonline.com/consumers/oauth2/v2.0/authorize"
    private const val TOKEN_ENDPOINT = "https://login.microsoftonline.com/consumers/oauth2/v2.0/token"
    private const val XBL_AUTH_ENDPOINT = "https://user.auth.xboxlive.com/user/authenticate"
    private const val XSTS_AUTH_ENDPOINT = "https://xsts.auth.xboxlive.com/xsts/authorize"
    private const val MC_LOGIN_ENDPOINT = "https://api.minecraftservices.com/authentication/login_with_xbox"
    private const val MC_PROFILE_ENDPOINT = "https://api.minecraftservices.com/minecraft/profile"
    private const val SCOPE = "XboxLive.signin offline_access"
    private const val USER_AGENT = "ModernCraftLauncher/1.0"

    private val json = Json { ignoreUnknownKeys = true }
    private val secureRandom = SecureRandom()

    data class PkceChallenge(
        val codeVerifier: String,
        val codeChallenge: String,
        val state: String
    )

    fun generatePkce(): PkceChallenge {
        val verifierBytes = ByteArray(48)
        secureRandom.nextBytes(verifierBytes)
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(verifierBytes)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(StandardCharsets.US_ASCII))
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(digest)

        val stateBytes = ByteArray(24)
        secureRandom.nextBytes(stateBytes)
        val state = Base64.getUrlEncoder().withoutPadding().encodeToString(stateBytes)
        return PkceChallenge(
            codeVerifier = verifier,
            codeChallenge = challenge,
            state = state
        )
    }

    fun buildAuthorizeUrl(
        clientId: String,
        redirectUri: String,
        pkce: PkceChallenge
    ): String {
        val params = listOf(
            "client_id" to clientId,
            "response_type" to "code",
            "redirect_uri" to redirectUri,
            "scope" to SCOPE,
            "state" to pkce.state,
            "code_challenge" to pkce.codeChallenge,
            "code_challenge_method" to "S256",
            "prompt" to "select_account"
        ).joinToString("&") { (k, v) -> "${urlEncode(k)}=${urlEncode(v)}" }
        return "$AUTHORIZE_ENDPOINT?$params"
    }

    suspend fun authenticateWithAuthCode(
        clientId: String,
        code: String,
        redirectUri: String,
        codeVerifier: String,
        onStage: (String) -> Unit = {}
    ): LauncherAccount = withContext(Dispatchers.IO) {
        onStage("正在换取微软访问令牌...")
        val tokenObj = postForm(
            TOKEN_ENDPOINT,
            mapOf(
                "client_id" to clientId,
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to redirectUri,
                "code_verifier" to codeVerifier,
                "scope" to SCOPE
            )
        )
        val msAccessToken = tokenObj.strOrNull("access_token")
            ?: error("微软令牌响应缺少 access_token")
        val msRefreshToken = tokenObj.strOrNull("refresh_token").orEmpty()
        completeXboxAndMinecraftAuth(msAccessToken, msRefreshToken, onStage)
    }

    suspend fun refreshMicrosoftAccount(
        clientId: String,
        account: LauncherAccount,
        onStage: (String) -> Unit = {}
    ): LauncherAccount = withContext(Dispatchers.IO) {
        require(account.type == AccountType.MICROSOFT && account.refreshToken.isNotBlank()) {
            "该账号不支持自动刷新，请重新登录微软正版账号"
        }
        onStage("正在刷新微软正版令牌...")
        val tokenObj = postForm(
            TOKEN_ENDPOINT,
            mapOf(
                "client_id" to clientId,
                "grant_type" to "refresh_token",
                "refresh_token" to account.refreshToken,
                "scope" to SCOPE
            )
        )
        val msAccessToken = tokenObj.strOrNull("access_token")
            ?: error("刷新微软令牌失败，请重新登录")
        val msRefreshToken = tokenObj.strOrNull("refresh_token").takeUnless { it.isNullOrBlank() }
            ?: account.refreshToken
        completeXboxAndMinecraftAuth(msAccessToken, msRefreshToken, onStage)
    }

    private fun completeXboxAndMinecraftAuth(
        msAccessToken: String,
        msRefreshToken: String,
        onStage: (String) -> Unit
    ): LauncherAccount {
        // 1. Xbox Live (XBL)
        onStage("正在验证 Xbox Live...")
        val xblReq = buildJsonObject {
            put("Properties", buildJsonObject {
                put("AuthMethod", JsonPrimitive("RPS"))
                put("SiteName", JsonPrimitive("user.auth.xboxlive.com"))
                put("RpsTicket", JsonPrimitive("d=$msAccessToken"))
            })
            put("RelyingParty", JsonPrimitive("http://auth.xboxlive.com"))
            put("TokenType", JsonPrimitive("JWT"))
        }
        val xblResp = postJson(XBL_AUTH_ENDPOINT, xblReq)
        val xblToken = xblResp.strOrNull("Token") ?: error("Xbox Live 验证失败：缺少 Token")
        val userHash = xblResp.objOrNull("DisplayClaims")
            ?.arrOrNull("xui")
            ?.firstOrNull()
            ?.let { it as? JsonObject }
            ?.strOrNull("uhs")
            ?: error("Xbox Live 验证失败：缺少 uhs")

        // 2. XSTS
        onStage("正在获取 XSTS 授权...")
        val xstsReq = buildJsonObject {
            put("Properties", buildJsonObject {
                put("SandboxId", JsonPrimitive("RETAIL"))
                put("UserTokens", buildJsonArray { add(JsonPrimitive(xblToken)) })
            })
            put("RelyingParty", JsonPrimitive("rp://api.minecraftservices.com/"))
            put("TokenType", JsonPrimitive("JWT"))
        }
        val xstsResp = postJson(XSTS_AUTH_ENDPOINT, xstsReq, handleXstsError = true)
        val xstsToken = xstsResp.strOrNull("Token") ?: error("XSTS 授权失败：缺少 Token")

        // 3. Minecraft Services Login
        onStage("正在登录 Minecraft 服务...")
        val mcLoginReq = buildJsonObject {
            put("identityToken", JsonPrimitive("XBL3.0 x=$userHash;$xstsToken"))
        }
        val mcLoginResp = postJson(MC_LOGIN_ENDPOINT, mcLoginReq)
        val mcAccessToken = mcLoginResp.strOrNull("access_token")
            ?: error("Minecraft 服务登录失败：缺少 access_token")
        val expiresIn = mcLoginResp.longOrNull("expires_in") ?: 86400L
        val xuid = mcLoginResp.strOrNull("username") ?: "0"

        // 4. Minecraft Java Profile (verifies ownership of Minecraft Java Edition)
        onStage("正在获取正版档案...")
        val profileResp = getJsonWithBearer(MC_PROFILE_ENDPOINT, mcAccessToken)
        val uuid = profileResp.strOrNull("id")?.replace("-", "")
            ?: error("未获取到 Minecraft 角色 UUID")
        val name = profileResp.strOrNull("name")
            ?: error("未获取到 Minecraft 角色名称")

        val expiresAt = (System.currentTimeMillis() / 1000L) + expiresIn
        return LauncherAccount(
            id = "ms:$uuid",
            type = AccountType.MICROSOFT,
            username = name,
            uuidNoDash = uuid,
            accessToken = mcAccessToken,
            refreshToken = msRefreshToken,
            xuid = xuid,
            expiresAtEpochSec = expiresAt
        )
    }

    private fun postForm(urlStr: String, fields: Map<String, String>): JsonObject {
        val body = fields.entries.joinToString("&") { (k, v) -> "${urlEncode(k)}=${urlEncode(v)}" }
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
        }
        try {
            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(body) }
            val code = conn.responseCode
            val text = readResponseBody(conn, code)
            if (code !in 200..299) {
                val errObj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                val errDesc = errObj?.strOrNull("error_description") ?: errObj?.strOrNull("error") ?: "HTTP $code"
                throw IllegalStateException("微软授权失败: $errDesc")
            }
            return json.parseToJsonElement(text).jsonObject
        } finally {
            conn.disconnect()
        }
    }

    private fun postJson(
        urlStr: String,
        payload: JsonObject,
        handleXstsError: Boolean = false
    ): JsonObject {
        val body = json.encodeToString(payload)
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
        }
        try {
            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(body) }
            val code = conn.responseCode
            val text = readResponseBody(conn, code)
            if (code !in 200..299) {
                if (handleXstsError) {
                    val errObj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                    when (errObj?.longOrNull("XErr")) {
                        2148916233L -> throw IllegalStateException("该微软账号尚未创建 Xbox 资料，请先访问 xbox.com 完成创建")
                        2148916235L -> throw IllegalStateException("Xbox Live 在当前账号所在地区不可用")
                        2148916236L, 2148916237L -> throw IllegalStateException("该微软账号需要先完成成人验证")
                        2148916238L -> throw IllegalStateException("未成年人账号需先加入微软家庭组后再登录")
                    }
                }
                if (code == 403 && urlStr == MC_LOGIN_ENDPOINT) {
                    throw IllegalStateException("Minecraft 认证服务拒绝访问 (HTTP 403)：当前 Azure Client ID 尚未通过 Mojang 白名单审核，请前往 https://aka.ms/mce-reviewappid 提交审核")
                }
                throw IllegalStateException("认证接口请求失败 (HTTP $code)")
            }
            return json.parseToJsonElement(text).jsonObject
        } finally {
            conn.disconnect()
        }
    }

    private fun getJsonWithBearer(urlStr: String, bearerToken: String): JsonObject {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Authorization", "Bearer $bearerToken")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            val text = readResponseBody(conn, code)
            if (code == 404) {
                throw IllegalStateException("该微软账号未拥有 Minecraft Java 版正版授权")
            }
            if (code !in 200..299) {
                throw IllegalStateException("获取 Minecraft 档案失败 (HTTP $code)")
            }
            return json.parseToJsonElement(text).jsonObject
        } finally {
            conn.disconnect()
        }
    }

    private fun readResponseBody(conn: HttpURLConnection, code: Int): String {
        val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
        return stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}
