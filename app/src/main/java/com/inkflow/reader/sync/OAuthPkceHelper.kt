package com.inkflow.reader.sync

import android.net.Uri
import android.util.Base64
import com.inkflow.reader.data.AppRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

data class OAuthTokenResult(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMs: Long
)

sealed interface OAuthFlowState {
    data object Idle : OAuthFlowState
    data class WaitingBrowser(
        val provider: CloudProviderType,
        val authUrl: String,
        val isLoopback: Boolean
    ) : OAuthFlowState
    data class ExchangingToken(val provider: CloudProviderType) : OAuthFlowState
    data class Succeeded(
        val provider: CloudProviderType,
        val message: String,
        val timestampMs: Long = System.currentTimeMillis()
    ) : OAuthFlowState
    data class Failed(
        val provider: CloudProviderType,
        val message: String,
        val timestampMs: Long = System.currentTimeMillis()
    ) : OAuthFlowState
}

data class PendingOAuthSession(
    val provider: CloudProviderType,
    val codeVerifier: String,
    val state: String,
    val redirectUri: String,
    val clientId: String,
    val clientSecret: String,
    val tenantId: String,
    val existingRefreshToken: String,
    val authUrl: String,
    val deferredCode: CompletableDeferred<Result<String>>,
    internal val preboundServer: ServerSocket? = null,
    internal val loopbackPort: Int = 0
)

object OAuthPkceHelper {

    private const val GOOGLE_AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
    private const val GOOGLE_TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
    private const val GOOGLE_DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    private const val ONEDRIVE_SCOPE = "offline_access Files.ReadWrite"
    private const val APP_PACKAGE = "com.inkflow.reader"
    private const val APP_DONE_URI = "com.inkflow.reader://oauth/done"

    private val oauthScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _flowState = MutableStateFlow<OAuthFlowState>(OAuthFlowState.Idle)
    val flowState: StateFlow<OAuthFlowState> = _flowState.asStateFlow()

    @Volatile
    private var activeSession: PendingOAuthSession? = null

    @Volatile
    private var activeServerSocket: ServerSocket? = null

    @Volatile
    private var activeFlowJob: Job? = null

    fun clearFinishedState() {
        val cur = _flowState.value
        if (cur is OAuthFlowState.Succeeded || cur is OAuthFlowState.Failed) {
            _flowState.value = OAuthFlowState.Idle
        }
    }

