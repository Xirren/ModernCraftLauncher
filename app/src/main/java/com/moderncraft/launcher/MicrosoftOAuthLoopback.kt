package com.moderncraft.launcher

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.moderncraft.core.LauncherAccount
import com.moderncraft.core.MicrosoftAuthClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Performs Microsoft OAuth 2.0 Authorization Code + PKCE sign-in using the system
 * default browser and a temporary loopback HTTP listener on `http://127.0.0.1:<port>/callback`.
 */
object MicrosoftOAuthLoopback {
    private val callbackPath: String
        get() = BuildConfig.MSA_CALLBACK_PATH.ifBlank { "/callback" }
    private val redirectHost: String
        get() = BuildConfig.MSA_REDIRECT_HOST.ifBlank { "127.0.0.1" }
    private const val PREFERRED_PORT = 11451
    private const val TIMEOUT_MS = 3 * 60 * 1000
    private const val REQUEST_CODE_OAUTH_CUSTOM_TAB = 0x4D43

    // Standard AndroidX Browser / Chrome Custom Tabs Intent extras (no extra dependency required)
    private const val EXTRA_CUSTOM_TABS_SESSION = "android.support.customtabs.extra.SESSION"
    private const val EXTRA_CUSTOM_TABS_TITLE_VISIBILITY = "android.support.customtabs.extra.TITLE_VISIBILITY"
    private const val EXTRA_CUSTOM_TABS_SHARE_STATE = "android.support.customtabs.extra.SHARE_STATE"
    private const val EXTRA_CUSTOM_TABS_ENABLE_INSTANT_APPS = "android.support.customtabs.extra.EXTRA_ENABLE_INSTANT_APPS"
    private const val EXTRA_INITIAL_ACTIVITY_HEIGHT_PX = "androidx.browser.customtabs.extra.INITIAL_ACTIVITY_HEIGHT_PX"
    private const val EXTRA_ACTIVITY_HEIGHT_RESIZE_BEHAVIOR = "androidx.browser.customtabs.extra.ACTIVITY_HEIGHT_RESIZE_BEHAVIOR"
    private const val EXTRA_TOOLBAR_CORNER_RADIUS_DP = "androidx.browser.customtabs.extra.TOOLBAR_CORNER_RADIUS_DP"
    private const val SHOW_PAGE_TITLE = 1
    private const val SHARE_STATE_OFF = 2
    private const val ACTIVITY_HEIGHT_ADJUSTABLE = 1
    private const val PARTIAL_TAB_HEIGHT_RATIO = 0.75f

