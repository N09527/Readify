package com.inkflow.reader.sync

import kotlinx.coroutines.delay
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

interface CloudStorageClient {
    val providerType: CloudProviderType
    suspend fun testConnection(): Result<String>
    suspend fun ensureRootFolder(): Result<Unit>
    suspend fun listFiles(subFolder: String = ""): Result<List<RemoteFileEntry>>
    suspend fun downloadBytes(remotePath: String): Result<ByteArray?>
    suspend fun uploadBytes(remotePath: String, data: ByteArray, contentType: String = "application/octet-stream"): Result<Unit>
    suspend fun downloadFile(remotePath: String, destFile: File): Result<Boolean>
    suspend fun uploadFile(remotePath: String, sourceFile: File, contentType: String = "application/octet-stream"): Result<Unit>
    suspend fun deleteFile(remotePath: String): Result<Unit>
}

internal object SyncHttpUtils {

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectionPool(ConnectionPool(5, 2, TimeUnit.MINUTES))
            .build()
    }

    fun urlEncodeSegment(segment: String): String {
        return URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
    }

    fun urlEncodePath(path: String): String {
        return path.split("/")
            .filter { it.isNotEmpty() }
            .joinToString("/") { urlEncodeSegment(it) }
    }

    fun readResponseText(conn: HttpURLConnection): String {
        val stream: InputStream? = try {
            if (conn.responseCode in 200..399) conn.inputStream else conn.errorStream
        } catch (_: Exception) {
            conn.errorStream
        }
        return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
    }

    fun formEncode(params: Map<String, String>): ByteArray {
        val body = params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        return body.toByteArray(Charsets.UTF_8)
    }

    fun isCertificateFailure(err: Throwable): Boolean {
        var cur: Throwable? = err
        while (cur != null) {
            if (cur is SSLPeerUnverifiedException ||
                cur is CertPathValidatorException ||
                cur is CertificateException
            ) {
                return true
            }
            cur = cur.cause
        }
        return false
    }

    fun isTransientNetworkOrTlsError(err: Throwable): Boolean {
        if (isCertificateFailure(err)) return false
        var cur: Throwable? = err
        while (cur != null) {
            when (cur) {
                is SSLException,
                is SocketTimeoutException,
                is ConnectException,
                is SocketException,
                is EOFException,
                is UnknownHostException -> return true
                is InterruptedIOException -> {
                    // Thread interruption / coroutine cancellation should not be retried as network glitch
                    if (cur is SocketTimeoutException) return true
                }
            }
            cur = cur.cause
        }
        return false
    }

    suspend fun <T> executeWithTlsRetry(
        operationName: String,
        maxAttempts: Int = 4,
        block: (attempt: Int) -> T
    ): T {
        val backoffMs = longArrayOf(700L, 1_600L, 3_200L)
        var lastError: Throwable? = null
        for (attempt in 1..maxAttempts) {
            try {
                return block(attempt)
            } catch (err: Throwable) {
                if (err is kotlinx.coroutines.CancellationException) throw err
                lastError = err
                if (!isTransientNetworkOrTlsError(err) || attempt >= maxAttempts) {
                    throw wrapFriendlyNetworkException(operationName, err, attempt)
                }
                val waitMs = backoffMs.getOrElse(attempt - 1) { 3_200L }
                delay(waitMs)
            }
        }
        throw wrapFriendlyNetworkException(operationName, lastError ?: IllegalStateException("未知網路錯誤"), maxAttempts)
    }

    private fun wrapFriendlyNetworkException(operationName: String, err: Throwable, attempts: Int): Throwable {
        if (err is IllegalStateException || err is IllegalArgumentException) return err
        if (isCertificateFailure(err)) {
            return IllegalStateException(
                "$operationName 安全連線憑證驗證失敗（可能遭路由器／公共 Wi-Fi 攔截或伺服器憑證異常）：${err.message}",
                err
            )
        }
        if (err is SSLException) {
            val retryNote = if (attempts > 1) "（已自動重試 ${attempts} 次）" else ""
            return IllegalStateException(
                "$operationName TLS 安全連線中斷$retryNote：${err.message ?: err.javaClass.simpleName}",
                err
            )
        }
        if (err is SocketTimeoutException) {
            val retryNote = if (attempts > 1) "（已自動重試 ${attempts} 次）" else ""
            return IllegalStateException("$operationName 連線逾時$retryNote，請檢查 Wi-Fi 網路狀態後重試", err)
        }
        return err
    }
}
