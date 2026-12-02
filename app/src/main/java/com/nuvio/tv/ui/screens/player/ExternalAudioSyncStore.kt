package com.nuvio.tv.ui.screens.player

import android.content.Context

/** Device-local bounded storage. Raw URLs and authentication credentials are not persisted here. */
internal class ExternalAudioSyncStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "ll_external_audio_sync", Context.MODE_PRIVATE
    )

    fun read(key: String): ExternalAudioSyncProfile? =
        preferences.getString(key, null)?.substringAfter('|', "")?.let(ExternalAudioSyncProfile::decode)

    fun save(key: String, profile: ExternalAudioSyncProfile) {
        val entries = preferences.all.filterKeys { it != key }
        val editor = preferences.edit()
        if (entries.size >= 128) {
            entries.entries.sortedBy {
                (it.value as? String)?.substringBefore('|')?.toLongOrNull() ?: 0L
            }.take(entries.size - 127).forEach { editor.remove(it.key) }
        }
        editor.putString(key, "${System.currentTimeMillis()}|${profile.encode()}").apply()
    }

    fun remove(key: String) {
        preferences.edit().remove(key).apply()
    }
}
