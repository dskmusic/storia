package com.dskmusic.storia.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.Nav
import com.dskmusic.storia.Screen
import com.dskmusic.storia.R
import com.dskmusic.storia.ai.Catalog
import com.dskmusic.storia.ai.ModelDef
import com.dskmusic.storia.models.Err
import com.dskmusic.storia.models.Status

fun groupTitle(g: String) = when (g) {
    Catalog.LLM -> R.string.group_llm
    Catalog.TTS -> R.string.group_tts
    Catalog.GEN -> R.string.group_gen
    Catalog.FACES -> R.string.group_faces
    else -> R.string.group_prompt
}

fun tierLabel(t: String) = when (t) { "light" -> R.string.tier_light; "quality" -> R.string.tier_quality; else -> R.string.tier_balanced }
private fun errLabel(e: Err) = when (e) { Err.NO_NET -> R.string.err_no_net; Err.SPACE -> R.string.err_space; Err.CORRUPT -> R.string.err_corrupt; Err.NETWORK -> R.string.err_network }
@Composable
private fun deviceRamGb(): Float {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    return remember {
        val mi = android.app.ActivityManager.MemoryInfo()
        ctx.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(mi)
        mi.totalMem / (1024f * 1024f * 1024f)
    }
}

fun sizeText(bytes: Long): String = if (bytes >= (10L shl 20)) "${bytes shr 20} MB" else String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)

/** Devuelve la acción "descargar": en datos móviles (con "solo Wi-Fi" activo) pide confirmación antes. */
@Composable
fun rememberDownloader(): (String) -> Unit {
    var pending by remember { mutableStateOf<String?>(null) }
    val mm = StoriaApp.models
    pending?.let { id ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.mobile_data_title)) },
            text = { Text(stringResource(R.string.mobile_data_body, sizeText(mm.def(id)?.totalSize ?: 0L))) },
            confirmButton = { Button({ mm.download(id); pending = null }) { Text(stringResource(R.string.download_anyway)) } },
            dismissButton = { TextButton({ pending = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    return { id -> if (StoriaApp.prefs.wifiOnly && mm.isMetered()) pending = id else mm.download(id) }
}

@Composable
fun ModelsScreen(nav: Nav) {
    val mm = StoriaApp.models
    val download = rememberDownloader()
    val sorts = remember { mutableStateMapOf<String, Int>() }
    Scaffold(topBar = { TopAppBar(title = { AppTitle(26.sp, showBy = false) }, navigationIcon = { BackButton { nav.pop() } }) }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).hintedScroll(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.models_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FreeMemoryRow()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Button({ nav.push(Screen.ModelSearch) }, Modifier.weight(1f)) { Text(stringResource(R.string.model_search_open)) }
                val compact = StoriaApp.prefs.modelsCompact
                IconButton({ StoriaApp.prefs.modelsCompact = !compact }) { Icon(if (compact) Icons.Default.ViewAgenda else Icons.AutoMirrored.Filled.ViewList, stringResource(if (compact) R.string.view_detail else R.string.view_compact)) }
            }
            Catalog.groups.forEach { g ->
                var sortMenu by remember { mutableStateOf(false) }
                val sort = sorts[g] ?: 0
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Section(groupTitle(g)) }
                    Box {
                        IconButton({ sortMenu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, stringResource(R.string.sort_by)) }
                        DropdownMenu(sortMenu, { sortMenu = false }) {
                            listOf(R.string.sort_default, R.string.sort_name, R.string.sort_size_asc, R.string.sort_size_desc, R.string.sort_downloaded).forEachIndexed { i, l ->
                                DropdownMenuItem({ Text(stringResource(l)) }, { sorts[g] = i; sortMenu = false }, leadingIcon = { if (i == sort) Icon(Icons.Default.Check, null) else Spacer(Modifier.size(24.dp)) })
                            }
                        }
                    }
                }
                val lc = com.dskmusic.storia.llm.Lang.code()
                // el listado de texto se filtra por idioma de contenido (siempre se ven el elegido y los ya descargados)
                mm.variants(g).filter { g != Catalog.LLM || lc in it.langs || mm.selected(g)?.id == it.id || mm.isReady(it.id) }.let { l ->
                    when (sort) {
                        1 -> l.sortedBy { it.name.lowercase() }
                        2 -> l.sortedBy { it.totalSize }
                        3 -> l.sortedByDescending { it.totalSize }
                        4 -> l.sortedByDescending { mm.isReady(it.id) }
                        else -> l
                    }
                }.forEach { def -> if (StoriaApp.prefs.modelsCompact) ModelRow(def, download) else ModelCard(def, download) }
            }
            Text(stringResource(R.string.models_footer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 32.dp))
        }
    }
}

