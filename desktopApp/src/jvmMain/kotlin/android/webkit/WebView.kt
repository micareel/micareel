@file:Suppress("unused", "UNUSED_PARAMETER")

package android.webkit

import android.content.Context

open class WebView(context: Context) {
    open val settings: WebSettings = WebSettings()
    open fun loadUrl(url: String) {}
    open fun setWebViewClient(client: WebViewClient) {}
    open fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
        resultCallback?.onReceiveValue("null")
    }
    open fun destroy() {}
}

open class WebViewClient
open class WebSettings {
    var javaScriptEnabled: Boolean = true
    var domStorageEnabled: Boolean = true
    var userAgentString: String = ""
}

fun interface ValueCallback<T> {
    fun onReceiveValue(value: T)
}

open class CookieManager {
    open fun getCookie(url: String?): String? = null
    open fun setCookie(url: String?, value: String?) {}
    open fun removeAllCookies(callback: ValueCallback<Boolean>?) {
        callback?.onReceiveValue(true)
    }
    companion object {
        private val instance = CookieManager()
        @JvmStatic
        fun getInstance(): CookieManager = instance
    }
}
