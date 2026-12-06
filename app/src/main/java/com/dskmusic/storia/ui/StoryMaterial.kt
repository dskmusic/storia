package com.dskmusic.storia.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dskmusic.storia.R
import com.dskmusic.storia.data.Story
import com.dskmusic.storia.export.Exporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Material que ha generado la IA para una historia (objetivo, reglas, estado, prompts…). Avisa de spoilers antes de mostrarlo y permite descargarlo todo. */
@Composable
fun StoryMaterialDialog(story: Story, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var accepted by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }

    if (!accepted) {
        AlertDialog(
            onDismissRequest = onClose,
            title = { Text(stringResource(R.string.mat_warn_title)) },
            text = { Text(stringResource(R.string.mat_warn_body)) },
            confirmButton = { Button({ accepted = true }) { Text(stringResource(R.string.mat_view)) } },
            dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
        )
        return
    }

    fun deliver(make: () -> File) {
        working = true
        scope.launch {
            try {
                val f = withContext(Dispatchers.Default) { make() }
                val ok = Exporter.saveToDownloads(ctx, f)
                if (ok) Toast.makeText(ctx, ctx.getString(R.string.export_saved), Toast.LENGTH_LONG).show() else ctx.startActivity(Exporter.shareIntent(ctx, f))
            } catch (e: Throwable) {
                android.util.Log.e("Storia", "material export failed", e); Toast.makeText(ctx, ctx.getString(R.string.export_fail), Toast.LENGTH_LONG).show()
            } finally { working = false }
        }
    }

    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.mat_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClose) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
            }
            Text(stringResource(R.string.mat_spoilers), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            SelectionContainer(Modifier.weight(1f)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Exporter.storyMaterialSections(ctx, story).forEach { (t, body) ->
                        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                                Text(body, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton({ deliver { Exporter.storyMaterialFile(ctx, story) } }, Modifier.weight(1f), enabled = !working) { Text(stringResource(R.string.mat_download_text), maxLines = 1) }
                Button({ deliver { Exporter.storyZip(ctx, story, material = true) } }, Modifier.weight(1f), enabled = !working) {
                    if (working) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.mat_download_all), maxLines = 1)
                }
            }
        }
    }
}
