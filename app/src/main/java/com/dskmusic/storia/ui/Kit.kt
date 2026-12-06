package com.dskmusic.storia.ui

import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Lock
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dskmusic.storia.Nav
import com.dskmusic.storia.R
import com.dskmusic.storia.StoriaApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** Aviso centrado (tarjeta redondeada con icono) que se desvanece a los ~2,4 s y no intercepta toques. Nada de Snackbar. */
class NoticeState {
    var text by mutableStateOf<String?>(null)
    var ok by mutableStateOf(true)
    var tick by mutableIntStateOf(0)
    fun show(t: String, ok: Boolean = true) { text = t; this.ok = ok; tick++ }
}

@Composable fun rememberNotice() = remember { NoticeState() }

/** Se dibuja a nivel de pantalla (último hijo del Box raíz), nunca dentro de un bloque condicional. */
@Composable
fun NoticeHost(n: NoticeState) {
    LaunchedEffect(n.tick) { if (n.text != null) { delay(2400); n.text = null } }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AnimatedVisibility(n.text != null, enter = fadeIn(), exit = fadeOut()) {
            Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest), elevation = CardDefaults.cardElevation(8.dp), modifier = Modifier.padding(32.dp)) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(if (n.ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline, null, tint = if (n.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    Text(n.text ?: "", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** Barra superior estándar: solo "Storia" con el degradado animado y atrás. */
@Composable
fun StoriaTopBar(nav: Nav, actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}) {
    TopAppBar(title = { AppTitle(26.sp, showBy = false) }, navigationIcon = { BackButton { nav.pop() } }, actions = actions)
}

/** Imagen JPEG de disco decodificada reducida (lado largo ≤ [max] px). null mientras carga o si no existe. */
@Composable
fun rememberImage(file: File?, max: Int = 1024, version: Long = 0L): ImageBitmap? {
    val key = file?.let { it.path + it.lastModified() + version + StoriaApp.imageStamp }
    return produceState<ImageBitmap?>(null, key) {
        value = if (file == null || !file.isFile) null else withContext(Dispatchers.IO) {
            runCatching {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, o)
                var s = 1
                while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= max) s *= 2
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
            }.getOrNull()
        }
    }.value
}

/** Retrato redondo del personaje (o un icono si aún no tiene). */
@Composable
fun Avatar(file: File?, size: Dp, modifier: Modifier = Modifier) {
    val img = rememberImage(file, 256)
    Box(modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Default.Person, null, Modifier.size(size / 2), tint = MaterialTheme.colorScheme.primary)
    }
}

