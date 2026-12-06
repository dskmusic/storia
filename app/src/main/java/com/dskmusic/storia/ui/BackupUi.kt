package com.dskmusic.storia.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dskmusic.storia.R
import com.dskmusic.storia.data.Backup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Copia de seguridad pendiente de importar (desde Ajustes o al abrir un `.storia` desde otra app). */
object BackupState {
    var pending by mutableStateOf<Uri?>(null)
}

/** Botones de exportar e importar (Ajustes). */
@Composable
fun BackupSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(uri)?.use { Backup.export(ctx, it) } ?: error("open") }.onFailure { android.util.Log.e("Storia", "backup export failed", it) }.isSuccess }
            busy = false
            Toast.makeText(ctx, ctx.getString(if (ok) R.string.backup_done else R.string.backup_failed), Toast.LENGTH_LONG).show()
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) BackupState.pending = uri }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.backup_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton({ export.launch("storia-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + "." + Backup.EXT) }, Modifier.weight(1f), enabled = !busy) { Text(stringResource(R.string.backup_export)) }
            OutlinedButton({ pick.launch(arrayOf("*/*")) }, Modifier.weight(1f), enabled = !busy) { Text(stringResource(R.string.backup_import)) }
        }
        if (busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.padding(2.dp), strokeWidth = 2.dp); Text(stringResource(R.string.backup_working))
        }
    }
}

/** Diálogo de importación: se muestra cuando hay una copia pendiente. Va en la raíz de la app. */
@Composable
fun BackupImportHost() {
    val uri = BackupState.pending ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var withSettings by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) BackupState.pending = null },
        title = { Text(stringResource(R.string.backup_import)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.backup_import_body))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(withSettings, { withSettings = it }, enabled = !busy)
                    Text(stringResource(R.string.backup_with_settings))
                }
                if (busy) CircularProgressIndicator(Modifier.padding(4.dp), strokeWidth = 2.dp)
            }
        },
        confirmButton = {
            TextButton({
                busy = true
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(uri)?.use { Backup.import(ctx, it, withSettings) } ?: error("open") }.onFailure { android.util.Log.e("Storia", "backup import failed", it) } }
                    busy = false; BackupState.pending = null
                    val res = r.getOrNull()
                    val msg = if (res == null) ctx.getString(R.string.backup_bad) else ctx.getString(R.string.backup_imported, res.added, res.skipped) + (if (res.settings) "\n" + ctx.getString(R.string.backup_restart) else "")
                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                }
            }, enabled = !busy) { Text(stringResource(R.string.backup_import)) }
        },
        dismissButton = { TextButton({ BackupState.pending = null }, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
    )
}
