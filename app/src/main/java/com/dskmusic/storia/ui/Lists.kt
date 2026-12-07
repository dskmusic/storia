package com.dskmusic.storia.ui

import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dskmusic.storia.data.Locks
import com.dskmusic.storia.Nav
import com.dskmusic.storia.R
import com.dskmusic.storia.Screen
import com.dskmusic.storia.StoriaApp
import java.text.DateFormat
import java.text.Normalizer
import java.util.Date

/** Texto en minúsculas y sin tildes, para buscar sin fijarse en ellas; la búsqueda por contenido se guarda en caché por elemento. */
object SearchIndex {
    private val cache = HashMap<String, Pair<Long, String>>()
    private val marks = Regex("\\p{Mn}+")
    fun norm(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "").lowercase()
    fun get(id: String, stamp: Long, build: () -> String): String {
        cache[id]?.let { if (it.first == stamp) return it.second }
        return norm(build()).also { cache[id] = stamp to it }
    }
}

/** Buscador (filtra mientras se escribe) y menú de orden. */
@Composable
fun ListToolbar(query: String, onQuery: (String) -> Unit, sort: Int, onSort: (Int) -> Unit, labels: List<Int>) {
    var menu by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            query, onQuery, Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(24.dp),
            placeholder = { Text(stringResource(R.string.search)) },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ onQuery("") }) { Icon(Icons.Default.Close, stringResource(R.string.clear)) } },
        )
        Box {
            IconButton({ menu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, stringResource(R.string.sort_by)) }
            DropdownMenu(menu, { menu = false }) {
                labels.forEachIndexed { i, l ->
                    DropdownMenuItem(
                        { Text(stringResource(l)) }, { onSort(i); menu = false },
                        leadingIcon = { if (i == sort) Icon(Icons.Default.Check, null) else Spacer(Modifier.size(24.dp)) },
                    )
                }
            }
        }
    }
}

@Composable
fun RenameDialog(initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var t by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rename)) },
        text = { OutlinedTextField(t, { t = it.take(80) }, singleLine = true) },
        confirmButton = { Button({ onOk(t.trim()) }, enabled = t.isNotBlank()) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Menú ⋮ de cada elemento de la lista. */
@Composable
fun ItemMenu(onRename: () -> Unit, onDelete: () -> Unit, onExport: (() -> Unit)? = null, exportLabel: Int = R.string.export_title, locked: Boolean = false, onLock: (() -> Unit)? = null, fav: Boolean = false, onFav: (() -> Unit)? = null, onFolder: (() -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(Icons.Default.MoreVert, null) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.rename)) }, { open = false; onRename() })
            if (onExport != null) DropdownMenuItem({ Text(stringResource(exportLabel)) }, { open = false; onExport() })
            if (onFav != null) DropdownMenuItem({ Text(stringResource(if (fav) R.string.fav_remove else R.string.fav_add)) }, { open = false; onFav() })
            if (onFolder != null) DropdownMenuItem({ Text(stringResource(R.string.move_folder)) }, { open = false; onFolder() })
            if (onLock != null) DropdownMenuItem({ Text(stringResource(if (locked) R.string.lock_remove else R.string.lock_set)) }, { open = false; onLock() })
            DropdownMenuItem({ Text(stringResource(R.string.delete)) }, { open = false; onDelete() })
        }
    }
}

/** Un trocito del texto alrededor de la primera coincidencia (para ver por qué ha salido en la búsqueda). */
private fun snippet(text: String, q: String): String {
    val i = SearchIndex.norm(text).indexOf(q)
    if (i < 0) return ""
    val a = maxOf(0, i - 25)
    return (if (a > 0) "…" else "") + text.substring(a, minOf(text.length, i + q.length + 60)).replace('\n', ' ')
}

/** Pide la contraseña si el elemento está protegido y aún no se ha desbloqueado; luego ejecuta la acción. */
class LockGate {
    var pending by mutableStateOf<Triple<String, String, () -> Unit>?>(null)
    fun run(id: String, lock: String, act: () -> Unit) { if (Locks.isOpen(id, lock)) act() else pending = Triple(id, lock, act) }
}

@Composable
fun LockGateDialog(g: LockGate) {
    g.pending?.let { (id, lock, act) -> AskPasswordDialog(lock, { g.pending = null }) { Locks.open.add(id); g.pending = null; act() } }
}

private val sortLabels = listOf(R.string.sort_recent, R.string.sort_oldest, R.string.sort_name, R.string.sort_longest)

