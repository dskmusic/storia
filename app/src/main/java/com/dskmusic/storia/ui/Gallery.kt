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

/** Una imagen de la galería con su procedencia (personaje, chat o historia) y el texto asociado, para buscar. */
private class GItem(val file: File, val key: String, val label: String, val owner: String, val text: String)

private val galleryOrder = listOf(R.string.sort_recent, R.string.sort_oldest, R.string.sort_name, R.string.sort_owner)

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

@Composable
fun GalleryScreen(nav: Nav) {
    val ctx = LocalContext.current
    val store = StoriaApp.store
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<File?>(null) }
    var ren by remember { mutableStateOf<GItem?>(null) }
    var del by remember { mutableStateOf<GItem?>(null) }
    var version by remember { mutableIntStateOf(0) }   // fuerza releer los ficheros tras borrar
    val q = SearchIndex.norm(query.trim())
    val files = remember(store.chats.toList(), store.stories.toList(), store.characters.toList(), version) { store.allImages() }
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
    Scaffold(topBar = { StoriaTopBar(nav) }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (all.isNotEmpty()) ListToolbar(query, { query = it }, sort, { sort = it }, galleryOrder)
            if (all.isEmpty()) EmptyState(androidx.compose.material.icons.Icons.Default.PhotoLibrary, R.string.empty_gallery_t, R.string.empty_gallery_b, Modifier.padding(top = 48.dp))
            else if (items.isEmpty()) Text(stringResource(R.string.no_results), Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyVerticalGrid(GridCells.Adaptive(130.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(items, key = { it.file.path }) { g ->
                    val img = rememberImage(g.file, 360)
                    Column {
                        Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).clickable { open = g.file }) {
                            if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            Box(Modifier.align(Alignment.TopEnd).padding(2.dp).background(Color(0x66000000), RoundedCornerShape(50))) {
                                GalleryMenu(
                                    { ren = g },
                                    {
                                        val ok = runCatching { ImageIO.save(ctx, BitmapFactory.decodeFile(g.file.path), StoriaApp.prefs.exportFormat, StoriaApp.prefs.exportQuality) }.getOrNull() != null
                                        Toast.makeText(ctx, ctx.getString(if (ok) R.string.saved_gallery else R.string.err_save), Toast.LENGTH_SHORT).show()
                                    },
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
    open?.let { f -> ImageViewer(f) { open = null } }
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
