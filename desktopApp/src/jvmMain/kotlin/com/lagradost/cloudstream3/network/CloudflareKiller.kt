@file:Suppress("unused", "UNUSED_PARAMETER")

package com.lagradost.cloudstream3.network

import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.Response
import java.net.URI

/**
 * JVM/Windows shim for CloudStream's [CloudflareKiller] OkHttp [Interceptor].
 * Passes requests through cleanly without Android WebView/CookieManager dependencies.
 */
class CloudflareKiller : Interceptor {
    companion object {
        const val TAG = "CloudflareKiller"

        fun parseCookieMap(cookie: String): Map<String, String> =
            cookie.split(";").associate {
                val split = it.split("=", limit = 2)
                (split.getOrNull(0)?.trim() ?: "") to (split.getOrNull(1)?.trim() ?: "")
            }.filter { it.key.isNotBlank() && it.value.isNotBlank() }
    }

    val savedCookies: MutableMap<String, Map<String, String>> = mutableMapOf()

    fun getCookieHeaders(url: String): Headers {
        val host = runCatching { URI(url).host }.getOrNull()
        val cookies = host?.let { savedCookies[it] }.orEmpty()
        return Headers.Builder().apply {
            if (cookies.isNotEmpty()) {
                add("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
            }
        }.build()
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        return chain.proceed(chain.request())
    }
}
