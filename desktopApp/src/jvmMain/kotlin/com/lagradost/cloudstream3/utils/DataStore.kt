@file:Suppress("unused", "UNUSED_PARAMETER")
@file:OptIn(InternalAPI::class)

package com.lagradost.cloudstream3.utils

import android.content.Context
import android.content.SharedPreferences
import com.lagradost.cloudstream3.InternalAPI
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKeyClass
import com.lagradost.cloudstream3.CloudStreamApp.Companion.removeKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKeyClass
import com.lagradost.cloudstream3.utils.AppUtils.parseJson
import com.lagradost.cloudstream3.utils.AppUtils.toJsonLiteral
import kotlin.reflect.KClass
import kotlin.reflect.KProperty

const val PREFERENCES_NAME = "rebuild_preference"

class PreferenceDelegate<T : Any>(
    val key: String,
    val default: T,
) {
    private val klass: KClass<out T> = default::class
    private var cache: T? = null

    operator fun getValue(self: Any?, property: KProperty<*>): T =
        cache ?: getKeyClass(key, klass.java).also { cache = it } ?: default

    operator fun setValue(self: Any?, property: KProperty<*>, t: T?) {
        cache = t
        if (t == null) {
            removeKey(key)
        } else {
            setKeyClass(key, t)
        }
    }
}

object DataStore {
    fun getFolderName(folder: String, path: String): String = "$folder/$path"

    fun Context.getSharedPrefs(): SharedPreferences =
        getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun Context.getDefaultSharedPrefs(): SharedPreferences = getSharedPrefs()

    fun Context.getKeys(folder: String): List<String> {
        val fixedFolder = folder.trimEnd('/') + "/"
        return getSharedPrefs().getAll().keys.filter { it.startsWith(fixedFolder) }
    }

    fun Context.removeKey(folder: String, path: String) = removeKey(getFolderName(folder, path))

    fun Context.removeKey(path: String) {
        getSharedPrefs().edit().remove(path).apply()
    }

    fun Context.containsKey(folder: String, path: String): Boolean = containsKey(getFolderName(folder, path))

    fun Context.containsKey(path: String): Boolean = getSharedPrefs().contains(path)

    fun <T> Context.setKey(path: String, value: T) {
        runCatching {
            getSharedPrefs().edit().putString(path, value?.toJsonLiteral()).apply()
        }
    }

    fun <T> Context.setKey(folder: String, path: String, value: T) {
        setKey(getFolderName(folder, path), value)
    }

    fun <T : Any> Context.getKey(path: String, valueType: Class<T>): T? {
        val raw = getSharedPrefs().getString(path, null) ?: return null
        return runCatching { parseJson(raw, valueType.kotlin) }.getOrNull()
    }

    inline fun <reified T : Any> Context.getKey(path: String, defVal: T?): T? {
        val raw = getSharedPrefs().getString(path, null) ?: return defVal
        return runCatching { parseJson<T>(raw) }.getOrNull() ?: defVal
    }

    inline fun <reified T : Any> Context.getKey(path: String): T? = getKey(path, null)

    inline fun <reified T : Any> Context.getKey(folder: String, path: String): T? =
        getKey(getFolderName(folder, path), null)

    inline fun <reified T : Any> Context.getKey(folder: String, path: String, defVal: T?): T? =
        getKey(getFolderName(folder, path), defVal) ?: defVal
}
