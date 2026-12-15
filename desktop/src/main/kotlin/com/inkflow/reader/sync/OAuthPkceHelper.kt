package com.inkflow.reader.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class OAuthTokenResult(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMs: Long
)

data class PendingOAuthSession(
    val provider: CloudProviderType,
    val codeVerifier: String,
    val state: String,
    val redirectUri: String,
    val clientId: String,
    val clientSecret: String,
    val tenantId: String,
    val authUrl: String,
    val deferredCode: CompletableDeferred<Result<String>>
)

object OAuthPkceHelper {

    private const val GOOGLE_AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
    private const val GOOGLE_TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
    private const val GOOGLE_DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    private const val ONEDRIVE_SCOPE = "offline_access Files.ReadWrite"

    @Volatile
    private var activeSession: PendingOAuthSession? = null

    @Volatile
    private var activeServerSocket: ServerSocket? = null

    private fun buildUrlWithParams(base: String, params: Map<String, String>): String {
        val query = params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        return "$base?$query"
    }

    fun createGoogleSession(config: GoogleDriveConfig): PendingOAuthSession {
        cancelActiveSession()
        val client = config.resolveClient()
        val verifier = generateCodeVerifier()
        val challenge = generateCodeChallenge(verifier)
        val state = generateRandomState()
        val redirect = config.redirectUri.trim().ifBlank { "http://127.0.0.1:48123/callback" }

        val authUrl = buildUrlWithParams(
            GOOGLE_AUTH_ENDPOINT,
            linkedMapOf(
                "client_id" to client.clientId,
                "redirect_uri" to redirect,
                "response_type" to "code",
                "scope" to GOOGLE_DRIVE_SCOPE,
                "access_type" to "offline",
                "prompt" to "consent",
                "code_challenge" to challenge,
                "code_challenge_method" to "S256",
                "state" to state
            )
        )

        return PendingOAuthSession(
            provider = CloudProviderType.GOOGLE_DRIVE,
            codeVerifier = verifier,
            state = state,
            redirectUri = redirect,
            clientId = client.clientId,
            clientSecret = client.clientSecret,
            tenantId = "",
            authUrl = authUrl,
            deferredCode = CompletableDeferred()
        ).also { activeSession = it }
    }

    fun createOneDriveSession(config: OneDriveConfig): PendingOAuthSession {
        cancelActiveSession()
        val verifier = generateCodeVerifier()
        val challenge = generateCodeChallenge(verifier)
        val state = generateRandomState()
        val tenant = config.tenantId.trim().ifBlank { "common" }
        val redirect = config.redirectUri.trim().ifBlank { "http://localhost:48123/callback" }

        val authUrl = buildUrlWithParams(
            "https://login.microsoftonline.com/$tenant/oauth2/v2.0/authorize",
            linkedMapOf(
                "client_id" to config.clientId.trim(),
                "redirect_uri" to redirect,
                "response_type" to "code",
                "response_mode" to "query",
                "scope" to ONEDRIVE_SCOPE,
                "code_challenge" to challenge,
                "code_challenge_method" to "S256",
                "state" to state
            )
        )

        return PendingOAuthSession(
            provider = CloudProviderType.ONEDRIVE,
            codeVerifier = verifier,
            state = state,
            redirectUri = redirect,
            clientId = config.clientId.trim(),
            clientSecret = "",
            tenantId = tenant,
            authUrl = authUrl,
            deferredCode = CompletableDeferred()
        ).also { activeSession = it }
    }

    fun cancelActiveSession() {
        runCatching { activeServerSocket?.close() }
        activeServerSocket = null
        activeSession?.deferredCode?.cancel()
        activeSession = null
    }

    fun submitManualCallbackUrlOrCode(rawInput: String): Boolean {
        val session = activeSession ?: return false
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return false
        val query = if (trimmed.contains('?')) trimmed.substringAfter('?') else trimmed
        val params = parseQueryParams(query)
        val err = params["error"]
        if (!err.isNullOrBlank()) {
            session.deferredCode.complete(Result.failure(IllegalStateException("授權遭拒：$err ${params["error_description"].orEmpty()}".trim())))
            runCatching { activeServerSocket?.close() }
            return true
        }
        val code = params["code"] ?: trimmed.takeIf { !it.contains("://") && !it.contains('&') }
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
        val parsedUri = runCatching { URI(session.redirectUri) }.getOrNull()
        val isLoopback = parsedUri != null &&
            parsedUri.scheme.equals("http", ignoreCase = true) &&
            (parsedUri.host == "127.0.0.1" || parsedUri.host.equals("localhost", ignoreCase = true))

        val codeResult: Result<String> = if (isLoopback) {
            val port = parsedUri!!.port.takeIf { it in 1024..65535 } ?: 48123
            listenLoopbackCallback(port, session)
        } else {
            withTimeoutOrNull(240_000L) {
                session.deferredCode.await()
            } ?: Result.failure(IllegalStateException("等待授權逾時，請重試"))
        }

        if (activeSession === session) {
            activeSession = null
        }

        val authCode = codeResult.getOrElse { return@withContext Result.failure(it) }
        exchangeCodeForTokens(session, authCode)
    }

