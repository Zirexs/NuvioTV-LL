package com.nuvio.tv.ui.screens.player

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class ExternalAudioFingerprintTest {
    @Test fun findsDistinctiveSharedSoundtrackWithOffsetAndGainChanges() {
        val random = Random(23)
        val primary = (100L until 180L).associateWith { FloatArray(4) { random.nextFloat() * 2f - 1f } }
        val secondary = (0L until 300L).associateWith { FloatArray(4) { random.nextFloat() * 2f - 1f } }.toMutableMap()
        for ((frame, feature) in primary) secondary[frame + 23] = FloatArray(4) { feature[it] * 1.7f + (random.nextFloat() - 0.5f) * 0.1f }
        val match = ExternalAudioFingerprintMatcher.match(primary, secondary, 1.0)!!
        assertEquals(10_000L, match.videoMs)
        assertEquals(12_300L, match.audioMs)
        assertTrue(match.score > 0.9)
    }

    @Test fun refusesSilenceAndRepeatedPatterns() {
        val silence = (0L until 100L).associateWith { FloatArray(4) }
        assertNull(ExternalAudioFingerprintMatcher.match(silence, silence, 1.0))
        val repeated = (0L until 400L).associateWith { frame -> FloatArray(4) { if (frame % 2 == 0L) 1f else -1f } }
        assertNull(ExternalAudioFingerprintMatcher.match(repeated.filterKeys { it in 100L..180L }, repeated, 1.0))
    }

    @Test fun detectsRateChangeButRejectsInconsistentCuts() {
        val points = listOf(
            ExternalAudioMatchAnchor(60_000, 57_500, 0.88),
            ExternalAudioMatchAnchor(600_000, 575_900, 0.87),
            ExternalAudioMatchAnchor(1_200_000, 1_151_900, 0.89)
        )
        val fit = ExternalAudioFingerprintMatcher.fit(points)!!
        assertEquals(0.96, fit.rate, 0.0001)
        assertEquals(100L, fit.offsetMs)
        assertNull(ExternalAudioFingerprintMatcher.fit(points.toMutableList().apply { this[1] = this[1].copy(audioMs = 590_000) }))
        assertNull(ExternalAudioFingerprintMatcher.fit(points.take(2)))
        assertNotNull(ExternalAudioFingerprintMatcher.rateHint(8_700_000, 8_332_000))
        assertNull(ExternalAudioFingerprintMatcher.rateHint(8_700_000, 8_700_000))
    }
}
