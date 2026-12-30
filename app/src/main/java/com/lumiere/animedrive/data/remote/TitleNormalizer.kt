package com.lumiere.animedrive.data.remote

/**
 * Normalizes messy scraped anime titles before querying AniList / Kitsu / Jikan.
 * Examples:
 * - "#Zombie Sagashitemasu" -> ["Zombie Sagashitemasu"]
 * - "Sousou no Frieren Season 2" -> ["Sousou no Frieren Season 2", "Sousou no Frieren"]
 * - "Monster Strike Mera×Death" -> ["Monster Strike Mera×Death", "Monster Strike Mera Death", "Monster Strike Mera x Death", "Monster Strike"]
 * - "Bleach: Thousand-Year Blood War Cour 2" -> ["Bleach: Thousand-Year Blood War Cour 2", "Bleach: Thousand-Year Blood War", "Bleach"]
 */
object TitleNormalizer {
    private val BRACKETED_TAG_RE = Regex("\\[[^\\]]*\\]|\\([^)]*\\)")
    private val SUB_INDO_RE = Regex("(?i)\\b(?:subtitle\\s+indonesia|sub\\s+indo|indo\\s+sub|bd|uncensored)\\b.*$")
    private val SEASON_COUR_SUFFIX_RE = Regex(
        "(?i)(?:\\s*[-:|]?\\s*(?:final\\s+season|the\\s+final|season\\s*\\d+|s\\d+|cour\\s*\\d+|part\\s*\\d+|\\d+(?:st|nd|rd|th)\\s+season))\\b.*$"
    )
    private val LEADING_NOISE_RE = Regex("^[#@*~•·★☆♥♡♪♫†‡※\\-:|\\s]+")
    private val CROSS_SYMBOLS_RE = Regex("[×✕✖]")
    private val DECORATIVE_SYMBOLS_RE = Regex("[#@*~•·★☆♥♡♪♫†‡※]+")
    private val DASH_SPLIT_RE = Regex("\\s+[-–—]\\s+")
    private val MULTISPACE_RE = Regex("\\s+")

    fun cleanTitle(rawTitle: String): String {
        var s = rawTitle.trim()
        s = BRACKETED_TAG_RE.replace(s, " ")
        s = SUB_INDO_RE.replace(s, "")
        s = s.replace('_', ' ')
        s = LEADING_NOISE_RE.replace(s, "")
        s = DECORATIVE_SYMBOLS_RE.replace(s, " ")
        s = MULTISPACE_RE.replace(s, " ").trim(' ', '-', ':', '|', '.')
        return s
    }

    fun stripSeasonOrCour(cleanedTitle: String): String {
        return SEASON_COUR_SUFFIX_RE.replace(cleanedTitle, "")
            .trim(' ', '-', ':', '|', '.')
    }

    fun buildSearchCandidates(rawTitle: String): List<String> {
        val cleaned = cleanTitle(rawTitle)
        if (cleaned.isBlank()) return emptyList()

        val candidates = mutableListOf<String>()
        val seenLower = HashSet<String>()

        fun addCandidate(value: String) {
            val normalized = MULTISPACE_RE.replace(value, " ").trim(' ', '-', ':', '|', '.')
            if (normalized.isNotBlank() && seenLower.add(normalized.lowercase())) {
                candidates += normalized
            }
        }

        // 1. Cleaned title as-is
        addCandidate(cleaned)

        // 2. Replace cross/multiplication symbols (e.g. "Monster Strike Mera×Death")
        if (CROSS_SYMBOLS_RE.containsMatchIn(cleaned)) {
            addCandidate(CROSS_SYMBOLS_RE.replace(cleaned, " "))
            addCandidate(CROSS_SYMBOLS_RE.replace(cleaned, " x "))
        }

        // 3. Title without Season / S2 / Cour / Part / Final Season suffix
        val withoutSeason = stripSeasonOrCour(cleaned)
        if (withoutSeason.isNotBlank()) {
            addCandidate(withoutSeason)
            if (CROSS_SYMBOLS_RE.containsMatchIn(withoutSeason)) {
                addCandidate(CROSS_SYMBOLS_RE.replace(withoutSeason, " "))
                addCandidate(CROSS_SYMBOLS_RE.replace(withoutSeason, " x "))
            }
        }

        val base = MULTISPACE_RE.replace(
            CROSS_SYMBOLS_RE.replace(withoutSeason.ifBlank { cleaned }, " "),
            " ",
        ).trim(' ', '-', ':', '|', '.')

        // 4. Main title before ':' or spaced dash ' - '
        var hasMainTitleSplit = false
        val colonIdx = base.indexOf(':')
        if (colonIdx > 3) {
            val beforeColon = base.substring(0, colonIdx).trim()
            if (beforeColon.length >= 3) {
                addCandidate(beforeColon)
                hasMainTitleSplit = true
            }
        }
        val dashParts = DASH_SPLIT_RE.split(base, limit = 2)
        if (dashParts.size > 1 && dashParts[0].trim().length >= 4) {
            addCandidate(dashParts[0].trim())
            hasMainTitleSplit = true
        }

        // 5. Simplified prefix fallbacks for long/colon-stripped scraped titles
        //    (e.g. "Monster Strike Mera Death" -> "Monster Strike",
        //          "Shin Tennis no Oujisama Kesshou Member Ketteisen" -> "Shin Tennis no Oujisama",
        //          "Tougen Anki Nikko Kegon no Taki-hen" -> "Tougen Anki")
        if (!hasMainTitleSplit) {
            val words = base.split(' ').filter { it.isNotBlank() }
            if (words.size >= 4 && words.last().endsWith("-hen", ignoreCase = true)) {
                val arcMain = words.take(2).joinToString(" ")
                if (arcMain.length >= 6) {
                    addCandidate(arcMain)
                }
            }
            if (words.size >= 5) {
                val prefix4 = words.take(4).joinToString(" ")
                if (prefix4.length >= 12) {
                    addCandidate(prefix4)
                }
            }
            if (words.size >= 4) {
                val prefix2 = words.take(2).joinToString(" ")
                if (prefix2.length >= 10) {
                    addCandidate(prefix2)
                }
            }
        }

        return candidates
    }
}
