package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.debrid.DebridProviders
import com.nuvio.tv.core.debrid.DirectDebridPlayableResult
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal data class ExternalAudioLookupKey(
    val config: ExternalAudioConfig,
    val request: ExternalAudioRequest,
    val primaryUrl: String,
    val identity: ExternalAudioPlaybackIdentity
)

internal data class ExternalAudioCandidate(val url: String, val offsetMs: Int?)

internal object ExternalAudioCandidatePolicy {
    fun canConsider(stream: Stream): Boolean {
        val hints = stream.behaviorHints
        if (stream.isUsenet() || stream.isYouTube() || stream.serverTarget != null) return false
        if (hints?.clearKeys != null || hints?.notWebReady == true) return false
        if (!ExternalAudioPolicy.canUsePrimaryHeaders(hints?.proxyHeaders?.request.orEmpty())) return false
        return ExternalAudioPolicy.explicitlyLithuanianAudio(
            stream.clientResolve?.stream?.raw?.parsed?.languages,
            listOf(stream.name, stream.title, stream.description, hints?.filename)
        )
    }

    fun directUrl(stream: Stream): String? =
        stream.url?.let(ExternalAudioPolicy::normalizeHttpsUrl)

    fun candidate(stream: Stream, url: String): ExternalAudioCandidate {
        val hints = stream.behaviorHints
        val offset = hints?.audioDelayMs?.takeIf {
            hints.audioDelayLanguage == null || ExternalAudioPolicy.isLithuanian(hints.audioDelayLanguage)
        }
        return ExternalAudioCandidate(url, offset)
    }

    fun isCachedRealDebrid(stream: Stream): Boolean =
        stream.isDirectDebrid() && DebridProviders.byId(stream.clientResolve?.service)?.id ==
            DebridProviders.REAL_DEBRID_ID
}

/**
 * Once per playback source and opt-in config, query just the installed provider.
 * Add the discovered track without forcing a switch: identical title IDs do not prove
 * identical edits, languages inside a container, or synchronization.
 */
internal fun PlayerRuntimeController.maybeDiscoverExternalAudio() {
    val config = externalAudioSettings.read()
    if (config == null) {
        externalAudioLookupJob?.cancel()
        externalAudioLookupJob = null
        externalAudioLastLookup = null
        return
    }
    val identity = externalAudioPlaybackIdentity() ?: return
    val state = _uiState.value
    if (state.serverAudioTracks.isNotEmpty() || state.audioTracks.isEmpty()) return
    if (state.audioTracks.any { ExternalAudioPolicy.isLithuanian(it.language) }) return
    val request = ExternalAudioPolicy.contentRequest(
        contentType, contentId, currentVideoId, currentSeason, currentEpisode
    ) ?: return
    val key = ExternalAudioLookupKey(config, request, currentStreamUrl, identity)
    if (externalAudioLastLookup == key) return
    externalAudioLookupJob?.cancel()
    externalAudioLastLookup = key

    externalAudioLookupJob = scope.launch {
        try {
            val candidate = withTimeoutOrNull(12_000) {
                val addon = addonRepository.getInstalledAddons().first().firstOrNull {
                    it.enabled && ExternalAudioPolicy.providerBaseUrl(it.baseUrl) == config.provider &&
                        it.resources.any { resource ->
                            resource.name == "stream" && request.type in resource.types &&
                                (resource.idPrefixes.isNullOrEmpty() || resource.idPrefixes.any { prefix -> request.videoId.startsWith(prefix) })
                        }
                } ?: return@withTimeoutOrNull null
                val result = streamRepository.getStreamsFromAddon(addon, request.type, request.videoId)
                val candidates = (result as? NetworkResult.Success)?.data.orEmpty()
                    .filter(ExternalAudioCandidatePolicy::canConsider)
                findExternalAudioUrl(candidates, key)
            } ?: return@launch
            // A lookup may finish after switching episodes, source, engine, or config.
            if (externalAudioLastLookup != key || externalAudioSettings.read() != config ||
                externalAudioPlaybackIdentity() != identity ||
                ExternalAudioPolicy.contentRequest(contentType, contentId, currentVideoId, currentSeason, currentEpisode) != request ||
                _uiState.value.audioTracks.any { ExternalAudioPolicy.isLithuanian(it.language) }
            ) return@launch
            queueExternalLithuanianAudio(candidate.url, select = false, declaredOffsetMs = candidate.offsetMs)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Optional discovery must never interrupt the primary stream.
        }
    }
}

private suspend fun PlayerRuntimeController.findExternalAudioUrl(
    streams: List<Stream>, key: ExternalAudioLookupKey
): ExternalAudioCandidate? {
    val config = key.config
    if (config.routing != ExternalAudioRouting.DIRECT) {
        // Only explicitly cached Real-Debrid candidates. Do not launch a local torrent.
        // Do not forward arbitrary signed or authenticated hoster links to another service.
        for (stream in streams.filter(ExternalAudioCandidatePolicy::isCachedRealDebrid).take(2)) {
            val resolved = directDebridResolver.resolveToPlayableStream(stream, key.request.season, key.request.episode)
            val playable = (resolved as? DirectDebridPlayableResult.Success)?.stream ?: continue
            if (!playable.debridResolved) continue
            if (!ExternalAudioCandidatePolicy.canConsider(playable)) continue
            val url = ExternalAudioCandidatePolicy.directUrl(playable)
            if (url != null && url != key.primaryUrl) return ExternalAudioCandidatePolicy.candidate(playable, url)
        }
        if (config.routing == ExternalAudioRouting.REAL_DEBRID_ONLY) return null
    }
    // A provider can return a direct HTTPS stream. No P2P, arbitrary browser URL or usenet fallback.
    return streams.asSequence().mapNotNull { stream ->
        ExternalAudioCandidatePolicy.directUrl(stream)?.takeIf { it != key.primaryUrl }
            ?.let { ExternalAudioCandidatePolicy.candidate(stream, it) }
    }.firstOrNull()
}