    private fun listenLoopbackCallback(port: Int, session: PendingOAuthSession): Result<String> {
        return runCatching {
            val server = ServerSocket(port, 4, InetAddress.getByName("127.0.0.1")).apply {
                reuseAddress = true
                soTimeout = 180_000
            }
            activeServerSocket = server
            try {
                while (true) {
                    if (session.deferredCode.isCompleted) {
                        return@runCatching kotlinx.coroutines.runBlocking { session.deferredCode.await().getOrThrow() }
                    }
                    val socket = server.accept()
                    socket.use { client ->
                        client.soTimeout = 5000
                        val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
                        val requestLine = reader.readLine() ?: return@use
                        val parts = requestLine.split(" ")
                        if (parts.size < 2) return@use
                        val target = parts[1]
                        if (target.startsWith("/favicon.ico")) {
                            client.getOutputStream().write("HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n".toByteArray())
                            return@use
                        }

                        val query = target.substringAfter('?', "")
                        val params = parseQueryParams(query)
                        val err = params["error"]
                        val code = params["code"]
                        val state = params["state"]

                        val htmlBody = if (!err.isNullOrBlank()) {
                            "<!DOCTYPE html><html><head><meta charset=\"utf-8\"></head>" +
                                "<body style=\"font-family:sans-serif;text-align:center;padding:48px;\"><h2>授權未完成</h2><p>$err</p><p>請切回 Readify 視窗。</p></body></html>"
                        } else {
                            "<!DOCTYPE html><html><head><meta charset=\"utf-8\"></head>" +
                                "<body style=\"font-family:sans-serif;text-align:center;padding:48px;\"><h2>授權成功！</h2><p>已取得存取權杖，您可以關閉此分頁並切回 <b>Readify PC 版</b>。</p></body></html>"
                        }
                        val bodyBytes = htmlBody.toByteArray(Charsets.UTF_8)
                        val response = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bodyBytes.size}\r\nConnection: close\r\n\r\n"
                        client.getOutputStream().write(response.toByteArray(Charsets.UTF_8))
                        client.getOutputStream().write(bodyBytes)
                        client.getOutputStream().flush()

                        if (!err.isNullOrBlank()) {
                            throw IllegalStateException("授權遭拒：$err ${params["error_description"].orEmpty()}".trim())
                        }
                        if (state != null && state != session.state) {
                            throw IllegalStateException("OAuth state 驗證不符")
                        }
                        if (code.isNullOrBlank()) {
                            throw IllegalStateException("回呼網址中未包含授權碼 (code)")
                        }
                        return@runCatching code
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                throw IllegalStateException("未收到授權回呼")
            } catch (e: Exception) {
                if (session.deferredCode.isCompleted) {
                    return@runCatching kotlinx.coroutines.runBlocking { session.deferredCode.await().getOrThrow() }
                }
                throw e
            } finally {
                runCatching { server.close() }
                if (activeServerSocket === server) activeServerSocket = null
            }
        }
    }

    private fun exchangeCodeForTokens(session: PendingOAuthSession, code: String): Result<OAuthTokenResult> {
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

        return postTokenRequest(tokenUrl, params, fallbackRefreshToken = "")
    }

    suspend fun refreshGoogleToken(config: GoogleDriveConfig): Result<OAuthTokenResult> = withContext(Dispatchers.IO) {
        if (config.refreshToken.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Google Drive 缺少 Refresh Token，請重新授權登入"))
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
            return@withContext Result.failure(IllegalStateException("OneDrive 缺少 Refresh Token，請重新授權登入"))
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

    private fun postTokenRequest(
        tokenUrl: String,
        params: Map<String, String>,
        fallbackRefreshToken: String
    ): Result<OAuthTokenResult> {
        return runCatching {
            val conn = (URI.create(tokenUrl).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
            }
            try {
                val payload = SyncHttpUtils.formEncode(params)
                conn.outputStream.use { it.write(payload) }
                val code = conn.responseCode
                val body = SyncHttpUtils.readResponseText(conn)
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
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (pair in query.split("&")) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                val v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                map[k] = v
            }
        }
        return map
    }

    private fun generateCodeVerifier(): String {
        val bytes = ByteArray(48)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun generateCodeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    private fun generateRandomState(): String {
        val bytes = ByteArray(18)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
