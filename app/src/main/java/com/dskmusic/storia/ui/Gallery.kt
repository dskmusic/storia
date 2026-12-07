package com.dskmusic.storia.ui

import androidx.compose.material.icons.filled.PhotoLibrary
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dskmusic.storia.Nav
import com.dskmusic.storia.R
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.editor.ImageIO
import java.io.File
import androidx.compose.foundation.combinedClickable
import com.dskmusic.storia.ai.ImageGen
import com.dskmusic.storia.ai.ImgReq
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.Stop

/** Una imagen de la galería con su procedencia (personaje, chat o historia) y el texto asociado, para buscar. */
private class GItem(val file: File, val key: String, val label: String, val owner: String, val text: String)

private val galleryOrder = listOf(R.string.sort_recent, R.string.sort_oldest, R.string.sort_name, R.string.sort_owner)

/** Generaciones de la galería que aún preparan el prompt (antes de entrar en la cola de dibujo): se muestran enseguida como "Un momento…". */
private object GalleryGen {
    val preparing = mutableStateListOf<String>()
    private val jobs = HashMap<String, kotlinx.coroutines.Job>()
    fun put(id: String, j: kotlinx.coroutines.Job) { jobs[id] = j }
    fun cancel(id: String) { jobs.remove(id)?.cancel(); preparing.remove(id) }
    fun done(id: String) { jobs.remove(id); preparing.remove(id) }
}

