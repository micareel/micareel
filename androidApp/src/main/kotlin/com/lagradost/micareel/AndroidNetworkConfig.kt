package com.lagradost.micareel

import android.content.Context
import android.content.SharedPreferences
import com.lagradost.cloudstream3.UnsafeSSL
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.insecureApp
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit

enum class AndroidDohProvider(
    val label: String,
    val url: String?,
    val bootstrapIps: List<String>,
) {
    None("Off (System DNS)", null, emptyList()),
    Cloudflare("Cloudflare (1.1.1.1)", "https://cloudflare-dns.com/dns-query", listOf("1.1.1.1", "1.0.0.1")),
    Google("Google (8.8.8.8)", "https://dns.google/dns-query", listOf("8.8.8.8", "8.8.4.4")),
    AdGuard("AdGuard DNS", "https://dns.adguard-dns.com/dns-query", listOf("94.140.14.14", "94.140.15.15")),
}

object AndroidNetworkConfig {
    private const val PREF_NAME = "micareel_prefs"
    private const val KEY_DOH = "android_doh_provider"

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    var sharedOkHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
        private set

    fun init(context: Context) {
        if (prefs == null) {
            prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        }
        applyDoh(currentProvider())
    }

    fun preferences(context: Context): SharedPreferences {
        return prefs ?: context.applicationContext
            .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .also { prefs = it }
    }

    fun currentProvider(): AndroidDohProvider {
        val raw = prefs?.getString(KEY_DOH, AndroidDohProvider.Cloudflare.name)
            ?: AndroidDohProvider.Cloudflare.name
        return AndroidDohProvider.entries.firstOrNull { it.name == raw } ?: AndroidDohProvider.Cloudflare
    }

    fun setProvider(provider: AndroidDohProvider) {
        prefs?.edit()?.putString(KEY_DOH, provider.name)?.apply()
        applyDoh(provider)
    }

    @OptIn(UnsafeSSL::class)
    fun applyDoh(provider: AndroidDohProvider = currentProvider()) {
        val baseBuilder = OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request()
                var lastEx: IOException? = null
                for (attempt in 1..2) {
                    try {
                        return@addInterceptor chain.proceed(request)
                    } catch (e: IOException) {
                        lastEx = e
                        if (attempt == 2) throw e
                    }
                }
                throw lastEx ?: IOException("Request failed")
            }

        val client = if (provider.url != null) {
            val bootstrap = provider.bootstrapIps.mapNotNull { ip ->
                runCatching { InetAddress.getByName(ip) }.getOrNull()
            }
            val bootstrapClient = baseBuilder.build()
            val dohDns = DnsOverHttps.Builder()
                .client(bootstrapClient)
                .url(provider.url.toHttpUrl())
                .bootstrapDnsHosts(bootstrap)
                .build()
            baseBuilder.dns(dohDns).build()
        } else {
            baseBuilder.build()
        }

        sharedOkHttpClient = client
        app.baseClient = client
        insecureApp.baseClient = client
    }
}