    suspend fun signIn(
        context: Context,
        clientId: String,
        onStage: (String) -> Unit
    ): LauncherAccount {
        val cleanClientId = clientId.trim()
        require(cleanClientId.isNotEmpty()) {
            "尚未配置微软 Azure Client ID，请在 local.properties 或 gradle.properties 中设置 mcl.msa.clientId"
        }

        val pkce = MicrosoftAuthClient.generatePkce()
        val server = withContext(Dispatchers.IO) {
            val bindAddr: InetAddress? = if (redirectHost.equals("localhost", ignoreCase = true)) {
                null // Bind dual-stack wildcard so both 127.0.0.1 and ::1 resolve localhost; non-loopback rejected below
            } else {
                InetAddress.getByName("127.0.0.1")
            }
            runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(bindAddr, PREFERRED_PORT), 16)
                    soTimeout = TIMEOUT_MS
                }
            }.getOrElse {
                ServerSocket(0, 16, bindAddr).apply {
                    soTimeout = TIMEOUT_MS
                }
            }
        }
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion {
            runCatching { server.close() }
        }

        // Keep process unfrozen while user completes sign-in in the system browser
        OAuthKeepAliveService.start(context)

        try {
            val redirectUri = "http://$redirectHost:${server.localPort}$callbackPath"
            val authUrl = MicrosoftAuthClient.buildAuthorizeUrl(
                clientId = cleanClientId,
                redirectUri = redirectUri,
                pkce = pkce
            )

            withContext(Dispatchers.Main) {
                onStage("正在拉起浏览器登录页，请完成微软账户登录...")
                launchAuthBrowser(context, authUrl)
            }

            val authCode = waitForCallbackCode(context, server, pkce.state)
            return MicrosoftAuthClient.authenticateWithAuthCode(
                clientId = cleanClientId,
                code = authCode,
                redirectUri = redirectUri,
                codeVerifier = pkce.codeVerifier,
                onStage = onStage
            )
        } finally {
            OAuthKeepAliveService.stop(context)
            cancelHandle.dispose()
            runCatching { server.close() }
        }
    }

    private suspend fun waitForCallbackCode(
        context: Context,
        server: ServerSocket,
        expectedState: String
    ): String = coroutineScope {
        val result = CompletableDeferred<String>()
        val acceptJob = launch(Dispatchers.IO) {
            val deadline = System.currentTimeMillis() + TIMEOUT_MS
            try {
                while (!result.isCompleted) {
                    currentCoroutineContext().ensureActive()
                    val remaining = (deadline - System.currentTimeMillis()).toInt()
                    if (remaining <= 0) {
                        result.completeExceptionally(IllegalStateException("等待浏览器回调超时，请重试"))
                        break
                    }
                    server.soTimeout = remaining
                    val socket = try {
                        server.accept()
                    } catch (e: SocketTimeoutException) {
                        result.completeExceptionally(IllegalStateException("等待浏览器回调超时，请重试", e))
                        break
                    } catch (e: SocketException) {
                        if (!result.isCompleted) {
                            currentCoroutineContext().ensureActive()
                            result.completeExceptionally(IllegalStateException("本地回调监听已中断", e))
                        }
                        break
                    }

                    // Handle each connection concurrently so Chrome's idle preconnect sockets never block /callback
                    launch(Dispatchers.IO) {
                        handleClientSocket(context, socket, expectedState, result, server)
                    }
                }
            } finally {
                runCatching { server.close() }
            }
        }

        try {
            result.await()
        } finally {
            runCatching { server.close() }
            acceptJob.cancel()
        }
    }

    private fun handleClientSocket(
        context: Context,
        client: Socket,
        expectedState: String,
        result: CompletableDeferred<String>,
        server: ServerSocket
    ) {
        client.use { sock ->
            try {
                if (!sock.inetAddress.isLoopbackAddress) {
                    return
                }
                sock.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                val requestLine = reader.readLine()
                if (requestLine.isNullOrBlank()) {
                    // Chrome speculative preconnect closed without sending a request; ignore safely
                    return
                }
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }

                val target = requestLine.split(" ").getOrNull(1).orEmpty()
                val path = target.substringBefore('?')
                if (path != callbackPath) {
                    writeHttpResponse(sock, 404, "Not Found", "<h1>404 Not Found</h1>")
                    return
                }

                val params = parseQuery(target.substringAfter('?', ""))
                val error = params["error"]
                if (!error.isNullOrBlank()) {
                    val desc = params["error_description"] ?: error
                    writeHttpResponse(
                        sock,
                        200,
                        "OK",
                        buildResultHtml("登录未完成", "微软返回错误：$desc。请返回 ModernCraftLauncher 重试。")
                    )
                    result.completeExceptionally(IllegalStateException("微软登录取消或失败: $desc"))
                    runCatching { server.close() }
                    return
                }

                val state = params["state"]
                if (state != expectedState) {
                    writeHttpResponse(
                        sock,
                        400,
                        "Bad Request",
                        buildResultHtml("校验失败", "OAuth state 校验不匹配，请返回启动器重新登录。")
                    )
                    result.completeExceptionally(IllegalStateException("OAuth state 校验失败"))
                    runCatching { server.close() }
                    return
                }

                val code = params["code"]
                if (code.isNullOrBlank()) {
                    writeHttpResponse(
                        sock,
                        400,
                        "Bad Request",
                        buildResultHtml("缺少授权码", "回调未携带 code 参数，请返回启动器重试。")
                    )
                    result.completeExceptionally(IllegalStateException("微软回调缺少授权码"))
                    runCatching { server.close() }
                    return
                }

                writeHttpResponse(
                    sock,
                    200,
                    "OK",
                    buildResultHtml("登录授权成功", "已收到微软授权，请切换回 ModernCraftLauncher 完成登录。")
                )
                if (result.complete(code)) {
                    runCatching { server.close() }
                    bringLauncherToFront(context)
                }
            } catch (_: SocketTimeoutException) {
                // Idle preconnect socket timed out; ignore so real callback can proceed
            } catch (_: Exception) {
                // Ignore malformed/aborted auxiliary browser connections
            }
        }
    }

    private fun launchAuthBrowser(context: Context, authUrl: String) {
        val uri = Uri.parse(authUrl)
        val activity = context.findActivity()
        val initialHeightPx = (getWindowHeightPx(activity ?: context) * PARTIAL_TAB_HEIGHT_RATIO)
            .toInt()
            .coerceAtLeast(1)

        val customTabIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            val sessionBundle = Bundle().apply {
                putBinder(EXTRA_CUSTOM_TABS_SESSION, null)
            }
            putExtras(sessionBundle)
            putExtra(EXTRA_CUSTOM_TABS_TITLE_VISIBILITY, SHOW_PAGE_TITLE)
            putExtra(EXTRA_CUSTOM_TABS_SHARE_STATE, SHARE_STATE_OFF)
            putExtra(EXTRA_CUSTOM_TABS_ENABLE_INSTANT_APPS, true)
            putExtra(EXTRA_INITIAL_ACTIVITY_HEIGHT_PX, initialHeightPx)
            putExtra(EXTRA_ACTIVITY_HEIGHT_RESIZE_BEHAVIOR, ACTIVITY_HEIGHT_ADJUSTABLE)
            putExtra(EXTRA_TOOLBAR_CORNER_RADIUS_DP, 16)
        }

        if (activity != null) {
            try {
                // Partial Custom Tabs requires startActivityForResult so the browser can verify caller
                @Suppress("DEPRECATION")
                activity.startActivityForResult(customTabIntent, REQUEST_CODE_OAUTH_CUSTOM_TAB)
                return
            } catch (_: Exception) {
                // Fall through to standard ACTION_VIEW fallback below
            }
        }

        val fallbackIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(fallbackIntent)
        } catch (e: Exception) {
            throw IllegalStateException("无法打开系统默认浏览器: ${e.message}", e)
        }
    }

    private fun getWindowHeightPx(context: Context): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && context is Activity) {
            return context.windowManager.currentWindowMetrics.bounds.height()
        }
        return context.resources.displayMetrics.heightPixels
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    private fun bringLauncherToFront(context: Context) {
        runCatching {
            val intent = Intent(context.applicationContext, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            }
            context.applicationContext.startActivity(intent)
        }
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        for (pair in query.split("&")) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val rawKey = if (idx >= 0) pair.substring(0, idx) else pair
            val rawVal = if (idx >= 0) pair.substring(idx + 1) else ""
            val key = URLDecoder.decode(rawKey, StandardCharsets.UTF_8.name())
            val value = URLDecoder.decode(rawVal, StandardCharsets.UTF_8.name())
            result[key] = value
        }
        return result
    }

    private fun writeHttpResponse(
        socket: Socket,
        statusCode: Int,
        statusText: String,
        htmlBody: String
    ) {
        val bodyBytes = htmlBody.toByteArray(StandardCharsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $statusCode $statusText\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        runCatching {
            val out = socket.getOutputStream()
            out.write(header)
            out.write(bodyBytes)
            out.flush()
        }
    }

    private fun buildResultHtml(title: String, message: String): String = """
        <!DOCTYPE html>
        <html lang="zh-CN">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1" />
          <title>$title - ModernCraftLauncher</title>
          <style>
            body { font-family: system-ui, -apple-system, sans-serif; background: #121316; color: #e6e8ec;
                   display: flex; align-items: center; justify-content: center; min-height: 100vh; margin: 0; padding: 24px; }
            .card { background: #1d2026; border-radius: 20px; padding: 28px 24px; max-width: 420px; text-align: center; }
            h1 { font-size: 20px; margin: 0 0 12px; }
            p { font-size: 14px; color: #b5bcc9; line-height: 1.6; margin: 0; }
          </style>
        </head>
        <body>
          <div class="card">
            <h1>$title</h1>
            <p>$message</p>
          </div>
        </body>
        </html>
    """.trimIndent()
}
