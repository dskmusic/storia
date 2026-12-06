package com.dskmusic.storia.ui

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dskmusic.storia.Nav
import com.dskmusic.storia.R
import com.dskmusic.storia.Screen
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.Catalog
import com.dskmusic.storia.ai.ImageGen
import com.dskmusic.storia.ai.ImgReq
import com.dskmusic.storia.data.Character
import com.dskmusic.storia.data.Chat
import com.dskmusic.storia.data.Msg
import com.dskmusic.storia.llm.Creator
import com.dskmusic.storia.llm.Engine
import com.dskmusic.storia.llm.Lang
import com.dskmusic.storia.tts.Speaker
import com.dskmusic.storia.tts.Voice
import kotlinx.coroutines.launch

/** Crea un chat nuevo con [c] (con su saludo si lo tiene) y devuelve su id. */
fun startChat(c: Character): String {
    val greet = c.greeting.trim()
    val chat = Chat(charId = c.id, title = c.name, msgs = if (greet.isEmpty()) emptyList() else listOf(Msg(role = "bot", text = greet)))
    StoriaApp.store.save(chat)
    return chat.id
}

/**
 * Copia el personaje [idx] de una historia a la lista de personajes (con su retrato, si lo tiene) y abre un chat con él.
 * Lleva contexto de la historia; la copia y el chat sobreviven si se borra la historia.
 */
fun chatWithStoryChar(story: com.dskmusic.storia.data.Story, idx: Int): String {
    val st = StoriaApp.store
    val c = story.chars[idx]
    val origin = "${story.id}:$idx"
    val es = story.lang == "es"
    val ctx = buildString {
        append(if (es) "Personaje de la historia «${story.title}». " else "Character from the story \"${story.title}\". ")
        if (story.setting.isNotBlank()) append((if (es) "Ambientación: " else "Setting: ") + story.setting.trim() + " ")
        if (story.tone.isNotBlank()) append((if (es) "Tono: " else "Tone: ") + story.tone.trim() + ". ")
        val recent = story.turns.lastOrNull()?.narration?.trim().orEmpty().ifBlank { story.summary }
        if (recent.isNotBlank()) append((if (es) "Lo último que ha pasado: " else "What just happened: ") + recent.take(350))
    }.take(900)
    val existing = st.characters.firstOrNull { it.origin == origin }
    val ch = (existing ?: Character(origin = origin)).copy(
        name = c.name, gender = c.gender, desc = c.look.ifBlank { c.desc }, descEn = c.desc, descEnSrc = c.look.ifBlank { c.desc }.trim().hashCode(),
        personality = ctx, lang = story.lang, voice = c.voice, seed = c.seed,
    ).let { base ->
        val src = c.img.takeIf { it.isNotEmpty() }?.let { st.media(story.id, it) }?.takeIf { it.exists() }
        if (src != null) { src.copyTo(st.media(base.id, "portrait.jpg"), overwrite = true); base.copy(portrait = true) } else base
    }
    st.save(ch)
    return startChat(ch)
}

