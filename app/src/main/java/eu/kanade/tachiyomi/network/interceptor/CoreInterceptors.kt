package eu.kanade.tachiyomi.network.interceptor

import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Response

class UserAgentInterceptor(
    private val defaultUserAgentProvider: () -> String,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        return if (originalRequest.header("User-Agent").isNullOrEmpty()) {
            val newRequest = originalRequest
                .newBuilder()
                .removeHeader("User-Agent")
                .addHeader("User-Agent", defaultUserAgentProvider())
                .build()
            chain.proceed(newRequest)
        } else {
            chain.proceed(originalRequest)
        }
    }
}

class UncaughtExceptionInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        return try {
            chain.proceed(chain.request())
        } catch (e: Exception) {
            if (e is IOException) throw e else throw IOException(e)
        }
    }
}

class CloudflareDetectInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        val server = response.header("Server")?.lowercase().orEmpty()
        if ((response.code == 403 || response.code == 503) && server.contains("cloudflare")) {
            val snippet = runCatching { response.peekBody(65536).string() }.getOrDefault("")
            if (snippet.contains("challenge-error-title") ||
                snippet.contains("challenge-error-text") ||
                snippet.contains("cf-chl-") ||
                snippet.contains("Just a moment")
            ) {
                val targetUrl = response.request.url.toString()
                val code = response.code
                response.close()
                throw eu.kanade.tachiyomi.network.CloudflareProtectedException(targetUrl, code)
            }
        }
        return response
    }
}
