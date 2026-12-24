package com.lagradost.cloudstream4

import com.lagradost.cloudstream3.SubtitleFile
import kotlinx.serialization.Serializable

/** What the viewer picked in "Audio & Subtitles". Track numbers differ between sources, so names are kept. */
@Serializable
data class SavedTrack(
    val title: String = "",
    val lang: String? = null,
    /** Position among the tracks of the same kind, only used when nothing has a name */
    val position: Int = -1,
    val count: Int = 0,
    /** Subtitle file from the viewer's own computer. It fits one episode only. */
    val localFile: String? = null,
    val localEpisode: Int = -1,
)

@Serializable
data class TrackChoice(
    val audio: SavedTrack? = null,
    val subtitle: SavedTrack? = null,
    val subtitlesOff: Boolean = false,
    val updatedAt: Long = 0L,
)

internal object TrackChoices {
    private val languages: Map<String, String> = buildMap {
        java.util.Locale.getISOLanguages().forEach { code ->
            val locale = java.util.Locale.of(code)
            put(code, code)
            runCatching { put(locale.isO3Language, code) }
            put(locale.getDisplayLanguage(java.util.Locale.ENGLISH).lowercase(), code)
        }
        // Older three letter codes that are still common in video files
        mapOf(
            "chi" to "zh", "ger" to "de", "fre" to "fr", "dut" to "nl", "gre" to "el", "per" to "fa", "rum" to "ro",
            "cze" to "cs", "slo" to "sk", "may" to "ms", "ice" to "is", "alb" to "sq", "arm" to "hy", "bur" to "my",
            "geo" to "ka", "mac" to "mk", "baq" to "eu", "wel" to "cy", "tib" to "bo", "bangla" to "bn",
            "mandarin" to "zh", "farsi" to "fa",
        ).forEach { (name, code) -> put(name, code) }
    }

    /** "en", "eng", "en-US" and "English [CC]" are all "en". Null when no language is named. */
    fun languageOf(title: String, lang: String?): String? {
        lang?.lowercase()?.let { raw -> (languages[raw] ?: languages[raw.substringBefore('-').substringBefore('_')])?.let { return it } }
        val words = title.lowercase().split(Regex("[^\\p{L}]+")).filter { it.length >= 3 }
        return words.firstNotNullOfOrNull { word ->
            // Full names or three letter codes only: "is", "no" and "it" are ordinary words
            languages[word]
        } ?: languages[title.trim().lowercase()]
    }

    /** Index of the track that fits the saved one best, or -1 when none is close enough. */
    fun bestMatch(options: List<Pair<String, String?>>, saved: SavedTrack): Int {
        if (options.isEmpty()) return -1
        val wantedLanguage = languageOf(saved.title, saved.lang)
        val savedTitle = saved.title.trim().lowercase()
        if (savedTitle.isNotEmpty() || wantedLanguage != null) {
            val languagesOfOptions = options.map { (title, lang) -> languageOf(title, lang) }
            val sameTitle = options.indices.filter { savedTitle.isNotEmpty() && options[it].first.trim().lowercase() == savedTitle }
            sameTitle.firstOrNull { languagesOfOptions[it] == wantedLanguage }?.let { return it }
            if (wantedLanguage == null) return sameTitle.firstOrNull() ?: -1
            val sameLanguage = options.indices.filter { languagesOfOptions[it] == wantedLanguage }
            // Same place first, so that "English" is not replaced by "English (signs only)"
            return sameLanguage.firstOrNull { it == saved.position && options.size == saved.count }
                ?: sameLanguage.firstOrNull()
                ?: -1
        }
        return saved.position.takeIf { saved.count == options.size && it in options.indices } ?: -1
    }

    fun save(title: String, lang: String?, position: Int, count: Int) = SavedTrack(title, lang, position, count)

    /** The separate subtitle file to load together with the video. */
    fun subtitleFile(files: List<SubtitleFile>, choice: TrackChoice, episodeIndex: Int): SubtitleFile? {
        if (choice.subtitlesOff) return null
        val saved = choice.subtitle ?: return null
        return files.getOrNull(bestMatch(files.map { it.lang to null }, saved.copy(position = -1, count = 0)))
            .takeIf { saved.localFile == null || saved.localEpisode != episodeIndex }
    }
}
