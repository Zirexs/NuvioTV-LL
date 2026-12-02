package com.nuvio.tv.ui.screens.player

import org.junit.Assert.*
import org.junit.Test

class ExternalAudioPolicyTest {
    @Test fun acceptsHttpsAndPreservesSignedQuery() {
        assertEquals("https://media.example.org/audio.m4a?token=a%2Bb", ExternalAudioPolicy.normalizeHttpsUrl(" https://media.example.org/audio.m4a?token=a%2Bb "))
    }

    @Test fun rejectsUnsupportedAndAmbiguousUrls() {
        listOf("", "http://example.org/a", "file:///sdcard/a", "magnet:?xt=x", "https://", "https://user:pass@example.org/a", "https://example.org/a#x", "https://example.org/a\nb", "https://example.org:99999/a").forEach {
            assertNull(it, ExternalAudioPolicy.normalizeHttpsUrl(it))
        }
    }

    @Test fun doesNotSharePrimaryRequestHeaders() {
        assertTrue(ExternalAudioPolicy.canUsePrimaryHeaders(emptyMap()))
        assertTrue(ExternalAudioPolicy.canUsePrimaryHeaders(mapOf("user-agent" to "Player")))
        assertFalse(ExternalAudioPolicy.canUsePrimaryHeaders(mapOf("Authorization" to "Bearer abc")))
        assertFalse(ExternalAudioPolicy.canUsePrimaryHeaders(mapOf("Cookie" to "session=abc")))
        assertFalse(ExternalAudioPolicy.canUsePrimaryHeaders(mapOf("Referer" to "https://example.org")))
    }
}
