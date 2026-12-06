package com.dskmusic.storia.ui

import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Edit
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.SentimentVerySatisfied
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.material.icons.filled.Description
import kotlinx.coroutines.delay
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dskmusic.storia.data.Locks
import com.dskmusic.storia.Nav
import com.dskmusic.storia.R
import com.dskmusic.storia.Screen
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.Catalog
import com.dskmusic.storia.ai.ImageGen
import com.dskmusic.storia.llm.Engine
import com.dskmusic.storia.llm.Lang
import com.dskmusic.storia.llm.StoryRunner
import com.dskmusic.storia.llm.Creator
import com.dskmusic.storia.tts.Speaker
import com.dskmusic.storia.tts.Voice
import kotlinx.coroutines.launch

private val genres = listOf("fantasy", "sci-fi", "mystery", "horror", "romance", "erotic", "adventure", "comedy", "post-apocalyptic", "")  // "" = personalizado
private val genreIcon = listOf(Icons.Default.AutoFixHigh, Icons.Default.RocketLaunch, Icons.Default.Search, Icons.Default.Bedtime, Icons.Default.Favorite, Icons.Default.Whatshot, Icons.Default.Explore, Icons.Default.SentimentVerySatisfied, Icons.Default.Landscape, Icons.Default.Tune)
private val genreRes = listOf(R.string.g_fantasy, R.string.g_scifi, R.string.g_mystery, R.string.g_horror, R.string.g_romance, R.string.g_erotic, R.string.g_adventure, R.string.g_comedy, R.string.g_post, R.string.g_custom)
private val CUSTOM = genres.lastIndex

