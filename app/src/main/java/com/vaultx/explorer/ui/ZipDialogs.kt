package com.vaultx.explorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.vaultx.explorer.R
import com.vaultx.explorer.core.Measure
import com.vaultx.explorer.core.ZipSummary
import com.vaultx.explorer.core.checkName
import com.vaultx.explorer.core.readZip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

@Composable
fun CompressDialog(files: List<File>, onClose: () -> Unit, onConfirm: (name: String, password: CharArray?) -> Unit) {
    val suggested = remember(files) {
        val only = files.singleOrNull()
        when {
            only == null -> files.first().parentFile?.name.orEmpty()
            only.isDirectory -> only.name
            else -> only.nameWithoutExtension
        }.trimStart('.')
    }
    val fallback = stringResource(R.string.zip_default_name)
    var name by remember { mutableStateOf(suggested.ifBlank { fallback }) }
    var password by remember { mutableStateOf("") }
    val problem = checkName("$name.zip")?.message ?: R.string.name_empty.takeIf { name.isBlank() }
    val submit = {
        if (problem == null) {
            onClose()
            onConfirm("${name.trim()}.zip", password.ifEmpty { null }?.toCharArray())
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(pluralStringResource(R.plurals.zip_title, files.size, files.size)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    name,
                    { name = it },
                    Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.zip_name)) },
                    suffix = { Text(".zip") },
                    isError = problem != null,
                    supportingText = problem?.let { { Text(stringResource(it)) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                PasswordField(password, { password = it }, R.string.zip_password_optional, R.string.zip_password_hint.takeIf { password.isNotEmpty() }, submit)
            }
        },
        confirmButton = { TextButton(submit, enabled = problem == null) { Text(stringResource(R.string.compress)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: Int, hint: Int?, onDone: () -> Unit) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value,
        onChange,
        Modifier.fillMaxWidth(),
        label = { Text(stringResource(label)) },
        supportingText = hint?.let { { Text(stringResource(it)) } },
        trailingIcon = {
            if (value.isNotEmpty()) TextButton({ visible = !visible }) { Text(stringResource(if (visible) R.string.hide else R.string.show)) }
        },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
    )
}

@Composable
fun ExtractDialog(zip: File, onClose: () -> Unit, onOpenElsewhere: () -> Unit, onConfirm: (password: CharArray?) -> Unit) {
    val load by produceState<Load<ZipSummary>>(Load.Busy, zip) {
        value = withContext(Dispatchers.IO) {
            try {
                Load.Ready(readZip(zip))
            } catch (_: IOException) {
                Load.Failed
            }
        }
    }
    var password by remember { mutableStateOf("") }
    val summary = (load as? Load.Ready)?.value
    val ready = summary != null && (!summary.encrypted || password.isNotEmpty())
    val submit = {
        if (ready) {
            onClose()
            onConfirm(password.ifEmpty { null }?.toCharArray())
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(zip.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    when {
                        summary != null -> stringResource(
                            R.string.unzip_body, countAndSize(Measure(summary.fileCount, summary.bytes)), zip.parentFile?.name.orEmpty(),
                        )
                        load is Load.Failed -> stringResource(R.string.unzip_unreadable)
                        else -> stringResource(R.string.counting)
                    },
                )
                if (summary?.encrypted == true) PasswordField(password, { password = it }, R.string.zip_password, null, submit)
            }
        },
        confirmButton = {
            if (load is Load.Failed) {
                TextButton({ onClose(); onOpenElsewhere() }) { Text(stringResource(R.string.open_elsewhere)) }
            } else {
                TextButton(submit, enabled = ready) { Text(stringResource(R.string.extract)) }
            }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}
