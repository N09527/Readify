package eu.kanade.tachiyomi.network

import android.content.Context
import android.webkit.WebSettings
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import eu.kanade.tachiyomi.network.interceptor.UncaughtExceptionInterceptor
import eu.kanade.tachiyomi.network.interceptor.UserAgentInterceptor
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import okhttp3.Cache
import okhttp3.OkHttpClient

class NetworkHelper(val context: Context) {

    companion object {
        const val PREF_FILE = "readify_extension_network"
        const val KEY_USER_AGENT = "default_user_agent"
        const val FALLBACK_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

        private val observedHostUserAgents = ConcurrentHashMap<String, String>()

        fun recordObservedHostUserAgent(host: String?, userAgent: String?) {
            val h = host?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return
            val ua = userAgent?.trim()?.takeIf { it.isNotEmpty() } ?: return
            observedHostUserAgents[h] = ua
        }

        fun observedUserAgentForHost(host: String?): String? {
            val h = host?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            observedHostUserAgents[h]?.let { return it }
            val stripped = h.removePrefix("www.").removePrefix("m.")
            return observedHostUserAgents.entries.firstOrNull { (k, _) ->
                k == stripped || k.endsWith(".$stripped") || stripped.endsWith(".$k")
            }?.value
        }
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

    @Suppress("UNUSED")
    val cookieManager: AndroidCookieJar
        get() = cookieJar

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
        .addInterceptor(CloudflareInterceptor(context, cookieJar, ::defaultUserAgent))
        .build()

    @Deprecated("The regular client handles Cloudflare by default")
    @Suppress("UNUSED")
    val cloudflareClient: OkHttpClient = client

    val customUserAgentOverride: String
        get() = prefs.getString(KEY_USER_AGENT, null)
            ?.replace("\n", " ")
            ?.trim()
            .orEmpty()

    val customUserAgentUpdatedAtMs: Long
        get() = prefs.getLong("default_user_agent_updated_at", 0L)

    val defaultUserAgent: String
        get() = customUserAgentOverride.takeIf { it.isNotEmpty() } ?: systemWebViewUa

    fun setCustomUserAgent(ua: String) {
        applySyncedCustomUserAgent(ua, System.currentTimeMillis())
    }

    fun applySyncedCustomUserAgent(ua: String, updatedAtMs: Long) {
        val cleaned = ua.replace("\n", " ").trim()
        prefs.edit().apply {
            if (cleaned.isEmpty()) remove(KEY_USER_AGENT) else putString(KEY_USER_AGENT, cleaned)
            putLong("default_user_agent_updated_at", updatedAtMs)
        }.apply()
        observedHostUserAgents.clear()
    }

    fun defaultUserAgentProvider(): String = defaultUserAgent

    fun resolveUserAgentForUrl(url: String?, fallbackSourceUa: String? = null): String {
        val host = url?.let { runCatching { URI(it).host }.getOrNull() }
        return observedUserAgentForHost(host)
            ?: fallbackSourceUa?.takeIf { it.isNotBlank() }
            ?: defaultUserAgent
    }
}
