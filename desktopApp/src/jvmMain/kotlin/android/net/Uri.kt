@file:Suppress("unused", "UNUSED_PARAMETER")

package android.net

import java.net.URI

open class Uri(private val raw: String) {
    open fun getHost(): String? = runCatching { URI(raw).host }.getOrNull()
    open fun getScheme(): String? = runCatching { URI(raw).scheme }.getOrNull()
    open fun getPath(): String? = runCatching { URI(raw).path }.getOrNull()
    override fun toString(): String = raw

    companion object {
        @JvmStatic
        fun parse(uriString: String): Uri = Uri(uriString)
    }
}
