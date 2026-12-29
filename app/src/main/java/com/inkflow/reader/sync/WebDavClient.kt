package com.inkflow.reader.sync

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import java.net.URLDecoder

class WebDavClient(private val config: WebDavConfig) : CloudStorageClient {

    override val providerType: CloudProviderType = CloudProviderType.WEBDAV

    private val baseUrl: String = config.serverUrl.trim().trimEnd('/')
    private val rootFolder: String = config.remoteFolder.trim().trim('/').ifBlank { "Readify" }

    private val httpClient by lazy {
        val baseHost = runCatching { URL(baseUrl).host.lowercase() }.getOrDefault("")
        SyncHttpUtils.httpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor { chain ->
                var req = chain.request()
                var resp = chain.proceed(req)
                var hops = 0
                while (resp.code in REDIRECT_CODES && hops < 5) {
                    val loc = resp.header("Location")?.takeIf { it.isNotBlank() } ?: break
                    val nextUrl = req.url.resolve(loc) ?: break
                    resp.close()
                    val builder = req.newBuilder().url(nextUrl)
                    if (nextUrl.host.lowercase() != baseHost) {
                        builder.removeHeader("Authorization")
                    } else {
                        authHeader()?.let { builder.header("Authorization", it) }
                    }
                    req = builder.build()
                    resp = chain.proceed(req)
                    hops++
                }
                resp
            }
            .build()
    }

    private fun authHeader(): String? {
        if (config.username.isBlank() && config.password.isBlank()) return null
        val raw = "${config.username}:${config.password}".toByteArray(Charsets.UTF_8)
        return "Basic " + Base64.encodeToString(raw, Base64.NO_WRAP)
    }

    private fun buildUrl(remotePath: String, trailingSlash: Boolean = false): String {
        val clean = remotePath.trim().trim('/')
        val folderEnc = SyncHttpUtils.urlEncodePath(rootFolder)
        val pathEnc = if (clean.isEmpty()) "" else "/" + SyncHttpUtils.urlEncodePath(clean)
        val suffix = if (trailingSlash) "/" else ""
        return "$baseUrl/$folderEnc$pathEnc$suffix"
    }

    private fun buildRequest(
        urlStr: String,
        method: String,
        body: RequestBody? = null,
        extraHeaders: Map<String, String> = emptyMap()
    ): Request {
        return Request.Builder()
            .url(urlStr)
            .method(method, body)
            .header("User-Agent", "Readify/1.7.1")
            .apply {
                authHeader()?.let { header("Authorization", it) }
                for ((k, v) in extraHeaders) {
                    header(k, v)
                }
            }
            .build()
    }

