package com.example.linxlogger.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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

/**
 * Settings → Server upload (M12a): InfluxDB address, organisation, bucket, write token, user name;
 * Test connection (an empty write), Save, Upload now, Turn off; the sync status on top.
 */
@Composable
fun UploadCard(
    status: SyncStatus,
    onSave: (UploadConfig) -> Unit,
    onDisable: () -> Unit,
    onTest: suspend (UploadConfig) -> Result<String>,
    onUploadNow: () -> Unit,
) {
    val saved = status.config
    var url by remember(saved) { mutableStateOf(saved?.serverUrl ?: "") }
    var org by remember(saved) { mutableStateOf(saved?.organisation ?: "") }
    var bucket by remember(saved) { mutableStateOf(saved?.bucket ?: DEFAULT_BUCKET) }
    var token by remember(saved) { mutableStateOf(saved?.token ?: "") }
    var name by remember(saved) { mutableStateOf(saved?.userName ?: "") }
    var showToken by remember { mutableStateOf(false) }
    var errors by remember { mutableStateOf(emptyMap<String, String>()) }
    var testResult by remember { mutableStateOf<Result<String>?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val candidate = UploadSettings.validate(url, org, bucket, token, name).first
    val changed = candidate != saved

    fun validated(): UploadConfig? {
        val (config, errs) = UploadSettings.validate(url, org, bucket, token, name)
        errors = errs
        return config
    }
    fun edited(key: String) { errors = errors - key; testResult = null }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (saved != null) {
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
                Text(
                    SyncStatusText.line(status, now),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (SyncStatusText.isProblem(status)) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    "Send every reading to your InfluxDB, to see it in Grafana. Readings wait on the phone " +
                        "while the server can't be reached and are sent later.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Field(url, { url = it; edited("url") }, "Server address", errors["url"],
                "InfluxDB, e.g. http://192.168.1.20:8086 at home", KeyboardType.Uri, placeholder = "http://192.168.1.20:8086")
            Field(org, { org = it; edited("org") }, "Organisation", errors["org"], "As set up in InfluxDB")
            Field(bucket, { bucket = it; edited("bucket") }, "Bucket", errors["bucket"], "Where the readings are stored")
            OutlinedTextField(
                value = token, onValueChange = { token = it; edited("token") },
                label = { Text("Write token") },
                supportingText = { Text(errors["token"] ?: "This phone's own token (from setup.sh)") },
                isError = "token" in errors, singleLine = true, modifier = Modifier.fillMaxWidth(),
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next, autoCorrectEnabled = false),
                trailingIcon = { TextButton(onClick = { showToken = !showToken }) { Text(if (showToken) "Hide" else "Show") } },
            )
            Field(name, { name = it; edited("name") }, "User name", errors["name"], "Who the readings belong to in Grafana",
                imeAction = ImeAction.Done)

            testResult?.let { r ->
                Text(
                    r.fold({ "✓ $it" }, { "✗ ${it.message}" }),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (r.isSuccess) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(enabled = !testing, onClick = {
                    val config = validated() ?: return@OutlinedButton
                    testing = true; testResult = null
                    scope.launch { testResult = onTest(config); testing = false }
                }) { Text(if (testing) "Testing…" else "Test connection") }
                Button(enabled = changed, onClick = { validated()?.let(onSave) }) { Text("Save") }
            }
            if (saved != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onUploadNow) { Text("Upload now") }
                    TextButton(onClick = onDisable) { Text("Turn off") }
                }
                Text(
                    "Changing the address, organisation or bucket sends everything still on the phone again " +
                        "(no duplicates).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private const val DEFAULT_BUCKET = "linxlogger"

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    error: String?,
    hint: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    placeholder: String? = null,
) = OutlinedTextField(
    value = value, onValueChange = onChange,
    label = { Text(label) },
    placeholder = placeholder?.let { { Text(it) } },
    supportingText = { Text(error ?: hint) },
    isError = error != null, singleLine = true, modifier = Modifier.fillMaxWidth(),
    keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction, autoCorrectEnabled = false),
)
