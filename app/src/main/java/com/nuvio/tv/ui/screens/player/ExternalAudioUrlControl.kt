@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button as DialogButton
import androidx.compose.material3.Text as DialogText
import androidx.compose.material3.MaterialTheme as DialogTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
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
        Text("Add direct audio URL")
    }
    message?.let { Text(it, modifier = Modifier.padding(top = 6.dp)) }
    ExternalAudioProviderControl()
    if (open) {
        val keyboard = LocalSoftwareKeyboardController.current
        val submitFocus = remember { FocusRequester() }
        val submit = {
            if (ExternalAudioPolicy.normalizeHttpsUrl(url) != null) {
                keyboard?.hide()
                message = if (onAdd(url)) {
                    "Checking duration. Select the track if it appears; original tracks remain available."
                } else {
                    "Could not request audio. Check playback and source compatibility."
                }
                url = ""
                open = false
            }
        }
        DialogTheme(colorScheme = externalAudioDialogColors) {
        AlertDialog(
            onDismissRequest = { keyboard?.hide(); open = false; url = "" },
            title = { DialogText("External audio") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    DialogText("Enter an authorized HTTPS audio or media URL for the same cut of this title.")
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { DialogText("HTTPS URL") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().focusProperties { down = submitFocus; next = submitFocus }
                    )
                }
            },
            confirmButton = {
                DialogButton(
                    enabled = ExternalAudioPolicy.normalizeHttpsUrl(url) != null,
                    onClick = submit,
                    modifier = Modifier.focusRequester(submitFocus)
                ) { DialogText("Add audio") }
            },
            dismissButton = {
                DialogButton(onClick = { keyboard?.hide(); open = false; url = "" }) { DialogText("Cancel") }
            }
        )
        }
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
    var offerUnlabelled by remember { mutableStateOf(false) }
    var soundtrackMatching by remember { mutableStateOf(false) }

    fun routingLabel(value: ExternalAudioRouting): String = when (value) {
        ExternalAudioRouting.DIRECT -> "Direct HTTPS"
        ExternalAudioRouting.PREFER_REAL_DEBRID -> "Cached Real-Debrid preferred"
        ExternalAudioRouting.REAL_DEBRID_ONLY -> "Cached Real-Debrid only"
    }

    Button(
        onClick = {
            provider = config?.provider.orEmpty()
            routing = config?.routing ?: ExternalAudioRouting.DIRECT
            offerUnlabelled = config?.offerUnlabelled ?: false
            soundtrackMatching = config?.soundtrackMatching ?: false
            open = true
        },
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
    ) { Text(if (config == null) "Automatic audio lookup: off" else "Automatic audio lookup: on") }

    if (open) {
        val keyboard = LocalSoftwareKeyboardController.current
        val routingFocus = remember { FocusRequester() }
        val submit = {
            if (settings.save(provider, routing, offerUnlabelled, soundtrackMatching)) {
                keyboard?.hide()
                config = settings.read()
                provider = ""
                open = false
            }
        }
        DialogTheme(colorScheme = externalAudioDialogColors) {
        AlertDialog(
            onDismissRequest = { keyboard?.hide(); provider = ""; open = false },
            title = { DialogText("Automatic Lithuanian audio lookup") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    DialogText("Enter the URL of an installed, authorized addon.")
                    OutlinedTextField(
                        value = provider,
                        onValueChange = { provider = it },
                        label = { DialogText("Installed addon manifest URL") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().focusProperties { down = routingFocus; next = routingFocus }
                    )
                    DialogButton(
                        onClick = { routing = ExternalAudioRouting.entries[(routing.ordinal + 1) % ExternalAudioRouting.entries.size] },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(routingFocus)
                    ) { DialogText(routingLabel(routing)) }
                    DialogButton(
                        onClick = { offerUnlabelled = !offerUnlabelled },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    ) { DialogText(if (offerUnlabelled) "Offer unlabelled audio: on" else "Offer unlabelled audio: off") }
                    DialogButton(
                        onClick = { soundtrackMatching = !soundtrackMatching },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    ) { DialogText(if (soundtrackMatching) "Soundtrack matching: on" else "Soundtrack matching: off") }
                    DialogText("Experimental audio comparison on duration mismatches. Up to 96 MiB of additional network data per comparison.")
                    DialogText("Only enable for authorized media. Unlabelled audio must be checked by listening. No P2P fallback.")
                    DialogButton(onClick = {
                        keyboard?.hide()
                        settings.disable()
                        config = null
                        provider = ""
                        open = false
                    }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { DialogText("Disable automatic lookup") }
                }
            },
            confirmButton = {
                DialogButton(
                    enabled = ExternalAudioPolicy.providerBaseUrl(provider) != null,
                    onClick = submit
                ) { DialogText("Save and enable") }
            },
            dismissButton = { DialogButton(onClick = { keyboard?.hide(); provider = ""; open = false }) { DialogText("Cancel") } }
        )
        }
    }
}

private val externalAudioDialogColors = darkColorScheme(
    primary = Color(0xFFD4C8FF),
    onPrimary = Color(0xFF21193D),
    surface = Color(0xFF202124),
    onSurface = Color(0xFFF4F4F5),
    onSurfaceVariant = Color(0xFFCCCACE)
)