@Composable
fun StoryNewScreen(nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val notice = rememberNotice()
    var idea by remember { mutableStateOf("") }
    var genre by remember { mutableStateOf(-1) }
    var customGenre by remember { mutableStateOf("") }
    val genreText = if (genre == CUSTOM) customGenre.trim() else genres.getOrNull(genre).orEmpty()
    var narrator by remember { mutableStateOf("f") }
    // protagonista y opciones avanzadas (opcionales)
    var pg by remember { mutableStateOf(5) }          // 0 f, 1 m, 2 no binario, 3 fluido, 4 otro, 5 sorpréndeme
    var pgText by remember { mutableStateOf("") }
    var pname by remember { mutableStateOf("") }
    var others by remember { mutableStateOf("") }
    var adv by remember { mutableStateOf(false) }
    var complexity by remember { mutableStateOf(1) }
    var length by remember { mutableStateOf(1) }
    var difficulty by remember { mutableStateOf(1) }
    var pace by remember { mutableStateOf(1) }
    var person by remember { mutableStateOf(0) }       // 0 primera, 1 tercera, 2 sorpréndeme
    fun buildOpts() = com.dskmusic.storia.data.StoryOpts(
        pgender = when (pg) { 0 -> "f"; 1 -> "m"; 2 -> "nb"; 3 -> "fl"; 4 -> pgText.trim().take(40).let { if (it.isBlank()) "" else "x:$it" }; else -> "" },
        pname = pname.trim().take(30),
        others = others.split(",").map { it.trim().take(30) }.filter { it.isNotEmpty() }.take(4),
        complexity = complexity, length = length, difficulty = difficulty, pace = pace,
        person = when (person) { 0 -> "1"; 1 -> "3"; else -> "?" },
    )
    var needModel by remember { mutableStateOf(false) }
    val lang = Lang.code()
    val busy = Creator.storyActive
    var confirmStop by remember { mutableStateOf(false) }
    val prog = if (Creator.storyBusy) Creator.storyProg else if (Creator.ideaBusy) Creator.ideaProg else null
    // el trabajo es de la app: esta pantalla solo se registra para saltar a la historia cuando esté lista
    DisposableEffect(Unit) { Creator.onStoryReady = { id -> nav.replace(Screen.Play(id)) }; onDispose { Creator.onStoryReady = null } }
    val scroll = androidx.compose.foundation.rememberScrollState()
    var premiseY by remember { mutableStateOf(0) }
    // al empezar a generar se baja a la consola; al acabar la premisa se sube a la premisa
    LaunchedEffect(prog != null) { if (prog != null) { kotlinx.coroutines.delay(200); scroll.animateScrollTo(scroll.maxValue) } }
    LaunchedEffect(Creator.ideaResult) { Creator.ideaResult?.let { idea = it; Creator.ideaResult = null; scroll.animateScrollTo(premiseY) } }
    LaunchedEffect(Creator.error) { Creator.error?.let { notice.show(it, false); Creator.error = null } }
    Box(Modifier.fillMaxSize()) {
        Scaffold(topBar = { StoriaTopBar(nav) }) { pad ->
            Column(Modifier.padding(pad).padding(horizontal = 16.dp).hintedScroll(scroll), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ModelPicker()
                SectionCard(R.string.story_genre, Icons.Default.Category) {
                    genres.indices.chunked(2).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { i ->
                                val sel = genre == i
                                val pc = MaterialTheme.colorScheme.primary
                                Row(
                                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                        .background(if (sel) pc.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surface.copy(alpha = 0.5f))
                                        .border(if (sel) 2.dp else 1.dp, if (sel) pc else pc.copy(alpha = 0.2f), RoundedCornerShape(12.dp))
                                        .clickable { genre = if (sel) -1 else i }.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(genreIcon[i], null, Modifier.size(18.dp), tint = if (sel) pc else MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(stringResource(genreRes[i]), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                    if (i == CUSTOM) Icon(Icons.Default.Edit, null, Modifier.size(16.dp), tint = if (sel) pc else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    if (genre == CUSTOM) OutlinedTextField(customGenre, { customGenre = it.take(60) }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp), placeholder = { Text(stringResource(R.string.genre_custom_hint)) })
                }
                Box(Modifier.onGloballyPositioned { premiseY = it.positionInParent().y.toInt() }) { SectionCard(R.string.story_idea, Icons.Default.AutoStories) {
                    Box(Modifier.fillMaxWidth()) {
                        OutlinedTextField(idea, { idea = it.take(600) }, Modifier.fillMaxWidth(), minLines = 2, shape = RoundedCornerShape(14.dp), placeholder = { Text(stringResource(R.string.story_idea_hint)) })
                        if (idea.isNotEmpty()) IconButton({ idea = "" }, Modifier.align(Alignment.TopEnd).size(40.dp)) { Icon(Icons.Default.Close, stringResource(R.string.clear), Modifier.size(18.dp)) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton({
                            if (!Engine.llmReady()) { needModel = true; return@OutlinedButton }
                            Creator.idea(ctx, genreText, lang, buildOpts())
                        }, enabled = !busy) { Icon(Icons.Default.Casino, null, Modifier.size(18.dp)); Text(stringResource(R.string.random_idea), Modifier.padding(start = 6.dp), maxLines = 1) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.RecordVoiceOver, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.narrator_voice), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        FilterChip(narrator == "f", { narrator = "f" }, { Text(stringResource(R.string.gender_f)) })
                        FilterChip(narrator == "m", { narrator = "m" }, { Text(stringResource(R.string.gender_m)) })
                    }
                } }
                SectionCard(R.string.sec_protagonist, Icons.Default.Person) {
                    ChoiceRow(null, listOf(R.string.pg_f, R.string.pg_m, R.string.pg_nb, R.string.pg_fl, R.string.pg_other, R.string.pg_surprise), pg) { pg = it }
                    if (pg == 4) OutlinedTextField(pgText, { pgText = it.take(40) }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp), placeholder = { Text(stringResource(R.string.pg_other_hint)) })
                    OutlinedTextField(pname, { pname = it.take(30) }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp), placeholder = { Text(stringResource(R.string.pname_hint)) })
                    OutlinedTextField(others, { others = it.take(120) }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp), placeholder = { Text(stringResource(R.string.others_hint)) })
                }
                TextButton({ adv = !adv }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Tune, null, Modifier.size(18.dp)); Text(stringResource(R.string.adv_title), Modifier.padding(horizontal = 8.dp))
                    Icon(if (adv) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.size(20.dp))
                }
                if (adv) SectionCard(R.string.adv_title, Icons.Default.Tune) {
                    ChoiceRow(R.string.adv_complexity, listOf(R.string.c_simple, R.string.c_normal, R.string.c_complex), complexity) { complexity = it }
                    ChoiceRow(R.string.adv_length, listOf(R.string.l_short, R.string.l_medium, R.string.l_long), length) { length = it }
                    ChoiceRow(R.string.adv_difficulty, listOf(R.string.d_easy, R.string.d_normal, R.string.d_hard), difficulty) { difficulty = it }
                    ChoiceRow(R.string.adv_pace, listOf(R.string.pace_calm, R.string.pace_normal, R.string.pace_fast), pace) { pace = it }
                    ChoiceRow(R.string.adv_person, listOf(R.string.p_first, R.string.p_third, R.string.pg_surprise), person) { person = it }
                }
                Button({
                    if (!Engine.llmReady()) { needModel = true; return@Button }
                    Creator.story(ctx, idea, genreText, lang, narrator, buildOpts())
                }, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp), enabled = idea.isNotBlank() && !busy) {
                    Text(stringResource(if (busy) R.string.creating_world else R.string.start_story), style = MaterialTheme.typography.titleMedium)
                }
                prog?.let { ConsoleCard(it, onStop = { confirmStop = true }) }
                Spacer(Modifier.height(16.dp))
            }
        }
        NoticeHost(notice)
    }
    if (confirmStop && busy) ConfirmDialog(R.string.stop_gen_title, stringResource(R.string.stop_gen_story), R.string.stop, { confirmStop = false }) { confirmStop = false; Creator.cancelStory() }
    if (needModel) NeedModelDialog(Catalog.LLM, { needModel = false }, { needModel = false; nav.push(Screen.Models) }) { needModel = false }
}

