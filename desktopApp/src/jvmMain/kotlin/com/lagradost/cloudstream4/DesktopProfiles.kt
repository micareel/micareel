package com.lagradost.cloudstream4

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class UserProfile(
    val id: String,
    val name: String,
    val colorHex: Long = 0xFF3B82F6L,
    val avatarKey: String = "smile",
)

data class ProfileAvatarPreset(
    val key: String,
    val label: String,
    val colorTop: Long,
    val colorBottom: Long,
)

object DesktopProfiles {
    const val DEFAULT_PROFILE_ID = "default"
    val AVATAR_COLORS = listOf(0xFF3B82F6L, 0xFF22C55EL, 0xFFF59E0BL, 0xFFEC4899L, 0xFF8B5CF6L, 0xFF06B6D4L)
    val DEFAULT_AVATARS = listOf(
        ProfileAvatarPreset("smile", "Classic", 0xFF3B82F6L, 0xFF1D4ED8L),
        ProfileAvatarPreset("cool", "Cool", 0xFF8B5CF6L, 0xFFEC4899L),
        ProfileAvatarPreset("cat", "Kitty", 0xFFF59E0BL, 0xFFEA580CL),
        ProfileAvatarPreset("robot", "Bot", 0xFF06B6D4L, 0xFF0284C7L),
        ProfileAvatarPreset("cinema", "Cinema", 0xFFEF4444L, 0xFFBE123CL),
        ProfileAvatarPreset("gamer", "Gamer", 0xFF22C55EL, 0xFF059669L),
        ProfileAvatarPreset("ghost", "Chill", 0xFF6366F1L, 0xFF312E81L),
        ProfileAvatarPreset("star", "VIP", 0xFFFACC15L, 0xFFD97706L),
    )

    fun presetFor(key: String): ProfileAvatarPreset =
        DEFAULT_AVATARS.firstOrNull { it.key == key } ?: DEFAULT_AVATARS.first()

    private val json = Json { ignoreUnknownKeys = true }
    private val store by lazy { FilePreferenceStore() }
    private val profilesPref by lazy { store.getString("desktop_profiles_json", "") }
    val activeProfilePref by lazy { store.getString("desktop_active_profile_id", DEFAULT_PROFILE_ID) }

    fun listProfiles(): List<UserProfile> {
        val raw = profilesPref.get().trim()
        val parsed = if (raw.isNotEmpty()) {
            runCatching { json.decodeFromString<List<UserProfile>>(raw) }.getOrNull()
        } else null
        return if (!parsed.isNullOrEmpty()) parsed else listOf(UserProfile(DEFAULT_PROFILE_ID, "Main", 0xFF3B82F6L, "smile"))
    }

    fun getActiveProfile(): UserProfile {
        val id = activeProfilePref.get().trim().ifBlank { DEFAULT_PROFILE_ID }
        val all = listProfiles()
        return all.firstOrNull { it.id == id } ?: all.first()
    }

    fun setActiveProfile(id: String) {
        activeProfilePref.set(id)
    }

    fun addProfile(name: String, colorHex: Long, avatarKey: String = "smile"): UserProfile {
        val clean = name.trim().take(24).ifBlank { "Profile" }
        val created = UserProfile(
            id = UUID.randomUUID().toString().take(8),
            name = clean,
            colorHex = colorHex,
            avatarKey = avatarKey,
        )
        val updated = listProfiles() + created
        profilesPref.set(json.encodeToString(updated))
        return created
    }

    fun updateProfileAvatar(id: String, avatarKey: String): UserProfile? {
        val preset = presetFor(avatarKey)
        val updated = listProfiles().map {
            if (it.id == id) it.copy(avatarKey = preset.key, colorHex = preset.colorTop) else it
        }
        profilesPref.set(json.encodeToString(updated))
        return updated.firstOrNull { it.id == id }
    }

    fun updateProfile(id: String, name: String, avatarKey: String): UserProfile? {
        val clean = name.trim().take(24).ifBlank { return null }
        val preset = presetFor(avatarKey)
        val updated = listProfiles().map {
            if (it.id == id) it.copy(name = clean, avatarKey = preset.key, colorHex = preset.colorTop) else it
        }
        profilesPref.set(json.encodeToString(updated))
        return updated.firstOrNull { it.id == id }
    }

    fun deleteProfile(id: String) {
        if (id == DEFAULT_PROFILE_ID) return
        val updated = listProfiles().filterNot { it.id == id }
        profilesPref.set(json.encodeToString(updated))
        if (activeProfilePref.get() == id) {
            activeProfilePref.set(DEFAULT_PROFILE_ID)
        }
        libraryFileFor(id).delete()
    }

    fun libraryFileFor(profileId: String): File {
        val dir = DesktopRepositoryManager.defaultDataDir()
        return if (profileId == DEFAULT_PROFILE_ID) {
            File(dir, "library.json")
        } else {
            File(dir, "library_$profileId.json")
        }
    }
}