@Composable
fun ChatsScreen(nav: Nav, assistant: Boolean = false) {
    val store = StoriaApp.store
    var pick by remember { mutableStateOf(false) }
    var del by remember { mutableStateOf<String?>(null) }
    var ren by remember { mutableStateOf<String?>(null) }
    var exp by remember { mutableStateOf<String?>(null) }
    var setLock by remember { mutableStateOf<String?>(null) }
    val gate = remember { LockGate() }
    val sel = remember { Selection() }
    var delMany by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    val org = remember { Org() }
    val q = SearchIndex.norm(query.trim())
    val all = store.chats.filter { it.assistant == assistant }
    val chars = store.characters.toList()
    val items = remember(q, sort, all, chars, org.filter) {
        fun name(c: com.dskmusic.storia.data.Chat) = c.title.ifBlank { store.character(c.charId)?.name.orEmpty() }
        all.filter { c -> org.match(c.fav, c.folder) }.filter { c ->
            q.isEmpty() || SearchIndex.get(c.id, c.updated) { name(c) + "\n" + (store.character(c.charId)?.name.orEmpty()) + (if (c.lock.isEmpty()) "\n" + c.msgs.joinToString("\n") { it.text } else "") }.contains(q)
        }.let { l ->
            when (sort) {
                1 -> l.sortedBy { it.created }
                2 -> l.sortedBy { SearchIndex.norm(name(it)) }
                3 -> l.sortedByDescending { it.msgs.size }
                else -> l.sortedByDescending { it.updated }
            }.sortedByDescending { it.fav }
        }
    }
    Scaffold(topBar = { StoriaTopBar(nav) { if (assistant) IconButton({ nav.push(Screen.Models) }) { Icon(androidx.compose.material.icons.Icons.Default.CloudDownload, stringResource(R.string.ai_models)) } } }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (sel.on) SelectionBar(sel, items.filter { Locks.isOpen(it.id, it.lock) }.map { it.id }) { delMany = true }
            else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({
                    if (assistant) { val n = com.dskmusic.storia.data.Chat(charId = "", assistant = true); store.save(n); nav.push(Screen.Chat(n.id)) }
                    else if (store.characters.isEmpty()) nav.push(Screen.Characters) else pick = true
                }, Modifier.weight(1f)) { Text(stringResource(if (assistant) R.string.assistant_chat_new else R.string.new_chat)) }
                if (all.isNotEmpty()) OutlinedButton({ sel.on = true }) { Text(stringResource(R.string.select)) }
            }
            if (all.isNotEmpty()) ListToolbar(query, { query = it }, sort, { sort = it }, sortLabels)
            FolderBar(org, all.map { it.folder }.filter { it.isNotEmpty() }.distinct().sorted(), all.any { it.fav })
            if (!assistant && store.characters.isEmpty()) EmptyState(androidx.compose.material.icons.Icons.Default.ChatBubbleOutline, R.string.empty_chats_nochar_t, R.string.chats_need_char, Modifier.weight(1f))
            else if (all.isEmpty()) EmptyState(androidx.compose.material.icons.Icons.Default.ChatBubbleOutline, if (assistant) R.string.empty_assistant_t else R.string.empty_chats_t, if (assistant) R.string.empty_assistant_b else R.string.empty_chats_b, Modifier.weight(1f))
            else if (items.isEmpty()) Text(stringResource(R.string.no_results), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(items, key = { it.id }) { ch ->
                    val c = store.character(ch.charId)
                    val title = ch.title.ifBlank { c?.name.orEmpty() }.ifBlank { stringResource(R.string.assistant_untitled) }
                    val hit = if (q.isNotEmpty() && ch.lock.isEmpty()) ch.msgs.firstOrNull { SearchIndex.norm(it.text).contains(q) }?.let { snippet(it.text, q) }.orEmpty() else ""
                    Card(Modifier.fillMaxWidth().combinedClickable(onClick = { if (sel.on) gate.run(ch.id, ch.lock) { sel.toggle(ch.id) } else nav.push(Screen.Chat(ch.id)) }, onLongClick = { gate.run(ch.id, ch.lock) { sel.start(ch.id) } }), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (sel.on) Checkbox(ch.id in sel.ids, null)
                            if (assistant) Icon(androidx.compose.material.icons.Icons.Default.SmartToy, null, Modifier.size(40.dp).padding(4.dp), tint = MaterialTheme.colorScheme.primary) else Avatar(c?.let { store.media(it.id, "portrait.jpg") }?.takeIf { c.portrait }, 48.dp)
                            Column(Modifier.weight(1f)) {
                                TitleLine(ch.lock.isNotEmpty(), title, ch.fav)
                                if (c != null && c.name != title) Text(c.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                                Text(if (ch.lock.isNotEmpty()) stringResource(R.string.lock_protected) else hit.ifEmpty { ch.msgs.lastOrNull()?.text.orEmpty() }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ch.updated)) + " · " + stringResource(R.string.n_msgs, ch.msgs.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (!sel.on) ItemMenu({ ren = ch.id }, { gate.run(ch.id, ch.lock) { del = ch.id } }, { gate.run(ch.id, ch.lock) { exp = ch.id } }, locked = ch.lock.isNotEmpty(), onLock = {
                                if (ch.lock.isEmpty()) setLock = ch.id else gate.run(ch.id, ch.lock) { store.save(ch.copy(lock = "")); Locks.open.remove(ch.id) }
                            }, fav = ch.fav, onFav = { if (ch.fav) org.unfav = ch.id else store.save(ch.copy(fav = true), keepDate = true) }, onFolder = { org.target = ch.id }) else Spacer(Modifier.width(12.dp))
                        }
                    }
                }
            }
        }
    }
    if (pick) AlertDialog(
        onDismissRequest = { pick = false },
        title = { Text(stringResource(R.string.pick_char)) },
        text = {
            Column(Modifier.hintedScroll()) {
                store.characters.toList().forEach { c ->
                    Row(Modifier.fillMaxWidth().clickable { pick = false; nav.push(Screen.Chat(startChat(c))) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Avatar(store.media(c.id, "portrait.jpg").takeIf { c.portrait }, 40.dp); Text(c.name)
                    }
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton({ pick = false }) { Text(stringResource(R.string.cancel)) } },
    )
    ren?.let { id -> store.chat(id)?.let { ch -> RenameDialog(ch.title.ifBlank { store.character(ch.charId)?.name.orEmpty() }, { ren = null }) { t -> store.save(ch.copy(title = t)); ren = null } } }
    exp?.let { id -> ExportDialog(id, false) { exp = null } }
    LockGateDialog(gate)
    org.unfav?.let { id -> store.chat(id)?.let { ch -> ConfirmDialog(R.string.fav_remove_title, stringResource(R.string.fav_remove_body), R.string.fav_remove, { org.unfav = null }) { store.save(ch.copy(fav = false), keepDate = true); org.unfav = null } } }
    org.target?.let { id -> store.chat(id)?.let { ch -> FolderDialog(ch.folder, all.map { it.folder }.filter { it.isNotEmpty() }.distinct().sorted(), { org.target = null }) { f -> store.save(ch.copy(folder = f), keepDate = true); org.target = null } } }
    setLock?.let { id -> store.chat(id)?.let { ch -> SetPasswordDialog({ setLock = null }) { pw -> store.save(ch.copy(lock = Locks.make(pw))); Locks.open.remove(id); setLock = null } } }
    if (delMany) ConfirmDialog(R.string.delete_many_title, stringResource(R.string.delete_many_body, sel.ids.size), R.string.delete, { delMany = false }) { sel.ids.toList().forEach { store.deleteChat(it) }; sel.clear(); delMany = false }
    del?.let { id -> ConfirmDialog(R.string.delete_chat_title, stringResource(R.string.delete_chat_body), R.string.delete, { del = null }) { store.deleteChat(id); del = null } }
}

@Composable
fun StoriesScreen(nav: Nav) {
    val store = StoriaApp.store
    var del by remember { mutableStateOf<String?>(null) }
    var ren by remember { mutableStateOf<String?>(null) }
    var exp by remember { mutableStateOf<String?>(null) }
    var setLock by remember { mutableStateOf<String?>(null) }
    val gate = remember { LockGate() }
    val sel = remember { Selection() }
    var delMany by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    val q = SearchIndex.norm(query.trim())
    val org = remember { Org() }
    val all = store.stories.toList()
    val items = remember(q, sort, all, org.filter) {
        all.filter { s -> org.match(s.fav, s.folder) }.filter { s ->
            q.isEmpty() || SearchIndex.get(s.id, s.updated) {
                s.title + (if (s.lock.isEmpty()) "\n" + s.idea + "\n" + s.setting + "\n" + s.chars.joinToString("\n") { it.name } + "\n" + s.turns.joinToString("\n") { it.action + "\n" + it.narration } else "")
            }.contains(q)
        }.let { l ->
            when (sort) {
                1 -> l.sortedBy { it.created }
                2 -> l.sortedBy { SearchIndex.norm(it.title) }
                3 -> l.sortedByDescending { it.turns.size }
                else -> l.sortedByDescending { it.updated }
            }.sortedByDescending { it.fav }
        }
    }
    Scaffold(topBar = { StoriaTopBar(nav) }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (sel.on) SelectionBar(sel, items.filter { Locks.isOpen(it.id, it.lock) }.map { it.id }) { delMany = true }
            else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ nav.push(Screen.StoryNew) }, Modifier.weight(1f)) { Text(stringResource(R.string.new_story)) }
                if (all.isNotEmpty()) OutlinedButton({ sel.on = true }) { Text(stringResource(R.string.select)) }
            }
            if (all.isNotEmpty()) ListToolbar(query, { query = it }, sort, { sort = it }, sortLabels)
            FolderBar(org, all.map { it.folder }.filter { it.isNotEmpty() }.distinct().sorted(), all.any { it.fav })
            if (all.isEmpty()) EmptyState(androidx.compose.material.icons.Icons.Default.AutoStories, R.string.empty_stories_t, R.string.empty_stories_b, Modifier.weight(1f))
            else if (items.isEmpty()) Text(stringResource(R.string.no_results), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(items, key = { it.id }) { s ->
                    val hit = if (s.lock.isEmpty() && q.isNotEmpty() && !SearchIndex.norm(s.title).contains(q))
                        s.turns.firstNotNullOfOrNull { t -> snippet(t.narration, q).ifEmpty { snippet(t.action, q) }.ifEmpty { null } }.orEmpty() else ""
                    Card(Modifier.fillMaxWidth().combinedClickable(onClick = { if (sel.on) gate.run(s.id, s.lock) { sel.toggle(s.id) } else nav.push(Screen.Play(s.id)) }, onLongClick = { gate.run(s.id, s.lock) { sel.start(s.id) } }), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (sel.on) Checkbox(s.id in sel.ids, null)
                            val img = rememberImage(s.cover.takeIf { it.isNotEmpty() && s.lock.isEmpty() }?.let { store.media(s.id, it) }, 256)
                            if (img != null) Image(img, null, Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop) else Avatar(null, 64.dp)
                            Column(Modifier.weight(1f)) {
                                TitleLine(s.lock.isNotEmpty(), s.title, s.fav)
                                Text(if (s.lock.isNotEmpty()) stringResource(R.string.lock_protected) else hit.ifEmpty { s.setting }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(s.updated)) + " · " + stringResource(R.string.n_turns, s.turns.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (!sel.on) ItemMenu({ ren = s.id }, { gate.run(s.id, s.lock) { del = s.id } }, { gate.run(s.id, s.lock) { exp = s.id } }, locked = s.lock.isNotEmpty(), onLock = {
                                if (s.lock.isEmpty()) setLock = s.id else gate.run(s.id, s.lock) { store.save(s.copy(lock = "")); Locks.open.remove(s.id) }
                            }, fav = s.fav, onFav = { if (s.fav) org.unfav = s.id else store.save(s.copy(fav = true), keepDate = true) }, onFolder = { org.target = s.id }) else Spacer(Modifier.width(12.dp))
                        }
                    }
                }
            }
        }
    }
    ren?.let { id -> store.story(id)?.let { s -> RenameDialog(s.title, { ren = null }) { t -> store.save(s.copy(title = t)); ren = null } } }
    exp?.let { id -> ExportDialog(id, true) { exp = null } }
    LockGateDialog(gate)
    org.unfav?.let { id -> store.story(id)?.let { s -> ConfirmDialog(R.string.fav_remove_title, stringResource(R.string.fav_remove_body), R.string.fav_remove, { org.unfav = null }) { store.save(s.copy(fav = false), keepDate = true); org.unfav = null } } }
    org.target?.let { id -> store.story(id)?.let { s -> FolderDialog(s.folder, all.map { it.folder }.filter { it.isNotEmpty() }.distinct().sorted(), { org.target = null }) { f -> store.save(s.copy(folder = f), keepDate = true); org.target = null } } }
    setLock?.let { id -> store.story(id)?.let { s -> SetPasswordDialog({ setLock = null }) { pw -> store.save(s.copy(lock = Locks.make(pw))); Locks.open.remove(id); setLock = null } } }
    if (delMany) ConfirmDialog(R.string.delete_many_title, stringResource(R.string.delete_many_body, sel.ids.size), R.string.delete, { delMany = false }) { sel.ids.toList().forEach { store.deleteStory(it) }; sel.clear(); delMany = false }
    del?.let { id -> ConfirmDialog(R.string.delete_story_title, stringResource(R.string.delete_story_body), R.string.delete, { del = null }) { store.deleteStory(id); del = null } }
}
