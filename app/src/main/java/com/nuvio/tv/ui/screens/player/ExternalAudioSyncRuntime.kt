@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.widget.Toast
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.abs

internal class ExternalAudioSyncSession(
    val identity: ExternalAudioPlaybackIdentity,
    val secondaryUrl: String,
    val declaredOffsetMs: Int?
) {
    var selectedTrackIdentity: String? = null
    var trackKey: String? = null
    var profile: ExternalAudioSyncProfile? = null
    var pendingAnchor: ExternalAudioSyncPoint? = null
}

/** A session must still describe the same movie/episode, primary source and player. */
private fun PlayerRuntimeController.activeExternalAudioSyncSession(): ExternalAudioSyncSession? {
    val session = externalAudioSyncSession ?: return null
    val owner = if (isUsingMpvEngine()) mpvView else _exoPlayer
    val id = session.identity
    if (owner !== id.owner || currentStreamUrl != id.primaryUrl ||
        currentVideoId != id.videoId || currentSeason != id.season || currentEpisode != id.episode ||
        isReleasingPlayer) return null
    val track = _uiState.value.audioTracks.getOrNull(_uiState.value.selectedAudioTrackIndex)
    val externalKey = track?.externalAudioSyncKey ?: return null
    // The pair is immutable for this session; do not hash signed URLs on every progress tick.
    if (session.selectedTrackIdentity != externalKey) {
        val key = ExternalAudioSyncProfile.key(listOf(
            navigationArgs.profileId?.toString().orEmpty(), contentType.orEmpty(), contentId.orEmpty(),
            id.videoId.orEmpty(), id.season?.toString().orEmpty(), id.episode?.toString().orEmpty(),
            id.primaryUrl, session.secondaryUrl, externalKey
        ))
        session.selectedTrackIdentity = externalKey
        session.trackKey = key
        session.profile = externalAudioSyncStore.read(key)
            ?: ExternalAudioSyncProfile.constant(session.declaredOffsetMs ?: 0)
        session.pendingAnchor = null
    }
    return session
}

private fun ExternalAudioPlaybackIdentity.positionMs(): Long = when (val player = owner) {
    is NuvioMpvSurfaceView -> player.currentPositionMs()
    is ExoPlayer -> player.currentPosition
    else -> 0L
}.coerceAtLeast(0L)

internal fun PlayerRuntimeController.externalAudioCorrectionMs(positionMs: Long? = null): Int {
    val session = activeExternalAudioSyncSession() ?: return 0
    return session.profile?.offsetAt(positionMs ?: session.identity.positionMs()) ?: 0
}

/** Delay controls adjust only the selected external source, not the global output-route delay. */
internal fun PlayerRuntimeController.adjustExternalAudioDelay(totalMs: Int): Boolean {
    val session = activeExternalAudioSyncSession() ?: return false
    val key = session.trackKey ?: return false
    val correction = (totalMs.toLong() - audioDelayParts.totalMs)
        .coerceIn(-60_000L, 60_000L).toInt()
    // A manual adjustment establishes a new constant until two points have been confirmed.
    val profile = ExternalAudioSyncProfile.constant(correction)
    session.profile = profile
    externalAudioSyncStore.save(key, profile)
    applyEffectiveAudioDelay()
    return true
}

/** The first press records a verified point. The second fits a conservative linear drift model. */
internal fun PlayerRuntimeController.markExternalAudioSyncPoint() {
    val session = activeExternalAudioSyncSession() ?: return
    val key = session.trackKey ?: return
    val position = session.identity.positionMs()
    val point = ExternalAudioSyncPoint(position, session.profile?.offsetAt(position) ?: 0)
    val anchor = session.pendingAnchor
    if (anchor == null) {
        session.pendingAnchor = point
        Toast.makeText(context, "First sync point saved. Move at least 5 minutes, adjust delay, then mark again.", Toast.LENGTH_LONG).show()
        return
    }
    val fit = ExternalAudioSyncProfile.fit(anchor, point)
    if (fit == null) {
        Toast.makeText(context, "Points too close or drift too large. Check the release cut; first point retained.", Toast.LENGTH_LONG).show()
        return
    }
    session.pendingAnchor = null
    session.profile = fit
    externalAudioSyncStore.save(key, fit)
    applyEffectiveAudioDelay()
    Toast.makeText(context, "Drift correction enabled and saved for this source pair.", Toast.LENGTH_LONG).show()
}

internal fun PlayerRuntimeController.resetExternalAudioSync() {
    val session = activeExternalAudioSyncSession() ?: return
    session.trackKey?.let(externalAudioSyncStore::remove)
    session.pendingAnchor = null
    session.profile = ExternalAudioSyncProfile.constant(session.declaredOffsetMs ?: 0)
    applyEffectiveAudioDelay()
    Toast.makeText(context, "External audio calibration reset.", Toast.LENGTH_SHORT).show()
}

/** Re-evaluate the linear correction after playback and seeks, without per-frame changes. */
internal fun PlayerRuntimeController.refreshExternalAudioSync(positionMs: Long) {
    if (externalAudioSyncSession == null) return
    val target = (audioDelayParts.totalMs.toLong() + externalAudioCorrectionMs(positionMs))
        .coerceIn(-60_000L, 60_000L).toInt()
    if (abs(target - _uiState.value.audioDelayMs) >= 20) applyEffectiveAudioDelay()
}
