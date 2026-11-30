package eu.kanade.tachiyomi.network.interceptor

import android.content.Context
import eu.kanade.tachiyomi.network.AndroidCookieJar
import eu.kanade.tachiyomi.network.CloudflareProtectedException
import eu.kanade.tachiyomi.network.NetworkHelper
import okhttp3.Interceptor
import okhttp3.Response

class CloudflareInterceptor @JvmOverloads constructor(
    @Suppress("unused") private val context: Context? = null,
    @Suppress("unused") private val cookieManager: AndroidCookieJar? = null,
    @Suppress("unused") private val defaultUserAgentProvider: (() -> String)? = null,
    private val onRequestUserAgentObserved: ((host: String, userAgent: String) -> Unit)? = null,
) : Interceptor {

    companion object {
        val COOKIE_NAMES = listOf("cf_clearance")
        private val ERROR_CODES = listOf(403, 503)
        private val SERVER_MARKERS = listOf("cloudflare-nginx", "cloudflare")
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val reqUa = request.header("User-Agent")?.takeIf { it.isNotBlank() }
        if (reqUa != null) {
            onRequestUserAgentObserved?.invoke(request.url.host, reqUa)
            NetworkHelper.recordObservedHostUserAgent(request.url.host, reqUa)
        }

        val response = chain.proceed(request)
        if (isCloudflareChallenge(response)) {
            val targetUrl = response.request.url.toString()
            val code = response.code
            val finalUa = response.request.header("User-Agent") ?: reqUa
            response.close()
            throw CloudflareProtectedException(targetUrl, code, finalUa)
        }
        return response
    }

    private fun isCloudflareChallenge(response: Response): Boolean {
        if (response.header("cf-mitigated")?.equals("challenge", ignoreCase = true) == true) {
            return true
        }
        if (response.code !in ERROR_CODES) return false
        val server = response.header("Server")?.lowercase().orEmpty()
        if (SERVER_MARKERS.none { server.contains(it) }) return false

        val snippet = runCatching { response.peekBody(65536).string() }.getOrDefault("")
        return snippet.contains("challenge-error-title") ||
            snippet.contains("challenge-error-text") ||
            snippet.contains("cf-chl-") ||
            snippet.contains("__cf_chl_") ||
            snippet.contains("Just a moment")
    }
}
