package com.dskmusic.storia.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dskmusic.storia.data.Locks
import com.dskmusic.storia.Nav
import com.dskmusic.storia.R
import com.dskmusic.storia.Screen
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.Catalog
import com.dskmusic.storia.ai.ImageGen
import com.dskmusic.storia.data.Msg
import com.dskmusic.storia.llm.ChatRunner
import com.dskmusic.storia.llm.Engine
import com.dskmusic.storia.llm.Lang
import com.dskmusic.storia.tts.Speaker
import com.dskmusic.storia.tts.Voice
import java.text.DateFormat
import java.util.Date

@Composable
fun ChatScreen(id: String, nav: Nav) {
    val ctx = LocalContext.current
    val store = StoriaApp.store
    val chat = store.chat(id)
    if (chat == null) { LaunchedEffect(Unit) { nav.pop() }; return }
    if (!Locks.isOpen(id, chat.lock)) {
        AskPasswordDialog(chat.lock, { nav.pop() }) { Locks.open.add(id) }
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        return
    }
    LaunchedEffect(id) { if (com.dskmusic.storia.llm.Resident.visited.add(id)) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { com.dskmusic.storia.llm.Resident.tryReleaseKeepText() } }
    val c = store.character(chat.charId)
    val notice = rememberNotice()
    val clip = LocalClipboardManager.current
    var input by remember { mutableStateOf("") }
    var needGroup by remember { mutableStateOf<String?>(null) }
    var viewer by remember { mutableStateOf<java.io.File?>(null) }
    var exportDlg by remember { mutableStateOf(false) }
    var delImg by remember { mutableStateOf<String?>(null) }
    /** Asistente: 0 respuesta normal, 1 el texto genera una imagen, 2 el texto se convierte en audio. */
    var media by remember { mutableIntStateOf(0) }
    val live = ChatRunner.live[id]
    val busy = live != null
    val list = rememberLazyListState()
    val n = chat.msgs.size
    LaunchedEffect(n, live?.length, busy, chat.msgs.lastOrNull()?.img) { list.scrollToItem(maxOf(0, n + (if (busy) 1 else 0) - 1)); list.scrollBy(1_000_000f) }
    ChatRunner.errors[id]?.let { LaunchedEffect(it) { notice.show(it, false); ChatRunner.errors.remove(id) } }
    Speaker.error?.let { LaunchedEffect(it) { notice.show(ctx.getString(it), false); Speaker.error = null } }
    val lang = Lang.code(c?.lang.orEmpty())
    // al salir de la pantalla se calla la voz
    DisposableEffect(Unit) { onDispose { Speaker.stop() } }
    val listen: (Msg) -> Unit = { m ->
        val f = store.media(id, "${m.id}.wav")
        val sid = Voice.sid(c?.gender ?: "f", c?.voice ?: 0)
        if (!Speaker.speak(ctx, m.id, listOf(m.text to sid), lang, f) {
                store.chat(id)?.let { ch -> store.save(ch.copy(msgs = ch.msgs.map { x -> if (x.id == m.id) x.copy(audio = f.name) else x })) }
            }) needGroup = Catalog.TTS
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (chat.assistant) Icon(Icons.Default.SmartToy, null, Modifier.size(28.dp)) else Avatar(c?.let { store.media(it.id, "portrait.jpg") }?.takeIf { c.portrait }, 36.dp)
                            Text(c?.name ?: chat.title.ifBlank { stringResource(R.string.home_assistant) }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    navigationIcon = { BackButton { nav.pop() } },
                    actions = {
                        if (chat.assistant) IconButton({ nav.push(Screen.Models) }) { Icon(Icons.Default.CloudDownload, stringResource(R.string.ai_models)) }
                        IconButton({ exportDlg = true }, enabled = chat.msgs.isNotEmpty()) { Icon(Icons.Default.IosShare, stringResource(R.string.export_title)) } },
                )
            },
            bottomBar = {
                Column(Modifier.navigationBarsPadding()) {
                    // Asistente: dos modos para que lo escrito genere una imagen o un audio en vez de una respuesta
                    if (chat.assistant) Row(Modifier.padding(horizontal = 8.dp).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(media == 1, { media = if (media == 1) 0 else 1 }, { Text(stringResource(R.string.assistant_mode_image)) }, leadingIcon = { Icon(Icons.Default.Brush, null, Modifier.size(18.dp)) })
                        FilterChip(media == 2, { media = if (media == 2) 0 else 2 }, { Text(stringResource(R.string.assistant_mode_audio)) }, leadingIcon = { Icon(Icons.Default.VolumeUp, null, Modifier.size(18.dp)) })
                    }
                    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(input, { input = it.take(if (chat.assistant) 4000 else 2000) }, Modifier.weight(1f),
                            placeholder = { Text(stringResource(if (chat.assistant && media == 1) R.string.assistant_hint_image else if (chat.assistant && media == 2) R.string.assistant_hint_audio else R.string.chat_hint)) }, maxLines = 5, shape = RoundedCornerShape(24.dp))
                        if (busy) FilledIconButton({ ChatRunner.cancel(id) }) { Icon(Icons.Default.Stop, stringResource(R.string.stop)) }
                        else FilledIconButton({
                            val t = input
                            when {
                                chat.assistant && media == 1 -> if (ChatRunner.drawFrom(ctx, id, t)) input = "" else needGroup = Catalog.GEN
                                chat.assistant && media == 2 -> ChatRunner.addUser(id, t)?.let { mid -> input = ""; store.chat(id)?.msgs?.firstOrNull { it.id == mid }?.let { listen(it) } }
                                else -> { input = ""; ChatRunner.send(ctx, id, t) }
                            }
                        }, enabled = input.isNotBlank() && (c != null || chat.assistant)) { Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.send)) }
                    }
                }
            },
        ) { pad ->
            LazyColumn(Modifier.padding(pad).padding(horizontal = 12.dp), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(chat.msgs, key = { it.id }) { m ->
                    Bubble(m, c?.name.orEmpty(), isLast = m === chat.msgs.lastOrNull(), busy = busy,
                        speaking = Speaker.playing == m.id, preparing = Speaker.preparing == m.id,
                        timerKey = "$id:${m.id}",
                        drawing = ImageGen.isQueued("$id:${m.id}") || ChatRunner.drafting["$id:${m.id}"] == true,
                        imgFile = m.img.takeIf { it.isNotEmpty() }?.let { store.media(id, it) },
                        onListen = { listen(m) },
                        onOpen = { m.img.takeIf { it.isNotEmpty() }?.let { viewer = store.media(id, it) } },
                        onCancelDraw = { ImageGen.cancel("$id:${m.id}") },
                        onDraw = { if (!ChatRunner.illustrate(ctx, id, m.id)) needGroup = Catalog.GEN },
                        onCopy = { clip.setText(AnnotatedString(m.text)); notice.show(ctx.getString(R.string.copied)) },
                        onRegen = { ChatRunner.regenerate(ctx, id) },
                        onDelImg = { delImg = m.id },
                        assistant = chat.assistant,
                        ms = m.ms, imgMs = m.imgMs,
                    )
                }
                if (busy) item { Column { Bubble(Msg(role = "bot", text = live.orEmpty().ifBlank { animatedDots() }), c?.name.orEmpty(), false, true, false, false, false, null, {}, {}, {}, {}, {}, {}); LiveTimer(Modifier.padding(start = 8.dp, top = 2.dp), "$id:reply") } }
            }
        }
        NoticeHost(notice)
    }
    viewer?.let { ImageViewer(it) { viewer = null } }
    if (exportDlg) ExportDialog(id, false) { exportDlg = false }
    delImg?.let { mid -> ConfirmDialog(R.string.delete_image_title, stringResource(R.string.delete_image_body), R.string.delete, { delImg = null }) { store.dropChatImage(id, mid); delImg = null } }
    needGroup?.let { g -> NeedModelDialog(g, { needGroup = null }, { needGroup = null; nav.push(Screen.Models) }) { needGroup = null } }
}

