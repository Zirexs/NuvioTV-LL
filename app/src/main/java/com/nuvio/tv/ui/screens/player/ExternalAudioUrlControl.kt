@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.Text

/** Experimental manual attachment; no URL persistence or automatic provider requests. */
@Composable
internal fun ExternalAudioUrlControl(onAdd: (String) -> Boolean) {
    var open by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    Button(onClick = { url = ""; message = null; open = true }, modifier = Modifier.fillMaxWidth()) {
        Text("Add external Lithuanian audio")
    }
    message?.let { Text(it, modifier = Modifier.padding(top = 6.dp)) }
    ExternalAudioProviderControl()
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false; url = "" },
            title = { Text("External audio") },
            text = {
                Column {
                    Text("Enter an authorized HTTPS audio or media URL for the same cut of this title.")
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("HTTPS URL") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = ExternalAudioPolicy.normalizeHttpsUrl(url) != null,
                    onClick = {
                        message = if (onAdd(url)) {
                            "Audio requested. Select the track when it appears; original tracks remain available."
                        } else {
                            "Could not request audio. Check playback and source compatibility."
                        }
                        url = ""
                        open = false
                    }
                ) { Text("Add audio") }
            },
            dismissButton = {
                Button(onClick = { open = false; url = "" }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ExternalAudioProviderControl() {
    val context = LocalContext.current
    val settings = remember(context) { ExternalAudioSettings(context) }
    var config by remember(settings) { mutableStateOf(settings.read()) }
    var open by remember { mutableStateOf(false) }
    var provider by remember { mutableStateOf("") }
    var routing by remember { mutableStateOf(ExternalAudioRouting.DIRECT) }

    fun routingLabel(value: ExternalAudioRouting): String = when (value) {
        ExternalAudioRouting.DIRECT -> "Direct HTTPS"
        ExternalAudioRouting.PREFER_REAL_DEBRID -> "Cached Real-Debrid preferred"
        ExternalAudioRouting.REAL_DEBRID_ONLY -> "Cached Real-Debrid only"
    }

    Button(
        onClick = {
            provider = config?.provider.orEmpty()
            routing = config?.routing ?: ExternalAudioRouting.DIRECT
            open = true
        },
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
    ) { Text(if (config == null) "Automatic audio lookup: off" else "Automatic audio lookup: on") }

    if (open) {
        AlertDialog(
            onDismissRequest = { provider = ""; open = false },
            title = { Text("Automatic Lithuanian audio lookup") },
            text = {
                Column {
                    Text("Choose an installed, authorized addon. Lookup uses the exact title or episode ID. Discovered audio is added to the track menu for you to verify.")
                    OutlinedTextField(
                        value = provider,
                        onValueChange = { provider = it },
                        label = { Text("Installed addon manifest URL") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { routing = ExternalAudioRouting.entries[(routing.ordinal + 1) % ExternalAudioRouting.entries.size] },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    ) { Text(routingLabel(routing)) }
                    Text("Debrid modes only resolve explicitly cached Real-Debrid results using the existing account. No P2P fallback.")
                    Button(onClick = {
                        settings.disable()
                        config = null
                        provider = ""
                        open = false
                    }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Disable automatic lookup") }
                }
            },
            confirmButton = {
                Button(
                    enabled = ExternalAudioPolicy.providerBaseUrl(provider) != null,
                    onClick = {
                        if (settings.save(provider, routing)) config = settings.read()
                        provider = ""
                        open = false
                    }
                ) { Text("Save and enable") }
            },
            dismissButton = { Button(onClick = { provider = ""; open = false }) { Text("Cancel") } }
        )
    }
}