@Composable
fun CharactersScreen(nav: Nav) {
    val ctx = LocalContext.current
    val notice = rememberNotice()
    val scope = rememberCoroutineScope()
    var aiDlg by remember { mutableStateOf(false) }
    val busy = Creator.charBusy
    var needModel by remember { mutableStateOf(false) }
    var confirmStop by remember { mutableStateOf(false) }
    var idea by remember { mutableStateOf("") }
    val prog = Creator.charProg
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var sort by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    var ren by remember { mutableStateOf<String?>(null) }
    var del by remember { mutableStateOf<String?>(null) }
    val sel = remember { Selection() }
    var delMany by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { Creator.onCharReady = { id -> nav.push(Screen.CharEdit(id)) }; onDispose { Creator.onCharReady = null } }
    LaunchedEffect(Creator.error) { Creator.error?.let { notice.show(it, false); Creator.error = null } }
    val q = SearchIndex.norm(query.trim())
    val org = remember { Org() }
    val all = StoriaApp.store.characters.toList()
    val list = remember(all, q, sort, org.filter) {
        all.filter { c -> org.match(c.fav, c.folder) }.filter { c -> q.isEmpty() || SearchIndex.get(c.id, c.created + c.name.hashCode() + c.personality.hashCode() + c.desc.hashCode()) { c.name + " " + c.personality + " " + c.speech + " " + c.desc + " " + c.greeting }.contains(q) }.let { l ->
            when (sort) {
                1 -> l.sortedByDescending { it.created }
                2 -> l.sortedBy { it.created }
                else -> l.sortedBy { SearchIndex.norm(it.name) }
            }.sortedByDescending { it.fav }
        }
    }
    Box(Modifier.fillMaxSize()) {
        Scaffold(topBar = { StoriaTopBar(nav) }) { pad ->
            Column(Modifier.padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ nav.push(Screen.CharEdit(null)) }, Modifier.weight(1f)) { Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Text(stringResource(R.string.new_char), Modifier.padding(start = 6.dp), maxLines = 1) }
                    OutlinedButton({ if (Engine.llmReady()) aiDlg = true else needModel = true }, Modifier.weight(1f), enabled = !busy) {
                        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Default.AutoAwesome, null, Modifier.size(18.dp))
                        Text(stringResource(R.string.char_with_ai), Modifier.padding(start = 6.dp), maxLines = 1)
                    }
                }
                if (sel.on) SelectionBar(sel, list.map { it.id }) { delMany = true }
                else if (all.isNotEmpty()) TextButton({ sel.on = true }, Modifier.align(Alignment.End)) { Text(stringResource(R.string.select)) }
                if (busy) prog?.let { ConsoleCard(it, onStop = { confirmStop = true }) }
                if (all.isNotEmpty()) ListToolbar(query, { query = it }, sort, { sort = it }, listOf(R.string.sort_name, R.string.sort_recent, R.string.sort_oldest))
                FolderBar(org, all.map { it.folder }.filter { it.isNotEmpty() }.distinct().sorted(), all.any { it.fav })
                if (all.isEmpty()) EmptyState(androidx.compose.material.icons.Icons.Default.Face, R.string.empty_chars_t, R.string.empty_chars_b, Modifier.padding(top = 32.dp))
                else if (list.isEmpty()) Text(stringResource(R.string.no_results), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.hintedScroll(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    list.forEach { c ->
                        Card(Modifier.fillMaxWidth().combinedClickable(onClick = { if (sel.on) sel.toggle(c.id) else nav.push(Screen.CharEdit(c.id)) }, onLongClick = { sel.start(c.id) }), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (sel.on) Checkbox(c.id in sel.ids, null)
                                Avatar(StoriaApp.store.media(c.id, "portrait.jpg").takeIf { c.portrait }, 56.dp)
                                Column(Modifier.weight(1f)) {
                                    TitleLine(false, c.name, c.fav)
                                    Text(c.personality, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                if (!sel.on) {
                                    IconButton({ nav.push(Screen.Chat(startChat(c))) }) { Icon(Icons.Default.ChatBubble, stringResource(R.string.chat_with, c.name), tint = MaterialTheme.colorScheme.primary) }
                                    ItemMenu({ ren = c.id }, { del = c.id }, fav = c.fav, onFav = { if (c.fav) org.unfav = c.id else StoriaApp.store.save(c.copy(fav = true)) }, onFolder = { org.target = c.id })
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
        org.unfav?.let { id -> StoriaApp.store.character(id)?.let { c -> ConfirmDialog(R.string.fav_remove_title, stringResource(R.string.fav_remove_body), R.string.fav_remove, { org.unfav = null }) { StoriaApp.store.save(c.copy(fav = false)); org.unfav = null } } }
        org.target?.let { id -> StoriaApp.store.character(id)?.let { c -> FolderDialog(c.folder, all.map { it.folder }.filter { it.isNotEmpty() }.distinct().sorted(), { org.target = null }) { f -> StoriaApp.store.save(c.copy(folder = f)); org.target = null } } }
        NoticeHost(notice)
    }
    if (aiDlg) AlertDialog(
        onDismissRequest = { aiDlg = false },
        title = { Text(stringResource(R.string.char_with_ai)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { ModelPicker(card = false); OutlinedTextField(idea, { idea = it }, label = { Text(stringResource(R.string.char_idea)) }, supportingText = { Text(stringResource(R.string.char_idea_hint)) }, minLines = 2) } },
        confirmButton = {
            Button({
                aiDlg = false
                Creator.character(ctx, idea)
            }) { Text(stringResource(R.string.create)) }
        },
        dismissButton = { TextButton({ aiDlg = false }) { Text(stringResource(R.string.cancel)) } },
    )
    ren?.let { id -> StoriaApp.store.character(id)?.let { c -> RenameDialog(c.name, { ren = null }) { t -> StoriaApp.store.save(c.copy(name = t)); ren = null } } }
    if (delMany) ConfirmDialog(R.string.delete_many_title, stringResource(R.string.delete_many_body, sel.ids.size), R.string.delete, { delMany = false }) { sel.ids.toList().forEach { StoriaApp.store.deleteCharacter(it) }; sel.clear(); delMany = false }
    del?.let { id -> ConfirmDialog(R.string.delete_char_title, stringResource(R.string.delete_char_body, StoriaApp.store.character(id)?.name.orEmpty()), R.string.delete, { del = null }) { StoriaApp.store.deleteCharacter(id); del = null } }
    if (confirmStop && busy) ConfirmDialog(R.string.stop_gen_title, stringResource(R.string.stop_gen_char), R.string.stop, { confirmStop = false }) { confirmStop = false; Creator.cancelChar() }
    if (needModel) NeedModelDialog(Catalog.LLM, { needModel = false }, { needModel = false; nav.push(Screen.Models) }) { needModel = false }
}

@Composable
fun CharEditScreen(id: String?, nav: Nav) {
    val ctx = LocalContext.current
    val store = StoriaApp.store
    val existing = remember(id) { id?.let { store.character(it) } }
    val base = remember(id) { existing ?: Character() }
    var name by remember { mutableStateOf(base.name) }
    var gender by remember { mutableStateOf(base.gender) }
    var personality by remember { mutableStateOf(base.personality) }
    var speech by remember { mutableStateOf(base.speech) }
    var desc by remember { mutableStateOf(base.desc) }
    var greeting by remember { mutableStateOf(base.greeting) }
    var lang by remember { mutableStateOf(base.lang) }
    var voice by remember { mutableStateOf(base.voice) }
    var faceId by remember { mutableStateOf(base.faceId) }
    var delDlg by remember { mutableStateOf(false) }
    var viewer by remember { mutableStateOf<java.io.File?>(null) }
    var needGroup by remember { mutableStateOf<String?>(null) }
    val notice = rememberNotice()
    val scope = rememberCoroutineScope()
    var translating by remember { mutableStateOf(false) }
    // el retrato se actualiza solo cuando termina de dibujarse
    val cur = store.character(base.id) ?: base
    val key = "char:${base.id}"
    fun draft() = cur.copy(name = name.trim(), gender = gender, personality = personality.trim(), speech = speech.trim(), desc = desc.trim(), greeting = greeting.trim(), lang = lang, voice = voice, faceId = faceId)
    val valid = name.isNotBlank()

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = { StoriaTopBar(nav) { if (existing != null) IconButton({ delDlg = true }) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) } } },
            bottomBar = {
                Button({ store.save(draft()); nav.pop() }, Modifier.fillMaxWidth().padding(16.dp).navigationBarsPadding(), enabled = valid) { Text(stringResource(R.string.save)) }
            },
        ) { pad ->
            Column(Modifier.padding(pad).padding(horizontal = 16.dp).hintedScroll(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionCard(R.string.sec_identity, Icons.Default.Person) {
                    OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp), leadingIcon = { Icon(Icons.Default.Person, null) }, label = { Text(stringResource(R.string.char_name)) })
                    Text(stringResource(R.string.char_gender), style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(gender == "f", { gender = "f" }, { Text(stringResource(R.string.gender_f)) }, Modifier.weight(1f))
                        FilterChip(gender == "m", { gender = "m" }, { Text(stringResource(R.string.gender_m)) }, Modifier.weight(1f))
                    }
                }
                SectionCard(R.string.sec_mind, Icons.Default.Psychology) {
                    OutlinedTextField(personality, { personality = it.take(600) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), label = { Text(stringResource(R.string.char_personality)) }, minLines = 2)
                    OutlinedTextField(speech, { speech = it.take(400) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), label = { Text(stringResource(R.string.char_speech)) }, minLines = 2)
                    OutlinedTextField(greeting, { greeting = it.take(500) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), label = { Text(stringResource(R.string.char_greeting)) }, minLines = 2)
                }
                SectionCard(R.string.sec_voice, Icons.Default.RecordVoiceOver) {
                    Text(stringResource(R.string.char_lang), style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("" to stringResource(R.string.char_lang_default), "es" to "Español", "en" to "English").forEach { (k, l) -> FilterChip(lang == k, { lang = k }, { Text(l) }) }
                    }
                    // voz: 5 por género, con prueba
                    Text(stringResource(R.string.char_voice), style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val k = "sample"
                        // frases de muestra ya grabadas (assets/voices): suenan al instante y sin el modelo de voz
                        fun sample() {
                            val sid = Voice.sid(gender, voice)
                            val l = Lang.code(lang)
                            // Supertonic: muestras ya grabadas; Kokoro/Piper: se sintetiza la frase con el modelo elegido (y se guarda para la próxima)
                            val d = StoriaApp.models.selected(Catalog.TTS)
                            val own = d?.engine.isNullOrEmpty()
                            val f = java.io.File(ctx.cacheDir, "voice_sample_${d?.id}_${l}_$sid.wav")
                            if (own && !f.isFile) runCatching { ctx.assets.open("voices/${l}_$sid.wav").use { i -> f.outputStream().use { o -> i.copyTo(o) } } }
                            Speaker.stop()
                            Speaker.speak(ctx, k, if (own) emptyList() else listOf(Voice.sample(l) to sid), l, f) {}
                        }
                        (0 until Voice.count(Lang.code(lang))).forEach { v -> FilterChip(voice == v, { voice = v; Speaker.stop(); sample() }, { Text(stringResource(R.string.voice_n, v + 1)) }) }
                        val playing = Speaker.playing == k || Speaker.preparing == k
                        OutlinedButton({ if (playing) Speaker.stop() else sample() }) { Icon(if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, null, Modifier.size(18.dp)); Text(stringResource(R.string.listen), Modifier.padding(start = 4.dp), maxLines = 1) }
                    }
                }
                SectionCard(R.string.char_desc, Icons.Default.Palette) {
                    OutlinedTextField(desc, { desc = it.take(400) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), label = { Text(stringResource(R.string.char_desc)) }, supportingText = { Text(stringResource(R.string.char_desc_hint)) }, minLines = 2)
                    // retrato
                    val pfile = store.media(base.id, "portrait.jpg")
                    val busy = ImageGen.isQueued(key)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        val img = rememberImage(pfile.takeIf { cur.portrait }, 512)
                        Box(Modifier.size(140.dp).clip(RoundedCornerShape(16.dp)).clickable(enabled = img != null) { viewer = pfile }, contentAlignment = Alignment.Center) {
                            if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Avatar(null, 140.dp)
                            if (busy) CircularProgressIndicator()
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button({
                                if (desc.isBlank()) { notice.show(ctx.getString(R.string.err_need_desc), false); return@Button }
                                val d = draft(); store.save(d)
                                scope.launch {
                                    translating = true
                                    val en = try { Engine.english(ctx, d) } finally { translating = false }
                                    val ok = ImageGen.enqueue(ctx, ImgReq(key, ImageGen.compose("portrait of $en, face closeup, looking at the camera"), d.seed, pfile, portrait = true, faceId = d.faceId) { r ->
                                        if (r.ok) store.character(d.id)?.let { store.save(it.copy(portrait = true, mouth = r.mouth?.toList().orEmpty())) }
                                        else if (r.err != 0) notice.show(ctx.getString(r.err), false)
                                    })
                                    if (!ok && ImageGen.needModel != null) needGroup = Catalog.GEN
                                }
                            }, enabled = !busy && !translating) { Text(stringResource(if (cur.portrait) R.string.portrait_redo else R.string.portrait_make), maxLines = 1) }
                            if (busy) TextButton({ ImageGen.cancel(key) }) { Text(stringResource(R.string.cancel)) }
                            Text(stringResource(R.string.portrait_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                // cara guardada
                val faces = StoriaApp.faces.items
                if (faces.isNotEmpty()) SectionCard(R.string.char_face, Icons.Default.Face) {
                    Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(faceId.isEmpty(), { faceId = "" }, { Text(stringResource(R.string.face_none)) })
                        faces.forEach { f -> FilterChip(faceId == f.id, { faceId = f.id }, { Text(f.name) }, leadingIcon = { Icon(Icons.Default.Face, null, Modifier.size(16.dp)) }, enabled = !StoriaApp.prefs.adult) }
                    }
                    if (StoriaApp.prefs.adult) Text(stringResource(R.string.face_adult_off), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(12.dp))
            }
        }
        NoticeHost(notice)
    }
    Speaker.error?.let { e -> LaunchedEffect(e) { notice.show(ctx.getString(e), false); Speaker.error = null } }
    viewer?.let { ImageViewer(it) { viewer = null } }
    needGroup?.let { g -> NeedModelDialog(g, { needGroup = null; ImageGen.needModel = null }, { needGroup = null; nav.push(Screen.Models) }) { needGroup = null; ImageGen.needModel = null } }
    if (delDlg) ConfirmDialog(R.string.delete_char_title, stringResource(R.string.delete_char_body, name), R.string.delete, { delDlg = false }) {
        delDlg = false; store.deleteCharacter(base.id); nav.pop()
    }
}
