package com.lagradost.cloudstream4

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID

data class WatchRoomState(
    val code: String,
    val hostId: String,
    val mediaTitle: String,
    val sourceName: String,
    val streamUrl: String,
    val referer: String = "",
    val headersJson: String = "{}",
    val linkType: String = "VIDEO",
    val isPlaying: Boolean,
    val positionMs: Long,
    val updatedAtMs: Long,
)

/**
 * Serverless real-time Watch Together using Firebase Firestore REST (`watch_rooms/{code}`).
 * Works cross-platform between Windows Desktop and Android with zero extra backend servers.
 */
object DesktopWatchTogether {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    val clientId: String by lazy { UUID.randomUUID().toString() }

    private const val CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    fun generateRoomCode(): String =
        (1..6).map { CODE_CHARS.random() }.joinToString("")

    fun expectedPositionMs(room: WatchRoomState, nowMs: Long = System.currentTimeMillis()): Long {
        if (!room.isPlaying) return room.positionMs.coerceAtLeast(0L)
        val elapsed = (nowMs - room.updatedAtMs).coerceIn(0L, 15_000L)
        return (room.positionMs + elapsed).coerceAtLeast(0L)
    }

    suspend fun upsertRoom(room: WatchRoomState): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val projectId = DesktopFirebaseSync.projectId
            if (projectId.isBlank()) error("Cloud Sync not configured (missing FIREBASE_PROJECT_ID)")
            val code = room.code.trim().uppercase()
            val payload = buildJsonObject {
                put("fields", buildJsonObject {
                    put("hostId", buildJsonObject { put("stringValue", room.hostId) })
                    put("mediaTitle", buildJsonObject { put("stringValue", room.mediaTitle.take(180)) })
                    put("sourceName", buildJsonObject { put("stringValue", room.sourceName.take(80)) })
                    put("streamUrl", buildJsonObject { put("stringValue", room.streamUrl) })
                    put("referer", buildJsonObject { put("stringValue", room.referer) })
                    put("headersJson", buildJsonObject { put("stringValue", room.headersJson) })
                    put("linkType", buildJsonObject { put("stringValue", room.linkType) })
                    put("isPlaying", buildJsonObject { put("booleanValue", room.isPlaying) })
                    put("positionMs", buildJsonObject { put("integerValue", room.positionMs.coerceAtLeast(0L).toString()) })
                    put("updatedAtMs", buildJsonObject { put("integerValue", room.updatedAtMs.toString()) })
                })
            }.toString()
            val url = "https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/watch_rooms/$code"
            val req = Request.Builder()
                .url(url)
                .patch(payload.toRequestBody(JSON_MEDIA))
                .build()
            DesktopNetworkConfig.sharedOkHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Room update failed (HTTP ${resp.code})")
            }
        }
    }

    suspend fun fetchRoom(rawCode: String): Result<WatchRoomState> = withContext(Dispatchers.IO) {
        runCatching {
            val projectId = DesktopFirebaseSync.projectId
            if (projectId.isBlank()) error("Cloud Sync not configured (missing FIREBASE_PROJECT_ID)")
            val code = rawCode.trim().uppercase()
            if (code.length < 4) error("Enter a valid room code")
            val url = "https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/watch_rooms/$code"
            val req = Request.Builder().url(url).get().build()
            DesktopNetworkConfig.sharedOkHttpClient.newCall(req).execute().use { resp ->
                if (resp.code == 404) error("Room $code not found")
                if (!resp.isSuccessful) error("Failed to join room (HTTP ${resp.code})")
                val obj = json.parseToJsonElement(resp.body.string()).jsonObject
                val f = obj["fields"]?.jsonObject ?: error("Invalid room data")
                val streamUrl = f["streamUrl"]?.jsonObject?.get("stringValue")?.jsonPrimitive?.content.orEmpty()
                if (streamUrl.isBlank()) error("Room has no active video")
                WatchRoomState(
                    code = code,
                    hostId = f["hostId"]?.jsonObject?.get("stringValue")?.jsonPrimitive?.content.orEmpty(),
                    mediaTitle = f["mediaTitle"]?.jsonObject?.get("stringValue")?.jsonPrimitive?.content ?: "Shared Stream",
                    sourceName = f["sourceName"]?.jsonObject?.get("stringValue")?.jsonPrimitive?.content ?: "Party",
                    streamUrl = streamUrl,
                    referer = f["referer"]?.jsonObject?.get("stringValue")?.jsonPrimitive?.content.orEmpty(),
                    headersJson = f["headersJson"]?.jsonObject?.get("stringValue")?.jsonPrimitive?.content ?: "{}",
                    linkType = f["linkType"]?.jsonObject?.get("stringValue")?.jsonPrimitive?.content ?: "VIDEO",
                    isPlaying = f["isPlaying"]?.jsonObject?.get("booleanValue")?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: true,
                    positionMs = f["positionMs"]?.jsonObject?.get("integerValue")?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
                    updatedAtMs = f["updatedAtMs"]?.jsonObject?.get("integerValue")?.jsonPrimitive?.content?.toLongOrNull() ?: System.currentTimeMillis(),
                )
            }
        }
    }

    suspend fun deleteRoom(rawCode: String) = withContext(Dispatchers.IO) {
        runCatching {
            val projectId = DesktopFirebaseSync.projectId
            if (projectId.isBlank()) return@runCatching
            val code = rawCode.trim().uppercase()
            val url = "https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/watch_rooms/$code"
            val req = Request.Builder().url(url).delete().build()
            DesktopNetworkConfig.sharedOkHttpClient.newCall(req).execute().close()
        }
    }

    /** Deletes stale watch rooms older than [maxAgeMs] (default 6 hours). */
    suspend fun cleanupExpiredRooms(maxAgeMs: Long = 6L * 60L * 60L * 1000L) = withContext(Dispatchers.IO) {
        runCatching {
            val projectId = DesktopFirebaseSync.projectId
            if (projectId.isBlank()) return@runCatching
            val listUrl = "https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/watch_rooms?pageSize=100"
            val req = Request.Builder().url(listUrl).get().build()
            val now = System.currentTimeMillis()
            val staleCodes = DesktopNetworkConfig.sharedOkHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching
                val obj = json.parseToJsonElement(resp.body.string()).jsonObject
                val docs = obj["documents"] as? kotlinx.serialization.json.JsonArray ?: return@runCatching
                docs.mapNotNull { el ->
                    val d = el as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                    val name = d["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val updated = d["fields"]?.jsonObject?.get("updatedAtMs")?.jsonObject?.get("integerValue")?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
                    if (now - updated > maxAgeMs) name.substringAfterLast('/') else null
                }
            }
            staleCodes.forEach { deleteRoom(it) }
        }
    }
}
