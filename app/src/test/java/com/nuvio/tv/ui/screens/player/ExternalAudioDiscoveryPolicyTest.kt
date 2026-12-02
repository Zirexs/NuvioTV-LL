package com.nuvio.tv.ui.screens.player

import org.junit.Assert.*
import org.junit.Test

class ExternalAudioDiscoveryPolicyTest {
    @Test fun exactMovieAndEpisodeIds() {
        assertEquals(ExternalAudioRequest("movie", "tt1234567", null, null),
            ExternalAudioPolicy.contentRequest("movie", "tt1234567", null, null, null))
        assertEquals(ExternalAudioRequest("series", "tt1234567:2:4", 2, 4),
            ExternalAudioPolicy.contentRequest("series", "tt1234567", "tt1234567:2:4", 2, 4))
        assertEquals("tmdb:123:1:2", ExternalAudioPolicy.contentRequest("tv", "tmdb:123", null, 1, 2)?.videoId)
        assertNull(ExternalAudioPolicy.contentRequest("series", "tt1234567", "tt1234567:2:3", 2, 4))
        assertNull(ExternalAudioPolicy.contentRequest("series", "tt1234567", null, 2, null))
        assertNull(ExternalAudioPolicy.contentRequest("movie", "custom:123", null, null, null))
        assertNull(ExternalAudioPolicy.contentRequest("live", "tt1234567", null, null, null))
    }

    @Test fun languageMustBeExplicit() {
        assertTrue(ExternalAudioPolicy.isLithuanian("lt-LT"))
        assertTrue(ExternalAudioPolicy.isLithuanian("lit"))
        assertFalse(ExternalAudioPolicy.isLithuanian("LTstream"))
        assertTrue(ExternalAudioPolicy.explicitlyLithuanianAudio(listOf("lit"), emptyList()))
        assertFalse(ExternalAudioPolicy.explicitlyLithuanianAudio(listOf("en", "lit"), emptyList()))
        assertTrue(ExternalAudioPolicy.explicitlyLithuanianAudio(null, listOf("Lithuanian audio")))
        assertTrue(ExternalAudioPolicy.explicitlyLithuanianAudio(null, listOf("LT dub")))
        assertFalse(ExternalAudioPolicy.explicitlyLithuanianAudio(null, listOf("LT subtitles")))
        assertFalse(ExternalAudioPolicy.explicitlyLithuanianAudio(null, listOf("LTstream")))
        assertTrue(ExternalAudioPolicy.explicitlyLithuanianAudio(null, listOf("Lithuanian")))
        assertTrue(ExternalAudioPolicy.explicitlyLithuanianAudio(null, listOf("LT")))
        assertFalse(ExternalAudioPolicy.explicitlyLithuanianAudio(null, listOf("Lithuanian subtitles")))
        assertFalse(ExternalAudioPolicy.explicitlyLithuanianAudio(listOf("en"), listOf("LT audio")))
    }

    @Test fun unlabelledAudioRequiresNoContradictoryLanguageMetadata() {
        assertTrue(ExternalAudioPolicy.mayOfferUnlabelledAudio(null, listOf("1080p", "MP4")))
        assertTrue(ExternalAudioPolicy.mayOfferUnlabelledAudio(listOf("und"), emptyList()))
        assertFalse(ExternalAudioPolicy.mayOfferUnlabelledAudio(listOf("en"), emptyList()))
        assertFalse(ExternalAudioPolicy.mayOfferUnlabelledAudio(null, listOf("LT subtitles")))
    }

    @Test fun providerMustBeHttpsAndCredentialFree() {
        assertEquals("https://media.example.org/addon", ExternalAudioPolicy.providerBaseUrl("https://media.example.org/addon/manifest.json"))
        assertEquals("https://media.example.org/addon", ExternalAudioPolicy.providerBaseUrl("https://media.example.org/addon/"))
        assertNull(ExternalAudioPolicy.providerBaseUrl("https://media.example.org/manifest.json?token=secret"))
        assertNull(ExternalAudioPolicy.providerBaseUrl("http://media.example.org/manifest.json"))
    }
}
