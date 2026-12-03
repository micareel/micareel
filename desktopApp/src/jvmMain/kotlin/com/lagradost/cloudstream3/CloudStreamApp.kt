@file:Suppress("unused", "UNUSED_PARAMETER")
@file:OptIn(InternalAPI::class)

package com.lagradost.cloudstream3

import android.content.Context
import com.lagradost.cloudstream3.utils.AppUtils.parseJson
import com.lagradost.cloudstream3.utils.AppUtils.toJsonLiteral
import com.lagradost.cloudstream4.FilePreferenceStore

/**
 * Lightweight JVM shim for [CloudStreamApp] so `.cs3` extensions calling
 * `CloudStreamApp.getKey` / `setKey` / `context` work on Windows 11.
 */
class CloudStreamApp {
    companion object {
        private val store = FilePreferenceStore()

        @JvmStatic
        var context: Context? = Context()

        @JvmStatic
        fun <T : Any> getKeyClass(path: String, valueType: Class<T>): T? {
            val raw = store.getString(path, "").get()
            if (raw.isEmpty()) return null
            return runCatching { parseJson(raw, valueType.kotlin) }.getOrNull()
        }

        @JvmStatic
        fun <T> setKeyClass(path: String, value: T) {
            runCatching {
                val json = value?.toJsonLiteral() ?: return
                store.getString(path, "").set(json)
            }
        }

        @JvmStatic
        fun removeKey(path: String) {
            store.getString(path, "").delete()
        }

        @JvmStatic
        fun removeKey(folder: String, path: String) {
            removeKey("$folder/$path")
        }

        @JvmStatic
        fun getKeys(folder: String): List<String> {
            val prefix = folder.trimEnd('/') + "/"
            return store.getAll().keys.filter { it.startsWith(prefix) }
        }

        @JvmStatic
        fun removeKeys(folder: String): Int {
            val keys = getKeys(folder)
            keys.forEach { removeKey(it) }
            return keys.size
        }

        @JvmStatic
        inline fun <reified T : Any> getKey(path: String): T? = getKeyClass(path, T::class.java)

        @JvmStatic
        inline fun <reified T : Any> getKey(path: String, defVal: T): T = getKeyClass(path, T::class.java) ?: defVal

        @JvmStatic
        inline fun <reified T : Any> getKey(folder: String, path: String): T? = getKeyClass("$folder/$path", T::class.java)

        @JvmStatic
        inline fun <reified T : Any> getKey(folder: String, path: String, defVal: T): T =
            getKeyClass("$folder/$path", T::class.java) ?: defVal

        @JvmStatic
        fun <T> setKey(path: String, value: T) = setKeyClass(path, value)

        @JvmStatic
        fun <T> setKey(folder: String, path: String, value: T) = setKeyClass("$folder/$path", value)
    }
}
