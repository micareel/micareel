@file:Suppress("unused", "UNUSED_PARAMETER")

package android.content

import android.content.res.AssetManager
import android.content.res.Resources
import com.lagradost.cloudstream4.DesktopRepositoryManager
import com.lagradost.cloudstream4.FilePreferenceStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap

open class Context {
    open fun getApplicationContext(): Context = this
    open fun getFilesDir(): File = File(DesktopRepositoryManager.defaultDataDir(), "PluginData").apply { mkdirs() }
    open fun getCacheDir(): File = File(System.getProperty("java.io.tmpdir"), "CloudStreamCache").apply { mkdirs() }
    open fun getExternalFilesDir(type: String?): File? = getFilesDir()
    open fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        sharedPrefsCache.getOrPut(name) { DesktopSharedPreferences(name) }
    open fun getResources(): Resources = Resources()
    open fun getAssets(): AssetManager = AssetManager()
    open fun getPackageName(): String = "com.lagradost.cloudstream3"
    open fun getString(resId: Int): String = ""
    open fun getString(resId: Int, vararg formatArgs: Any?): String = ""

    companion object {
        const val MODE_PRIVATE = 0
        private val sharedPrefsCache = ConcurrentHashMap<String, SharedPreferences>()
    }
}

interface SharedPreferences {
    fun getString(key: String, defValue: String?): String?
    fun getInt(key: String, defValue: Int): Int
    fun getLong(key: String, defValue: Long): Long
    fun getFloat(key: String, defValue: Float): Float
    fun getBoolean(key: String, defValue: Boolean): Boolean
    fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>?
    fun contains(key: String): Boolean
    fun getAll(): MutableMap<String, *>
    fun edit(): Editor

    interface Editor {
        fun putString(key: String, value: String?): Editor
        fun putInt(key: String, value: Int): Editor
        fun putLong(key: String, value: Long): Editor
        fun putFloat(key: String, value: Float): Editor
        fun putBoolean(key: String, value: Boolean): Editor
        fun putStringSet(key: String, values: MutableSet<String>?): Editor
        fun remove(key: String): Editor
        fun clear(): Editor
        fun commit(): Boolean
        fun apply()
    }
}

private class DesktopSharedPreferences(name: String) : SharedPreferences {
    private val safeName = name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    private val store = FilePreferenceStore(
        File(DesktopRepositoryManager.defaultDataDir(), "PluginPrefs/$safeName.properties")
    )

    override fun getString(key: String, defValue: String?): String? {
        val pref = store.getString(key, "")
        return if (pref.isSet()) pref.get() else defValue
    }

    override fun getInt(key: String, defValue: Int): Int {
        val pref = store.getInt(key, defValue)
        return if (pref.isSet()) pref.get() else defValue
    }

    override fun getLong(key: String, defValue: Long): Long {
        val pref = store.getLong(key, defValue)
        return if (pref.isSet()) pref.get() else defValue
    }

    override fun getFloat(key: String, defValue: Float): Float {
        val pref = store.getFloat(key, defValue)
        return if (pref.isSet()) pref.get() else defValue
    }

    override fun getBoolean(key: String, defValue: Boolean): Boolean {
        val pref = store.getBoolean(key, defValue)
        return if (pref.isSet()) pref.get() else defValue
    }

    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? {
        val pref = store.getStringSet(key, emptySet())
        return if (pref.isSet()) pref.get().toMutableSet() else defValues
    }

    override fun contains(key: String): Boolean = store.getAll().containsKey(key)

    override fun getAll(): MutableMap<String, *> = store.getAll().toMutableMap()

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = mutableListOf<() -> Unit>()

        override fun putString(key: String, value: String?) = apply {
            pending.add {
                if (value == null) store.getString(key, "").delete()
                else store.getString(key, "").set(value)
            }
        }

        override fun putInt(key: String, value: Int) = apply {
            pending.add { store.getInt(key, 0).set(value) }
        }

        override fun putLong(key: String, value: Long) = apply {
            pending.add { store.getLong(key, 0L).set(value) }
        }

        override fun putFloat(key: String, value: Float) = apply {
            pending.add { store.getFloat(key, 0f).set(value) }
        }

        override fun putBoolean(key: String, value: Boolean) = apply {
            pending.add { store.getBoolean(key, false).set(value) }
        }

        override fun putStringSet(key: String, values: MutableSet<String>?) = apply {
            pending.add {
                if (values == null) store.getStringSet(key, emptySet()).delete()
                else store.getStringSet(key, emptySet()).set(values.toSet())
            }
        }

        override fun remove(key: String) = apply {
            pending.add { store.getString(key, "").delete() }
        }

        override fun clear() = apply {
            pending.add {
                store.getAll().keys.forEach { k -> store.getString(k, "").delete() }
            }
        }

        override fun commit(): Boolean {
            pending.forEach { it() }
            pending.clear()
            return true
        }

        override fun apply() {
            commit()
        }
    }
}
