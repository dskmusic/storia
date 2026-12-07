package com.dskmusic.storia.ui

import android.app.ActivityManager
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.dskmusic.storia.Nav
import com.dskmusic.storia.R
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.Catalog
import com.dskmusic.storia.ai.ModelDef
import com.dskmusic.storia.ai.ModelFile
import com.dskmusic.storia.models.Status
import androidx.compose.material.icons.filled.Close
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.net.HttpURLConnection
import java.net.URL

private class HfRepo(val id: String, val downloads: Long, val likes: Long, val size: Long, val modified: String)
private class HfFile(val path: String, val size: Long, val sha: String) { val name get() = path.substringAfterLast('/') }
private class HfDetail(val id: String, val sha: String, val arch: String, val context: Long, val license: String, val gated: Boolean, val files: List<HfFile>)

/** Cliente mínimo de la API pública de Hugging Face (solo lectura, sin cuenta). */
private object Hf {
    private val json = Json { ignoreUnknownKeys = true }
    /** Arquitecturas híbridas/recurrentes: con ellas la app relee toda la conversación en cada turno. */
    val hybrid = setOf("lfm2", "lfm3", "qwen35", "qwen3next", "falcon-h1", "granitehybrid", "mamba", "mamba2", "rwkv6", "rwkv7", "jamba", "nemotron_h")

