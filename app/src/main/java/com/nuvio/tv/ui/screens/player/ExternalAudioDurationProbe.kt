package com.nuvio.tv.ui.screens.player

import android.media.MediaMetadataRetriever
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Native metadata retrieval can block beyond a coroutine timeout. Permit just one
 * outstanding probe per process, with no queued retries, to bound resource use.
 * The primary player never waits for the native thread on timeout or cancellation.
 */
internal object ExternalAudioDurationProbe {
    private val busy = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ll-audio-probe").apply { isDaemon = true }
    }

    suspend fun durationMs(url: String): Long? {
        if (ExternalAudioPolicy.normalizeHttpsUrl(url) != url) return null
        return withTimeoutOrNull(8_000L) {
            suspendCancellableCoroutine<Long?> { continuation ->
                if (!busy.compareAndSet(false, true)) {
                    continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
                try {
                    executor.execute {
                        val result = try {
                            val retriever = MediaMetadataRetriever()
                            try {
                                retriever.setDataSource(url, emptyMap<String, String>())
                                val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                                if (hasAudio.equals("yes", ignoreCase = true)) {
                                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                                        ?.toLongOrNull()?.takeIf { it > 0L }
                                } else null
                            } finally {
                                runCatching { retriever.release() }
                            }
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
}