/** Diálogo de confirmación genérico. */
@Composable
fun ConfirmDialog(title: Int, body: String, confirm: Int, onDismiss: () -> Unit, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(body) },
        confirmButton = { Button(onOk) { Text(stringResource(confirm)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Mensaje de error de IA ya traducido. */
fun aiMessage(ctx: android.content.Context, e: Throwable): String = when (e) {
    is com.dskmusic.storia.llm.AiException -> ctx.getString(e.res)
    is OutOfMemoryError -> ctx.getString(R.string.err_memory)
    else -> ctx.getString(R.string.err_ai)
}

/** Consola de progreso con aspecto de terminal: cabecera "Preparando…" animada, pasos que da la IA y cronómetro con spinner abajo a la derecha. */
@Composable
fun ConsoleCard(p: com.dskmusic.storia.llm.Progress, title: Int = R.string.console_title, onStop: (() -> Unit)? = null) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(500); now = System.currentTimeMillis() } }
    val s = (now - p.start) / 1000
    val shape = RoundedCornerShape(12.dp)
    val accent = MaterialTheme.colorScheme.primary
    val base = Color(0xFF080B10)
    val green = accent; val dim = accent.copy(alpha = 0.62f)
    val mono = androidx.compose.ui.text.font.FontFamily.Monospace
    Column(Modifier.fillMaxWidth().clip(shape).background(accent.copy(alpha = 0.07f).compositeOver(base)).border(1.dp, accent.copy(alpha = 0.40f), shape)) {
        Row(Modifier.fillMaxWidth().background(accent.copy(alpha = 0.18f).compositeOver(base)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(Color(0xFFFF5F56), Color(0xFFFFBD2E), Color(0xFF27C93F)).forEach { Box(Modifier.size(9.dp).background(it, androidx.compose.foundation.shape.CircleShape)) }
            Text("  storia ~ " + stringResource(title) + animatedDots(), style = MaterialTheme.typography.labelLarge, fontFamily = mono, color = green)
        }
        // altura fija con scroll propio: sigue a las líneas nuevas salvo que subas a leer las anteriores
        val sc = androidx.compose.foundation.rememberScrollState()
        LaunchedEffect(p.lines.size) {
            val atBottom = sc.maxValue - sc.value < 80
            androidx.compose.runtime.withFrameNanos { }
            if (atBottom) sc.animateScrollTo(sc.maxValue)
        }
        Column(Modifier.fillMaxWidth().height(150.dp).verticalScroll(sc).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            p.lines.forEachIndexed { i, l -> Text("> $l", style = MaterialTheme.typography.bodySmall, fontFamily = mono, color = if (i == p.lines.lastIndex) green else dim) }
        }
        Row(Modifier.fillMaxWidth().padding(end = 12.dp, bottom = 10.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (onStop != null) {
                androidx.compose.material3.IconButton(onStop, Modifier.size(28.dp)) { Icon(androidx.compose.material.icons.Icons.Default.Stop, stringResource(R.string.stop), Modifier.size(18.dp), tint = green) }
                androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
            }
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = green)
            Text("  %d:%02d".format(s / 60, s % 60), style = MaterialTheme.typography.labelLarge, fontFamily = mono, color = green)
        }
    }
}

/** Cronómetro m:ss que arranca al aparecer (junto al "…" mientras la IA escribe). */
@Composable
fun LiveTimer(modifier: Modifier = Modifier, key: String? = null) {
    val start = remember(key) { if (key == null) System.currentTimeMillis() else com.dskmusic.storia.llm.Timers.start(key) }
    var now by remember { mutableLongStateOf(start) }
    LaunchedEffect(Unit) { while (true) { delay(250); now = System.currentTimeMillis() } }
    val t = (now - start) / 1000
    val tps = com.dskmusic.storia.llm.Llm.tps
    Text("⏱ %d:%02d".format(t / 60, t % 60) + if (tps > 0f) "  ·  %.1f tok/s".format(tps) else "", modifier, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** "", ".", "..", "..." en bucle: el "…" animado mientras la IA aún no ha escrito nada. */
@Composable
fun animatedDots(): String {
    var n by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(350); n = (n + 1) % 4 } }
    return ".".repeat(n).ifEmpty { " " }
}

/** "Generado en 12,3 s" (o m:ss si pasa de un minuto). */
@Composable
fun GenTime(ms: Long, modifier: Modifier = Modifier, label: Int = R.string.gen_in) {
    if (ms <= 0) return
    val t = if (ms < 60_000) "%.1f s".format(ms / 1000f) else "%d:%02d".format(ms / 60_000, ms / 1000 % 60)
    Text(stringResource(label, t), modifier, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Tarjeta de sección de los formularios: icono en círculo con el acento + título, y el contenido dentro. */
@Composable
fun SectionCard(title: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val a = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(22.dp)
    androidx.compose.foundation.layout.Column(
        Modifier.fillMaxWidth().clip(shape).background(a.copy(alpha = 0.07f).compositeOver(MaterialTheme.colorScheme.surfaceVariant)).border(1.dp, a.copy(alpha = 0.25f), shape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(a.copy(alpha = 0.18f)), contentAlignment = androidx.compose.ui.Alignment.Center) { Icon(icon, null, Modifier.size(18.dp), tint = a) }
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium, color = a)
        }
        content()
    }
}

/** Toca fuera de un campo de texto: pierde el foco (y se oculta el cursor/teclado). Los toques sobre botones y campos no llegan aquí. */
@Composable
fun Modifier.clearFocusOnTap(): Modifier {
    val fm = androidx.compose.ui.platform.LocalFocusManager.current
    return pointerInput(Unit) { detectTapGestures { fm.clearFocus() } }
}

/** Al salir de la app el foco se suelta, para que no reaparezca el teclado al volver. */
@Composable
fun ClearFocusOnStop() {
    val fm = androidx.compose.ui.platform.LocalFocusManager.current
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { fm.clearFocus(true) }
}

/** Pantalla vacía: icono grande con halo del color de acento, título y explicación. */
@Composable
fun EmptyState(icon: androidx.compose.ui.graphics.vector.ImageVector, title: Int, body: Int, modifier: Modifier = Modifier) {
    val a = MaterialTheme.colorScheme.primary
    androidx.compose.foundation.layout.Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(112.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Brush.radialGradient(listOf(a.copy(alpha = 0.30f), a.copy(alpha = 0.06f)))).border(1.dp, a.copy(alpha = 0.35f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(52.dp), tint = a)
        }
        androidx.compose.foundation.layout.Spacer(Modifier.size(20.dp))
        Text(stringResource(title), style = MaterialTheme.typography.titleLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
        Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** Fila de opciones excluyentes (chips que saltan de línea): [label] opcional como título, [selected] = índice. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ChoiceRow(label: Int?, options: List<Int>, selected: Int, onSel: (Int) -> Unit) {
    androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (label != null) Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { i, r -> androidx.compose.material3.FilterChip(selected == i, { onSel(i) }, { Text(stringResource(r)) }) }
        }
    }
}

/** Selección múltiple en las listas (pulsación larga o botón "Seleccionar"). */
class Selection {
    private val _on = androidx.compose.runtime.mutableStateOf(false)
    var on: Boolean get() = _on.value; set(v) { _on.value = v }
    val ids = androidx.compose.runtime.mutableStateListOf<String>()
    fun toggle(id: String) { if (id in ids) ids.remove(id) else ids.add(id); if (ids.isEmpty()) on = false }
    fun start(id: String) { on = true; if (id !in ids) ids.add(id) }
    fun clear() { on = false; ids.clear() }
}

/** Barra de la selección múltiple: contador, "Todos", borrar y cancelar. [visible] = ids seleccionables (sin los protegidos). */
@Composable
fun SelectionBar(sel: Selection, visible: List<String>, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.n_selected, sel.ids.size), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        TextButton({ sel.ids.clear(); sel.ids.addAll(visible) }) { Text(stringResource(R.string.select_all)) }
        Button(onDelete, enabled = sel.ids.isNotEmpty(), colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.delete)) }
        TextButton({ sel.clear() }) { Text(stringResource(R.string.cancel)) }
    }
}