    suspend fun startGoogleAuth(
        repository: AppRepository,
        currentConfig: CloudSyncConfig
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val gd = currentConfig.googleDrive
            if (gd.resolveClient().clientId.isBlank()) {
                throw IllegalArgumentException("請先填寫 Google OAuth Client ID")
            }
            repository.saveCloudSyncConfig(currentConfig)
            val session = createGoogleSession(gd)
            launchBackgroundExchange(session, repository)
            session.authUrl
        }
    }

    suspend fun startOneDriveAuth(
        repository: AppRepository,
        currentConfig: CloudSyncConfig
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val od = currentConfig.oneDrive
            if (od.clientId.isBlank()) {
                throw IllegalArgumentException("請先填寫 OneDrive Client ID")
            }
            repository.saveCloudSyncConfig(currentConfig)
            val session = createOneDriveSession(od)
            launchBackgroundExchange(session, repository)
            session.authUrl
        }
    }

    private fun bindLoopbackServerIfNeeded(rawRedirect: String, defaultUri: String): Triple<String, ServerSocket?, Int> {
        val candidate = rawRedirect.trim().ifBlank { defaultUri }
        val parsed = Uri.parse(candidate)
        val isLoopback = parsed.scheme.equals("http", ignoreCase = true) &&
            (parsed.host == "127.0.0.1" || parsed.host.equals("localhost", ignoreCase = true))
        if (!isLoopback) {
            return Triple(candidate, null, 0)
        }

        val userSpecifiedCustomPort = rawRedirect.trim().isNotBlank() && parsed.port in 1024..65535 && parsed.port != 48123
        val preferredPort = parsed.port.takeIf { it in 1024..65535 } ?: 48123
        val bindAddr = InetAddress.getByName("127.0.0.1")

        val server = try {
            ServerSocket(preferredPort, 16, bindAddr).apply {
                reuseAddress = true
                soTimeout = 240_000
            }
        } catch (err: Exception) {
            if (userSpecifiedCustomPort) throw err
            ServerSocket(0, 16, bindAddr).apply {
                reuseAddress = true
                soTimeout = 240_000
            }
        }

        val actualPort = server.localPort
        val pathPart = parsed.path?.takeIf { it.isNotEmpty() } ?: "/callback"
        val hostPart = if (parsed.host.equals("localhost", ignoreCase = true)) "localhost" else "127.0.0.1"
        val finalRedirect = "http://$hostPart:$actualPort$pathPart"
        activeServerSocket = server
        return Triple(finalRedirect, server, actualPort)
    }

    fun createGoogleSession(config: GoogleDriveConfig): PendingOAuthSession {
        cancelActiveSession(resetState = false)
        val client = config.resolveClient()
        val verifier = generateCodeVerifier()
        val challenge = generateCodeChallenge(verifier)
        val state = generateRandomState()
        val (redirect, preboundServer, port) = bindLoopbackServerIfNeeded(
            rawRedirect = config.redirectUri,
            defaultUri = "http://127.0.0.1:48123/callback"
        )

        val authUrl = Uri.parse(GOOGLE_AUTH_ENDPOINT).buildUpon()
            .appendQueryParameter("client_id", client.clientId)
            .appendQueryParameter("redirect_uri", redirect)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", GOOGLE_DRIVE_SCOPE)
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "select_account consent")
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .build()
            .toString()

        return PendingOAuthSession(
            provider = CloudProviderType.GOOGLE_DRIVE,
            codeVerifier = verifier,
            state = state,
            redirectUri = redirect,
            clientId = client.clientId,
            clientSecret = client.clientSecret,
            tenantId = "",
            existingRefreshToken = config.refreshToken.trim(),
            authUrl = authUrl,
            deferredCode = CompletableDeferred(),
            preboundServer = preboundServer,
            loopbackPort = port
        ).also { activeSession = it }
    }

    fun createOneDriveSession(config: OneDriveConfig): PendingOAuthSession {
        cancelActiveSession(resetState = false)
        val verifier = generateCodeVerifier()
        val challenge = generateCodeChallenge(verifier)
        val state = generateRandomState()
        val tenant = config.tenantId.trim().ifBlank { "common" }
        val (redirect, preboundServer, port) = bindLoopbackServerIfNeeded(
            rawRedirect = config.redirectUri,
            defaultUri = "com.inkflow.reader://oauth/onedrive"
        )

        val authUrl = Uri.parse("https://login.microsoftonline.com/$tenant/oauth2/v2.0/authorize").buildUpon()
            .appendQueryParameter("client_id", config.clientId.trim())
            .appendQueryParameter("redirect_uri", redirect)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("response_mode", "query")
            .appendQueryParameter("scope", ONEDRIVE_SCOPE)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .build()
            .toString()

        return PendingOAuthSession(
            provider = CloudProviderType.ONEDRIVE,
            codeVerifier = verifier,
            state = state,
            redirectUri = redirect,
            clientId = config.clientId.trim(),
            clientSecret = "",
            tenantId = tenant,
            existingRefreshToken = config.refreshToken.trim(),
            authUrl = authUrl,
            deferredCode = CompletableDeferred(),
            preboundServer = preboundServer,
            loopbackPort = port
        ).also { activeSession = it }
    }

    private fun launchBackgroundExchange(session: PendingOAuthSession, repository: AppRepository) {
        val isLoopback = session.preboundServer != null
        _flowState.value = OAuthFlowState.WaitingBrowser(
            provider = session.provider,
            authUrl = session.authUrl,
            isLoopback = isLoopback
        )

        activeFlowJob = oauthScope.launch {
            val res = awaitAndExchangeToken(session)
            res.onSuccess { token ->
                val latest = repository.loadCloudSyncConfig()
                val updated = when (session.provider) {
                    CloudProviderType.GOOGLE_DRIVE -> {
                        val mergedRefresh = token.refreshToken.ifBlank { latest.googleDrive.refreshToken.trim() }
                        latest.copy(
                            activeProvider = CloudProviderType.GOOGLE_DRIVE,
                            googleDrive = latest.googleDrive.copy(
                                accessToken = token.accessToken,
                                refreshToken = mergedRefresh,
                                tokenExpiresAtMs = token.expiresAtMs
                            )
                        )
                    }
                    CloudProviderType.ONEDRIVE -> {
                        val mergedRefresh = token.refreshToken.ifBlank { latest.oneDrive.refreshToken.trim() }
                        latest.copy(
                            activeProvider = CloudProviderType.ONEDRIVE,
                            oneDrive = latest.oneDrive.copy(
                                accessToken = token.accessToken,
                                refreshToken = mergedRefresh,
                                tokenExpiresAtMs = token.expiresAtMs
                            )
                        )
                    }
                    CloudProviderType.WEBDAV -> latest
                }
                repository.saveCloudSyncConfig(updated)

                val hasRefresh = when (session.provider) {
                    CloudProviderType.GOOGLE_DRIVE -> updated.googleDrive.refreshToken.isNotBlank()
                    CloudProviderType.ONEDRIVE -> updated.oneDrive.refreshToken.isNotBlank()
                    CloudProviderType.WEBDAV -> true
                }
                val label = session.provider.label
                val msg = if (hasRefresh) {
                    "$label 授權成功！已取得長期存取與刷新權杖，現在可點「測試連線」或「立即雙向同步」。"
                } else {
                    "$label 已登入（但本次未收到 Refresh Token，約 1 小時後可能需至 Google 帳戶移除舊授權再重登）。"
                }
                _flowState.value = OAuthFlowState.Succeeded(session.provider, msg)
            }.onFailure { err ->
                if (err !is kotlinx.coroutines.CancellationException) {
                    _flowState.value = OAuthFlowState.Failed(
                        provider = session.provider,
                        message = "${session.provider.label} 授權失敗：${err.message}"
                    )
                }
            }
        }
    }

    fun cancelActiveSession(resetState: Boolean = true) {
        activeFlowJob?.cancel()
        activeFlowJob = null
        runCatching { activeServerSocket?.close() }
        activeServerSocket = null
        activeSession?.deferredCode?.cancel()
        activeSession = null
        if (resetState) {
            _flowState.value = OAuthFlowState.Idle
        }
    }

    fun handleRedirectUri(uri: Uri): Boolean {
        if (uri.scheme.equals(APP_PACKAGE, ignoreCase = true) &&
            uri.host.equals("oauth", ignoreCase = true) &&
            uri.path?.startsWith("/done") == true
        ) {
            // Auto-return bounce URI after loopback callback already captured the code
            return true
        }

        val session = activeSession ?: return false
        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            val desc = uri.getQueryParameter("error_description").orEmpty()
            session.deferredCode.complete(Result.failure(IllegalStateException("授權遭拒：$error $desc".trim())))
            return true
        }
        val returnedState = uri.getQueryParameter("state")
        val code = uri.getQueryParameter("code")
        if (code.isNullOrBlank()) return false
        if (returnedState != null && returnedState != session.state) {
            session.deferredCode.complete(Result.failure(IllegalStateException("OAuth state 驗證不符，已中止授權")))
            return true
        }
        session.deferredCode.complete(Result.success(code))
        return true
    }

    fun submitManualCallbackUrlOrCode(rawInput: String): Boolean {
        val session = activeSession ?: return false
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return false
        val query = if (trimmed.contains('?')) trimmed.substringAfter('?').substringBefore('#') else trimmed
        val params = parseQueryParams(query)
        val err = params["error"]
        if (!err.isNullOrBlank()) {
            session.deferredCode.complete(
                Result.failure(IllegalStateException("授權遭拒：$err ${params["error_description"].orEmpty()}".trim()))
            )
            runCatching { activeServerSocket?.close() }
            return true
        }
        val code = params["code"] ?: trimmed.takeIf { !it.contains("://") && !it.contains('&') && it.length >= 10 }
        if (code.isNullOrBlank()) return false
        val returnedState = params["state"]
        if (returnedState != null && returnedState != session.state) {
            session.deferredCode.complete(Result.failure(IllegalStateException("OAuth state 驗證不符，已中止授權")))
            runCatching { activeServerSocket?.close() }
            return true
        }
        session.deferredCode.complete(Result.success(code))
        runCatching { activeServerSocket?.close() }
        return true
    }

    suspend fun awaitAndExchangeToken(session: PendingOAuthSession): Result<OAuthTokenResult> = withContext(Dispatchers.IO) {
        val parsedRedirect = Uri.parse(session.redirectUri)
        val isLoopback = session.preboundServer != null || (
            parsedRedirect.scheme.equals("http", ignoreCase = true) &&
                (parsedRedirect.host == "127.0.0.1" || parsedRedirect.host.equals("localhost", ignoreCase = true))
            )

        if (isLoopback) {
            val port = session.loopbackPort.takeIf { it > 0 }
                ?: parsedRedirect.port.takeIf { it in 1024..65535 }
                ?: 48123
            startLoopbackAcceptLoop(session.preboundServer, port, session)
        }

        val codeResult: Result<String> = withTimeoutOrNull(240_000L) {
            session.deferredCode.await()
        } ?: Result.failure(IllegalStateException("等待瀏覽器回傳授權逾時（超過 4 分鐘），請重試"))

        if (activeSession === session) {
            activeSession = null
        }

        val authCode = codeResult.getOrElse { return@withContext Result.failure(it) }
        _flowState.value = OAuthFlowState.ExchangingToken(session.provider)
        exchangeCodeForTokens(session, authCode)
    }

    private fun startLoopbackAcceptLoop(
        prebound: ServerSocket?,
        port: Int,
        session: PendingOAuthSession
    ) {
        oauthScope.launch {
            val server = try {
                prebound ?: ServerSocket(port, 16, InetAddress.getByName("127.0.0.1")).apply {
                    reuseAddress = true
                    soTimeout = 240_000
                }.also { activeServerSocket = it }
            } catch (err: Exception) {
                if (!session.deferredCode.isCompleted) {
                    session.deferredCode.complete(Result.failure(IllegalStateException("無法啟動本機回呼連接埠 ($port)：${err.message}", err)))
                }
                return@launch
            }

            // Close server automatically 15s after deferredCode finishes (leaving time to serve /done fallback page if needed)
            oauthScope.launch {
                runCatching { session.deferredCode.await() }
                delay(15_000L)
                runCatching { server.close() }
                if (activeServerSocket === server) activeServerSocket = null
            }

            try {
                while (!server.isClosed) {
                    val client = try {
                        server.accept()
                    } catch (_: Exception) {
                        break
                    }
                    // Handle each browser socket concurrently so Chrome preconnect sockets never block or crash the server
                    oauthScope.launch {
                        handleLoopbackClient(client, server.localPort, session)
                    }
                }
            } finally {
                runCatching { server.close() }
                if (activeServerSocket === server) activeServerSocket = null
            }
        }
    }

    private fun handleLoopbackClient(client: Socket, actualPort: Int, session: PendingOAuthSession) {
        runCatching {
            client.use { sock ->
                sock.soTimeout = 8_000
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                val requestLine = reader.readLine() ?: return@use
                val parts = requestLine.split(" ")
                if (parts.size < 2) return@use
                val target = parts[1]

                var userAgent = ""
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("User-Agent:", ignoreCase = true)) {
                        userAgent = line.substringAfter(':').trim()
                    }
                }

                val out = sock.getOutputStream()
                if (target.startsWith("/favicon.ico")) {
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.UTF_8))
                    out.flush()
                    return@use
                }

                val fallbackPageUrl = "http://127.0.0.1:$actualPort/done"
                val encodedFallback = URLEncoder.encode(fallbackPageUrl, "UTF-8")
                val intentReturnUri = "intent://oauth/done#Intent;scheme=$APP_PACKAGE;package=$APP_PACKAGE;S.browser_fallback_url=$encodedFallback;end"

                if (target.startsWith("/done")) {
                    val doneHtml = buildReturnHtml(
                        isError = false,
                        detail = "Google / OneDrive 權杖正在背景自動儲存，請點下方按鈕返回 Readify。",
                        intentReturnUri = intentReturnUri
                    )
                    writeHtmlResponse(out, 200, "OK", doneHtml, extraHeaders = emptyMap())
                    return@use
                }

                val query = target.substringAfter('?', "")
                val params = parseQueryParams(query)
                val err = params["error"]
                val code = params["code"]
                val state = params["state"]

                if (!err.isNullOrBlank()) {
                    val desc = params["error_description"].orEmpty()
                    session.deferredCode.complete(
                        Result.failure(IllegalStateException("授權遭拒：$err $desc".trim()))
                    )
                    val errHtml = buildReturnHtml(
                        isError = true,
                        detail = "$err $desc".trim(),
                        intentReturnUri = intentReturnUri
                    )
                    writeHtmlResponse(out, 200, "OK", errHtml, extraHeaders = emptyMap())
                    return@use
                }

                if (!code.isNullOrBlank()) {
                    if (state != null && state != session.state) {
                        session.deferredCode.complete(
                            Result.failure(IllegalStateException("OAuth state 驗證不符，請重試"))
                        )
                        val errHtml = buildReturnHtml(
                            isError = true,
                            detail = "OAuth state 驗證不符",
                            intentReturnUri = intentReturnUri
                        )
                        writeHtmlResponse(out, 200, "OK", errHtml, extraHeaders = emptyMap())
                        return@use
                    }

                    // Capture code immediately BEFORE browser even processes the redirect!
                    session.deferredCode.complete(Result.success(code))

                    // Use HTTP 302 redirect back to Readify so the user gesture chain from Google's Allow button brings Readify straight to foreground
                    val isChromium = isChromiumFamily(userAgent)
                    val redirectLocation = if (isChromium) intentReturnUri else APP_DONE_URI
                    val okHtml = buildReturnHtml(
                        isError = false,
                        detail = "已完成授權！若未自動跳回，請點下方按鈕返回 Readify。",
                        intentReturnUri = intentReturnUri
                    )
                    writeHtmlResponse(
                        out = out,
                        statusCode = 302,
                        reason = "Found",
                        html = okHtml,
                        extraHeaders = mapOf("Location" to redirectLocation)
                    )
                    return@use
                }

                // Unknown path without code/error
                val waitHtml = buildReturnHtml(
                    isError = false,
                    detail = "可點下方按鈕返回 Readify。",
                    intentReturnUri = intentReturnUri
                )
                writeHtmlResponse(out, 200, "OK", waitHtml, extraHeaders = emptyMap())
            }
        }
    }

    private fun isChromiumFamily(ua: String): Boolean {
        if (ua.isBlank()) return false
        val lower = ua.lowercase()
        if (lower.contains("firefox") || lower.contains("fxios") || lower.contains("fennec")) {
            return false
        }
        return lower.contains("chrome/") ||
            lower.contains("chromium") ||
            lower.contains("samsungbrowser") ||
            lower.contains("edga") ||
            lower.contains("brave") ||
            lower.contains("opr/") ||
            lower.contains("miuibrowser") ||
            lower.contains("heytapbrowser") ||
            lower.contains("vivobrowser")
    }

    private fun buildReturnHtml(isError: Boolean, detail: String, intentReturnUri: String): String {
        val safeDetail = detail
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
        val title = if (isError) "授權未完成" else "授權成功！"
        val color = if (isError) "#B3261E" else "#1B6EF3"
        val autoScript = if (isError) "" else {
            "<script>" +
                "setTimeout(function(){ window.location.replace('$APP_DONE_URI'); }, 120);" +
                "</script>"
        }
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<title>Readify OAuth</title>$autoScript</head>" +
            "<body style=\"font-family:sans-serif;text-align:center;padding:36px 20px;background:#FAFAFA;color:#1F1F1F;\">" +
            "<h2 style=\"color:$color;margin-bottom:12px;\">$title</h2>" +
            "<p style=\"font-size:15px;line-height:1.5;color:#444;margin-bottom:28px;\">$safeDetail</p>" +
            "<p><a href=\"$intentReturnUri\" style=\"display:inline-block;padding:14px 28px;background:#1B6EF3;color:#FFF;text-decoration:none;border-radius:10px;font-weight:bold;font-size:16px;\">返回 Readify</a></p>" +
            "<p style=\"margin-top:16px;\"><a href=\"$APP_DONE_URI\" style=\"color:#1B6EF3;font-size:14px;\">備用連結：切回 Readify</a></p>" +
            "</body></html>"
    }

    private fun writeHtmlResponse(
        out: java.io.OutputStream,
        statusCode: Int,
        reason: String,
        html: String,
        extraHeaders: Map<String, String>
    ) {
        val bodyBytes = html.toByteArray(Charsets.UTF_8)
        val sb = StringBuilder()
        sb.append("HTTP/1.1 $statusCode $reason\r\n")
        for ((k, v) in extraHeaders) {
            sb.append("$k: $v\r\n")
        }
        sb.append("Content-Type: text/html; charset=utf-8\r\n")
        sb.append("Cache-Control: no-store, no-cache, must-revalidate\r\n")
        sb.append("Content-Length: ${bodyBytes.size}\r\n")
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.UTF_8))
        out.write(bodyBytes)
        out.flush()
    }

    private suspend fun exchangeCodeForTokens(
        session: PendingOAuthSession,
        code: String
    ): Result<OAuthTokenResult> {
        val tokenUrl = when (session.provider) {
            CloudProviderType.GOOGLE_DRIVE -> GOOGLE_TOKEN_ENDPOINT
            CloudProviderType.ONEDRIVE -> "https://login.microsoftonline.com/${session.tenantId}/oauth2/v2.0/token"
            CloudProviderType.WEBDAV -> return Result.failure(IllegalArgumentException("WebDAV 不使用 OAuth"))
        }

        val params = linkedMapOf(
            "grant_type" to "authorization_code",
            "client_id" to session.clientId,
            "code" to code,
            "redirect_uri" to session.redirectUri,
            "code_verifier" to session.codeVerifier
        )
        if (session.provider == CloudProviderType.GOOGLE_DRIVE && session.clientSecret.isNotBlank()) {
            params["client_secret"] = session.clientSecret
        }
        if (session.provider == CloudProviderType.ONEDRIVE) {
            params["scope"] = ONEDRIVE_SCOPE
        }

        return postTokenRequest(
            tokenUrl = tokenUrl,
            params = params,
            fallbackRefreshToken = session.existingRefreshToken
        )
    }

    suspend fun refreshGoogleToken(config: GoogleDriveConfig): Result<OAuthTokenResult> = withContext(Dispatchers.IO) {
        if (config.refreshToken.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Google Drive 存取權杖已到期且缺少 Refresh Token，請點「重新授權登入」完成重新授權")
            )
        }
        val client = config.resolveClient()
        val params = linkedMapOf(
            "grant_type" to "refresh_token",
            "client_id" to client.clientId,
            "refresh_token" to config.refreshToken.trim()
        )
        if (client.clientSecret.isNotBlank()) {
            params["client_secret"] = client.clientSecret
        }
        postTokenRequest(GOOGLE_TOKEN_ENDPOINT, params, fallbackRefreshToken = config.refreshToken.trim())
    }

    suspend fun refreshOneDriveToken(config: OneDriveConfig): Result<OAuthTokenResult> = withContext(Dispatchers.IO) {
        if (config.refreshToken.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("OneDrive 存取權杖已到期且缺少 Refresh Token，請點「重新授權登入」")
            )
        }
        val tenant = config.tenantId.trim().ifBlank { "common" }
        val url = "https://login.microsoftonline.com/$tenant/oauth2/v2.0/token"
        val params = linkedMapOf(
            "grant_type" to "refresh_token",
            "client_id" to config.clientId.trim(),
            "refresh_token" to config.refreshToken.trim(),
            "scope" to ONEDRIVE_SCOPE
        )
        postTokenRequest(url, params, fallbackRefreshToken = config.refreshToken.trim())
    }

    private suspend fun postTokenRequest(
        tokenUrl: String,
        params: Map<String, String>,
        fallbackRefreshToken: String
    ): Result<OAuthTokenResult> {
        return runCatching {
            val payload = SyncHttpUtils.formEncode(params)
            val formMediaType = "application/x-www-form-urlencoded; charset=UTF-8".toMediaTypeOrNull()

            val (code, body) = SyncHttpUtils.executeWithTlsRetry("OAuth 權杖交換") {
                val req = Request.Builder()
                    .url(tokenUrl)
                    .post(payload.toRequestBody(formMediaType))
                    .header("Accept", "application/json")
                    .build()
                SyncHttpUtils.httpClient.newCall(req).execute().use { resp ->
                    resp.code to (resp.body?.string().orEmpty())
                }
            }

            if (code !in 200..299) {
                val errMsg = runCatching {
                    val j = JSONObject(body)
                    "${j.optString("error")}: ${j.optString("error_description")}"
                }.getOrDefault(body.take(240))
                throw IllegalStateException("權杖交換失敗 (HTTP $code)：$errMsg")
            }
            val json = JSONObject(body)
            val accessToken = json.optString("access_token").trim()
            if (accessToken.isBlank()) {
                throw IllegalStateException("伺服器未回傳 access_token")
            }
            val refreshToken = json.optString("refresh_token").trim().ifBlank { fallbackRefreshToken }
            val expiresInSec = json.optLong("expires_in", 3600L)
            val expiresAtMs = System.currentTimeMillis() + expiresInSec * 1000L
            OAuthTokenResult(accessToken, refreshToken, expiresAtMs)
        }
    }

    internal fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (pair in query.split("&")) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = runCatching { URLDecoder.decode(pair.substring(0, eq), "UTF-8") }.getOrDefault(pair.substring(0, eq))
                val v = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrDefault(pair.substring(eq + 1))
                map[k] = v
            }
        }
        return map
    }

    private fun generateCodeVerifier(): String {
        val bytes = ByteArray(48)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun generateCodeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun generateRandomState(): String {
        val bytes = ByteArray(18)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
}
