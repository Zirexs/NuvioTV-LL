@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.widget.Toast
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.update

internal data class ExternalAudioPlaybackIdentity(
    val primaryUrl: String,
    val videoId: String?,
    val season: Int?,
    val episode: Int?,
    val owner: Any
)

internal fun PlayerRuntimeController.externalAudioPlaybackIdentity(): ExternalAudioPlaybackIdentity? {
    if (isReleasingPlayer || isInBackground || !hasRenderedFirstFrame || currentClearKeys != null) return null
    if (_uiState.value.serverAudioTracks.isNotEmpty()) return null
    if (!ExternalAudioPolicy.canUsePrimaryHeaders(currentHeaders)) return null
    if (currentStreamBluray != null) return null
    val owner: Any = if (isUsingMpvEngine()) {
        val view = mpvView ?: return null
        if (!view.isPositionFromRequestedMedia() || !view.hasVideoTrackSelectedNow() || view.isLiveStreamNow()) return null
        view
    } else {
        val player = _exoPlayer ?: return null
        if (player.playbackState != Player.STATE_READY || player.isCurrentMediaItemLive || !player.isCurrentMediaItemSeekable) return null
        if (externalAudioExoSession?.player !== player) return null
        player
    }
    return ExternalAudioPlaybackIdentity(currentStreamUrl, currentVideoId, currentSeason, currentEpisode, owner)
}

private fun ExternalAudioPlaybackIdentity.durationMs(): Long = when (val engine = owner) {
    is NuvioMpvSurfaceView -> engine.durationMs()
    is ExoPlayer -> engine.duration
    else -> 0L
}

/** A separate audio source is attached only after a bounded duration compatibility probe. */
internal fun PlayerRuntimeController.queueExternalLithuanianAudio(
    rawUrl: String,
    select: Boolean = true,
    declaredOffsetMs: Int? = null,
    alternatives: List<ExternalAudioCandidate> = emptyList()
): Boolean {
    val identity = externalAudioPlaybackIdentity() ?: return false
    val url = ExternalAudioPolicy.normalizeHttpsUrl(rawUrl) ?: return false
    if (select && runCatching { java.net.URI(url).path.endsWith("/manifest.json", ignoreCase = true) }.getOrDefault(false)) {
        _uiState.update { it.copy(externalAudioAttachmentStatus = "Use an addon manifest in Automatic audio lookup, not the manual media URL field.") }
        return false
    }
    if (url == identity.primaryUrl || identity.durationMs() <= 0L) return false
    if (externalAudioAttachmentJob?.isActive == true) return false
    if (externalAudioSyncSession?.identity == identity) return false
    val configAtRequest = if (select) null else externalAudioSettings.read() ?: return false

    _uiState.update { it.copy(externalAudioAttachmentStatus = "Checking secondary media duration...") }
    externalAudioAttachmentJob = scope.launch {
        fun stillCurrent(): Boolean =
            externalAudioPlaybackIdentity() == identity &&
                (select || externalAudioSettings.read() == configAtRequest) &&
                (select || _uiState.value.audioTracks.none { ExternalAudioPolicy.isLithuanian(it.language) })
        val primaryMs = identity.durationMs()
        val candidates = (listOf(ExternalAudioCandidate(url, declaredOffsetMs)) + alternatives)
            .distinctBy { it.url }.take(3)
        var matched: ExternalAudioCandidate? = null
        var mismatch: Pair<ExternalAudioCandidate, Long>? = null
        var durationsChecked = 0
        for (candidate in candidates) {
            if (!stillCurrent()) return@launch
            val duration = ExternalAudioDurationProbe.durationMs(candidate.url)
            if (!stillCurrent()) return@launch
            if (duration == null) continue
            durationsChecked++
            if (ExternalAudioPolicy.durationsCompatible(primaryMs, duration)) {
                matched = candidate
                break
            }
            if (mismatch == null || kotlin.math.abs(primaryMs - duration) < kotlin.math.abs(primaryMs - mismatch.second)) {
                mismatch = candidate to duration
            }
        }
        if (matched == null) {
            val different = mismatch
            var message = if (different == null) {
                "Secondary media duration unavailable or probe timed out."
            } else {
                "No duration match (${durationsChecked} checked): video ${primaryMs / 1000}s, closest source ${different.second / 1000}s."
            }
            if (different != null) {
                val hint = ExternalAudioFingerprintMatcher.rateHint(primaryMs, different.second)
                if (hint != null) message += " $hint"
                if (externalAudioSettings.read()?.soundtrackMatching == true) {
                    _uiState.update { it.copy(externalAudioAttachmentStatus = "Comparing soundtrack at three points (experimental)...") }
                    val alignment = ExternalAudioFingerprintProbe.compare(identity.primaryUrl, different.first.url, primaryMs, different.second)
                    if (!stillCurrent()) return@launch
                    if (alignment == null) {
                        message += " No reliable soundtrack match within sampling budget."
                    } else {
                        val speedDifference = (alignment.rate - 1.0) * 100.0
                        val formatted = String.format(java.util.Locale.ROOT, "%+.3f%%", speedDifference)
                        // A constant offset is safe only when drift across the movie is negligible
                        // and the delay is in range. Do not pretend a large rate mismatch is fixed.
                        if (kotlin.math.abs(alignment.rate - 1.0) * primaryMs <= 500.0 &&
                            kotlin.math.abs(alignment.offsetMs) <= 60_000L) {
                            matched = different.first.copy(offsetMs = alignment.offsetMs.toInt())
                        } else {
                            message = "Soundtrack matched at ${alignment.anchors} points. Timeline rate difference $formatted; independent speed correction required."
                        }
                    }
                }
            }
            if (matched == null) {
                _uiState.update { it.copy(externalAudioAttachmentStatus = message) }
                if (!select) reportExternalAudioLookup("No compatible audio attachment.")
                if (select) Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                return@launch
            }
        }
        val accepted = matched ?: return@launch
        val session = ExternalAudioSyncSession(identity, accepted.url, accepted.offsetMs)
        externalAudioSyncSession = session
        val attached = when (val owner = identity.owner) {
            is NuvioMpvSurfaceView -> owner.queueExternalAudio(accepted.url, select = false).also {
                if (it) markMpvTracksStale()
            }
            is ExoPlayer -> attachExternalAudioExo(owner, accepted.url)
            else -> false
        }
        if (!attached && externalAudioSyncSession === session) externalAudioSyncSession = null
        _uiState.update {
            it.copy(externalAudioAttachmentStatus = if (attached) "Media passed compatibility checks; attachment requested. Check audio tracks." else "Player refused external audio attachment.")
        }
        if (!select) reportExternalAudioLookup(if (attached) "Audio attachment requested." else "Player refused external audio.")
        if (select && !attached) Toast.makeText(context, "External audio could not be attached.", Toast.LENGTH_SHORT).show()
    }
    return true
}