/** Título de un elemento de lista; con candado vectorial delante si está protegido. */
@Composable
fun TitleLine(locked: Boolean, title: String, fav: Boolean = false) {
    androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        if (locked) androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Lock, null, Modifier.padding(end = 6.dp).size(16.dp), tint = MaterialTheme.colorScheme.primary)
        if (fav) androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Star, null, Modifier.padding(end = 6.dp).size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** Favoritos y carpetas: estado del filtro de una lista. [filter]: "" = todo, [FAV] = favoritos, otro = nombre de carpeta. */
const val FAV = "★"
class Org {
    var filter by androidx.compose.runtime.mutableStateOf("")
    /** Id del elemento al que se está poniendo carpeta. */
    var target by androidx.compose.runtime.mutableStateOf<String?>(null)
    /** Id del elemento que se va a quitar de favoritos (pide confirmación). */
    var unfav by androidx.compose.runtime.mutableStateOf<String?>(null)
    fun match(fav: Boolean, folder: String) = when (filter) { "" -> true; FAV -> fav; else -> folder == filter }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun FolderBar(org: Org, folders: List<String>, anyFav: Boolean) {
    androidx.compose.runtime.LaunchedEffect(folders, anyFav) {
        if (org.filter == FAV && !anyFav || org.filter.isNotEmpty() && org.filter != FAV && org.filter !in folders) org.filter = ""
    }
    if (folders.isEmpty() && !anyFav) return
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.material3.FilterChip(org.filter.isEmpty(), { org.filter = "" }, { Text(stringResource(R.string.org_all)) })
        if (anyFav) androidx.compose.material3.FilterChip(org.filter == FAV, { org.filter = if (org.filter == FAV) "" else FAV }, { Text(stringResource(R.string.org_fav)) },
            leadingIcon = { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Star, null, Modifier.size(16.dp)) })
        folders.forEach { f -> androidx.compose.material3.FilterChip(org.filter == f, { org.filter = if (org.filter == f) "" else f }, { Text(f, maxLines = 1) },
            leadingIcon = { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Folder, null, Modifier.size(16.dp)) }) }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun FolderDialog(current: String, existing: List<String>, onDismiss: () -> Unit, onSet: (String) -> Unit) {
    var name by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(current) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.move_folder)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.material3.OutlinedTextField(name, { name = it.take(30) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.folder_name)) })
                if (existing.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    existing.forEach { f -> androidx.compose.material3.AssistChip({ name = f }, { Text(f, maxLines = 1) }) }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton({ onSet(name.trim()) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { androidx.compose.material3.TextButton({ onSet("") }) { Text(stringResource(R.string.folder_none)) } },
    )
}
