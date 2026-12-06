package com.dskmusic.storia.ui

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dskmusic.storia.R
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.Upscale
import com.dskmusic.storia.editor.ImageIO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Guardar una imagen en la galería del móvil: tal cual, o ampliada 2x / 4x con Real-ESRGAN (en el propio móvil). */
@Composable
fun SaveImageDialog(file: File, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dims = remember(file) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o); o.outWidth to o.outHeight
    }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun go(scale: Int) {
        busy = true; progress = 0f
        job = scope.launch {
            var ok = false
            try {
                ok = withContext(Dispatchers.Default) {
                    val c = coroutineContext
                    var bmp = BitmapFactory.decodeFile(file.path) ?: return@withContext false
                    if (scale > 1) bmp = Upscale.run(ctx, bmp, scale, { progress = it }, { !c.isActive })
                    ImageIO.save(ctx, bmp, StoriaApp.prefs.exportFormat, StoriaApp.prefs.exportQuality) != null
                }
            } catch (e: CancellationException) { busy = false; onDone(); return@launch
            } catch (e: Throwable) { android.util.Log.e("Storia", "upscale failed", e) }
            Toast.makeText(ctx, ctx.getString(if (ok) R.string.saved_gallery else R.string.err_save), Toast.LENGTH_SHORT).show()
            busy = false; onDone()
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = { Text(stringResource(R.string.save_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) {
                    Text(stringResource(R.string.upscaling), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
                } else {
                    Text(stringResource(R.string.save_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton({ go(1) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.save_original, dims.first, dims.second)) }
                    for (s in intArrayOf(2, 4)) {
                        OutlinedButton({ go(s) }, Modifier.fillMaxWidth(), enabled = Upscale.allowed(dims.first, dims.second, s)) {
                            Text(stringResource(R.string.save_scaled, s, dims.first * s, dims.second * s))
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton({ if (busy) job?.cancel() else onDone() }) { Text(stringResource(R.string.cancel)) } },
    )
}
