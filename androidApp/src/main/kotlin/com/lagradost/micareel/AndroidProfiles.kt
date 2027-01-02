package com.lagradost.micareel

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class AndroidUserProfile(
    val id: String,
    val name: String,
    val colorHex: Long = 0xFF3B82F6L,
    val avatarKey: String = "smile",
)

data class AndroidAvatarPreset(
    val key: String,
    val label: String,
    val colorTop: Long,
    val colorBottom: Long,
)

object AndroidProfiles {
    const val DEFAULT_PROFILE_ID = "default"
    val AVATAR_COLORS = listOf(0xFF3B82F6L, 0xFF22C55EL, 0xFFF59E0BL, 0xFFEC4899L, 0xFF8B5CF6L, 0xFF06B6D4L)
    val DEFAULT_AVATARS = listOf(
        AndroidAvatarPreset("smile", "Classic", 0xFF3B82F6L, 0xFF1D4ED8L),
        AndroidAvatarPreset("cool", "Cool", 0xFF8B5CF6L, 0xFFEC4899L),
        AndroidAvatarPreset("cat", "Kitty", 0xFFF59E0BL, 0xFFEA580CL),
        AndroidAvatarPreset("robot", "Bot", 0xFF06B6D4L, 0xFF0284C7L),
        AndroidAvatarPreset("cinema", "Cinema", 0xFFEF4444L, 0xFFBE123CL),
        AndroidAvatarPreset("gamer", "Gamer", 0xFF22C55EL, 0xFF059669L),
        AndroidAvatarPreset("ghost", "Chill", 0xFF6366F1L, 0xFF312E81L),
        AndroidAvatarPreset("star", "VIP", 0xFFFACC15L, 0xFFD97706L),
    )

    fun presetFor(key: String): AndroidAvatarPreset =
        DEFAULT_AVATARS.firstOrNull { it.key == key } ?: DEFAULT_AVATARS.first()

    private const val PREF_PROFILES = "android_profiles_json"
    private const val PREF_ACTIVE = "android_active_profile_id"
    private val json = Json { ignoreUnknownKeys = true }

    fun listProfiles(context: Context): List<AndroidUserProfile> {
        val raw = AndroidNetworkConfig.preferences(context).getString(PREF_PROFILES, "").orEmpty().trim()
        val parsed = if (raw.isNotEmpty()) {
            runCatching { json.decodeFromString<List<AndroidUserProfile>>(raw) }.getOrNull()
        } else null
        return if (!parsed.isNullOrEmpty()) parsed else listOf(AndroidUserProfile(DEFAULT_PROFILE_ID, "Main", 0xFF3B82F6L, "smile"))
    }

    fun getActiveProfile(context: Context): AndroidUserProfile {
        val id = AndroidNetworkConfig.preferences(context).getString(PREF_ACTIVE, DEFAULT_PROFILE_ID)
            .orEmpty().ifBlank { DEFAULT_PROFILE_ID }
        val all = listProfiles(context)
        return all.firstOrNull { it.id == id } ?: all.first()
    }

    fun setActiveProfile(context: Context, id: String) {
        AndroidNetworkConfig.preferences(context).edit().putString(PREF_ACTIVE, id).apply()
    }

    fun addProfile(context: Context, name: String, colorHex: Long, avatarKey: String = "smile"): AndroidUserProfile {
        val clean = name.trim().take(24).ifBlank { "Profile" }
        val created = AndroidUserProfile(
            id = UUID.randomUUID().toString().take(8),
            name = clean,
            colorHex = colorHex,
            avatarKey = avatarKey,
        )
        val updated = listProfiles(context) + created
        AndroidNetworkConfig.preferences(context).edit()
            .putString(PREF_PROFILES, json.encodeToString(updated))
            .apply()
        return created
    }

    fun updateProfileAvatar(context: Context, id: String, avatarKey: String): AndroidUserProfile? {
        val preset = presetFor(avatarKey)
        val updated = listProfiles(context).map {
            if (it.id == id) it.copy(avatarKey = preset.key, colorHex = preset.colorTop) else it
        }
        AndroidNetworkConfig.preferences(context).edit()
            .putString(PREF_PROFILES, json.encodeToString(updated))
            .apply()
        return updated.firstOrNull { it.id == id }
    }

    fun updateProfile(context: Context, id: String, name: String, avatarKey: String): AndroidUserProfile? {
        val clean = name.trim().take(24).ifBlank { return null }
        val preset = presetFor(avatarKey)
        val updated = listProfiles(context).map {
            if (it.id == id) it.copy(name = clean, avatarKey = preset.key, colorHex = preset.colorTop) else it
        }
        AndroidNetworkConfig.preferences(context).edit()
            .putString(PREF_PROFILES, json.encodeToString(updated))
            .apply()
        return updated.firstOrNull { it.id == id }
    }

    fun deleteProfile(context: Context, id: String) {
        if (id == DEFAULT_PROFILE_ID) return
        val updated = listProfiles(context).filterNot { it.id == id }
        val prefs = AndroidNetworkConfig.preferences(context)
        prefs.edit().putString(PREF_PROFILES, json.encodeToString(updated)).apply()
        if (prefs.getString(PREF_ACTIVE, DEFAULT_PROFILE_ID) == id) {
            setActiveProfile(context, DEFAULT_PROFILE_ID)
        }
        libraryFileFor(context, id).delete()
    }

    fun libraryFileFor(context: Context, profileId: String): File {
        val dir = File(context.filesDir, "MicaReel").apply { mkdirs() }
        return if (profileId == DEFAULT_PROFILE_ID) {
            File(dir, "library.json")
        } else {
            File(dir, "library_$profileId.json")
        }
    }
}
