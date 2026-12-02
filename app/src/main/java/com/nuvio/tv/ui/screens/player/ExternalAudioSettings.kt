package com.nuvio.tv.ui.screens.player

import android.content.Context

internal enum class ExternalAudioRouting { DIRECT, PREFER_REAL_DEBRID, REAL_DEBRID_ONLY }

internal data class ExternalAudioConfig(
    val provider: String,
    val routing: ExternalAudioRouting,
    val offerUnlabelled: Boolean = false
)

/** Device-local opt-in. No media URLs, Debrid keys, or addon credentials are stored here. */
internal class ExternalAudioSettings(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "ll_external_audio", Context.MODE_PRIVATE
    )

    fun read(): ExternalAudioConfig? {
        val provider = preferences.getString("provider", null) ?: return null
        val normalized = ExternalAudioPolicy.providerBaseUrl(provider) ?: return null
        val mode = preferences.getString("routing", null)
        return ExternalAudioConfig(normalized,
            ExternalAudioRouting.entries.firstOrNull { it.name == mode } ?: ExternalAudioRouting.DIRECT,
            preferences.getBoolean("offer_unlabelled", false))
    }

    fun save(provider: String, routing: ExternalAudioRouting, offerUnlabelled: Boolean = false): Boolean {
        val normalized = ExternalAudioPolicy.providerBaseUrl(provider) ?: return false
        preferences.edit().putString("provider", normalized).putString("routing", routing.name).putBoolean("offer_unlabelled", offerUnlabelled).apply()
        return true
    }

    fun disable() {
        preferences.edit().remove("provider").remove("routing").remove("offer_unlabelled").apply()
    }
}
