package eu.kanade.tachiyomi.network

import android.content.Context
import android.webkit.WebSettings
import eu.kanade.tachiyomi.network.interceptor.CloudflareDetectInterceptor
import eu.kanade.tachiyomi.network.interceptor.UncaughtExceptionInterceptor
import eu.kanade.tachiyomi.network.interceptor.UserAgentInterceptor
import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.Cache
import okhttp3.OkHttpClient

class NetworkHelper(val context: Context) {

    companion object {
        const val PREF_FILE = "readify_extension_network"
        const val KEY_USER_AGENT = "default_user_agent"
        const val FALLBACK_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
    }

    private val prefs by lazy {
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
    }

    private val systemWebViewUa: String by lazy {
        runCatching { WebSettings.getDefaultUserAgent(context) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: FALLBACK_USER_AGENT
    }

    val cookieJar = AndroidCookieJar()

    val client: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(2, TimeUnit.MINUTES)
        .cache(
            Cache(
                directory = File(context.cacheDir, "extension_http_cache"),
                maxSize = 15L * 1024L * 1024L,
            )
        )
        .addInterceptor(UncaughtExceptionInterceptor())
        .addInterceptor(UserAgentInterceptor(::defaultUserAgent))
        .addInterceptor(CloudflareDetectInterceptor())
        .build()

    @Deprecated("The regular client handles Cloudflare detection")
    @Suppress("UNUSED")
    val cloudflareClient: OkHttpClient = client

    val defaultUserAgent: String
        get() = prefs.getString(KEY_USER_AGENT, null)
            ?.replace("\n", " ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: systemWebViewUa

    fun setCustomUserAgent(ua: String) {
        val cleaned = ua.replace("\n", " ").trim()
        prefs.edit().apply {
            if (cleaned.isEmpty()) remove(KEY_USER_AGENT) else putString(KEY_USER_AGENT, cleaned)
        }.apply()
    }

    fun defaultUserAgentProvider(): String = defaultUserAgent
}
