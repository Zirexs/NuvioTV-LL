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

    fun canUsePrimaryHeaders(headers: Map<String, String>): Boolean =
        headers.all { (key, value) -> value.isBlank() || key.equals("User-Agent", ignoreCase = true) }
}
