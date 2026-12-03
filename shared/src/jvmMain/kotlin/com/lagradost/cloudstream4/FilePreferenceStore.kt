package com.lagradost.cloudstream4

import com.mihon.common.preference.PreferenceData
import com.mihon.common.preference.PreferenceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import java.io.File
import java.util.Base64
import java.util.Properties

/**
 * File-backed [PreferenceStore] for JVM/Windows desktop targets.
 * Persists preferences as a UTF-8 properties file in the OS application data directory.
 */
class FilePreferenceStore(
    private val file: File = defaultSettingsFile(),
) : PreferenceStore {

    private val lock = Any()
    private val properties = Properties()
    private val keyUpdates = MutableSharedFlow<String>(extraBufferCapacity = 64)

    init {
        loadFromDisk()
    }

    private fun loadFromDisk() {
        synchronized(lock) {
            if (file.exists()) {
                runCatching {
                    file.bufferedReader(Charsets.UTF_8).use { reader ->
                        properties.load(reader)
                    }
                }
            }
        }
    }

    private fun saveToDisk() {
        runCatching {
            file.parentFile?.mkdirs()
            file.bufferedWriter(Charsets.UTF_8).use { writer ->
                properties.store(writer, "CloudStream Desktop Settings")
            }
        }
    }

    private fun readRaw(key: String): String? = synchronized(lock) {
        properties.getProperty(key)
    }

    private fun writeRaw(key: String, value: String?) {
        synchronized(lock) {
            if (value == null) {
                properties.remove(key)
            } else {
                properties.setProperty(key, value)
            }
            saveToDisk()
        }
        keyUpdates.tryEmit(key)
    }

    override fun getString(key: String, defaultValue: String): PreferenceData<String> =
        FilePreference(
            key = key,
            defaultValue = defaultValue,
            decode = { it },
            encode = { it },
        )

    override fun getLong(key: String, defaultValue: Long): PreferenceData<Long> =
        FilePreference(
            key = key,
            defaultValue = defaultValue,
            decode = { it.toLongOrNull() ?: defaultValue },
            encode = { it.toString() },
        )

    override fun getInt(key: String, defaultValue: Int): PreferenceData<Int> =
        FilePreference(
            key = key,
            defaultValue = defaultValue,
            decode = { it.toIntOrNull() ?: defaultValue },
            encode = { it.toString() },
        )

    override fun getFloat(key: String, defaultValue: Float): PreferenceData<Float> =
        FilePreference(
            key = key,
            defaultValue = defaultValue,
            decode = { it.toFloatOrNull() ?: defaultValue },
            encode = { it.toString() },
        )

    override fun getBoolean(key: String, defaultValue: Boolean): PreferenceData<Boolean> =
        FilePreference(
            key = key,
            defaultValue = defaultValue,
            decode = { it.toBooleanStrictOrNull() ?: defaultValue },
            encode = { it.toString() },
        )

    override fun getStringSet(key: String, defaultValue: Set<String>): PreferenceData<Set<String>> =
        FilePreference(
            key = key,
            defaultValue = defaultValue,
            decode = { raw -> decodeStringSet(raw) },
            encode = { set -> encodeStringSet(set) },
        )

    override fun <T> getObjectFromString(
        key: String,
        defaultValue: T,
        serializer: (T) -> String,
        deserializer: (String) -> T,
    ): PreferenceData<T> =
        FilePreference(
            key = key,
            defaultValue = defaultValue,
            decode = deserializer,
            encode = serializer,
        )

    override fun <T> getObjectFromInt(
        key: String,
        defaultValue: T,
        serializer: (T) -> Int,
        deserializer: (Int) -> T,
    ): PreferenceData<T> =
        FilePreference(
            key = key,
            defaultValue = defaultValue,
            decode = { raw -> raw.toIntOrNull()?.let(deserializer) ?: defaultValue },
            encode = { value -> serializer(value).toString() },
        )

    override fun <T> getObjectSetFromStringSet(
        key: String,
        defaultValue: Set<T>,
        serializer: (T) -> String,
        deserializer: (String) -> T?,
    ): PreferenceData<Set<T>> =
        FilePreference(
            key = key,
            defaultValue = defaultValue,
            decode = { raw -> decodeStringSet(raw).mapNotNull(deserializer).toSet() },
            encode = { set -> encodeStringSet(set.map(serializer).toSet()) },
        )

    override fun getAll(): Map<String, *> = synchronized(lock) {
        properties.stringPropertyNames().associateWith { properties.getProperty(it) }
    }

    private inner class FilePreference<T>(
        private val key: String,
        private val defaultValue: T,
        private val decode: (String) -> T,
        private val encode: (T) -> String,
    ) : PreferenceData<T> {
        override fun key(): String = key

        override fun get(): T {
            val raw = readRaw(key) ?: return defaultValue
            return runCatching { decode(raw) }.getOrElse { defaultValue }
        }

        override fun set(value: T) {
            writeRaw(key, encode(value))
        }

        override fun isSet(): Boolean = readRaw(key) != null

        override fun delete() {
            writeRaw(key, null)
        }

        override fun defaultValue(): T = defaultValue

        override fun changes(): Flow<T> =
            keyUpdates
                .filter { it == key }
                .map { get() }
                .onStart { emit(get()) }
                .distinctUntilChanged()

        override fun stateIn(scope: CoroutineScope): StateFlow<T> =
            changes().stateIn(scope, SharingStarted.Eagerly, get())
    }

    companion object {
        private fun encodeStringSet(set: Set<String>): String {
            if (set.isEmpty()) return ""
            val encoder = Base64.getEncoder()
            return set.joinToString("|") { encoder.encodeToString(it.toByteArray(Charsets.UTF_8)) }
        }

        private fun decodeStringSet(raw: String): Set<String> {
            if (raw.isEmpty()) return emptySet()
            val decoder = Base64.getDecoder()
            return raw.split("|")
                .filter { it.isNotEmpty() }
                .mapNotNull { part ->
                    runCatching { String(decoder.decode(part), Charsets.UTF_8) }.getOrNull()
                }
                .toSet()
        }

        fun defaultSettingsFile(): File {
            val appData = System.getenv("APPDATA")
            val baseDir = if (!appData.isNullOrBlank()) {
                File(appData, "CloudStream")
            } else {
                File(System.getProperty("user.home"), ".config/CloudStream")
            }
            return File(baseDir, "settings.properties")
        }
    }
}
