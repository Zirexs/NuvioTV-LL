package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.debrid.DebridProviders
import com.nuvio.tv.core.debrid.DirectDebridPlayableResult
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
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
    fun rejectionReason(stream: Stream, offerUnlabelled: Boolean = false): String? {
        val hints = stream.behaviorHints
        if (stream.isUsenet() || stream.isYouTube() || stream.serverTarget != null) return "Unsupported source type"
        if (hints?.clearKeys != null) return "Protected media"
        if (hints?.notWebReady == true) return "Not web-ready"
        if (!ExternalAudioPolicy.canUsePrimaryHeaders(hints?.proxyHeaders?.request.orEmpty())) return "Requires custom request headers"
        val languages = stream.clientResolve?.stream?.raw?.parsed?.languages
        val labels = listOf(stream.name, stream.title, stream.description, hints?.filename)
        if (!ExternalAudioPolicy.explicitlyLithuanianAudio(languages, labels) &&
            !(offerUnlabelled && ExternalAudioPolicy.mayOfferUnlabelledAudio(languages, labels))
        ) return "No explicit Lithuanian audio metadata"
        return null
    }

    fun canConsider(stream: Stream, offerUnlabelled: Boolean = false): Boolean =
        rejectionReason(stream, offerUnlabelled) == null

    fun hasExplicitLanguage(stream: Stream): Boolean =
        ExternalAudioPolicy.explicitlyLithuanianAudio(
            stream.clientResolve?.stream?.raw?.parsed?.languages,
            listOf(stream.name, stream.title, stream.description, stream.behaviorHints?.filename)
        )

    fun directUrl(stream: Stream): String? =
        stream.url?.let(ExternalAudioPolicy::normalizeHttpsUrl)

    fun candidate(stream: Stream, url: String): ExternalAudioCandidate {
        val hints = stream.behaviorHints
        val offset = hints?.audioDelayMs?.takeIf { hasExplicitLanguage(stream) && (
            hints.audioDelayLanguage == null || ExternalAudioPolicy.isLithuanian(hints.audioDelayLanguage))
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
internal fun PlayerRuntimeController.reportExternalAudioLookup(message: String?) {
    if (_uiState.value.externalAudioLookupStatus != message) {
        _uiState.update { it.copy(externalAudioLookupStatus = message) }
    }
}

internal fun PlayerRuntimeController.maybeDiscoverExternalAudio() {
    val config = externalAudioSettings.read()
    if (config == null) {
        externalAudioLookupJob?.cancel()
        externalAudioLookupJob = null
        externalAudioLastLookup = null
        reportExternalAudioLookup(null)
        return
    }
    val state = _uiState.value
    if (state.audioTracks.any { it.externalAudioSyncKey != null }) {
        reportExternalAudioLookup("External track available in audio menu.")
        return
    }
    if (state.audioTracks.any { ExternalAudioPolicy.isLithuanian(it.language) }) {
        reportExternalAudioLookup("Lithuanian audio already available.")
        return
    }
    val identity = externalAudioPlaybackIdentity() ?: run {
        if (externalAudioLastLookup == null) {
            reportExternalAudioLookup("Waiting for compatible, ready playback.")
        }
        return
    }
    if (state.serverAudioTracks.isNotEmpty() || state.audioTracks.isEmpty()) return
    val request = ExternalAudioPolicy.contentRequest(
        contentType, contentId, currentVideoId, currentSeason, currentEpisode
    ) ?: run {
        reportExternalAudioLookup("No supported exact title or episode ID.")
        return
    }
    val key = ExternalAudioLookupKey(config, request, currentStreamUrl, identity)
    if (externalAudioLastLookup == key) return
    externalAudioLookupJob?.cancel()
    externalAudioLastLookup = key
    reportExternalAudioLookup("Searching installed audio provider...")
    _uiState.update { it.copy(externalAudioAttachmentStatus = null) }

    externalAudioLookupJob = scope.launch {
        fun report(message: String) {
            if (externalAudioLastLookup == key && externalAudioSettings.read() == config) {
                reportExternalAudioLookup(message)
            }
        }
        try {
            var failureMessage = "Provider lookup timed out."
            val candidatesToTry = withTimeoutOrNull(12_000) {
                val addon = addonRepository.getInstalledAddons().first().firstOrNull {
                    it.enabled && ExternalAudioPolicy.providerBaseUrl(it.baseUrl) == config.provider
                } ?: run {
                    failureMessage = "Provider not installed, enabled, or URL does not match."
                    return@withTimeoutOrNull null
                }
                if (addon.resources.none { resource ->
                    resource.name == "stream" && request.type in resource.types &&
                        (resource.idPrefixes.isNullOrEmpty() || resource.idPrefixes.any { prefix -> request.videoId.startsWith(prefix) })
                }) {
                    failureMessage = "Provider does not advertise support for this title ID."
                    return@withTimeoutOrNull null
                }
                val result = streamRepository.getStreamsFromAddon(addon, request.type, request.videoId)
                val streams = (result as? NetworkResult.Success)?.data ?: run {
                    failureMessage = "Provider request failed."
                    return@withTimeoutOrNull null
                }
                val candidates = streams.filter { ExternalAudioCandidatePolicy.canConsider(it, config.offerUnlabelled) }
                    .sortedByDescending { ExternalAudioCandidatePolicy.hasExplicitLanguage(it) }
                if (streams.isEmpty()) {
                    failureMessage = "Provider returned no streams for this title."
                    return@withTimeoutOrNull null
                }
                if (candidates.isEmpty()) {
                    val reasons = streams.mapNotNull { ExternalAudioCandidatePolicy.rejectionReason(it, config.offerUnlabelled) }
                        .groupingBy { it }.eachCount().entries.joinToString("; ") { "${it.key}: ${it.value}" }
                    failureMessage = "${streams.size} result(s) rejected. $reasons"
                    return@withTimeoutOrNull null
                }
                failureMessage = "${candidates.size} compatible result(s), but no playable URL for selected routing."
                findExternalAudioUrls(candidates, key).takeIf { it.isNotEmpty() }
            } ?: run {
                report(failureMessage)
                return@launch
            }
            // A lookup may finish after switching episodes, source, engine, or config.
            if (externalAudioLastLookup != key || externalAudioSettings.read() != config ||
                externalAudioPlaybackIdentity() != identity ||
                ExternalAudioPolicy.contentRequest(contentType, contentId, currentVideoId, currentSeason, currentEpisode) != request ||
                _uiState.value.audioTracks.any { ExternalAudioPolicy.isLithuanian(it.language) }
            ) return@launch
            val candidate = candidatesToTry.first()
            report("Checking ${candidatesToTry.size} candidate(s) for compatible duration...")
            if (!queueExternalLithuanianAudio(candidate.url, select = false, declaredOffsetMs = candidate.offsetMs,
                    alternatives = candidatesToTry.drop(1))) {
                report("Candidate could not be queued in the current playback session.")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            report("Audio lookup failed; original playback retained.")
        }
    }
}

private suspend fun PlayerRuntimeController.findExternalAudioUrls(
    streams: List<Stream>, key: ExternalAudioLookupKey
): List<ExternalAudioCandidate> {
    val config = key.config
    val playableCandidates = mutableListOf<ExternalAudioCandidate>()
    if (config.routing != ExternalAudioRouting.DIRECT) {
        // Only explicitly cached Real-Debrid candidates. Do not launch a local torrent.
        // Do not forward arbitrary signed or authenticated hoster links to another service.
        for (stream in streams.filter(ExternalAudioCandidatePolicy::isCachedRealDebrid).take(2)) {
            val resolved = directDebridResolver.resolveToPlayableStream(stream, key.request.season, key.request.episode)
            val playable = (resolved as? DirectDebridPlayableResult.Success)?.stream ?: continue
            if (!playable.debridResolved) continue
            if (!ExternalAudioCandidatePolicy.canConsider(playable, config.offerUnlabelled)) continue
            val url = ExternalAudioCandidatePolicy.directUrl(playable)
            if (url != null && url != key.primaryUrl) playableCandidates += ExternalAudioCandidatePolicy.candidate(playable, url)
        }
        if (config.routing == ExternalAudioRouting.REAL_DEBRID_ONLY) return playableCandidates.distinctBy { it.url }.take(3)
    }
    // A provider can return a direct HTTPS stream. No P2P, arbitrary browser URL or usenet fallback.
    playableCandidates += streams.asSequence().mapNotNull { stream ->
        ExternalAudioCandidatePolicy.directUrl(stream)?.takeIf { it != key.primaryUrl }
            ?.let { ExternalAudioCandidatePolicy.candidate(stream, it) }
    }.take(3).toList()
    return playableCandidates.distinctBy { it.url }.take(3)
}
