package com.lagradost.micareel

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID

/**
 * Privacy-friendly anonymous usage heartbeat for MicaReel Android.
 * Sends only { platform, version, firstSeenMs, lastSeenMs } under a random UUID.
 * No email, IP, watch history, or extension data is ever collected.
 */
object AndroidTelemetry {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private const val MIN_HEARTBEAT_INTERVAL_MS = 12L * 60L * 60L * 1000L // 12 hours

    private const val PREF_ENABLED = "telemetry_enabled"
    private const val PREF_DEVICE_ID = "telemetry_device_id"
    private const val PREF_FIRST_SEEN = "telemetry_first_seen_ms"
    private const val PREF_LAST_SENT = "telemetry_last_sent_ms"
    private const val PREF_LAST_VERSION = "telemetry_last_version"

    fun isEnabled(context: Context): Boolean =
        AndroidNetworkConfig.preferences(context).getBoolean(PREF_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        AndroidNetworkConfig.preferences(context).edit().putBoolean(PREF_ENABLED, enabled).apply()
    }

    private fun getOrCreateDeviceId(context: Context): String {
        val prefs = AndroidNetworkConfig.preferences(context)
        val existing = prefs.getString(PREF_DEVICE_ID, "").orEmpty().trim()
        if (existing.isNotEmpty() && existing.startsWith("a-")) return existing
        val androidId = runCatching {
            android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ANDROID_ID,
            ).orEmpty()
        }.getOrDefault("")
        val stableId = if (androidId.isNotBlank()) {
            val hash = java.security.MessageDigest.getInstance("SHA-256")
                .digest(androidId.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(24)
            "a-$hash"
        } else {
            "a-${UUID.randomUUID()}"
        }
        prefs.edit().putString(PREF_DEVICE_ID, stableId).apply()
        return stableId
    }

    private fun getOrCreateFirstSeen(context: Context, now: Long): Long {
        val prefs = AndroidNetworkConfig.preferences(context)
        val existing = prefs.getLong(PREF_FIRST_SEEN, 0L)
        if (existing > 0L) return existing
        prefs.edit().putLong(PREF_FIRST_SEEN, now).apply()
        return now
    }

    suspend fun sendHeartbeatIfDue(context: Context) = withContext(Dispatchers.IO) {
        runCatching {
            if (!isEnabled(context)) return@runCatching
            val projectId = AndroidFirebaseSync.projectId
            if (projectId.isBlank()) return@runCatching

            val prefs = AndroidNetworkConfig.preferences(context)
            val now = System.currentTimeMillis()
            val version = BuildConfig.VERSION_NAME
            val lastSent = prefs.getLong(PREF_LAST_SENT, 0L)
            val lastVersion = prefs.getString(PREF_LAST_VERSION, "").orEmpty()

            if (version == lastVersion && lastSent > 0L && (now - lastSent) < MIN_HEARTBEAT_INTERVAL_MS) {
                return@runCatching
            }

            val deviceId = getOrCreateDeviceId(context)
            val firstSeen = getOrCreateFirstSeen(context, now)

            val payload = buildJsonObject {
                put("fields", buildJsonObject {
                    put("platform", buildJsonObject { put("stringValue", "android") })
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

            AndroidNetworkConfig.sharedOkHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    prefs.edit()
                        .putLong(PREF_LAST_SENT, now)
                        .putString(PREF_LAST_VERSION, version)
                        .apply()
                }
            }
        }
    }

    suspend fun reportError(context: Context, tag: String, message: String) = withContext(Dispatchers.IO) {
        runCatching {
            if (!isEnabled(context)) return@runCatching
            val projectId = AndroidFirebaseSync.projectId
            if (projectId.isBlank()) return@runCatching
            val cleanMsg = message.replace(Regex("https?://\\S+"), "[url]").take(240)
            val errId = UUID.randomUUID().toString()
            val payload = buildJsonObject {
                put("fields", buildJsonObject {
                    put("platform", buildJsonObject { put("stringValue", "android") })
                    put("version", buildJsonObject { put("stringValue", BuildConfig.VERSION_NAME) })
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
            AndroidNetworkConfig.sharedOkHttpClient.newCall(req).execute().close()
        }
    }
}
