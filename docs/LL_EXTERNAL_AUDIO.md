# NuvioTV LL: external audio (experimental)

The feature is off by default. In the internal player audio menu, use Automatic audio lookup to select an already installed, authorized HTTPS addon. The configured base URL must match exactly, with an optional /manifest.json suffix. Query-bearing URLs are not stored by this feature.

On first-frame playback, the player queries only this addon for a supported exact IMDb/TMDB movie or series episode ID, once per source/configuration. It skips discovery when Lithuanian audio is already present or when the primary stream requires custom authentication headers or DRM keys. Only explicit Lithuanian audio metadata is considered. It probes the secondary duration before attaching; unknown duration and alternate cuts are rejected. MPV uses its non-forced selection mode. ExoPlayer merges the primary source with an audio-filtered secondary source using an isolated HTTP client, preserving the original tracks and attempting one primary-only recovery on error. Verify the track and its timing in the menu before listening.

Routing modes:
- Direct HTTPS: only direct stream URLs, no P2P.
- Cached Real-Debrid preferred: try the existing configured Real-Debrid resolver on explicitly cached candidates, then direct HTTPS.
- Cached Real-Debrid only: no direct fallback.

Arbitrary hoster links are not sent to Real-Debrid and the feature never starts a local torrent. No provider is bundled or hardcoded. Use only media and providers you are authorized to access.

Limitations: experimental MPV and ExoPlayer paths, exact ID formats only, matching duration does not prove identical cuts or lip synchronization, no automatic drift correction, no independent headers on the second source. The ExoPlayer path reloads the source at the current position and supports one attachment per player session. Native metadata probing may time out on some containers or servers. An audio URL may refer to a full video container, so bandwidth savings are not guaranteed. APK compilation and device tests are required before merging.
