package com.mtgmasterscanner.glasses

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * The "Glasses" tab: connection state, registration, camera session
 * controls, and photo capture for Ray-Ban Meta glasses.
 *
 * All actions are callbacks supplied by ScannerApp/MainActivity (which own
 * the activity-result launchers and the identification pipeline); this
 * composable only renders [GlassesUiState].
 *
 * Primary test hardware: Ray-Ban Meta Gen 2 (explicitly on Meta's DAT
 * supported list). Gen 3 support is pending Meta listing it — see
 * INTEGRATION_NOTES.md.
 */
@Composable
fun GlassesTab(
    state: GlassesUiState,
    onEnsureReady: () -> Unit,
    onRegister: () -> Unit,
    onUnregister: () -> Unit,
    onStartCamera: () -> Unit,
    onStopCamera: () -> Unit,
    onCapture: () -> Unit,
) {
    LaunchedEffect(Unit) { onEnsureReady() }

    Column(
        Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Ray-Ban Meta glasses", fontWeight = FontWeight.Bold)
                Text("Registration: ${state.registrationLabel}")
                Text(
                    if (state.devices.isEmpty()) "Devices: none seen yet"
                    else "Devices: ${state.devices.joinToString(", ")}"
                )
                Text("Active device: ${if (state.hasActiveDevice) "yes" else "no"}")
                Text("Session: ${state.sessionLabel}")
                Text("Stream: ${state.streamLabel} · frames ${state.framesReceived}")
                if (state.firmwareUpdateRequired) {
                    Text(
                        "The glasses need a firmware/DAT update — open the " +
                            "Meta AI app to update, then try again.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        state.message?.let { msg ->
            Text(msg, style = MaterialTheme.typography.bodyMedium)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onRegister,
                enabled = state.initialized && !state.isRegistered,
                modifier = Modifier.weight(1f),
            ) { Text("Connect (register)") }
            OutlinedButton(
                onClick = onUnregister,
                enabled = state.initialized && state.isRegistered,
                modifier = Modifier.weight(1f),
            ) { Text("Disconnect") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onStartCamera,
                enabled = state.isRegistered && !state.streamActive,
                modifier = Modifier.weight(1f),
            ) { Text("Start glasses camera") }
            OutlinedButton(
                onClick = onStopCamera,
                enabled = state.streamActive,
                modifier = Modifier.weight(1f),
            ) { Text("Stop camera") }
        }
        Button(
            onClick = onCapture,
            enabled = state.streamActive && !state.capturing,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (state.capturing) "Capturing…" else "Capture card & identify")
        }

        state.lastPhoto?.let { photo ->
            Spacer(Modifier.height(4.dp))
            Text("Last glasses photo:", style = MaterialTheme.typography.bodySmall)
            Image(
                bitmap = photo.asImageBitmap(),
                contentDescription = "Last photo captured from the glasses",
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(4.dp))
        Text(
            "Hands-free flow: start the camera, hold a card (or a sealed box) up, " +
                "then capture. In Cards mode the app reads the card name and " +
                "set/number line; in Sealed mode it reads the barcode. The " +
                "match is spoken back through the glasses.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
