package eu.kanade.tachiyomi.network

class HttpException(val code: Int) : IllegalStateException("HTTP error $code")

class CloudflareProtectedException(
    val url: String,
    val statusCode: Int,
    val userAgent: String? = null,
) : java.io.IOException("網站受瀏覽器驗證保護 (HTTP $statusCode)，請點擊開啟內建瀏覽器完成載入：$url")