    /** URL de la página siguiente (cabecera Link de Hugging Face) de la última petición. */
    @Volatile var next: String? = null

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 25000; c.setRequestProperty("User-Agent", "Storia")
        try {
            if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
            next = Regex("<([^>]+)>;\\s*rel=\"next\"").find(c.getHeaderField("Link").orEmpty())?.groupValues?.get(1)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    /** Primera página de la búsqueda, o la siguiente si se pasa [page] (la URL que devolvió la anterior). */
    suspend fun search(q: String, page: String? = null): List<HfRepo> = withContext(Dispatchers.IO) {
        val u = page ?: "https://huggingface.co/api/models?filter=gguf&pipeline_tag=text-generation&sort=lastModified&direction=-1&limit=40&expand[]=lastModified&expand[]=downloads&expand[]=likes&expand[]=gguf" + if (q.isNotBlank()) "&search=" + Uri.encode(q.trim()) else ""
        json.parseToJsonElement(get(u)).jsonArray.mapNotNull { e ->
            val o = e.jsonObject
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            if (o["private"]?.jsonPrimitive?.booleanOrNull == true) null
            else HfRepo(id, o["downloads"]?.jsonPrimitive?.longOrNull ?: 0L, o["likes"]?.jsonPrimitive?.longOrNull ?: 0L,
                (o["gguf"] as? JsonObject)?.get("totalFileSize")?.jsonPrimitive?.longOrNull ?: 0L, o["lastModified"]?.jsonPrimitive?.contentOrNull.orEmpty())
        }
    }

    suspend fun detail(id: String): HfDetail = withContext(Dispatchers.IO) {
        val o = json.parseToJsonElement(get("https://huggingface.co/api/models/$id?blobs=true")).jsonObject
        val gguf = o["gguf"] as? JsonObject
        val files = (o["siblings"] as? JsonArray).orEmpty().mapNotNull { s ->
            val so = s.jsonObject
            val n = so["rfilename"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val lfs = so["lfs"] as? JsonObject
            val sha = lfs?.get("sha256")?.jsonPrimitive?.contentOrNull
            // solo modelos completos de texto: sin proyectores de visión (mmproj) ni archivos partidos en trozos; hace falta el SHA-256 para verificar la descarga
            if (!n.endsWith(".gguf", true) || n.contains("mmproj", true) || Regex("-\\d{5}-of-\\d{5}").containsMatchIn(n) || sha == null) null
            else HfFile(n, so["size"]?.jsonPrimitive?.longOrNull ?: 0L, sha)
        }.sortedBy { it.size }
        HfDetail(id, o["sha"]?.jsonPrimitive?.contentOrNull.orEmpty(), gguf?.get("architecture")?.jsonPrimitive?.contentOrNull.orEmpty(),
            gguf?.get("context_length")?.jsonPrimitive?.longOrNull ?: 0L,
            (o["cardData"] as? JsonObject)?.get("license")?.jsonPrimitive?.contentOrNull.orEmpty(),
            (o["gated"] as? JsonPrimitive)?.let { it.booleanOrNull == true || (it.booleanOrNull == null && it.content != "false") } ?: false, files)
    }
}

/** Buscador de modelos de texto (GGUF) en Hugging Face: se elige un archivo y queda como una tarjeta más en el gestor de modelos. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSearchScreen(nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val mm = StoriaApp.models
    val download = rememberDownloader()
    val notice = rememberNotice()
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<HfRepo>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var sort by rememberSaveable { mutableIntStateOf(0) } // 0 más nuevos, 1 más antiguos, 2 tamaño ↑, 3 tamaño ↓
    var sortMenu by remember { mutableStateOf(false) }
    var filterMenu by remember { mutableStateOf(false) }
    var maxGb by rememberSaveable { mutableIntStateOf(0) } // 0 = sin límite
    var nextPage by remember { mutableStateOf<String?>(null) }
    var gen by remember { mutableIntStateOf(0) } // sube con cada búsqueda nueva: la lista vuelve arriba (pero no al "cargar más")
    val listState = rememberLazyListState()
    LaunchedEffect(sort, maxGb, gen) { listState.scrollToItem(0) }
    var detail by remember { mutableStateOf<HfDetail?>(null) }
    val totalMem = remember { ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem }

    fun search() { scope.launch { loading = true; error = false; try { results = Hf.search(query); nextPage = Hf.next; gen++ } catch (e: Throwable) { error = true } finally { loading = false } } }
    fun more() { val pg = nextPage ?: return; scope.launch { loading = true; error = false; try { results = results + Hf.search(query, pg).filter { n -> results.none { it.id == n.id } }; nextPage = Hf.next } catch (e: Throwable) { error = true } finally { loading = false } } }
    LaunchedEffect(Unit) { if (results.isEmpty()) search() }
    fun open(id: String) { scope.launch { loading = true; error = false; try { detail = Hf.detail(id) } catch (e: Throwable) { error = true } finally { loading = false } } }

    BackHandlerCompat(detail != null) { detail = null }
    Box(Modifier.fillMaxSize()) {
        Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.model_search_title)) }, navigationIcon = { BackButton { if (detail != null) detail = null else nav.pop() } }) }) { pad ->
            Column(Modifier.padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val d = detail
                val shown = results.filter { maxGb == 0 || (it.size in 1..maxGb * 1_000_000_000L) }.let { l ->
                    when (sort) { 1 -> l.sortedBy { it.modified }; 2 -> l.sortedBy { if (it.size == 0L) Long.MAX_VALUE else it.size }; 3 -> l.sortedByDescending { it.size }; else -> l.sortedByDescending { it.modified } }
                }
                DownloadsBar()
                if (d == null) {
                  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text(stringResource(R.string.model_search_hint)) },
                        trailingIcon = { IconButton({ search() }) { Icon(Icons.Default.Search, stringResource(R.string.model_search_title)) } },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search() }))
                    Box {
                        IconButton({ sortMenu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, stringResource(R.string.sort_by)) }
                        DropdownMenu(sortMenu, { sortMenu = false }) {
                            listOf(R.string.sort_newest, R.string.sort_oldest, R.string.sort_size_asc, R.string.sort_size_desc).forEachIndexed { i, s ->
                                DropdownMenuItem({ Text(stringResource(s)) }, { sort = i; sortMenu = false }, leadingIcon = { if (i == sort) Icon(Icons.Default.Check, null) else Spacer(Modifier.size(24.dp)) })
                            }
                        }
                    }
                    Box {
                        IconButton({ filterMenu = true }) { Icon(Icons.Default.FilterList, stringResource(R.string.filter_size), tint = if (maxGb > 0) MaterialTheme.colorScheme.primary else LocalContentColor.current) }
                        DropdownMenu(filterMenu, { filterMenu = false }) {
                            listOf(0, 1, 2, 4, 8).forEach { g ->
                                DropdownMenuItem({ Text(if (g == 0) stringResource(R.string.filter_any_size) else stringResource(R.string.filter_max_gb, g)) }, { maxGb = g; filterMenu = false }, leadingIcon = { if (g == maxGb) Icon(Icons.Default.Check, null) else Spacer(Modifier.size(24.dp)) })
                            }
                        }
                    }
                  }
                    Text(stringResource(R.string.model_search_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (error) Text(stringResource(R.string.model_search_error), color = MaterialTheme.colorScheme.error)
                    else if (!loading && shown.isEmpty()) Text(stringResource(R.string.no_results), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(shown, key = { it.id }) { r ->
                            Card(Modifier.fillMaxWidth().clickable { open(r.id) }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(r.id, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text((if (r.size > 0) sizeText(r.size) + " · " else "") + stringResource(R.string.model_search_stats, compact(r.downloads), r.likes) + (if (r.modified.length >= 10) " · " + r.modified.take(10) else ""), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        if (nextPage != null && !loading) item { OutlinedButton({ more() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.load_more)) } }
                    }
                } else {
                    Text(d.id, style = MaterialTheme.typography.titleMedium)
                    Text(listOfNotNull(d.arch.takeIf { it.isNotEmpty() }, d.context.takeIf { it > 0 }?.let { "ctx $it" }, d.license.takeIf { it.isNotEmpty() }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (d.gated) Text(stringResource(R.string.model_search_gated), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (d.arch in Hf.hybrid) Text(stringResource(R.string.model_search_hybrid), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.model_search_compat), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (d.files.isEmpty()) Text(stringResource(R.string.model_search_nofiles), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(d.files, key = { it.path }) { f ->
                            val id = userModelId(d.id, f.name)
                            val have = mm.def(id) != null
                            val ratio = f.size.toDouble() / totalMem
                            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text(f.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(sizeText(f.size) + " · " + stringResource(if (ratio <= 0.35) R.string.fit_ok else if (ratio <= 0.5) R.string.fit_tight else R.string.fit_no) +
                                            if (f.name.contains("Q4_0")) " · " + stringResource(R.string.model_search_fast) else "",
                                            style = MaterialTheme.typography.labelSmall, color = if (ratio > 0.5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    val st = mm.state(id)
                                    when {
                                        st.status == Status.READY -> Text(stringResource(R.string.model_search_added), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                                        st.status == Status.DOWNLOADING -> Column(Modifier.width(110.dp), horizontalAlignment = Alignment.End) {
                                            Text("${(st.progress * 100).toInt()} %", style = MaterialTheme.typography.labelLarge)
                                            LinearProgressIndicator({ st.progress }, Modifier.fillMaxWidth())
                                            TextButton({ mm.cancel(id) }) { Text(stringResource(R.string.cancel)) }
                                        }
                                        have -> Button({ download(id) }) { Text(stringResource(R.string.resume)) }
                                        else ->
                                        Button({
                                        mm.addUser(ModelDef(
                                            id = id, group = Catalog.LLM, tier = "balanced", name = d.id.substringAfter('/') + " · " + quantOf(f.name),
                                            license = (d.license.ifEmpty { "?" }) + " (" + d.id + ")", minRamGb = (f.size * 2.2 / 1e9).toInt().coerceAtLeast(2),
                                            template = "auto", uncensored = false, speed = 1, hybrid = d.arch in Hf.hybrid,
                                            files = listOf(ModelFile(f.name, f.size, f.sha, "https://huggingface.co/${d.id}/resolve/${d.sha.ifEmpty { "main" }}/" + f.path.split('/').joinToString("/") { Uri.encode(it) }))))
                                        download(id)
                                    }, enabled = !d.gated) { Text(stringResource(R.string.download)) }
                                    }
                                }
                            }
                        }
                    }
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
        NoticeHost(notice)
    }
}

@Composable
private fun BackHandlerCompat(enabled: Boolean, onBack: () -> Unit) = androidx.activity.compose.BackHandler(enabled, onBack)

private fun compact(n: Long) = if (n >= 1_000_000) String.format(java.util.Locale.US, "%.1fM", n / 1e6) else if (n >= 1000) "${n / 1000}k" else n.toString()

/** Id seguro para nombre de carpeta (sin "/" ni caracteres raros), estable para el mismo repo y archivo. */
private fun userModelId(repo: String, file: String) = ("hf-" + repo + "-" + file.removeSuffix(".gguf")).lowercase().replace(Regex("[^a-z0-9._-]"), "_").take(90)

private fun quantOf(file: String) = Regex("(?i)(IQ\\d\\w*|Q\\d(?:_[A-Z0-9]+)*|F16|BF16|F32)").findAll(file).lastOrNull()?.value?.uppercase() ?: file.removeSuffix(".gguf")

/** Descargas en curso de modelos añadidos desde el buscador: se ven en el listado y en el detalle, y se pueden lanzar varias a la vez. */
@Composable
private fun DownloadsBar() {
    val mm = StoriaApp.models
    mm.userDefs.filter { mm.state(it.id).status == Status.DOWNLOADING }.forEach { d ->
        val st = mm.state(d.id)
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d.name, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${(st.progress * 100).toInt()} %", style = MaterialTheme.typography.labelLarge)
                IconButton({ mm.cancel(d.id) }, Modifier.size(32.dp)) { Icon(Icons.Default.Close, stringResource(R.string.cancel), Modifier.size(18.dp)) }
            }
            LinearProgressIndicator({ st.progress }, Modifier.fillMaxWidth())
        }
    }
}