@Composable
fun PlayScreen(id: String, nav: Nav) {
    val ctx = LocalContext.current
    val store = StoriaApp.store
    val story = store.story(id)
    if (story == null) { LaunchedEffect(Unit) { nav.pop() }; return }
    if (!Locks.isOpen(id, story.lock)) {
        AskPasswordDialog(story.lock, { nav.pop() }) { Locks.open.add(id) }
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        return
    }
    val notice = rememberNotice()
    var free by remember { mutableStateOf("") }
    var needGroup by remember { mutableStateOf<String?>(null) }
    var showChars by remember { mutableStateOf(false) }
    var charDetail by remember { mutableStateOf<Int?>(null) }
    var showMaterial by remember { mutableStateOf(false) }
    var showDiary by remember { mutableStateOf(false) }
    var exportDlg by remember { mutableStateOf(false) }
    var viewer by remember { mutableStateOf<java.io.File?>(null) }
    var viewerRegen by remember { mutableStateOf<(() -> Unit)?>(null) }
    val live = StoryRunner.live[id]
    val busy = live != null
    val list = rememberLazyListState()
    // siempre al final: al llegar texto, cambiar de fase, aparecer una imagen o terminar el turno
    // (al elegir una opción el panel de opciones desaparece y la lista cambia de alto: se vuelve a bajar tras recomponer)
    LaunchedEffect(story.turns.size, live?.length, busy, StoryRunner.phase[id], story.turns.lastOrNull()?.img, story.turns.lastOrNull()?.options?.size) {
        suspend fun bottom() { list.scrollToItem(maxOf(0, list.layoutInfo.totalItemsCount - 1)); list.scrollBy(1_000_000f) }
        bottom(); withFrameNanos { }; withFrameNanos { }; bottom(); delay(150); bottom()
    }
    StoryRunner.errors[id]?.let { LaunchedEffect(it) { notice.show(it, false); StoryRunner.errors.remove(id) } }
    Speaker.error?.let { LaunchedEffect(it) { notice.show(ctx.getString(it), false); Speaker.error = null } }
    DisposableEffect(Unit) { onDispose { Speaker.stop() } }
    val last = story.turns.lastOrNull()

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                StoriaTopBar(nav) {
                    IconButton({ exportDlg = true }, enabled = story.turns.isNotEmpty() && !busy) { Icon(Icons.Default.IosShare, stringResource(R.string.export_title)) }
                    IconButton({ showChars = true }) { Icon(Icons.Default.Groups, stringResource(R.string.characters)) }
                    IconButton({ showDiary = true }, enabled = !busy) { Icon(Icons.AutoMirrored.Filled.MenuBook, stringResource(R.string.diary_title)) }
                    IconButton({ showMaterial = true }) { Icon(Icons.Default.Description, stringResource(R.string.mat_title)) }
                    IconButton({ StoryRunner.undo(id) }, enabled = !busy && story.turns.size > 1) { Icon(Icons.Default.Undo, stringResource(R.string.undo)) }
                }
            },
            bottomBar = {
                Column(Modifier.navigationBarsPadding().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!busy && last == null) Button({ StoryRunner.act(ctx, id, "") }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.story_begin)) }
                    if (!busy && last != null) {
                        last.options.forEach { o -> OutlinedButton({ StoryRunner.act(ctx, id, o) }, Modifier.fillMaxWidth()) { Text(o, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
                    }
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(free, { free = it.take(500) }, Modifier.weight(1f), enabled = !busy && story.turns.isNotEmpty(), placeholder = { Text(stringResource(if (busy && story.turns.isEmpty()) R.string.story_wait_start else if (busy) R.string.story_wait else R.string.story_free)) }, maxLines = 3, shape = RoundedCornerShape(24.dp))
                        if (busy && story.turns.isEmpty()) CircularProgressIndicator(Modifier.padding(8.dp).size(32.dp), strokeWidth = 3.dp)   // el comienzo no se puede parar: sin él no hay historia
                        else if (busy) FilledIconButton({ StoryRunner.cancel(id) }) { Icon(Icons.Default.Stop, stringResource(R.string.stop)) }
                        else FilledIconButton({ val t = free; free = ""; StoryRunner.act(ctx, id, t) }, enabled = free.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.send)) }
                    }
                }
            },
        ) { pad ->
            LazyColumn(Modifier.padding(pad).padding(horizontal = 14.dp), state = list, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val cov = rememberImage(story.cover.takeIf { it.isNotEmpty() }?.let { store.media(id, it) }, 1024)
                        if (cov != null) Image(cov, null, Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { viewer = store.media(id, story.cover) }, contentScale = ContentScale.FillWidth)
                        Text(story.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        val cd = ImageGen.isQueued("$id:cover") || StoryRunner.drafting["$id:cover"] == true
                        TextButton({ if (cd) ImageGen.cancel("$id:cover") else if (!StoryRunner.cover(ctx, id)) needGroup = Catalog.GEN }) {
                            if (cd) Icon(Icons.Default.Stop, null, Modifier.size(16.dp)) else Icon(Icons.Default.Brush, null, Modifier.size(16.dp))
                            Text(stringResource(if (cd) R.string.stop else R.string.make_cover), Modifier.padding(start = 6.dp))
                            if (cd) LiveTimer(Modifier.padding(start = 8.dp), "$id:cover")
                        }
                    }
                }
                items(story.turns.size) { i ->
                    val t = story.turns[i]
                    val key = "$id:t$i"
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (t.action.isNotBlank() && i > 0) Text("› ${t.action}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                        Text(t.narration, style = MaterialTheme.typography.bodyLarge)
                        val img = rememberImage(t.img.takeIf { it.isNotEmpty() }?.let { store.media(id, it) }, 1024)
                        if (img != null) Image(img, null, Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { viewer = store.media(id, t.img) }, contentScale = ContentScale.FillWidth)
                        val drawing = ImageGen.isQueued(key) || StoryRunner.drafting[key] == true
                        if (img != null && t.imgMs > 0) GenTime(t.imgMs, Modifier, R.string.img_in)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val playing = Speaker.playing == key; val prep = Speaker.preparing == key
                            IconButton({
                                val f = store.media(id, "t$i.wav")
                                val segs = Speaker.segments(t.narration, story.chars, Voice.sid(story.narratorGender, story.voiceNarrator))
                                if (!Speaker.speak(ctx, key, segs, story.lang, f) {
                                        store.story(id)?.let { cur -> store.save(cur.copy(turns = cur.turns.mapIndexed { j, x -> if (j == i) x.copy(audio = f.name) else x })) }
                                    }) needGroup = Catalog.TTS
                            }, Modifier.size(36.dp)) {
                                if (prep || playing) Box(contentAlignment = Alignment.Center) { if (prep) CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp); Icon(Icons.Default.Stop, stringResource(R.string.stop), Modifier.size(16.dp)) }
                                else Icon(Icons.Default.VolumeUp, stringResource(R.string.listen), Modifier.size(20.dp))
                            }
                            IconButton({ if (drawing) ImageGen.cancel(key) else if (!StoryRunner.illustrate(ctx, id, i, rewrite = true)) needGroup = Catalog.GEN }, Modifier.size(36.dp)) {
                                if (drawing) Box(contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp); Icon(Icons.Default.Stop, stringResource(R.string.stop), Modifier.size(16.dp)) } else Icon(Icons.Default.Brush, stringResource(R.string.illustrate), Modifier.size(20.dp))
                            }
                            if (drawing) LiveTimer(Modifier.padding(start = 2.dp), key)
                            GenTime(t.ms, Modifier.align(Alignment.CenterVertically).padding(start = 6.dp))
                        }
                    }
                }
                if (busy) item {
                    val ph = StoryRunner.phase[id] ?: 0
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!live.isNullOrBlank()) Text(live, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        // estado separado del texto: qué está haciendo la IA ahora mismo, con su cronómetro
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)), shape = RoundedCornerShape(14.dp)) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(when (ph) { 1 -> R.string.st_ph1; 2 -> R.string.st_ph2; 3 -> R.string.st_ph3; 4 -> R.string.st_ph4; else -> R.string.st_ph0 }) + (if (ph == 0) StoryRunner.readPct[id]?.takeIf { it in 1..99 }?.let { " $it %" }.orEmpty() else "") + animatedDots(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    Text(stringResource(if (story.turns.isEmpty()) R.string.st_start_hint else R.string.st_stop_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                LiveTimer(key = "$id:turn")
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(8.dp)) }
            }
        }
        NoticeHost(notice)
    }
    if (showDiary) DiaryDialog(story) { showDiary = false }
    if (showMaterial) StoryMaterialDialog(story) { showMaterial = false }
    if (showChars) AlertDialog(
        onDismissRequest = { showChars = false },
        title = { Text(stringResource(R.string.characters)) },
        text = {
            Column(Modifier.hintedScroll(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                story.chars.forEachIndexed { i, c ->
                    Row(Modifier.fillMaxWidth().clickable { charDetail = i }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val pd = ImageGen.isQueued("$id:c$i")
                        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                            Avatar(c.img.takeIf { it.isNotEmpty() }?.let { store.media(id, it) }, 64.dp, Modifier.clickable(enabled = !pd) {
                                if (c.img.isNotEmpty()) { viewerRegen = { if (!StoryRunner.portrait(ctx, id, i, reseed = true)) needGroup = Catalog.GEN }; viewer = store.media(id, c.img) }
                                else if (!StoryRunner.portrait(ctx, id, i)) needGroup = Catalog.GEN
                            })
                            if (pd) Box(Modifier.fillMaxSize().clip(CircleShape).background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.fillMaxSize().padding(2.dp), strokeWidth = 2.dp, color = Color.White)
                                LiveTimer(key = "$id:c$i")
                            }
                        }
                        Column(Modifier.weight(1f)) { Text(c.name, fontWeight = FontWeight.SemiBold); Text(c.look.ifBlank { c.desc }, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                }
                Text(stringResource(R.string.tap_portrait), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton({ showChars = false }) { Text(stringResource(R.string.close)) } },
    )
    charDetail?.let { i ->
        val c = story.chars.getOrNull(i)
        if (c == null) charDetail = null else AlertDialog(
            onDismissRequest = { charDetail = null },
            title = { Text(c.name) },
            text = {
                Column(Modifier.hintedScroll(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val file = c.img.takeIf { it.isNotEmpty() }?.let { store.media(id, it) }
                    val bmp = rememberImage(file, 1024)
                    if (bmp != null) androidx.compose.foundation.Image(bmp, null, Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { viewerRegen = null; viewer = file }, contentScale = androidx.compose.ui.layout.ContentScale.FillWidth)
                    else OutlinedButton({ if (!StoryRunner.portrait(ctx, id, i)) needGroup = Catalog.GEN }, enabled = !ImageGen.isQueued("$id:c$i")) { Text(stringResource(R.string.gen_portrait)) }
                    Text(c.look.ifBlank { c.desc }, style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = { Button({ charDetail = null; nav.push(Screen.Chat(chatWithStoryChar(story, i))) }) { Text(stringResource(R.string.chat_with, c.name)) } },
            dismissButton = { TextButton({ charDetail = null }) { Text(stringResource(R.string.close)) } },
        )
    }
    viewer?.let { ImageViewer(it, viewerRegen) { viewer = null; viewerRegen = null } }
    if (exportDlg) ExportDialog(id, true) { exportDlg = false }
    needGroup?.let { g -> NeedModelDialog(g, { needGroup = null }, { needGroup = null; nav.push(Screen.Models) }) { needGroup = null } }
}
