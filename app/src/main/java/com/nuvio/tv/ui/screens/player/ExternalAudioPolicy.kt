package com.nuvio.tv.ui.screens.player

import java.net.URI

/** Pure validation for explicitly supplied, authorized external audio URLs. */
internal object ExternalAudioPolicy {
    fun normalizeHttpsUrl(input: String): String? {
        val value = input.trim()
        if (value.isEmpty() || value.length > 8192 || value.any { it.isISOControl() }) return null
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank()) return null
        if (uri.rawUserInfo != null || uri.rawFragment != null || uri.port == 0 || uri.port > 65535) return null
        return value
    }

    /** Match only explicit language values, not arbitrary provider names. */
    fun isLithuanian(value: String?): Boolean =
        value?.trim()?.lowercase(java.util.Locale.ROOT)?.substringBefore('-') in
            setOf("lt", "lit", "lithuanian", "lietuvių", "lietuviu", "lietuviškai")

    private val movieIdPattern = Regex("^(tt[0-9]{5,12}|tmdb:[0-9]{1,12})$")
    private val lithuanianAudioLabel = Regex(
        """(?iu)(?:\b(?:lt|lit|lithuanian|lietuvių|lietuviu)\s*[-: ]?\s*(?:audio|dub(?:bed)?|įgarsinimas|garsas)\b|\b(?:audio|dub(?:bed)?|įgarsinimas|garsas)\s*[-: ]?\s*(?:lt|lit|lithuanian|lietuvių|lietuviu)\b|\blietuviškai\b)"""
    )
    private val subtitleLabel = Regex("""(?iu)\b(?:subs?|subtitles?|subtitrai|subtitrų)\b""")

    fun explicitlyLithuanianAudio(languages: List<String>?, labels: List<String?>): Boolean {
        val known = languages.orEmpty().filter { it.isNotBlank() }
        if (known.isNotEmpty()) return known.all(::isLithuanian)
        return labels.filterNotNull().any {
            (isLithuanian(it) || lithuanianAudioLabel.containsMatchIn(it)) && !subtitleLabel.containsMatchIn(it)
        }
    }

    /** Unlabelled media may be offered for listening only with explicit user opt-in.
     * Do not interpret explicit non-Lithuanian language metadata or subtitles as a dub.
     */
    fun mayOfferUnlabelledAudio(languages: List<String>?, labels: List<String?>): Boolean {
        val known = languages.orEmpty().filter {
            it.isNotBlank() && it.trim().lowercase(java.util.Locale.ROOT) !in setOf("und", "unknown", "undefined")
        }
        if (known.isNotEmpty()) return false
        return labels.filterNotNull().none { subtitleLabel.containsMatchIn(it) }
    }

    /** Do not accidentally query a series root or a different episode. */
    fun contentRequest(type: String?, contentId: String?, videoId: String?, season: Int?, episode: Int?): ExternalAudioRequest? {
        val id = contentId?.trim()?.takeIf(movieIdPattern::matches) ?: return null
        return when (type?.lowercase(java.util.Locale.ROOT)) {
            "movie" -> ExternalAudioRequest("movie", id, null, null)
            "series", "tv" -> {
                if (season == null || season < 0 || episode == null || episode < 1) return null
                val expected = "$id:$season:$episode"
                if (!videoId.isNullOrBlank() && videoId != expected) return null
                ExternalAudioRequest("series", expected, season, episode)
            }
            else -> null
        }
    }

    /** Match a deliberately configured, installed addon. Query-bearing credentials are not stored here. */
    fun providerBaseUrl(input: String): String? {
        val normalized = normalizeHttpsUrl(input) ?: return null
        val uri = URI(normalized)
        if (uri.rawQuery != null) return null
        val trimmed = normalized.trimEnd('/')
        return if (trimmed.endsWith("/manifest.json", ignoreCase = true)) {
            trimmed.dropLast("/manifest.json".length).trimEnd('/')
        } else trimmed
    }

    /**
     * A duration match rejects obvious alternate cuts and frame-rate conversions.
     * It is a screening check, not proof of lip synchronization.
     */
    fun durationsCompatible(primaryMs: Long, secondaryMs: Long): Boolean {
        if (primaryMs <= 0L || secondaryMs <= 0L) return false
        val tolerance = (primaryMs / 1000L).coerceIn(1000L, 4000L)
        val difference = maxOf(primaryMs, secondaryMs) - minOf(primaryMs, secondaryMs)
        return difference <= tolerance
    }

    fun canUsePrimaryHeaders(headers: Map<String, String>): Boolean =
        headers.all { (key, value) -> value.isBlank() || key.equals("User-Agent", ignoreCase = true) }
}

internal data class ExternalAudioRequest(
    val type: String,
    val videoId: String,
    val season: Int?,
    val episode: Int?
)
