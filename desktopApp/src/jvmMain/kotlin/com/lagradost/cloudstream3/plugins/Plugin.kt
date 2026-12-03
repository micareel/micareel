@file:Suppress("unused", "UNUSED_PARAMETER")

package com.lagradost.cloudstream3.plugins

import android.content.Context
import android.content.res.Resources

/**
 * JVM/Windows shim for CloudStream's Android [Plugin] base class so `.cs3` extensions
 * compiled against `com.lagradost.cloudstream3.plugins.Plugin` can load on Windows.
 */
abstract class Plugin : BasePlugin() {
    @Throws(Throwable::class)
    open fun load(context: Context) {
        load()
    }

    var resources: Resources? = null
    var openSettings: ((context: Context) -> Unit)? = null
}
