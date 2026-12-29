package com.inkflow.reader.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder

class GoogleDriveClient(
    initialConfig: GoogleDriveConfig,
    private val onTokensUpdated: (GoogleDriveConfig) -> Unit
) : CloudStorageClient {

    override val providerType: CloudProviderType = CloudProviderType.GOOGLE_DRIVE

    private var config: GoogleDriveConfig = initialConfig
    private val rootFolderName: String = config.remoteFolder.trim().trim('/').ifBlank { "Readify" }

    private var cachedRootFolderId: String? = null
    private var cachedBooksFolderId: String? = null

    private suspend fun getValidAccessToken(forceRefresh: Boolean = false): String {
        val now = System.currentTimeMillis()
        if (!forceRefresh &&
            config.accessToken.isNotBlank() &&
            (config.tokenExpiresAtMs == 0L || now < config.tokenExpiresAtMs - 60_000L)
        ) {
            return config.accessToken
        }
        val refreshed = OAuthPkceHelper.refreshGoogleToken(config).getOrThrow()
        config = config.copy(
            accessToken = refreshed.accessToken,
            refreshToken = refreshed.refreshToken.ifBlank { config.refreshToken },
            tokenExpiresAtMs = refreshed.expiresAtMs
        )
        onTokensUpdated(config)
        return config.accessToken
    }

    private suspend fun <T> withAuthedRetry(opName: String, block: suspend (token: String) -> T): T {
        val firstToken = getValidAccessToken(forceRefresh = false)
        return try {
            block(firstToken)
        } catch (err: UnauthorizedApiException) {
            if (config.refreshToken.isBlank()) throw err
            val newToken = getValidAccessToken(forceRefresh = true)
            block(newToken)
        }
    }

    private class UnauthorizedApiException(message: String) : IllegalStateException(message)

    override suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (!config.isAuthorized) throw IllegalStateException("尚未授權 Google Drive，請先點擊登入")
            ensureRootFolder().getOrThrow()
            val files = listFiles("").getOrThrow()
            "Google Drive 連線成功！資料夾「$rootFolderName」目前有 ${files.size} 個項目。"
        }
    }

    override suspend fun ensureRootFolder(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            withAuthedRetry("初始化 Google Drive 目錄") { token ->
                val rootId = cachedRootFolderId ?: findOrCreateFolder(token, rootFolderName, parentId = null)
                cachedRootFolderId = rootId
                val booksId = cachedBooksFolderId ?: findOrCreateFolder(token, "books", parentId = rootId)
                cachedBooksFolderId = booksId
            }
        }
    }

    override suspend fun listFiles(subFolder: String): Result<List<RemoteFileEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRootFolder().getOrThrow()
            withAuthedRetry("讀取 Google Drive 檔案清單") { token ->
                val folderId = resolveParentFolderId(token, subFolder.trim().trim('/'))
                val q = "'$folderId' in parents and trashed = false"
                val url = "https://www.googleapis.com/drive/v3/files" +
                    "?q=${URLEncoder.encode(q, "UTF-8")}" +
                    "&fields=${URLEncoder.encode("files(id,name,size,mimeType)", "UTF-8")}" +
                    "&pageSize=1000"
                val body = executeJsonGet(token, url)
                parseFiles(body)
            }
        }
    }

    override suspend fun downloadBytes(remotePath: String): Result<ByteArray?> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRootFolder().getOrThrow()
            withAuthedRetry("Google Drive 下載") { token ->
                val (folderId, fileName) = resolveParentAndFileName(token, remotePath)
                val fileId = findFileIdInFolder(token, folderId, fileName) ?: return@withAuthedRetry null
                val url = "https://www.googleapis.com/drive/v3/files/$fileId?alt=media"
                SyncHttpUtils.executeWithTlsRetry("Google Drive 下載") {
                    val req = Request.Builder()
                        .url(url)
                        .get()
                        .header("Authorization", "Bearer $token")
                        .build()
                    SyncHttpUtils.httpClient.newCall(req).execute().use { resp ->
                        when {
                            resp.code == 401 -> throw UnauthorizedApiException("Google Drive 存取權杖已失效 (HTTP 401)")
                            resp.code == 404 -> null
                            resp.code !in 200..299 -> {
                                val errText = resp.body?.string().orEmpty().take(200)
                                throw IllegalStateException("Google Drive 下載失敗 (HTTP ${resp.code})：$errText")
                            }
                            else -> resp.body?.bytes() ?: ByteArray(0)
                        }
                    }
                }
            }
        }
    }

    override suspend fun downloadFile(remotePath: String, destFile: File): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRootFolder().getOrThrow()
            withAuthedRetry("Google Drive 下載書檔") { token ->
                val (folderId, fileName) = resolveParentAndFileName(token, remotePath)
                val fileId = findFileIdInFolder(token, folderId, fileName) ?: return@withAuthedRetry false
                val url = "https://www.googleapis.com/drive/v3/files/$fileId?alt=media"
                val tmpFile = File(destFile.parentFile ?: destFile.absoluteFile.parentFile, "${destFile.name}.part")
                try {
                    val ok = SyncHttpUtils.executeWithTlsRetry("Google Drive 下載書檔") {
                        val req = Request.Builder()
                            .url(url)
                            .get()
                            .header("Authorization", "Bearer $token")
                            .build()
                        SyncHttpUtils.httpClient.newCall(req).execute().use { resp ->
                            when {
                                resp.code == 401 -> throw UnauthorizedApiException("Google Drive 存取權杖已失效 (HTTP 401)")
                                resp.code == 404 -> false
                                resp.code !in 200..299 -> throw IllegalStateException("Google Drive 下載書檔失敗 (HTTP ${resp.code})")
                                else -> {
                                    tmpFile.parentFile?.mkdirs()
                                    val stream = resp.body?.byteStream()
                                        ?: throw IllegalStateException("Google Drive 回應內容為空")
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
                    if (ok) {
                        destFile.parentFile?.mkdirs()
                        if (destFile.exists()) destFile.delete()
                        if (!tmpFile.renameTo(destFile)) {
                            tmpFile.copyTo(destFile, overwrite = true)
                            tmpFile.delete()
                        }
                    }
                    ok
                } finally {
                    if (tmpFile.exists()) tmpFile.delete()
                }
            }
        }
    }

    override suspend fun uploadBytes(remotePath: String, data: ByteArray, contentType: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRootFolder().getOrThrow()
            withAuthedRetry("Google Drive 上傳") { token ->
                val (folderId, fileName) = resolveParentAndFileName(token, remotePath)
                val existingId = findFileIdInFolder(token, folderId, fileName)
                val uploadUrl = initiateResumableSession(token, folderId, fileName, existingId, contentType, data.size.toLong())
                val mediaType = contentType.toMediaTypeOrNull()
                SyncHttpUtils.executeWithTlsRetry("Google Drive 上傳資料") {
                    val req = Request.Builder()
                        .url(uploadUrl)
                        .put(data.toRequestBody(mediaType))
                        .build()
                    SyncHttpUtils.httpClient.newCall(req).execute().use { resp ->
                        if (resp.code !in 200..299) {
                            val errText = resp.body?.string().orEmpty().take(200)
                            throw IllegalStateException("Google Drive 上傳資料失敗 (HTTP ${resp.code})：$errText")
                        }
                    }
                }
            }
        }
    }

    override suspend fun uploadFile(remotePath: String, sourceFile: File, contentType: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRootFolder().getOrThrow()
            withAuthedRetry("Google Drive 上傳書檔") { token ->
                val (folderId, fileName) = resolveParentAndFileName(token, remotePath)
                val existingId = findFileIdInFolder(token, folderId, fileName)
                val fileLen = sourceFile.length()
                val uploadUrl = initiateResumableSession(token, folderId, fileName, existingId, contentType, fileLen)
                val mediaType = contentType.toMediaTypeOrNull()
                val fileBody = object : RequestBody() {
                    override fun contentType() = mediaType
                    override fun contentLength(): Long = fileLen
                    override fun writeTo(sink: BufferedSink) {
                        sourceFile.source().use { src ->
                            sink.writeAll(src)
                        }
                    }
                }
                SyncHttpUtils.executeWithTlsRetry("Google Drive 上傳書檔") {
                    val req = Request.Builder()
                        .url(uploadUrl)
                        .put(fileBody)
                        .build()
                    SyncHttpUtils.httpClient.newCall(req).execute().use { resp ->
                        if (resp.code !in 200..299) {
                            val errText = resp.body?.string().orEmpty().take(200)
                            throw IllegalStateException("Google Drive 上傳書檔失敗 (HTTP ${resp.code})：$errText")
                        }
                    }
                }
            }
        }
    }

    override suspend fun deleteFile(remotePath: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            ensureRootFolder().getOrThrow()
            withAuthedRetry("Google Drive 刪除") { token ->
                val (folderId, fileName) = resolveParentAndFileName(token, remotePath)
                val fileId = findFileIdInFolder(token, folderId, fileName) ?: return@withAuthedRetry
                val url = "https://www.googleapis.com/drive/v3/files/$fileId"
                SyncHttpUtils.executeWithTlsRetry("Google Drive 刪除") {
                    val req = Request.Builder()
                        .url(url)
                        .delete()
                        .header("Authorization", "Bearer $token")
                        .build()
                    SyncHttpUtils.httpClient.newCall(req).execute().use { resp ->
                        if (resp.code == 401) throw UnauthorizedApiException("Google Drive 存取權杖已失效 (HTTP 401)")
                        if (resp.code !in 200..299 && resp.code != 404) {
                            throw IllegalStateException("Google Drive 刪除失敗 (HTTP ${resp.code})")
                        }
                    }
                }
            }
        }
    }

    private suspend fun resolveParentAndFileName(token: String, remotePath: String): Pair<String, String> {
        val clean = remotePath.trim().trim('/')
        val slash = clean.lastIndexOf('/')
        return if (slash < 0) {
            resolveParentFolderId(token, "") to clean
        } else {
            val sub = clean.substring(0, slash)
            val name = clean.substring(slash + 1)
            resolveParentFolderId(token, sub) to name
        }
    }

    private suspend fun resolveParentFolderId(token: String, subFolder: String): String {
        val rootId = cachedRootFolderId ?: throw IllegalStateException("尚未初始化 Google Drive 根目錄")
        if (subFolder.isBlank()) return rootId
        if (subFolder == "books" && cachedBooksFolderId != null) return cachedBooksFolderId!!
        var cur = rootId
        for (seg in subFolder.split("/").filter { it.isNotEmpty() }) {
            cur = findOrCreateFolder(token, seg, cur)
        }
        return cur
    }

    private suspend fun findOrCreateFolder(token: String, name: String, parentId: String?): String {
        val escaped = name.replace("'", "\\'")
        val parentClause = if (parentId != null) " and '$parentId' in parents" else " and 'root' in parents"
        val q = "name = '$escaped' and mimeType = 'application/vnd.google-apps.folder' and trashed = false$parentClause"
        val url = "https://www.googleapis.com/drive/v3/files?q=${URLEncoder.encode(q, "UTF-8")}&fields=files(id,name)&pageSize=5"
        val body = executeJsonGet(token, url)
        parseFiles(body).firstOrNull()?.let { return it.remoteId }

        val meta = JSONObject().apply {
            put("name", name)
            put("mimeType", "application/vnd.google-apps.folder")
            if (parentId != null) put("parents", JSONArray().put(parentId))
        }
        val jsonMedia = "application/json; charset=UTF-8".toMediaTypeOrNull()
        val respText = SyncHttpUtils.executeWithTlsRetry("建立 Google Drive 資料夾") {
            val req = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/files?fields=id")
                .post(meta.toString().toByteArray(Charsets.UTF_8).toRequestBody(jsonMedia))
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
            SyncHttpUtils.httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (resp.code == 401) throw UnauthorizedApiException("Google Drive 存取權杖已失效 (HTTP 401)")
                if (resp.code !in 200..299) {
                    throw IllegalStateException("建立 Google Drive 資料夾失敗 (HTTP ${resp.code})：${text.take(200)}")
                }
                text
            }
        }
        return JSONObject(respText).getString("id")
    }

    private suspend fun findFileIdInFolder(token: String, folderId: String, fileName: String): String? {
        val escaped = fileName.replace("'", "\\'")
        val q = "name = '$escaped' and '$folderId' in parents and trashed = false"
        val url = "https://www.googleapis.com/drive/v3/files?q=${URLEncoder.encode(q, "UTF-8")}&fields=files(id)&pageSize=5"
        val body = executeJsonGet(token, url)
        return parseFiles(body).firstOrNull()?.remoteId
    }

    private suspend fun initiateResumableSession(
        token: String,
        folderId: String,
        fileName: String,
        existingFileId: String?,
        contentType: String,
        contentLength: Long
    ): String {
        val url = if (existingFileId != null) {
            "https://www.googleapis.com/upload/drive/v3/files/$existingFileId?uploadType=resumable"
        } else {
            "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable"
        }
        val meta = JSONObject().apply {
            put("name", fileName)
            if (existingFileId == null) {
                put("parents", JSONArray().put(folderId))
            }
        }
        val jsonMedia = "application/json; charset=UTF-8".toMediaTypeOrNull()
        val body = meta.toString().toByteArray(Charsets.UTF_8).toRequestBody(jsonMedia)
        return SyncHttpUtils.executeWithTlsRetry("初始化 Google Drive 上傳") {
            val req = Request.Builder()
                .url(url)
                .method(if (existingFileId != null) "PATCH" else "POST", body)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .header("X-Upload-Content-Type", contentType)
                .header("X-Upload-Content-Length", contentLength.toString())
                .build()
            SyncHttpUtils.httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401) throw UnauthorizedApiException("Google Drive 存取權杖已失效 (HTTP 401)")
                if (resp.code !in 200..299) {
                    val errText = resp.body?.string().orEmpty().take(200)
                    throw IllegalStateException("初始化 Google Drive 上傳失敗 (HTTP ${resp.code})：$errText")
                }
                resp.header("Location")
                    ?: throw IllegalStateException("Google Drive 未回傳上傳網址 (Location)")
            }
        }
    }

    private suspend fun executeJsonGet(token: String, urlStr: String): String {
        return SyncHttpUtils.executeWithTlsRetry("Google Drive API") {
            val req = Request.Builder()
                .url(urlStr)
                .get()
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build()
            SyncHttpUtils.httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code == 401) throw UnauthorizedApiException("Google Drive 存取權杖已失效 (HTTP 401)")
                if (resp.code !in 200..299) {
                    throw IllegalStateException("Google Drive API 錯誤 (HTTP ${resp.code})：${body.take(220)}")
                }
                body
            }
        }
    }

    companion object {
        /** Reads the answer to a file query. Throws unless it holds a file list: "none found" is an empty list. */
        internal fun parseFiles(body: String): List<RemoteFileEntry> {
            val answer = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject
            val files = answer?.get("files") as? JsonArray ?: throw unreadable()
            return files.map { file ->
                val obj = file as? JsonObject ?: throw unreadable()
                fun text(key: String) = (obj[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
                RemoteFileEntry(
                    name = text("name"),
                    sizeBytes = text("size").toLongOrNull() ?: 0L,
                    isDirectory = text("mimeType") == "application/vnd.google-apps.folder",
                    remoteId = text("id").ifBlank { throw unreadable() }
                )
            }
        }

        private fun unreadable() = IllegalStateException("Google Drive 回傳的檔案清單無法解析")
    }
}
