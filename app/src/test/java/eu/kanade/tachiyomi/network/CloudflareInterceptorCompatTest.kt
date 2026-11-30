package eu.kanade.tachiyomi.network

import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import eu.kanade.tachiyomi.network.interceptor.UncaughtExceptionInterceptor
import eu.kanade.tachiyomi.network.interceptor.UserAgentInterceptor
import okhttp3.CompressionInterceptor
import okhttp3.Deflate
import okhttp3.Gzip
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.brotli.Brotli
import okhttp3.logging.HttpLoggingInterceptor
import okhttp3.zstd.Zstd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudflareInterceptorCompatTest {

    @Test
    fun defaultClientContainsCloudflareInterceptorAndExtlib16RuntimeClassesResolve() {
        val client = OkHttpClient.Builder()
            .addInterceptor(UncaughtExceptionInterceptor())
            .addInterceptor(UserAgentInterceptor { "TestAgent/1.0" })
            .addInterceptor(CloudflareInterceptor())
            .build()

        // 1. Exact check performed by Keiyoushi lib/randomua RandomUserAgentInterceptor:
        val cfIndex = client.interceptors.indexOfFirst { "CloudflareInterceptor" in it.javaClass.simpleName }
        assertTrue("CloudflareInterceptor must be present in default client", cfIndex >= 0)
        assertTrue(client.interceptors[cfIndex] is CloudflareInterceptor)

        // 2. Exact check performed by extensions-lib 1.6 KeiSource (CompressionInterceptor absent on base client,
        //    then added with Zstd + Brotli + Gzip + Deflate on derived client):
        assertTrue(client.interceptors.none { it is CompressionInterceptor })

        val derived = client.newBuilder().apply {
            val idx = interceptors().indexOfFirst { "CloudflareInterceptor" in it.javaClass.simpleName }
            check(idx >= 0) { "CloudflareInterceptor must be present in default client" }
            interceptors().add(idx, Interceptor { chain -> chain.proceed(chain.request()) })
            addInterceptor(CompressionInterceptor(Zstd, Brotli, Gzip, Deflate))
            addNetworkInterceptor(HttpLoggingInterceptor().apply { level = HttpLoggingInterceptor.Level.NONE })
        }.build()

        assertEquals(5, derived.interceptors.size)
        assertNotNull(Zstd)
        assertNotNull(Brotli)
    }
}
