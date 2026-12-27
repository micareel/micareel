package com.lagradost.cloudstream4

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID

/**
 * Privacy-friendly anonymous usage heartbeat for MicaReel Desktop.
 * Sends only { platform, version, firstSeenMs, lastSeenMs } under a random UUID.
 * No email, IP, watch history, or extension data is ever collected.
 */
object DesktopTelemetry {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private const val MIN_HEARTBEAT_INTERVAL_MS = 12L * 60L * 60L * 1000L // 12 hours

    private val store by lazy { FilePreferenceStore() }
    val enabledPref by lazy { store.getBoolean("telemetry_enabled", true) }
    private val deviceIdPref by lazy { store.getString("telemetry_device_id", "") }
    private val firstSeenPref by lazy { store.getLong("telemetry_first_seen_ms", 0L) }
    private val lastSentPref by lazy { store.getLong("telemetry_last_sent_ms", 0L) }
    private val lastVersionPref by lazy { store.getString("telemetry_last_version", "") }

    fun isEnabled(): Boolean = enabledPref.get()

    fun setEnabled(enabled: Boolean) {
        enabledPref.set(enabled)
    }

    private fun getOrCreateDeviceId(): String {
        val existing = deviceIdPref.get().trim()
        if (existing.isNotEmpty() && existing.startsWith("w-")) return existing
        val raw = buildString {
            append(System.getenv("COMPUTERNAME").orEmpty())
            append("|")
            append(System.getenv("USERNAME").orEmpty())
            append("|")
            append(System.getProperty("os.arch").orEmpty())
        }
        val hash = java.security.MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
        val stableId = "w-$hash"
        deviceIdPref.set(stableId)
        return stableId
    }

    private fun getOrCreateFirstSeen(now: Long): Long {
        val existing = firstSeenPref.get()
        if (existing > 0L) return existing
        firstSeenPref.set(now)
        return now
    }

    suspend fun sendHeartbeatIfDue() = withContext(Dispatchers.IO) {
        runCatching {
            if (!isEnabled()) return@runCatching
            val projectId = DesktopFirebaseSync.projectId
            if (projectId.isBlank()) return@runCatching

            val now = System.currentTimeMillis()
            val version = DesktopUpdateChecker.CURRENT_VERSION
            val lastSent = lastSentPref.get()
            val lastVersion = lastVersionPref.get()

            if (version == lastVersion && lastSent > 0L && (now - lastSent) < MIN_HEARTBEAT_INTERVAL_MS) {
                return@runCatching
            }

            val deviceId = getOrCreateDeviceId()
            val firstSeen = getOrCreateFirstSeen(now)
            val platform = when {
                System.getProperty("os.name").orEmpty().lowercase().contains("mac") -> "macos"
                System.getProperty("os.name").orEmpty().lowercase().contains("linux") -> "linux"
                else -> "windows"
            }

            val payload = buildJsonObject {
                put("fields", buildJsonObject {
                    put("platform", buildJsonObject { put("stringValue", platform) })
                    put("version", buildJsonObject { put("stringValue", version) })
                    put("firstSeenMs", buildJsonObject { put("integerValue", firstSeen.toString()) })
                    put("lastSeenMs", buildJsonObject { put("integerValue", now.toString()) })
                })
            }.toString()

            val docUrl = "https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/telemetry_devices/$deviceId"
            val req = Request.Builder()
                .url(docUrl)
                .patch(payload.toRequestBody(JSON_MEDIA))
                .build()

            DesktopNetworkConfig.sharedOkHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    lastSentPref.set(now)
                    lastVersionPref.set(version)
                }
            }
        }
    }

    suspend fun reportError(tag: String, message: String) = withContext(Dispatchers.IO) {
        runCatching {
            if (!isEnabled()) return@runCatching
            val projectId = DesktopFirebaseSync.projectId
            if (projectId.isBlank()) return@runCatching
            val cleanMsg = message.replace(Regex("https?://\\S+"), "[url]").take(240)
            val errId = UUID.randomUUID().toString()
            val payload = buildJsonObject {
                put("fields", buildJsonObject {
                    put("platform", buildJsonObject { put("stringValue", "windows") })
                    put("version", buildJsonObject { put("stringValue", DesktopUpdateChecker.CURRENT_VERSION) })
                    put("tag", buildJsonObject { put("stringValue", tag.take(40)) })
                    put("message", buildJsonObject { put("stringValue", cleanMsg) })
                    put("atMs", buildJsonObject { put("integerValue", System.currentTimeMillis().toString()) })
                })
            }.toString()
            val docUrl = "https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/telemetry_errors/$errId"
            val req = Request.Builder()
                .url(docUrl)
                .patch(payload.toRequestBody(JSON_MEDIA))
                .build()
            DesktopNetworkConfig.sharedOkHttpClient.newCall(req).execute().close()
        }
    }
}