    override suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (baseUrl.isBlank()) throw IllegalArgumentException("請先填寫 WebDAV 伺服器網址")
            ensureRootFolder().getOrThrow()
            val files = listFiles("").getOrThrow()
            "WebDAV 連線成功！資料夾「$rootFolder」目前有 ${files.size} 個項目。"
        }
    }

    override suspend fun ensureRootFolder(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (baseUrl.isBlank()) throw IllegalArgumentException("WebDAV 伺服器網址為空")
            val segments = rootFolder.split("/").filter { it.isNotEmpty() }
            val accum = StringBuilder()
            for (seg in segments) {
                accum.append("/").append(SyncHttpUtils.urlEncodeSegment(seg))
                mkcol("$baseUrl$accum/")
            }
            mkcol(buildUrl("books", trailingSlash = true))
        }
    }

    override suspend fun listFiles(subFolder: String): Result<List<RemoteFileEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val targetUrl = buildUrl(subFolder, trailingSlash = true)
            val propfindXml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                "<d:propfind xmlns:d=\"DAV:\"><d:prop>" +
                "<d:displayname/><d:getcontentlength/><d:getlastmodified/><d:resourcetype/>" +
                "</d:prop></d:propfind>"
            val xmlMediaType = "application/xml; charset=utf-8".toMediaTypeOrNull()

            val (statusCode, bodyText) = SyncHttpUtils.executeWithTlsRetry("WebDAV 讀取目錄") {
                val req = buildRequest(
                    urlStr = targetUrl,
                    method = "PROPFIND",
                    body = propfindXml.toByteArray(Charsets.UTF_8).toRequestBody(xmlMediaType),
                    extraHeaders = mapOf("Depth" to "1")
                )
                httpClient.newCall(req).execute().use { resp ->
                    resp.code to (resp.body?.string().orEmpty())
                }
            }

            if (statusCode == 404) return@runCatching emptyList()
            if (statusCode !in 200..299) {
                throw IllegalStateException("PROPFIND 失敗 (HTTP $statusCode)：${bodyText.take(200)}")
            }

            parseListing(bodyText, targetUrl)
        }
    }

    override suspend fun downloadBytes(remotePath: String): Result<ByteArray?> = withContext(Dispatchers.IO) {
        runCatching {
            val url = buildUrl(remotePath)
            SyncHttpUtils.executeWithTlsRetry("WebDAV 下載") {
                val req = buildRequest(url, "GET")
                httpClient.newCall(req).execute().use { resp ->
                    when {
                        resp.code == 404 -> null
                        resp.code !in 200..299 -> {
                            val errBody = resp.body?.string().orEmpty().take(180)
                            throw IllegalStateException("WebDAV 下載失敗 (HTTP ${resp.code})：$errBody")
                        }
                        else -> resp.body?.bytes() ?: ByteArray(0)
                    }
                }
            }
        }
    }

    override suspend fun uploadBytes(remotePath: String, data: ByteArray, contentType: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val url = buildUrl(remotePath)
            val mediaType = contentType.toMediaTypeOrNull()
            SyncHttpUtils.executeWithTlsRetry("WebDAV 上傳") {
                val req = buildRequest(url, "PUT", data.toRequestBody(mediaType))
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.code !in 200..299) {
                        val errBody = resp.body?.string().orEmpty().take(180)
                        throw IllegalStateException("WebDAV 上傳失敗 (HTTP ${resp.code})：$errBody")
                    }
                }
            }
        }
    }

    override suspend fun downloadFile(remotePath: String, destFile: File): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val url = buildUrl(remotePath)
            val tmpFile = File(destFile.parentFile ?: destFile.absoluteFile.parentFile, "${destFile.name}.part")
            try {
                val downloaded = SyncHttpUtils.executeWithTlsRetry("WebDAV 下載檔案") {
                    val req = buildRequest(url, "GET")
                    httpClient.newCall(req).execute().use { resp ->
                        when {
                            resp.code == 404 -> false
                            resp.code !in 200..299 -> throw IllegalStateException("WebDAV 下載檔案失敗 (HTTP ${resp.code})")
                            else -> {
                                tmpFile.parentFile?.mkdirs()
                                val stream = resp.body?.byteStream()
                                    ?: throw IllegalStateException("WebDAV 回應內容為空")
                                stream.use { input ->
                                    FileOutputStream(tmpFile).use { output ->
                                        input.copyTo(output, bufferSize = 32 * 1024)
                                    }
                                }
                                true
                            }
                        }
                    }
                }
                if (downloaded) {
                    destFile.parentFile?.mkdirs()
                    if (destFile.exists()) destFile.delete()
                    if (!tmpFile.renameTo(destFile)) {
                        tmpFile.copyTo(destFile, overwrite = true)
                        tmpFile.delete()
                    }
                }
                downloaded
            } finally {
                if (tmpFile.exists()) tmpFile.delete()
            }
        }
    }

    override suspend fun uploadFile(remotePath: String, sourceFile: File, contentType: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val url = buildUrl(remotePath)
            val mediaType = contentType.toMediaTypeOrNull()
            val fileBody = object : RequestBody() {
                override fun contentType() = mediaType
                override fun contentLength(): Long = sourceFile.length()
                override fun writeTo(sink: BufferedSink) {
                    sourceFile.source().use { src ->
                        sink.writeAll(src)
                    }
                }
            }
            SyncHttpUtils.executeWithTlsRetry("WebDAV 上傳檔案") {
                val req = buildRequest(url, "PUT", fileBody)
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.code !in 200..299) {
                        val errBody = resp.body?.string().orEmpty().take(180)
                        throw IllegalStateException("WebDAV 上傳檔案失敗 (HTTP ${resp.code})：$errBody")
                    }
                }
            }
        }
    }

    override suspend fun deleteFile(remotePath: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val url = buildUrl(remotePath)
            SyncHttpUtils.executeWithTlsRetry("WebDAV 刪除") {
                val req = buildRequest(url, "DELETE")
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.code !in 200..299 && resp.code != 404) {
                        throw IllegalStateException("WebDAV 刪除失敗 (HTTP ${resp.code})")
                    }
                }
            }
        }
    }

    private suspend fun mkcol(urlStr: String) {
        val statusCode = SyncHttpUtils.executeWithTlsRetry<Int>("WebDAV 建立資料夾") {
            val req = buildRequest(urlStr, "MKCOL", body = null)
            httpClient.newCall(req).execute().use { resp -> resp.code }
        }
        if (statusCode in setOf(200, 201, 204, 405)) return
        if (statusCode == 401 || statusCode == 403) {
            throw IllegalStateException("WebDAV 帳密驗證失敗或無權限 (HTTP $statusCode)")
        }
        val xmlMediaType = "application/xml; charset=utf-8".toMediaTypeOrNull()
        val probeCode = SyncHttpUtils.executeWithTlsRetry<Int>("WebDAV 檢查資料夾") {
            val probeReq = buildRequest(
                urlStr = urlStr,
                method = "PROPFIND",
                body = ByteArray(0).toRequestBody(xmlMediaType),
                extraHeaders = mapOf("Depth" to "0")
            )
            httpClient.newCall(probeReq).execute().use { resp -> resp.code }
        }
        if (probeCode !in 200..299) {
            throw IllegalStateException("建立 WebDAV 資料夾失敗 (MKCOL HTTP $statusCode)")
        }
    }

    companion object {
        // Jsoup accepts anything, so an answer that was cut off is recognised by its missing end.
        private val LISTING_END = Regex("""</([\w.-]+:)?multistatus\s*>|<([\w.-]+:)?multistatus\b[^>]*/>""", RegexOption.IGNORE_CASE)

        /**
         * Reads the answer to a PROPFIND on the folder [targetUrl]. Throws unless it is a complete list: an empty
         * folder is a list without files.
         */
        internal fun parseListing(body: String, targetUrl: String): List<RemoteFileEntry> {
            val reqPath = URL(targetUrl).path.trimEnd('/').lowercase()
            val doc = Jsoup.parse(body, "", Parser.xmlParser())
            val isListing = doc.children().any { it.tagName().substringAfter(':').equals("multistatus", ignoreCase = true) }
            if (!isListing || !LISTING_END.containsMatchIn(body)) throw unreadable()
            val entries = mutableListOf<RemoteFileEntry>()

            for (node in doc.select("response, *|response")) {
                val rawHref = node.selectFirst("href, *|href")?.text()?.trim().orEmpty()
                if (rawHref.isBlank()) throw unreadable()
                val hrefPath = runCatching {
                    if (rawHref.startsWith("http://") || rawHref.startsWith("https://")) URL(rawHref).path else rawHref
                }.getOrDefault(rawHref)

                val decodedPath = runCatching { URLDecoder.decode(hrefPath, "UTF-8") }.getOrDefault(hrefPath)
                val normalizedHref = decodedPath.trimEnd('/')
                val normalizedReq = runCatching { URLDecoder.decode(reqPath, "UTF-8") }.getOrDefault(reqPath)

                if (normalizedHref.equals(normalizedReq, ignoreCase = true)) continue

                val isDir = node.select("resourcetype collection, *|resourcetype *|collection").isNotEmpty() ||
                    decodedPath.endsWith("/")
                val name = normalizedHref.substringAfterLast('/').ifBlank {
                    node.selectFirst("displayname, *|displayname")?.text()?.trim().orEmpty()
                }
                if (name.isBlank()) continue

                val size = node.selectFirst("getcontentlength, *|getcontentlength")
                    ?.text()?.trim()?.toLongOrNull()?.takeIf { it >= 0L }

                entries.add(
                    RemoteFileEntry(
                        name = name,
                        sizeBytes = size,
                        modifiedMs = 0L,
                        isDirectory = isDir,
                        remoteId = normalizedHref
                    )
                )
            }
            return entries
        }

        private fun unreadable() = IllegalStateException("WebDAV 伺服器回傳的檔案清單無法解析")

        private val REDIRECT_CODES = setOf(301, 302, 307, 308)
    }
}
