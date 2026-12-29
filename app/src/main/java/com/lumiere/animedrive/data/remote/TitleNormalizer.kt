package com.lumiere.animedrive.data.remote

/**
 * Normalizes messy scraped anime titles before querying AniList / Jikan.
 * Examples:
 * - "#Zombie Sagashitemasu" -> ["Zombie Sagashitemasu"]
 * - "Sousou no Frieren Season 2" -> ["Sousou no Frieren Season 2", "Sousou no Frieren"]
 * - "Bleach: Thousand-Year Blood War Cour 2" -> ["Bleach: Thousand-Year Blood War Cour 2", "Bleach: Thousand-Year Blood War"]
 */
object TitleNormalizer {
    private val BRACKETED_TAG_RE = Regex("\\[[^\\]]*\\]|\\([^)]*\\)")
    private val SUB_INDO_RE = Regex("(?i)\\b(?:subtitle\\s+indonesia|sub\\s+indo|indo\\s+sub|bd|uncensored)\\b.*$")
    private val SEASON_COUR_SUFFIX_RE = Regex(
        "(?i)(?:\\s*[-:|]?\\s*(?:season\\s*\\d+|s\\d+|cour\\s*\\d+|part\\s*\\d+|\\d+(?:st|nd|rd|th)\\s+season))\\b.*$"
    )
    private val LEADING_NOISE_RE = Regex("^[#@*~•·\\-:|\\s]+")
    private val UNSAFE_SYMBOLS_RE = Regex("[#@*~•·]+")
    private val MULTISPACE_RE = Regex("\\s+")

    fun cleanTitle(rawTitle: String): String {
        var s = rawTitle.trim()
        s = BRACKETED_TAG_RE.replace(s, " ")
        s = SUB_INDO_RE.replace(s, "")
        s = s.replace('_', ' ')
        s = LEADING_NOISE_RE.replace(s, "")
        s = UNSAFE_SYMBOLS_RE.replace(s, " ")
        s = MULTISPACE_RE.replace(s, " ").trim(' ', '-', ':', '|', '.')
        return s
    }

    fun stripSeasonOrCour(cleanedTitle: String): String {
        val stripped = SEASON_COUR_SUFFIX_RE.replace(cleanedTitle, "")
            .trim(' ', '-', ':', '|', '.')
        return stripped
    }

    fun buildSearchCandidates(rawTitle: String): List<String> {
        val cleaned = cleanTitle(rawTitle)
        if (cleaned.isBlank()) return emptyList()

        val candidates = linkedSetOf<String>()
        candidates += cleaned

        val withoutSeason = stripSeasonOrCour(cleaned)
        if (withoutSeason.isNotBlank() && !withoutSeason.equals(cleaned, ignoreCase = true)) {
            candidates += withoutSeason
        }

        // Fallback: if title contains a colon subtitle (e.g. "Main Title: Arc Name"), try main title too
        val colonIdx = withoutSeason.indexOf(':')
        if (colonIdx > 3) {
            val beforeColon = withoutSeason.substring(0, colonIdx).trim()
            if (beforeColon.length >= 3) {
                candidates += beforeColon
            }
        }

        return candidates.toList()
    }
}
