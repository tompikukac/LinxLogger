package com.example.linxlogger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.linxlogger.upload.SyncStatus
import com.example.linxlogger.upload.SyncStatusText
import com.example.linxlogger.upload.UploadConfig
import com.example.linxlogger.upload.UploadSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Settings → Server upload: user name, server address, API secret, test, save, status. */
@Composable
fun UploadCard(
    status: SyncStatus,
    onSave: (UploadConfig) -> Unit,
    onDisable: () -> Unit,
    onTest: suspend (UploadConfig) -> Result<String>,
    onUploadNow: () -> Unit,
) {
    val saved = status.config
    var name by remember(saved) { mutableStateOf(saved?.userName ?: "") }
    var url by remember(saved) { mutableStateOf(saved?.serverUrl ?: "") }
    var secret by remember(saved) { mutableStateOf(saved?.apiSecret ?: "") }
    var showSecret by remember { mutableStateOf(false) }
    var errors by remember { mutableStateOf(emptyMap<String, String>()) }
    var testResult by remember { mutableStateOf<Result<String>?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val (candidate, _) = UploadSettings.validate(url, secret, name)
    val changed = candidate != saved

    fun validated(): UploadConfig? {
        val (config, errs) = UploadSettings.validate(url, secret, name)
        errors = errs
        return config
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Status (refreshed every 30 s for "synced 23:42" / "since 3 Dec").
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
            Text(
                SyncStatusText.line(status, now),
                style = MaterialTheme.typography.bodyMedium,
                color = if (SyncStatusText.isProblem(status)) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = name, onValueChange = { name = it; errors = errors - "name" },
                label = { Text("User name") },
                supportingText = { Text(errors["name"] ?: "Shown on the server with every reading") },
                isError = "name" in errors, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
            OutlinedTextField(
                value = url, onValueChange = { url = it; errors = errors - "url"; testResult = null },
                label = { Text("Server address") },
                placeholder = { Text("http://192.168.1.20:1337") },
                supportingText = { Text(errors["url"] ?: "Your Nightscout site (home network: http://IP:port)") },
                isError = "url" in errors, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            )
            OutlinedTextField(
                value = secret, onValueChange = { secret = it; errors = errors - "secret"; testResult = null },
                label = { Text("API secret") },
                supportingText = { Text(errors["secret"] ?: "As set on the server; only its hash is sent") },
                isError = "secret" in errors, singleLine = true, modifier = Modifier.fillMaxWidth(),
                visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                trailingIcon = {
                    TextButton(onClick = { showSecret = !showSecret }) { Text(if (showSecret) "Hide" else "Show") }
                },
            )

            testResult?.let { r ->
                Text(
                    r.fold({ "✓ $it" }, { "✗ ${it.message}" }),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (r.isSuccess) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    enabled = !testing,
                    onClick = {
                        val config = validated() ?: return@OutlinedButton
                        testing = true; testResult = null
                        scope.launch { testResult = onTest(config); testing = false }
                    }
                ) { Text(if (testing) "Testing…" else "Test connection") }
                Button(
                    enabled = changed,
                    onClick = { validated()?.let(onSave) }
                ) { Text("Save") }
            }
            if (status.enabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onUploadNow) { Text("Upload now") }
                    TextButton(onClick = onDisable) { Text("Turn off") }
                }
            }
        }
    }
}
