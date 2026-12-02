package com.nuvio.tv.ui.screens.player

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** Compact non-verbal soundtrack features. No PCM or fingerprints are persisted. */
internal class ExternalAudioFingerprint {
    companion object {
        const val FRAME_US = 100_000L
        const val FRAME_MS = 100L
        const val BAND_COUNT = 4
    }

    private data class Bin(val energies: DoubleArray = DoubleArray(BAND_COUNT), var count: Int = 0)
    private val bins = sortedMapOf<Long, Bin>()
    private var low = 0.0
    private var mid = 0.0
    private var high = 0.0

    /** Decimated PCM from the non-centre channels of a surround track where available. */
    fun accept(sample: Double, timeUs: Long, sampleRate: Int) {
        if (!sample.isFinite() || timeUs < 0 || sampleRate < 6_000) return
        val x = sample.coerceIn(-4.0, 4.0)
        low += (x - low) * (1.0 - kotlin.math.exp(-2.0 * Math.PI * 200.0 / sampleRate))
        mid += (x - mid) * (1.0 - kotlin.math.exp(-2.0 * Math.PI * 800.0 / sampleRate))
        high += (x - high) * (1.0 - kotlin.math.exp(-2.0 * Math.PI * 2_500.0 / sampleRate))
        val bin = bins.getOrPut(timeUs / FRAME_US) { Bin() }
        val b0 = low
        val b1 = mid - low
        val b2 = high - mid
        val b3 = x - high
        bin.energies[0] += b0 * b0
        bin.energies[1] += b1 * b1
        bin.energies[2] += b2 * b2
        bin.energies[3] += b3 * b3
        bin.count++
    }

    /** Log energy changes suppress fixed gain/EQ differences; discard gaps and near-silence. */
    fun finish(): Map<Long, FloatArray> {
        val result = linkedMapOf<Long, FloatArray>()
        var previousIndex = Long.MIN_VALUE
        var previous: DoubleArray? = null
        for ((index, bin) in bins) {
            if (bin.count < 400) {
                previous = null
                continue
            }
            val energy = DoubleArray(BAND_COUNT) { bin.energies[it] / bin.count }
            val logEnergy = DoubleArray(BAND_COUNT) { ln(1e-8 + energy[it]) }
            val last = previous
            if (last != null && previousIndex + 1 == index && energy.sum() > 1e-7) {
                result[index] = FloatArray(BAND_COUNT) { (logEnergy[it] - last[it]).coerceIn(-3.0, 3.0).toFloat() }
            }
            previousIndex = index
            previous = logEnergy
        }
        return result
    }
}

internal data class ExternalAudioMatchAnchor(
    val videoMs: Long,
    val audioMs: Long,
    val score: Double
)

/** secondaryTime = rate * primaryTime + intercept; not a playback speed command. */
internal data class ExternalAudioAlignment(
    val rate: Double,
    val interceptMs: Double,
    val maxResidualMs: Double,
    val anchors: Int
) {
    val offsetMs: Long get() = (-interceptMs).roundToLong()
}

internal object ExternalAudioFingerprintMatcher {
    /** Compare band-energy onsets across a bounded offset window and plausible duration ratio. */
    fun match(
        primary: Map<Long, FloatArray>,
        secondary: Map<Long, FloatArray>,
        predictedRate: Double,
        searchRadiusFrames: Int = 120
    ): ExternalAudioMatchAnchor? {
        if (primary.size < 45 || secondary.size < 45 || predictedRate !in 0.90..1.10) return null
        val start = primary.keys.minOrNull() ?: return null
        val frames = primary.entries.sortedBy { it.key }
        val prediction = (start * predictedRate).roundToLong()
        val rates = listOf(predictedRate, 1.0, 24.0 / 25.0, (24_000.0 / 1_001.0) / 25.0, 25.0 / 24.0, 25.0 / (24_000.0 / 1_001.0))
            .filter { abs(it - predictedRate) <= 0.06 }.distinct()
        val candidates = ArrayList<Pair<Long, Double>>()
        for (shift in -searchRadiusFrames..searchRadiusFrames) {
            val target = prediction + shift
            if (target < 0) continue
            var best = -1.0
            for (rate in rates) {
                var dot = 0.0
                var aa = 0.0
                var bb = 0.0
                var matched = 0
                for ((index, a) in frames) {
                    val secondaryIndex = target + ((index - start) * rate).roundToLong()
                    val other = secondary[secondaryIndex] ?: continue
                    if (a.size != ExternalAudioFingerprint.BAND_COUNT || other.size != a.size) continue
                    for (band in a.indices) {
                        dot += a[band].toDouble() * other[band]
                        aa += a[band].toDouble() * a[band]
                        bb += other[band].toDouble() * other[band]
                    }
                    matched++
                }
                if (matched < 45 || matched < frames.size * 0.75 || aa < 5 || bb < 5) continue
                val score = dot / sqrt(aa * bb)
                if (score > best) best = score
            }
            if (best >= 0.0) candidates += target to best
        }
        val best = candidates.maxByOrNull { it.second } ?: return null
        val rival = candidates.filter { abs(it.first - best.first) >= 8 }.maxOfOrNull { it.second } ?: 0.0
        if (best.second < 0.62 || best.second - rival < 0.10) return null
        return ExternalAudioMatchAnchor(start * 100L, best.first * 100L, best.second)
    }

    /** Require three independently matched spots, separated across the film. */
    fun fit(anchors: List<ExternalAudioMatchAnchor>): ExternalAudioAlignment? {
        val points = anchors.sortedBy { it.videoMs }
        if (points.size < 3 || points.last().videoMs - points.first().videoMs < 120_000L) return null
        if (points.any { it.score < 0.62 }) return null
        val x = points.map { it.videoMs.toDouble() }.average()
        val y = points.map { it.audioMs.toDouble() }.average()
        val variance = points.sumOf { (it.videoMs - x) * (it.videoMs - x) }
        if (variance <= 0) return null
        val rate = points.sumOf { (it.videoMs - x) * (it.audioMs - y) } / variance
        val intercept = y - rate * x
        val residual = points.maxOf { abs(it.audioMs - (rate * it.videoMs + intercept)) }
        if (rate !in 0.90..1.10 || residual > 250.0) return null
        return ExternalAudioAlignment(rate, intercept, residual, points.size)
    }

    /** A runtime ratio alone can suggest PAL conversion but cannot confirm it. */
    fun rateHint(primaryMs: Long, secondaryMs: Long): String? {
        if (primaryMs <= 0 || secondaryMs <= 0) return null
        val ratio = secondaryMs.toDouble() / primaryMs
        val known = listOf(24.0 / 25.0, (24_000.0 / 1_001.0) / 25.0, 25.0 / 24.0, 25.0 / (24_000.0 / 1_001.0))
        return if (known.any { abs(it - ratio) <= 0.002 }) "Duration ratio suggests 24/25 FPS conversion (unverified)." else null
    }
}
