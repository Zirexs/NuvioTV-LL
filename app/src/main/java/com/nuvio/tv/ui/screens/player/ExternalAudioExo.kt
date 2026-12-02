@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.FilteringMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Owns exactly one ExoPlayer's original source and optional secondary audio source. */
internal class ExternalAudioExoSession(
    val player: ExoPlayer,
    var primary: MediaSource
) {
    var url: String? = null
    var pendingOriginalSelection: Pair<String, Int>? = null
    var fallbackInProgress = false
}

private val externalAudioHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()
}

private fun PlayerRuntimeController.mergeExternalAudio(primary: MediaSource, url: String): MediaSource {
    // Separate client: no primary cookies, authorization headers, extractor hooks or VOD cache.
    val factory = DefaultMediaSourceFactory(OkHttpDataSource.Factory(externalAudioHttpClient))
    val source = factory.createMediaSource(MediaItem.fromUri(url))
    val audio = FilteringMediaSource(source, C.TRACK_TYPE_AUDIO)
    return MergingMediaSource(true, false, primary, AudioDelayMediaSource(audio, audioDelayUs::get))
}

internal fun PlayerRuntimeController.registerExternalAudioExoPrimary(player: ExoPlayer, source: MediaSource): MediaSource {
    externalAudioExoSession = ExternalAudioExoSession(player, source)
    return source
}

/** Subtitle-driven reloads retain the validated external audio source. */
internal fun PlayerRuntimeController.updateExternalAudioExoPrimary(player: ExoPlayer, source: MediaSource): MediaSource {
    val session = externalAudioExoSession?.takeIf { it.player === player }
        ?: return registerExternalAudioExoPrimary(player, source)
    session.primary = source
    return session.url?.let { mergeExternalAudio(source, it) } ?: source
}

internal fun PlayerRuntimeController.attachExternalAudioExo(player: ExoPlayer, url: String): Boolean {
    val session = externalAudioExoSession?.takeIf { it.player === player } ?: return false
    // First version permits one external attachment per source, avoiding competing reloads.
    if (session.url != null || session.fallbackInProgress || _exoPlayer !== player) return false
    val selected = player.currentTracks.groups.asSequence()
        .filter { it.type == C.TRACK_TYPE_AUDIO }
        .mapNotNull { group ->
            (0 until group.length).firstOrNull { group.isTrackSelected(it) }
                ?.let { group.mediaTrackGroup.id to it }
        }.firstOrNull()
    val position = player.currentPosition.coerceAtLeast(0L)
    val play = player.playWhenReady
    val merged = runCatching { mergeExternalAudio(session.primary, url) }.getOrNull() ?: return false
    session.pendingOriginalSelection = selected
    session.url = url
    return try {
        player.setMediaSource(merged, position)
        player.prepare()
        player.playWhenReady = play
        true
    } catch (_: Exception) {
        tryExternalAudioExoFallback(player)
        false
    }
}

/** Keep original audio selected on the first merged track update. The user can then switch. */
internal fun PlayerRuntimeController.preserveExternalAudioOriginalSelection(player: ExoPlayer, tracks: Tracks) {
    val session = externalAudioExoSession?.takeIf { it.player === player && it.url != null } ?: return
    val (id, index) = session.pendingOriginalSelection ?: return
    val group = tracks.groups.firstOrNull {
        it.type == C.TRACK_TYPE_AUDIO && it.mediaTrackGroup.id == "0:$id" && index in 0 until it.length
    } ?: return
    session.pendingOriginalSelection = null
    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
}

internal fun PlayerRuntimeController.isExternalAudioExoGroup(groupId: String): Boolean =
    externalAudioExoSession?.url != null && groupId.startsWith("1:")

/**
 * Give the original source one recovery attempt if merged playback fails.
 * This intentionally also handles ambiguous source failures, without looping.
 */
internal fun PlayerRuntimeController.tryExternalAudioExoFallback(player: ExoPlayer): Boolean {
    val session = externalAudioExoSession?.takeIf { it.player === player } ?: return false
    if (session.url == null || session.fallbackInProgress || _exoPlayer !== player || isReleasingPlayer) return false
    val position = player.currentPosition.coerceAtLeast(0L)
    val play = player.playWhenReady && !userPausedManually
    session.url = null
    if (externalAudioSyncSession?.identity?.owner === player) externalAudioSyncSession = null
    applyEffectiveAudioDelay()
    session.pendingOriginalSelection = null
    session.fallbackInProgress = true
    scope.launch {
        if (_exoPlayer !== player || externalAudioExoSession !== session || isReleasingPlayer) return@launch
        try {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO).build()
            player.setMediaSource(session.primary, position)
            player.prepare()
            player.playWhenReady = play
            Toast.makeText(context, "External audio unavailable. Restored original source.", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            // Let the ordinary player recovery path handle a primary-source failure.
            reinitializeCurrentStream(startPaused = !play)
        }
    }
    return true
}
