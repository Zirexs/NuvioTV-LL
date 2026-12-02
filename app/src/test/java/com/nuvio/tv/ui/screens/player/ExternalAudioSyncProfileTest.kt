package com.nuvio.tv.ui.screens.player

import org.junit.Assert.*
import org.junit.Test

class ExternalAudioSyncProfileTest {
    @Test fun constantOffsetsAreBounded() {
        assertEquals(250, ExternalAudioSyncProfile.constant(250).offsetAt(1_000_000))
        assertEquals(-60_000, ExternalAudioSyncProfile.constant(-100_000).offsetAt(0))
    }

    @Test fun driftInterpolatesAndLimitsExtrapolation() {
        val model = ExternalAudioSyncProfile.fit(
            ExternalAudioSyncPoint(600_000, 100), ExternalAudioSyncPoint(1_200_000, 400)
        )!!
        assertEquals(100, model.offsetAt(600_000))
        assertEquals(250, model.offsetAt(900_000))
        assertEquals(400, model.offsetAt(1_200_000))
        assertEquals(700, model.offsetAt(9_000_000))
        assertEquals(-200, model.offsetAt(0))
        assertEquals(model, ExternalAudioSyncProfile.decode(model.encode()))
    }

    @Test fun rejectsBadCalibrationAndCorruptStorage() {
        assertNull(ExternalAudioSyncProfile.fit(ExternalAudioSyncPoint(0, 0), ExternalAudioSyncPoint(299_999, 10)))
        assertNull(ExternalAudioSyncProfile.fit(ExternalAudioSyncPoint(0, 0), ExternalAudioSyncPoint(300_000, 301)))
        assertNull(ExternalAudioSyncProfile.fit(ExternalAudioSyncPoint(-1, 0), ExternalAudioSyncPoint(600_000, 0)))
        assertNull(ExternalAudioSyncProfile.decode("0,99999"))
        assertNull(ExternalAudioSyncProfile.decode("0,0,foo,2"))
        assertEquals(ExternalAudioSyncProfile.constant(-100), ExternalAudioSyncProfile.decode("0,-100"))
    }

    @Test fun identityDoesNotCollideAcrossTrackAndSourcePairs() {
        val first = ExternalAudioSyncProfile.key(listOf("tt123", "video", "audio", "exo:1"))
        assertEquals(64, first.length)
        assertEquals(first, ExternalAudioSyncProfile.key(listOf("tt123", "video", "audio", "exo:1")))
        assertNotEquals(first, ExternalAudioSyncProfile.key(listOf("tt123", "video", "different", "exo:1")))
        assertNotEquals(first, ExternalAudioSyncProfile.key(listOf("tt123", "video", "audio", "mpv:1")))
        assertNotEquals(ExternalAudioSyncProfile.key(listOf("ab", "c")), ExternalAudioSyncProfile.key(listOf("a", "bc")))
    }
}
