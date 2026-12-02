package com.nuvio.tv.ui.screens.player

import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class ExternalAudioSyncPoint(val positionMs: Long, val offsetMs: Int)

/** Content correction only, separate from output-device latency. Positive = audio later. */
internal data class ExternalAudioSyncProfile(
    val first: ExternalAudioSyncPoint,
    val second: ExternalAudioSyncPoint? = null
) {
    fun offsetAt(positionMs: Long): Int {
        val end = second ?: return first.offsetMs
        val span = end.positionMs - first.positionMs
        if (span <= 0L) return first.offsetMs
        // Restrict extrapolation beyond the measured interval to ten minutes.
        val elapsed = (positionMs.coerceIn(
            (first.positionMs - 600_000L).coerceAtLeast(0L),
            end.positionMs + 600_000L
        ) - first.positionMs).toDouble()
        val correction = first.offsetMs + (end.offsetMs - first.offsetMs) * elapsed / span
        return correction.roundToInt().coerceIn(-60_000, 60_000)
    }

    fun encode(): String = listOfNotNull(
        first.positionMs.toString(), first.offsetMs.toString(),
        second?.positionMs?.toString(), second?.offsetMs?.toString()
    ).joinToString(",")

    companion object {
        const val MIN_ANCHOR_SEPARATION_MS = 300_000L
        const val MAX_DRIFT_PPM = 1_000.0
        private const val MAX_POSITION_MS = 86_400_000L

        fun constant(offsetMs: Int): ExternalAudioSyncProfile =
            ExternalAudioSyncProfile(ExternalAudioSyncPoint(0L, offsetMs.coerceIn(-60_000, 60_000)))

        fun fit(a: ExternalAudioSyncPoint, b: ExternalAudioSyncPoint): ExternalAudioSyncProfile? {
            if (!valid(a) || !valid(b)) return null
            val (first, second) = if (a.positionMs <= b.positionMs) a to b else b to a
            val span = second.positionMs - first.positionMs
            if (span < MIN_ANCHOR_SEPARATION_MS) return null
            val ppm = abs(second.offsetMs - first.offsetMs).toDouble() * 1_000_000.0 / span
            if (ppm > MAX_DRIFT_PPM) return null
            return ExternalAudioSyncProfile(first, second)
        }

        private fun valid(point: ExternalAudioSyncPoint): Boolean =
            point.positionMs in 0L..MAX_POSITION_MS && point.offsetMs in -60_000..60_000

        fun decode(encoded: String): ExternalAudioSyncProfile? {
            val pieces = encoded.split(',')
            if (pieces.size != 2 && pieces.size != 4) return null
            val first = ExternalAudioSyncPoint(
                pieces[0].toLongOrNull() ?: return null, pieces[1].toIntOrNull() ?: return null
            )
            if (!valid(first)) return null
            if (pieces.size == 2) return ExternalAudioSyncProfile(first)
            return fit(first, ExternalAudioSyncPoint(
                pieces[2].toLongOrNull() ?: return null, pieces[3].toIntOrNull() ?: return null
            ))
        }

        /** Include exact URL identities, episode, engine/track and user profile; persist only the digest. */
        fun key(parts: List<String>): String {
            val input = parts.joinToString("") { "${it.length}:$it" }
            return MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
    }
}
