package com.dskmusic.storia.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dskmusic.storia.R
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.export.Exporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Exportar una historia ([isStory]) o un chat: PDF en formato libro, texto o ZIP completo. */
@Composable
fun ExportDialog(id: String, isStory: Boolean, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<File?>(null) }

    fun run(make: () -> File) {
        working = true; result = null
        scope.launch {
            try { result = withContext(Dispatchers.Default) { make() } }
            catch (e: Throwable) { android.util.Log.e("Storia", "export failed", e); Toast.makeText(ctx, ctx.getString(R.string.export_fail), Toast.LENGTH_LONG).show() }
            finally { working = false }
        }
    }
    val story = if (isStory) StoriaApp.store.story(id) else null
    val chat = if (!isStory) StoriaApp.store.chat(id) else null

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(stringResource(R.string.export_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (result == null) {
                    OutlinedButton({ run { if (story != null) Exporter.storyPdf(ctx, story) else Exporter.chatPdf(ctx, chat!!) } }, Modifier.fillMaxWidth(), enabled = !working) { Text(stringResource(R.string.export_pdf)) }
                    Text(stringResource(if (isStory) R.string.export_pdf_hint_story else R.string.export_pdf_hint_chat), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton({ run { if (story != null) Exporter.storyTextFile(ctx, story) else Exporter.chatTextFile(ctx, chat!!) } }, Modifier.fillMaxWidth(), enabled = !working) { Text(stringResource(R.string.export_text)) }
                    OutlinedButton({ run { if (story != null) Exporter.storyZip(ctx, story) else Exporter.chatZip(ctx, chat!!) } }, Modifier.fillMaxWidth(), enabled = !working) { Text(stringResource(R.string.export_zip)) }
                    Text(stringResource(R.string.export_zip_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (working) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Text(stringResource(R.string.export_working))
                    }
                } else {
                    val f = result!!
                    Text(stringResource(R.string.export_ready, f.name, "%.1f".format(f.length() / 1_048_576f)), style = MaterialTheme.typography.bodyMedium)
                    Button({
                        val ok = Exporter.saveToDownloads(ctx, f)
                        if (ok) Toast.makeText(ctx, ctx.getString(R.string.export_saved), Toast.LENGTH_LONG).show() else ctx.startActivity(Exporter.shareIntent(ctx, f))
                    }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.export_save_dl)) }
                    OutlinedButton({ ctx.startActivity(Exporter.shareIntent(ctx, f)) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.export_share)) }
                    TextButton({ result = null }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.export_another)) }
                }
            }
        },
        confirmButton = { TextButton(onDismiss, enabled = !working) { Text(stringResource(R.string.close)) } },
    )
}
