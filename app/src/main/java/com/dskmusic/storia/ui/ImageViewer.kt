package com.dskmusic.storia.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dskmusic.storia.R
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.Catalog
import com.dskmusic.storia.ai.FaceFix
import com.dskmusic.storia.ai.Ort
import com.dskmusic.storia.editor.ImageIO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Imagen a pantalla completa: zoom con dos dedos, doble toque para ampliar/reducir, arrastrar con uno, guardar y cerrar.
 * "Mejorar caras": restaura las caras y muestra un deslizador antes/después; si se conserva, se sobrescribe la imagen (y se ve mejorada en toda la app).
 */
@Composable
fun ImageViewer(file: File, onRegenerate: (() -> Unit)? = null, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val img = rememberImage(file, 2048)
    var scale by remember { mutableFloatStateOf(1f) }
    var ox by remember { mutableFloatStateOf(0f) }
    var oy by remember { mutableFloatStateOf(0f) }
    var enhancing by remember { mutableStateOf(false) }
    var enhanced by remember { mutableStateOf<Bitmap?>(null) }
    var needFaces by remember { mutableStateOf(false) }
    var confirmRegen by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun toast(r: Int) = Toast.makeText(ctx, ctx.getString(r), Toast.LENGTH_SHORT).show()

    fun start() {
        if (!FaceFix.ready()) { needFaces = true; return }
        enhancing = true
        job = scope.launch {
            try {
                val r = FaceFix.enhance(ctx, file)
                if (r == null) toast(R.string.enh_none) else enhanced = r
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { android.util.Log.e("Storia", "enhance failed", e); Toast.makeText(ctx, aiMessage(ctx, e), Toast.LENGTH_LONG).show() }
            finally { enhancing = false }
        }
    }

    Dialog({ if (enhanced != null) enhanced = null else onClose() }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val after = enhanced
            if (after != null && img != null) {
                CompareView(img, after.asImageBitmap())
                Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton({ enhanced = null }) { Text(stringResource(R.string.enh_discard)) }
                    Button({
                        val b = after
                        scope.launch {
                            withContext(Dispatchers.IO) { FaceFix.overwrite(file, b) }
                            enhanced = null
                            toast(R.string.enh_saved)
                        }
                    }) { Text(stringResource(R.string.enh_keep)) }
                }
            } else {
                if (img != null) Image(
                    img, null,
                    Modifier.fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(onDoubleTap = { if (scale > 1.05f) { scale = 1f; ox = 0f; oy = 0f } else scale = 2.5f })
                        }
                        .pointerInput(Unit) {
                            detectTransformGestures { centroid, pan, zoom, _ ->
                                val s2 = (scale * zoom).coerceIn(1f, 6f)
                                val r = s2 / scale
                                val cx = size.width / 2f; val cy = size.height / 2f
                                // el zoom se mantiene anclado al punto entre los dedos; el arrastre va 1:1 con el dedo
                                var nx = (centroid.x - cx) * (1 - r) + ox * r + pan.x
                                var ny = (centroid.y - cy) * (1 - r) + oy * r + pan.y
                                val mx = size.width * (s2 - 1) / 2; val my = size.height * (s2 - 1) / 2
                                nx = nx.coerceIn(-mx, mx); ny = ny.coerceIn(-my, my)
                                scale = s2
                                if (s2 <= 1.01f) { ox = 0f; oy = 0f } else { ox = nx; oy = ny }
                            }
                        }
                        .graphicsLayer(scaleX = scale, scaleY = scale, translationX = ox, translationY = oy),
                    contentScale = ContentScale.Fit,
                )
                Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val c = IconButtonDefaults.iconButtonColors(containerColor = Color(0x99000000), contentColor = Color.White)
                    if (enhancing) {
                        LiveTimer(Modifier.background(Color(0x99000000), RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 4.dp))
                        IconButton({ job?.cancel(); Ort.cancelActive() }, colors = c) {
                            Box(contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp, color = Color.White); Icon(Icons.Default.Stop, stringResource(R.string.stop), Modifier.size(16.dp)) }
                        }
                    } else Button({ start() }, colors = ButtonDefaults.buttonColors(containerColor = Color(0x99000000), contentColor = Color.White), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                        Icon(Icons.Default.AutoFixHigh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.fix_faces))
                    }
                    if (onRegenerate != null && !enhancing) Button({ confirmRegen = true }, colors = ButtonDefaults.buttonColors(containerColor = Color(0x99000000), contentColor = Color.White), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                        Icon(Icons.Default.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.regenerate))
                    }
                    IconButton({
                        val ok = runCatching { ImageIO.save(ctx, BitmapFactory.decodeFile(file.path), StoriaApp.prefs.exportFormat, StoriaApp.prefs.exportQuality) }.getOrNull() != null
                        Toast.makeText(ctx, ctx.getString(if (ok) R.string.saved_gallery else R.string.err_save), Toast.LENGTH_SHORT).show()
                    }, colors = c) { Icon(Icons.Default.Download, stringResource(R.string.save)) }
                    IconButton(onClose, colors = c) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
                }
            }
        }
    }
    if (confirmRegen && onRegenerate != null) ConfirmDialog(R.string.regen_title, stringResource(R.string.regen_body), R.string.regenerate, { confirmRegen = false }) { confirmRegen = false; onRegenerate(); onClose() }
    if (needFaces) NeedModelDialog(Catalog.FACES, { needFaces = false }, { needFaces = false }) { needFaces = false; start() }
}

