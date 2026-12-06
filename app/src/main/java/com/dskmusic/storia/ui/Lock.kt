package com.dskmusic.storia.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.dskmusic.storia.R
import com.dskmusic.storia.data.Locks

/** Pone una contraseña nueva (dos veces, mínimo 4 caracteres). */
@Composable
fun SetPasswordDialog(onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    val short = a.isNotEmpty() && a.length < 4
    val mismatch = b.isNotEmpty() && a != b
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.lock_set_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.lock_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(a, { a = it.take(64) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.lock_pw)) },
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), isError = short,
                    supportingText = { if (short) Text(stringResource(R.string.lock_short)) })
                OutlinedTextField(b, { b = it.take(64) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.lock_pw2)) },
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), isError = mismatch,
                    supportingText = { if (mismatch) Text(stringResource(R.string.lock_mismatch)) })
            }
        },
        confirmButton = { Button({ onOk(a) }, enabled = a.length >= 4 && a == b) { Text(stringResource(R.string.lock_set)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Pide la contraseña de un elemento protegido; [onOk] solo se llama si es correcta. */
@Composable
fun AskPasswordDialog(lock: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    var pw by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    fun go() { if (Locks.check(lock, pw)) onOk() else { wrong = true; pw = "" } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.lock_ask_title)) },
        text = {
            OutlinedTextField(pw, { pw = it.take(64); wrong = false }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.lock_pw)) },
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), isError = wrong,
                supportingText = { Text(stringResource(if (wrong) R.string.lock_wrong else R.string.lock_ask_body)) })
        },
        confirmButton = { Button({ go() }, enabled = pw.isNotEmpty()) { Text(stringResource(R.string.lock_unlock)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