/** Vista compacta: una línea por modelo con el nombre, el tamaño y la acción principal. */
@Composable
private fun ModelRow(def: ModelDef, download: (String) -> Unit) {
    val mm = StoriaApp.models
    val st = mm.state(def.id)
    val chosen = mm.selected(def.group)?.id == def.id
    var confirmDelete by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), border = if (chosen) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(chosen, { StoriaApp.prefs.setModel(def.group, def.id); if (!chosen) freeModels() })
                Column(Modifier.weight(1f)) {
                    Text(def.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(sizeText(def.totalSize) + if (st.status == Status.DOWNLOADING) "  ·  ${(st.progress * 100).toInt()} %" else if (st.status == Status.READY) "  ·  " + stringResource(R.string.model_ready) else "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when (st.status) {
                    Status.READY -> IconButton({ confirmDelete = true }) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
                    Status.DOWNLOADING -> IconButton({ mm.cancel(def.id) }) { Icon(Icons.Default.Close, stringResource(R.string.cancel)) }
                    else -> IconButton({ download(def.id) }) { Icon(Icons.Default.CloudDownload, stringResource(R.string.download)) }
                }
            }
            if (st.status == Status.DOWNLOADING) LinearProgressIndicator({ st.progress }, Modifier.fillMaxWidth().padding(bottom = 6.dp))
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.delete_model_title, def.name)) },
        text = { Text(stringResource(R.string.delete_model_body, sizeText(def.totalSize))) },
        confirmButton = { Button({ mm.delete(def.id); confirmDelete = false }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ModelCard(def: ModelDef, download: (String) -> Unit) {
    val mm = StoriaApp.models
    val st = mm.state(def.id)
    val chosen = mm.selected(def.group)?.id == def.id
    var confirmDelete by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), border = if (chosen) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(chosen, { StoriaApp.prefs.setModel(def.group, def.id); if (!chosen) freeModels() })
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (def.group == Catalog.LLM) {
                        Text(def.name, style = MaterialTheme.typography.titleMedium)
                        ModelBadges(def)
                        modelDesc(def.id)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        Text(def.license, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Text("${def.name} · ${stringResource(tierLabel(def.tier))}", style = MaterialTheme.typography.titleSmall)
                        Text("${sizeText(def.totalSize)} · ${def.license}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            val ram = deviceRamGb()
            if (def.minRamGb > 0) Text(
                stringResource(if (ram < def.minRamGb * 0.75f) R.string.ram_warn else R.string.ram_rec, def.minRamGb),
                style = MaterialTheme.typography.bodySmall,
                color = if (ram < def.minRamGb * 0.75f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (st.status) {
                Status.READY -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.model_ready), Modifier.weight(1f), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                    OutlinedButton({ confirmDelete = true }) { Text(stringResource(R.string.delete)) }
                }
                Status.DOWNLOADING -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator({ st.progress }, Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${(st.progress * 100).toInt()} %  ·  ${(st.progress * def.totalSize / 1_048_576).toInt()} / ${def.totalSize / 1_048_576} MB", style = MaterialTheme.typography.labelLarge)
                            if (st.speed > 0) Text("%.1f MB/s".format(st.speed / 1_048_576f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedButton({ mm.cancel(def.id) }) { Text(stringResource(R.string.cancel)) }
                    }
                }
                else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    st.err?.let { Text(stringResource(errLabel(it)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    if (st.progress > 0f) LinearProgressIndicator({ st.progress }, Modifier.fillMaxWidth())
                    Row {
                        Button({ download(def.id) }) { Text(stringResource(if (st.progress > 0f) R.string.resume else R.string.download)) }
                        if (st.progress > 0f) TextButton({ mm.delete(def.id) }) { Text(stringResource(R.string.delete)) }
                    }
                }
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.delete_model_title, def.name)) },
        text = { Text(stringResource(R.string.delete_model_body, sizeText(def.totalSize))) },
        confirmButton = { Button({ mm.delete(def.id); confirmDelete = false }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Aviso del editor: falta el modelo de una función. Permite descargarlo ahí mismo y se cierra al terminar. */
@Composable
fun NeedModelDialog(group: String, onDismiss: () -> Unit, onManage: () -> Unit, onReady: () -> Unit) {
    val mm = StoriaApp.models
    val def = mm.selected(group) ?: run { onDismiss(); return }
    val st = mm.state(def.id)
    val download = rememberDownloader()
    LaunchedEffect(st.status) { if (st.status == Status.READY) onReady() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.need_model_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.need_model_body, def.name, sizeText(def.totalSize)))
                if (st.status == Status.DOWNLOADING) LinearProgressIndicator({ st.progress }, Modifier.fillMaxWidth())
                st.err?.let { Text(stringResource(errLabel(it)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            if (st.status == Status.DOWNLOADING) TextButton({ mm.cancel(def.id) }) { Text(stringResource(R.string.cancel)) }
            else Button({ download(def.id) }) { Text(stringResource(R.string.download)) }
        },
        dismissButton = { Row { TextButton(onManage) { Text(stringResource(R.string.manage_models)) }; TextButton(onDismiss) { Text(stringResource(R.string.close)) } } },
    )
}

/** Descarga de la RAM todos los modelos si no hay un trabajo de IA en marcha (true si lo hizo). */
private fun freeModels(): Boolean = com.dskmusic.storia.llm.Resident.tryReleaseAll()

/** Opción temporal de pruebas: libera los modelos de la memoria y muestra la RAM libre. */
@Composable
private fun FreeMemoryRow() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var msg by remember { mutableStateOf("") }
    fun avail(): String { val mi = android.app.ActivityManager.MemoryInfo(); ctx.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(mi); return "%.1f GB".format(mi.availMem / 1073741824f) }
    LaunchedEffect(Unit) { msg = ctx.getString(R.string.free_ram_now, avail()) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton({
            scope.launch(kotlinx.coroutines.Dispatchers.Default) {
                val ok = freeModels(); kotlinx.coroutines.delay(400)
                msg = ctx.getString(if (ok) R.string.free_ram_done else R.string.free_ram_busy, avail())
            }
        }) { Text(stringResource(R.string.free_ram_btn)) }
        Text(msg, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
