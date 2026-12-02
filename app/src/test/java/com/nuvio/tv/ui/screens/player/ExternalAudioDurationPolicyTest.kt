package com.nuvio.tv.ui.screens.player

import org.junit.Assert.*
import org.junit.Test

class ExternalAudioDurationPolicyTest {
    @Test fun durationCheckRejectsUnknownAndAlternateCuts() {
        assertFalse(ExternalAudioPolicy.durationsCompatible(0L, 120_000L))
        assertFalse(ExternalAudioPolicy.durationsCompatible(120_000L, -9223372036854775807L))
        assertFalse(ExternalAudioPolicy.durationsCompatible(7_200_000L, 7_500_000L))
        assertFalse(ExternalAudioPolicy.durationsCompatible(7_200_000L, 6_912_000L))
        assertFalse(ExternalAudioPolicy.durationsCompatible(7_200_000L, 7_205_000L))
    }

    @Test fun allowsSmallContainerDurationDifferencesInEitherDirection() {
        assertTrue(ExternalAudioPolicy.durationsCompatible(7_200_000L, 7_203_000L))
        assertTrue(ExternalAudioPolicy.durationsCompatible(7_203_000L, 7_200_000L))
        assertTrue(ExternalAudioPolicy.durationsCompatible(120_000L, 119_500L))
        assertFalse(ExternalAudioPolicy.durationsCompatible(120_000L, 121_500L))
        assertTrue(ExternalAudioPolicy.durationsCompatible(7_200_000L, 7_204_000L))
    }
}