/**
 * Antes (izquierda) y después (derecha) con una línea que se arrastra para comparar.
 * Dos dedos: zoom y desplazamiento; doble toque: ampliar/reducir. Un dedo: mueve la línea (sin zoom, en cualquier sitio; con zoom, desde la línea) o desplaza la imagen.
 */
@Composable
private fun CompareView(before: ImageBitmap, after: ImageBitmap) {
    var split by remember { mutableFloatStateOf(0.5f) }
    var w by remember { mutableIntStateOf(1) }
    var scale by remember { mutableFloatStateOf(1f) }
    var ox by remember { mutableFloatStateOf(0f) }
    var oy by remember { mutableFloatStateOf(0f) }
    Box(
        Modifier.fillMaxSize().onSizeChanged { w = it.width }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (scale > 1.05f) { scale = 1f; ox = 0f; oy = 0f } else scale = 3f }) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var dragLine = scale <= 1.01f || kotlin.math.abs(down.position.x - split * size.width) < 56.dp.toPx()
                    if (dragLine) split = (down.position.x / size.width).coerceIn(0.02f, 0.98f)
                    do {
                        val ev = awaitPointerEvent()
                        val pressed = ev.changes.filter { it.pressed }
                        if (pressed.size >= 2) {
                            dragLine = false
                            val zoom = ev.calculateZoom(); val pan = ev.calculatePan(); val centroid = ev.calculateCentroid()
                            val s2 = (scale * zoom).coerceIn(1f, 8f)
                            val r = s2 / scale
                            val cx = size.width / 2f; val cy = size.height / 2f
                            val mx = size.width * (s2 - 1) / 2; val my = size.height * (s2 - 1) / 2
                            val nx = ((centroid.x - cx) * (1 - r) + ox * r + pan.x).coerceIn(-mx, mx)
                            val ny = ((centroid.y - cy) * (1 - r) + oy * r + pan.y).coerceIn(-my, my)
                            scale = s2
                            if (s2 <= 1.01f) { ox = 0f; oy = 0f } else { ox = nx; oy = ny }
                            ev.changes.forEach { it.consume() }
                        } else if (pressed.size == 1) {
                            val c = pressed[0]
                            if (dragLine) { split = (c.position.x / size.width).coerceIn(0.02f, 0.98f); c.consume() }
                            else if (scale > 1.01f) {
                                val p = c.positionChange()
                                val mx = size.width * (scale - 1) / 2; val my = size.height * (scale - 1) / 2
                                ox = (ox + p.x).coerceIn(-mx, mx); oy = (oy + p.y).coerceIn(-my, my); c.consume()
                            }
                        }
                    } while (ev.changes.any { it.pressed })
                }
            },
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = ox, translationY = oy)) {
            Image(before, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            Image(
                after, null,
                Modifier.fillMaxSize().drawWithContent {
                    // la línea está en pantalla; aquí hay que pasarla a coordenadas de la capa ampliada
                    val left = (split * size.width - size.width / 2f - ox) / scale + size.width / 2f
                    clipRect(left = left) { this@drawWithContent.drawContent() }
                },
                contentScale = ContentScale.Fit,
            )
        }
        Box(Modifier.offset { IntOffset((split * w).toInt() - 1, 0) }.fillMaxHeight().width(2.dp).background(Color.White))
        Box(Modifier.align(Alignment.CenterStart).offset { IntOffset((split * w).toInt() - 20.dp.roundToPx(), 0) }.size(40.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.SwapHoriz, null, tint = Color.Black)
        }
        Text(stringResource(R.string.enh_before), Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp).background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp), color = Color.White)
        Text(stringResource(R.string.enh_after), Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp).background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp), color = Color.White)
    }
}
