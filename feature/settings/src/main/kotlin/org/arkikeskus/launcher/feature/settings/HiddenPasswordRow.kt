package org.arkikeskus.launcher.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.IOException
import kotlinx.coroutines.launch
import org.arkikeskus.launcher.data.HiddenAppsPassword
import org.arkikeskus.launcher.ui.expressive.ExpressiveActionRow

@Composable
internal fun HiddenPasswordRow(passwords: HiddenAppsPassword?) {
    val status = passwords?.state?.collectAsStateWithLifecycle()?.value
    LaunchedEffect(passwords) { passwords?.load() }
    var open by remember { mutableStateOf(false) }
    val title = stringResource(R.string.settings_hidden_password)
    val description = stringResource(R.string.settings_hidden_password_desc)
    val set = status?.set == true
    ExpressiveActionRow(
        label = title,
        description = if (set) stringResource(R.string.settings_hidden_password_set) + "\n" + description else description,
        enabled = status?.ready == true || set,
    ) { open = true }
    if (!open || passwords == null) return

    // Deliberately local to this dialog. Never restore either field from saved instance state.
    var first by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun write(next: String?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                passwords.replace(next)
                open = false
            } catch (_: IOException) {
                error = R.string.settings_profile_change_failed
            } finally {
                busy = false
            }
        }
    }
    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 24.dp),
        onDismissRequest = { if (!busy) open = false },
        title = { Text(title) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                PasswordField(first, R.string.settings_hidden_password_new, !busy) { first = it; error = null }
                PasswordField(repeat, R.string.settings_hidden_password_repeat, !busy) { repeat = it; error = null }
                error?.let {
                    Text(
                        stringResource(it),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (set) TextButton(enabled = !busy, onClick = { write(null) }) {
                    Text(stringResource(R.string.settings_hidden_password_remove))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                val value = first.trim()
                when {
                    value.codePointCount(0, value.length) < 4 -> error = R.string.settings_hidden_password_short
                    value != repeat.trim() -> error = R.string.settings_hidden_password_mismatch
                    else -> write(value)
                }
            }) { Text(stringResource(R.string.settings_people_batch_times_save)) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = { open = false }) { Text(stringResource(R.string.settings_folder_cancel)) }
        },
    )
}

@Composable
private fun PasswordField(text: String, label: Int, enabled: Boolean, change: (String) -> Unit) {
    OutlinedTextField(
        value = text,
        onValueChange = { input ->
            val trimmed = input.trim()
            if (trimmed.codePointCount(0, trimmed.length) <= 64) change(input)
        },
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(stringResource(label)) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
    )
}
