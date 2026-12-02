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
    declaredOffsetMs: Int? = null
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
        val duration = ExternalAudioDurationProbe.durationMs(url)
        if (externalAudioPlaybackIdentity() != identity) return@launch
        if (!select && externalAudioSettings.read() != configAtRequest) return@launch
        if (!select && _uiState.value.audioTracks.any { ExternalAudioPolicy.isLithuanian(it.language) }) return@launch
        if (duration == null || !ExternalAudioPolicy.durationsCompatible(identity.durationMs(), duration)) {
            val message = if (duration == null) {
                "Secondary media duration unavailable or probe timed out."
            } else {
                "Duration mismatch: video ${identity.durationMs() / 1000}s, audio source ${duration / 1000}s."
            }
            _uiState.update { it.copy(externalAudioAttachmentStatus = message) }
            if (!select) reportExternalAudioLookup("Candidate rejected by duration screening.")
            if (select) Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            return@launch
        }
        val session = ExternalAudioSyncSession(identity, url, declaredOffsetMs)
        externalAudioSyncSession = session
        val attached = when (val owner = identity.owner) {
            is NuvioMpvSurfaceView -> owner.queueExternalAudio(url, select = false).also {
                if (it) markMpvTracksStale()
            }
            is ExoPlayer -> attachExternalAudioExo(owner, url)
            else -> false
        }
        if (!attached && externalAudioSyncSession === session) externalAudioSyncSession = null
        _uiState.update {
            it.copy(externalAudioAttachmentStatus = if (attached) "Media passed duration check; attachment requested. Check audio tracks." else "Player refused external audio attachment.")
        }
        if (!select) reportExternalAudioLookup(if (attached) "Audio attachment requested." else "Player refused external audio.")
        if (select && !attached) Toast.makeText(context, "External audio could not be attached.", Toast.LENGTH_SHORT).show()
    }
    return true
}
