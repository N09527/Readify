package eu.kanade.tachiyomi.network

import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import eu.kanade.tachiyomi.network.interceptor.UncaughtExceptionInterceptor
import eu.kanade.tachiyomi.network.interceptor.UserAgentInterceptor
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudflareInterceptorCompatTest {

    @Test
    fun defaultClientContainsCloudflareInterceptorForKeiyoushiExtensions() {
        val client = OkHttpClient.Builder()
            .addInterceptor(UncaughtExceptionInterceptor())
            .addInterceptor(UserAgentInterceptor { "TestAgent/1.0" })
            .addInterceptor(CloudflareInterceptor())
            .build()

        // Exact check performed by Keiyoushi lib/randomua RandomUserAgentInterceptor:
        val cfIndex = client.interceptors.indexOfFirst { "CloudflareInterceptor" in it.javaClass.simpleName }
        assertTrue("CloudflareInterceptor must be present in default client", cfIndex >= 0)
        assertTrue(client.interceptors[cfIndex] is CloudflareInterceptor)

        // Verify extension interceptor insertion right before CloudflareInterceptor works cleanly:
        val derived = client.newBuilder().apply {
            val idx = interceptors().indexOfFirst { "CloudflareInterceptor" in it.javaClass.simpleName }
            check(idx >= 0) { "CloudflareInterceptor must be present in default client" }
            interceptors().add(idx, Interceptor { chain -> chain.proceed(chain.request()) })
        }.build()

        assertEquals(4, derived.interceptors.size)
        assertTrue(derived.interceptors.last() is CloudflareInterceptor)
    }
}