/** Genera una imagen desde la galería: el texto se convierte en un prompt en inglés (si no hay modelo de texto se usa tal cual) y la imagen se guarda en media/gallery. */
private fun generateInGallery(ctx: android.content.Context, scope: kotlinx.coroutines.CoroutineScope, text: String, improve: Boolean, onSaved: () -> Unit) {
    val st = StoriaApp.store
    val stamp = System.currentTimeMillis()
    val gid = "gallery:$stamp"
    GalleryGen.preparing.add(gid)
    GalleryGen.put(gid, scope.launch {
      try {
        // con la mejora activa: el texto se pasa a un prompt en inglés (modelo de texto) y MagicPrompt le añade detalle de estilo; sin ella se usa tal cual
        var p = text
        if (improve) {
            p = try { com.dskmusic.storia.llm.Engine.imagePrompt(ctx.applicationContext, text, "").ifBlank { text } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { text }
            val mm = StoriaApp.models
            mm.selected(com.dskmusic.storia.ai.Catalog.PROMPT)?.takeIf { mm.isReady(it.id) }?.let { d ->
                p = try { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { com.dskmusic.storia.ai.PromptGen.expand(ctx.applicationContext, mm.path(d), p) }.ifBlank { p } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { p }
            }
        }
        val out = st.media("gallery", "$stamp.jpg")
        ImageGen.enqueue(ctx.applicationContext, ImgReq(gid, ImageGen.compose(p), (System.nanoTime() xor stamp) and 0xFFFFFFFFL, out) { res ->
            if (res.ok) { st.setLabel(st.imageKey(out), text.take(60)); onSaved() }
            else if (res.err != 0) Toast.makeText(ctx, ctx.getString(res.err), Toast.LENGTH_LONG).show()
        })
      } finally { GalleryGen.done(gid) }
    })
}

/** Imágenes que no se pueden borrar desde la galería: los retratos de personajes existentes y la portada y los retratos de las historias. */
private fun isProtected(f: File): Boolean {
    val st = StoriaApp.store
    val owner = f.parentFile?.name.orEmpty()
    return st.character(owner) != null || (st.story(owner) != null && (f.nameWithoutExtension == "cover" || f.nameWithoutExtension.startsWith("char")))
}

private fun describe(f: File): GItem {
    val st = StoriaApp.store
    val id = f.parentFile?.name.orEmpty()
    val key = st.imageKey(f)
    val label = st.labels[key].orEmpty()
    st.character(id)?.let { return GItem(f, key, label, it.name, it.desc) }
    st.chat(id)?.let { ch ->
        val m = ch.msgs.firstOrNull { it.img == f.name }
        return GItem(f, key, label, ch.title.ifBlank { st.character(ch.charId)?.name.orEmpty() }, m?.text.orEmpty())
    }
    st.story(id)?.let { s ->
        val n = f.nameWithoutExtension
        val txt = when {
            n == "cover" -> s.setting
            n.startsWith("char") -> s.chars.getOrNull(n.removePrefix("char").toIntOrNull() ?: -1)?.let { it.name + " " + it.desc }.orEmpty()
            n.startsWith("t") -> s.turns.getOrNull(n.drop(1).toIntOrNull() ?: -1)?.let { it.narration + " " + it.imgPrompt }.orEmpty()
            else -> ""
        }
        return GItem(f, key, label, s.title, txt)
    }
    return GItem(f, key, label, "", "")
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(nav: Nav) {
    val ctx = LocalContext.current
    val store = StoriaApp.store
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<File?>(null) }
    var saveFile by remember { mutableStateOf<File?>(null) }
    var ren by remember { mutableStateOf<GItem?>(null) }
    var del by remember { mutableStateOf<GItem?>(null) }
    val scope = rememberCoroutineScope()
    var genDlg by remember { mutableStateOf(false) }
    var improve by rememberSaveable { mutableStateOf(true) }
    val sel = remember { Selection() }
    var delMany by remember { mutableStateOf(false) }
    var genText by rememberSaveable { mutableStateOf("") }
    var needGroup by remember { mutableStateOf<String?>(null) }
    var version by remember { mutableIntStateOf(0) }   // fuerza releer los ficheros tras borrar
    val q = SearchIndex.norm(query.trim())
    val files = remember(store.chats.toList(), store.stories.toList(), store.characters.toList(), version, ImageGen.queued.toList(), GalleryGen.preparing.toList()) { store.allImages() }
    val labels = store.labels.toMap()
    val locked = store.chats.filter { it.lock.isNotEmpty() }.map { it.id } + store.stories.filter { it.lock.isNotEmpty() }.map { it.id }
    val all = remember(files, labels, locked) { files.filter { it.parentFile?.name !in locked }.map { describe(it) } }
    val items = remember(all, q, sort) {
        all.filter { q.isEmpty() || SearchIndex.norm(it.label + " " + it.owner + " " + it.text).contains(q) }.let { l ->
            when (sort) {
                1 -> l.sortedBy { it.file.lastModified() }
                2 -> l.sortedBy { SearchIndex.norm(it.label.ifBlank { it.owner }) }
                3 -> l.sortedWith(compareBy({ SearchIndex.norm(it.owner) }, { -it.file.lastModified() }))
                else -> l.sortedByDescending { it.file.lastModified() }
            }
        }
    }
    if (genDlg) AlertDialog(
        onDismissRequest = { genDlg = false },
        title = { Text(stringResource(R.string.gal_gen_title)) },
        text = {
            Column {
                OutlinedTextField(genText, { genText = it.take(500) }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.gal_gen_hint)) }, minLines = 6, maxLines = 10)
                Row(Modifier.fillMaxWidth().clickable { improve = !improve }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(improve, { improve = it })
                    Text(stringResource(R.string.gal_gen_improve), style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            Button({
                val txt = genText.trim()
                val mm = StoriaApp.models
                fun ready(g: String) = mm.selected(g)?.let { mm.isReady(it.id) } == true
                if (!ready(com.dskmusic.storia.ai.Catalog.GEN)) { genDlg = false; needGroup = com.dskmusic.storia.ai.Catalog.GEN }
                else if (improve && !ready(com.dskmusic.storia.ai.Catalog.PROMPT)) { genDlg = false; needGroup = com.dskmusic.storia.ai.Catalog.PROMPT }
                else { genDlg = false; genText = ""; generateInGallery(ctx, scope, txt, improve) { version++ } }
            }, Modifier.height(52.dp).widthIn(min = 120.dp), enabled = genText.isNotBlank()) { Text(stringResource(R.string.gal_gen_go), style = MaterialTheme.typography.titleMedium) }
        },
        dismissButton = { TextButton({ genDlg = false }, Modifier.height(52.dp).widthIn(min = 120.dp)) { Text(stringResource(R.string.cancel), style = MaterialTheme.typography.titleMedium) } },
    )
    needGroup?.let { g -> NeedModelDialog(g, { needGroup = null }, { needGroup = null; nav.push(com.dskmusic.storia.Screen.Models) }) { needGroup = null } }
    Scaffold(topBar = { StoriaTopBar(nav) }, floatingActionButton = {
        FloatingActionButton({ genDlg = true }) { Icon(Icons.Default.Add, stringResource(R.string.gal_gen_title)) }
    }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GalleryGen.preparing.toList().forEach { gid ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.one_moment), style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.weight(1f))
                    IconButton({ GalleryGen.cancel(gid) }) { Icon(Icons.Default.Stop, stringResource(R.string.stop)) }
                }
            }
            ImageGen.queued.filter { it.startsWith("gallery:") }.forEach { gid ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.drawing), style = MaterialTheme.typography.labelLarge)
                    LiveTimer(key = gid)
                    Spacer(Modifier.weight(1f))
                    IconButton({ ImageGen.cancel(gid) }) { Icon(Icons.Default.Stop, stringResource(R.string.stop)) }
                }
            }
            if (sel.on) SelectionBar(sel, items.filter { !isProtected(it.file) }.map { it.file.path }) { delMany = true }
            else if (all.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { OutlinedButton({ sel.on = true }) { Text(stringResource(R.string.select)) } }
            if (all.isNotEmpty()) ListToolbar(query, { query = it }, sort, { sort = it }, galleryOrder)
            if (all.isEmpty()) EmptyState(androidx.compose.material.icons.Icons.Default.PhotoLibrary, R.string.empty_gallery_t, R.string.empty_gallery_b, Modifier.padding(top = 48.dp))
            else if (items.isEmpty()) Text(stringResource(R.string.no_results), Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyVerticalGrid(GridCells.Adaptive(130.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(items, key = { it.file.path }) { g ->
                    val img = rememberImage(g.file, 360)
                    val prot = isProtected(g.file)
                    Column {
                        Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).combinedClickable(
                            onClick = { if (sel.on) { if (!prot) sel.toggle(g.file.path) } else open = g.file },
                            onLongClick = { if (!prot && !sel.on) sel.start(g.file.path) },
                        )) {
                            if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = if (sel.on && prot) 0.35f else 1f)
                            if (sel.on && !prot) Checkbox(g.file.path in sel.ids, null, Modifier.align(Alignment.TopStart).padding(4.dp))
                            if (!sel.on) Box(Modifier.align(Alignment.TopEnd).padding(2.dp).background(Color(0x66000000), RoundedCornerShape(50))) {
                                GalleryMenu(
                                    { ren = g },
                                    { saveFile = g.file },
                                    { del = g },
                                )
                            }
                        }
                        Text(g.label.ifBlank { g.owner }, Modifier.padding(top = 2.dp, start = 2.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (g.label.isNotBlank() && g.owner.isNotBlank()) Text(g.owner, Modifier.padding(start = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
    if (delMany) ConfirmDialog(R.string.gal_del_many_title, stringResource(R.string.gal_del_many_body, sel.ids.size), R.string.delete, { delMany = false }) {
        sel.ids.toList().forEach { store.deleteImage(File(it)) }; sel.clear(); delMany = false; version++
    }
    open?.let { f -> ImageViewer(f) { open = null } }
    saveFile?.let { f -> SaveImageDialog(f) { saveFile = null } }
    ren?.let { g -> RenameDialog(g.label.ifBlank { g.owner }, { ren = null }) { t -> store.setLabel(g.key, t); ren = null } }
    del?.let { g -> ConfirmDialog(R.string.delete_image_title, stringResource(R.string.delete_image_body), R.string.delete, { del = null }) { store.deleteImage(g.file); del = null; version++ } }
}

/** Menú ⋮ sobre la miniatura: renombrar, guardar en la galería del móvil y borrar. */
@Composable
private fun GalleryMenu(onRename: () -> Unit, onSave: () -> Unit, onDelete: () -> Unit) {
    var openMenu by remember { mutableStateOf(false) }
    Box {
        IconButton({ openMenu = true }, Modifier.size(30.dp)) { Icon(Icons.Default.MoreVert, null, Modifier.size(18.dp), tint = Color.White) }
        DropdownMenu(openMenu, { openMenu = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.rename)) }, { openMenu = false; onRename() })
            DropdownMenuItem({ Text(stringResource(R.string.save)) }, { openMenu = false; onSave() })
            DropdownMenuItem({ Text(stringResource(R.string.delete)) }, { openMenu = false; onDelete() })
        }
    }
}
