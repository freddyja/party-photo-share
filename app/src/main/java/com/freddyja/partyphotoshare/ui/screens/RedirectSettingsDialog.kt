package com.freddyja.partyphotoshare.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.freddyja.partyphotoshare.redirect.RedirectSettings
import com.freddyja.partyphotoshare.redirect.RedirectSettingsStore
import androidx.compose.foundation.text.KeyboardOptions

/** Clean Settings dialog: permanent link, update endpoint and the sync token (entered once). */
@Composable
fun RedirectSettingsDialog(
    current: RedirectSettings,
    onDismiss: () -> Unit,
    onSave: (redirectUrl: String, updateEndpoint: String, token: String) -> Unit,
) {
    var url by remember { mutableStateOf(current.redirectUrl) }
    var endpoint by remember { mutableStateOf(current.updateEndpoint) }
    var token by remember { mutableStateOf(current.syncToken) }
    var showToken by remember { mutableStateOf(false) }
    val valid = RedirectSettingsStore.isHttpsUrl(url) && RedirectSettingsStore.isHttpsUrl(endpoint)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Redirect settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "The QR code uses this permanent link, so guests never need a new scan.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Permanent redirect link") },
                    singleLine = true,
                    isError = !RedirectSettingsStore.isHttpsUrl(url),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = endpoint,
                    onValueChange = { endpoint = it },
                    label = { Text("Update endpoint") },
                    singleLine = true,
                    isError = !RedirectSettingsStore.isHttpsUrl(endpoint),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("Sync token") },
                    singleLine = true,
                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { showToken = !showToken }) { Text(if (showToken) "Hide token" else "Show token") }
                Text(
                    "Stored only on this phone. Enter it once.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(url.trim(), endpoint.trim(), token.trim()); onDismiss() }, enabled = valid) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
