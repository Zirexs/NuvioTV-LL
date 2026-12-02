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
