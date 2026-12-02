@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.media.MediaFormat
import android.net.Uri
import android.os.Process
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.decoder.ffmpeg.AudioSyncFfmpegDecoder
import androidx.media3.exoplayer.MediaExtractorCompat
import androidx.media3.extractor.DefaultExtractorsFactory
import com.nuvio.tv.ui.screens.player.audiosync.PcmTimestampTracker
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToLong

/** Optional bounded, local audio fingerprinting. Never sends primary headers to the second source. */
internal object ExternalAudioFingerprintProbe {
    private const val MAX_BYTES = 96L * 1024 * 1024
    private const val TIMEOUT_MS = 45_000L
    private val busy = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ll-soundtrack-match").apply { isDaemon = true }
    }
    private val client by lazy {
        OkHttpClientForMatching.create()
    }

    suspend fun compare(primaryUrl: String, secondaryUrl: String, primaryMs: Long, secondaryMs: Long): ExternalAudioAlignment? {
        if (ExternalAudioPolicy.normalizeHttpsUrl(primaryUrl) != primaryUrl ||
            ExternalAudioPolicy.normalizeHttpsUrl(secondaryUrl) != secondaryUrl ||
            primaryMs < 180_000L || secondaryMs < 180_000L) return null
        val rate = secondaryMs.toDouble() / primaryMs
        if (rate !in 0.90..1.10) return null
        return withTimeoutOrNull(TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                if (!busy.compareAndSet(false, true)) {
                    continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
                val deadline = System.nanoTime() + TIMEOUT_MS * 1_000_000L
                val active = { continuation.isActive && System.nanoTime() < deadline }
                try {
                    executor.execute {
                        val result = try {
                            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                            var bytes = 0L
                            val sourceFactory = DataSource.Factory {
                                OkHttpDataSource.Factory(client).createDataSource().apply {
                                    addTransferListener(object : TransferListener {
                                        override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
                                        override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
                                        override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
                                        override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
                                            bytes += bytesTransferred
                                            if (!active() || bytes > MAX_BYTES) throw IOException("Fingerprint sampling budget reached")
                                        }
                                    })
                                }
                            }
                            val spots = listOf(45_000L.coerceAtMost(primaryMs / 8), primaryMs * 35 / 100, primaryMs * 70 / 100)
                            val primary = sample(primaryUrl, sourceFactory, spots.map { it to 8_000L }, preferLithuanian = false, active = active)
                            val secondary = sample(secondaryUrl, sourceFactory, spots.map {
                                val predicted = (it * rate).roundToLong()
                                (predicted - 12_500L).coerceAtLeast(0L) to 34_000L
                            }, preferLithuanian = true, active = active)
                            val anchors = primary.zip(secondary).mapNotNull { (a, b) ->
                                ExternalAudioFingerprintMatcher.match(a, b, rate)
                            }
                            ExternalAudioFingerprintMatcher.fit(anchors)
                        } catch (_: Exception) {
                            null
                        } finally {
                            busy.set(false)
                        }
                        if (continuation.isActive) continuation.resume(result)
                    }
                } catch (_: Exception) {
                    busy.set(false)
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
    }

    private fun sample(
        url: String,
        factory: DataSource.Factory,
        windows: List<Pair<Long, Long>>,
        preferLithuanian: Boolean,
        active: () -> Boolean
    ): List<Map<Long, FloatArray>> {
        val extractor = MediaExtractorCompat(DefaultExtractorsFactory(), factory)
        try {
            extractor.setDataSource(Uri.parse(url), 0L)
            val audio = (0 until extractor.trackCount).map { it to extractor.getTrackFormat(it) }
                .filter { (_, format) -> format.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
                .filter { (_, format) -> AudioSyncFfmpegDecoder.supports(format.getString(MediaFormat.KEY_MIME).orEmpty()) }
            val selected = audio.firstOrNull { (_, format) ->
                val lang = format.getString(MediaFormat.KEY_LANGUAGE)?.lowercase(java.util.Locale.ROOT)
                if (preferLithuanian) ExternalAudioPolicy.isLithuanian(lang) else lang in setOf("en", "eng", "en-us", "en-gb")
            } ?: audio.firstOrNull() ?: return emptyList()
            extractor.selectTrack(selected.first)
            val format = MediaFormatUtil.createFormatFromMediaFormat(selected.second)
            val sampleBuffer = ByteBuffer.allocate(1024 * 1024)
            return windows.map { (startMs, lengthMs) ->
                if (!active()) throw IOException("Fingerprint sampling cancelled")
                val startUs = startMs * 1_000L
                val endUs = (startMs + lengthMs) * 1_000L
                extractor.seekTo(startUs, MediaExtractorCompat.SEEK_TO_PREVIOUS_SYNC)
                if (extractor.sampleTime < 0 || abs(extractor.sampleTime - startUs) > 30_000_000L) return@map emptyMap()
                val decoder = AudioSyncFfmpegDecoder(format)
                try {
                    val fingerprint = ExternalAudioFingerprint()
                    val clock = PcmTimestampTracker()
                    fun drain() {
                        decoder.drain { buffer, pts ->
                            val channels = decoder.channelCount
                            val sampleRate = decoder.sampleRate
                            if (channels <= 0 || sampleRate < 8_000) return@drain
                            val pcm = buffer.duplicate().order(ByteOrder.nativeOrder())
                            val base = pcm.position()
                            val frames = pcm.remaining() / (channels * 4)
                            if (frames <= 0) return@drain
                            val time = clock.resolve(pts, frames, sampleRate)
                            val step = (sampleRate / 8_000).coerceAtLeast(1)
                            for (i in 0 until frames step step) {
                                val at = time + i * 1_000_000L / sampleRate
                                if (at < startUs || at >= endUs) continue
                                val offset = base + i * channels * 4
                                var mix = pcm.getFloat(offset).toDouble()
                                var count = 1
                                if (channels >= 2) { mix += pcm.getFloat(offset + 4); count++ }
                                // FFmpeg channel order: omit dialogue centre and LFE, include surrounds.
                                if (channels >= 6) {
                                    mix += pcm.getFloat(offset + 16) + pcm.getFloat(offset + 20)
                                    count += 2
                                }
                                fingerprint.accept(mix / count, at, sampleRate / step)
                            }
                        }
                    }
                    while (active()) {
                        val pts = extractor.sampleTime
                        if (pts < 0 || pts >= endUs) break
                        if (pts < startUs - 500_000L) {
                            if (!extractor.advance()) break
                            continue
                        }
                        sampleBuffer.clear()
                        val size = extractor.readSampleData(sampleBuffer, 0)
                        if (size <= 0 || size > sampleBuffer.capacity()) break
                        val encoded = ByteArray(size)
                        sampleBuffer.position(0)
                        sampleBuffer.get(encoded)
                        var attempts = 0
                        while (active() && !decoder.queue(encoded, pts)) {
                            drain()
                            if (++attempts >= 100) throw IOException("Audio decoder stalled")
                            Thread.sleep(2L)
                        }
                        drain()
                        if (!extractor.advance()) break
                    }
                    repeat(10) {
                        if (active()) {
                            drain()
                            Thread.sleep(10L)
                        }
                    }
                    fingerprint.finish()
                } finally {
                    decoder.release()
                }
            }
        } finally {
            runCatching { extractor.release() }
        }
    }
}

private object OkHttpClientForMatching {
    fun create(): okhttp3.OkHttpClient = okhttp3.OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()
}