@Composable
private fun Bubble(
    m: Msg, name: String, isLast: Boolean, busy: Boolean, speaking: Boolean, preparing: Boolean, drawing: Boolean, imgFile: java.io.File?,
    onListen: () -> Unit, onOpen: () -> Unit, onCancelDraw: () -> Unit, onDraw: () -> Unit, onCopy: () -> Unit, onRegen: () -> Unit, onDelImg: () -> Unit = {}, ms: Long = 0L, imgMs: Long = 0L, timerKey: String = "", assistant: Boolean = false,
) {
    val user = m.role == "user"
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
        Column(
            Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(18.dp)).background(if (user) cs.primaryContainer else cs.surfaceVariant).padding(12.dp),
        ) {
            if (m.text.isNotBlank()) Text(m.text, style = MaterialTheme.typography.bodyLarge)
            val img = rememberImage(imgFile, 768)
            if (img != null) Image(img, null, Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpen() }, contentScale = ContentScale.FillWidth)
            if (imgMs > 0 && img != null) GenTime(imgMs, Modifier.padding(top = 4.dp), R.string.img_in)
            if (drawing) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Text(stringResource(R.string.drawing), style = MaterialTheme.typography.labelMedium)
                LiveTimer(key = timerKey)
                IconButton(onCancelDraw, Modifier.size(28.dp)) { Icon(Icons.Default.Stop, stringResource(R.string.stop), Modifier.size(18.dp)) }
            }
        }
        if ((!user || assistant) && !busy) Row {
            IconButton(onListen, Modifier.size(36.dp)) {
                if (preparing || speaking) Box(contentAlignment = Alignment.Center) { if (preparing) CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp); Icon(Icons.Default.Stop, stringResource(R.string.stop), Modifier.size(16.dp)) }
                else Icon(Icons.Default.VolumeUp, stringResource(R.string.listen), Modifier.size(20.dp))
            }
            IconButton(onDraw, Modifier.size(36.dp), enabled = !drawing) { Icon(Icons.Default.Brush, stringResource(R.string.illustrate), Modifier.size(20.dp)) }
            IconButton(onCopy, Modifier.size(36.dp)) { Icon(Icons.Default.ContentCopy, stringResource(R.string.copy), Modifier.size(20.dp)) }
            if (imgFile != null && imgFile.exists() && !drawing) IconButton(onDelImg, Modifier.size(36.dp)) { Icon(Icons.Default.Close, stringResource(R.string.delete_image_title), Modifier.size(20.dp)) }
            if (isLast && !user && m.text.isNotBlank()) IconButton(onRegen, Modifier.size(36.dp)) { Icon(Icons.Default.Refresh, stringResource(R.string.regenerate), Modifier.size(20.dp)) }
            GenTime(ms, Modifier.align(Alignment.CenterVertically).padding(start = 6.dp))
        }
    }
}
